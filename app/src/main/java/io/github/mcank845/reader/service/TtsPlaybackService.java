package io.github.mcank845.reader.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.util.ArrayList;
import java.util.List;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.data.ReadingStatsTracker;
import io.github.mcank845.reader.util.TtsSplitter;
import io.github.mcank845.reader.util.tts.OpenAiEngine;
import io.github.mcank845.reader.util.tts.SystemEngine;
import io.github.mcank845.reader.util.tts.TtsEngine;

/**
 * Foreground service handling speech playback with two interchangeable engines:
 * OpenAI-compatible HTTP TTS (OpenAiEngine) and offline Android system TTS (SystemEngine).
 * Audio focus, sleep timer, notification controls, background playback and auto next-chapter
 * are shared by both engines. When OpenAI mode has no endpoint or fails (e.g. offline / no key),
 * playback transparently falls back to system TTS for the current session.
 */
public class TtsPlaybackService extends Service {
    public static final String ACTION_TOGGLE_PAUSE = "io.github.mcank845.reader.tts.TOGGLE_PAUSE";
    public static final String ACTION_PREV = "io.github.mcank845.reader.tts.PREV";
    public static final String ACTION_NEXT = "io.github.mcank845.reader.tts.NEXT";
    public static final String ACTION_STOP = "io.github.mcank845.reader.tts.STOP";

    public static final int TIMER_OFF = 0;
    public static final int TIMER_15_MIN = 15;
    public static final int TIMER_30_MIN = 30;
    public static final int TIMER_60_MIN = 60;
    public static final int TIMER_END_OF_CHAPTER = -1;

    private static final String CHANNEL_ID = "tts_playback";
    private static final int NOTIFICATION_ID = 1401;

    public static final class TtsState {
        public final boolean active;
        public final boolean playing;
        public final boolean loading;
        public final long bookId;
        public final int chapterIndex;
        public final int segIndex;
        public final int segStart;
        public final int segEnd;
        public final float speed;
        public final int timerMode;
        public final long timerEndEpochMs;
        public final String errorMsg;

        public TtsState(boolean active, boolean playing, boolean loading, long bookId,
                        int chapterIndex, int segIndex, int segStart, int segEnd,
                        float speed, int timerMode, long timerEndEpochMs, String errorMsg) {
            this.active = active;
            this.playing = playing;
            this.loading = loading;
            this.bookId = bookId;
            this.chapterIndex = chapterIndex;
            this.segIndex = segIndex;
            this.segStart = segStart;
            this.segEnd = segEnd;
            this.speed = speed;
            this.timerMode = timerMode;
            this.timerEndEpochMs = timerEndEpochMs;
            this.errorMsg = errorMsg;
        }

        public static TtsState inactive() {
            return new TtsState(false, false, false, -1, -1, 0, -1, -1, 1.0f, TIMER_OFF, 0L, null);
        }
    }

    public interface Listener {
        void onTtsStateChanged(TtsState state);

        void onRequestNextChapter(long bookId, int finishedChapterIndex);
    }

    private static volatile TtsPlaybackService instance;
    private static volatile Listener activeListener;
    private static volatile TtsState lastState = TtsState.inactive();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean noisyReceiverRegistered = false;

    private TtsEngine engine;
    private boolean engineReady = false;
    private boolean usingFallbackSystem = false;
    private boolean pausedNeedsRestart = false;

    private long bookId = -1;
    private String bookTitle = "";
    private String chapterTitle = "";
    private int chapterIndex = 0;
    private List<TtsSplitter.Segment> segments = new ArrayList<>();
    private int currentSegIndex = 0;
    private boolean active = false;
    private boolean playing = false;
    private boolean loading = false;
    private float speed = 1.0f;
    private int timerMode = TIMER_OFF;
    private long timerEndEpochMs = 0L;
    private String lastError = null;

    private final Runnable timerCheckRunnable = new Runnable() {
        @Override
        public void run() {
            if (!active) return;
            if (timerMode > 0 && timerEndEpochMs > 0 && System.currentTimeMillis() >= timerEndEpochMs) {
                stopPlayback();
                return;
            }
            if (timerMode > 0) {
                notifyState();
                mainHandler.postDelayed(this, 1000L);
            }
        }
    };

    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction()) && playing) {
                pausePlayback();
            }
        }
    };

    private final AudioManager.OnAudioFocusChangeListener focusListener = focusChange -> {
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS
                || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (playing) {
                pausePlayback();
            }
        }
    };

    public static void setListener(@Nullable Listener listener) {
        activeListener = listener;
        if (listener != null) {
            listener.onTtsStateChanged(lastState);
        }
    }

    public static TtsState getState() {
        return lastState;
    }

    public static void startChapter(Context ctx, long bookId, String bookTitle,
                                    int chapterIndex, String chapterTitle,
                                    List<TtsSplitter.Segment> segments, int startSegIndex) {
        Intent i = new Intent(ctx, TtsPlaybackService.class);
        PendingStartPayload.set(bookId, bookTitle, chapterIndex, chapterTitle, segments, startSegIndex);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    public static void feedNextChapter(long bookId, int chapterIndex, String chapterTitle,
                                       List<TtsSplitter.Segment> segments) {
        TtsPlaybackService svc = instance;
        if (svc == null || !svc.active || svc.bookId != bookId) return;
        svc.mainHandler.post(() -> svc.beginChapterInternal(bookId, svc.bookTitle, chapterIndex, chapterTitle, segments, 0));
    }

    public static void togglePlayPause() {
        TtsPlaybackService svc = instance;
        if (svc != null) svc.mainHandler.post(svc::togglePlayPauseInternal);
    }

    public static void prevSegment() {
        TtsPlaybackService svc = instance;
        if (svc != null) svc.mainHandler.post(svc::prevInternal);
    }

    public static void nextSegment() {
        TtsPlaybackService svc = instance;
        if (svc != null) svc.mainHandler.post(svc::nextInternal);
    }

    public static void setSpeed(Context ctx, float newSpeed) {
        float clamped = Math.max(0.5f, Math.min(2.0f, newSpeed));
        AppPrefs.setTtsSpeed(ctx, clamped);
        TtsPlaybackService svc = instance;
        if (svc != null) {
            svc.mainHandler.post(() -> {
                if (svc.speed == clamped) {
                    svc.notifyState();
                    return;
                }
                svc.speed = clamped;
                if (!svc.active) {
                    svc.notifyState();
                    return;
                }
                if (svc.playing) {
                    // Restart current segment with new speech rate using whichever engine is active.
                    svc.playCurrentSegmentInternal();
                } else {
                    svc.pausedNeedsRestart = true;
                    if (svc.engine != null) {
                        try {
                            svc.engine.stop();
                        } catch (Throwable ignored) {
                        }
                    }
                    svc.notifyState();
                    svc.updateNotification();
                }
            });
        }
    }

    public static void cycleTimer() {
        TtsPlaybackService svc = instance;
        if (svc != null) svc.mainHandler.post(svc::cycleTimerInternal);
    }

    public static void stop(Context ctx) {
        TtsPlaybackService svc = instance;
        if (svc != null) {
            svc.mainHandler.post(svc::stopPlayback);
        } else {
            ctx.stopService(new Intent(ctx, TtsPlaybackService.class));
        }
    }

    private static final class PendingStartPayload {
        static long bookId;
        static String bookTitle;
        static int chapterIndex;
        static String chapterTitle;
        static List<TtsSplitter.Segment> segments;
        static int startSegIndex;
        static boolean hasPending;

        static synchronized void set(long bId, String bTitle, int cIdx, String cTitle,
                                     List<TtsSplitter.Segment> segs, int sIdx) {
            bookId = bId;
            bookTitle = bTitle;
            chapterIndex = cIdx;
            chapterTitle = cTitle;
            segments = segs == null ? new ArrayList<>() : new ArrayList<>(segs);
            startSegIndex = sIdx;
            hasPending = true;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        speed = AppPrefs.getTtsSpeed(this);
        ensureChannel();
        registerReceiver(noisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        noisyReceiverRegistered = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_TOGGLE_PAUSE.equals(action)) {
            togglePlayPauseInternal();
            return START_NOT_STICKY;
        } else if (ACTION_PREV.equals(action)) {
            prevInternal();
            return START_NOT_STICKY;
        } else if (ACTION_NEXT.equals(action)) {
            nextInternal();
            return START_NOT_STICKY;
        } else if (ACTION_STOP.equals(action)) {
            stopPlayback();
            return START_NOT_STICKY;
        }

        synchronized (PendingStartPayload.class) {
            if (PendingStartPayload.hasPending) {
                PendingStartPayload.hasPending = false;
                beginChapterInternal(
                        PendingStartPayload.bookId,
                        PendingStartPayload.bookTitle,
                        PendingStartPayload.chapterIndex,
                        PendingStartPayload.chapterTitle,
                        PendingStartPayload.segments,
                        PendingStartPayload.startSegIndex);
            }
        }
        return START_NOT_STICKY;
    }

    private void beginChapterInternal(long bId, String bTitle, int cIdx, String cTitle,
                                      List<TtsSplitter.Segment> segs, int startIdx) {
        releaseEngine();
        this.bookId = bId;
        this.bookTitle = bTitle == null ? "" : bTitle;
        this.chapterIndex = cIdx;
        this.chapterTitle = cTitle == null ? "" : cTitle;
        this.segments = segs == null ? new ArrayList<>() : segs;
        this.currentSegIndex = Math.max(0, Math.min(startIdx, Math.max(0, this.segments.size() - 1)));
        this.active = true;
        this.playing = true;
        this.loading = true;
        this.lastError = null;
        this.usingFallbackSystem = false;
        this.pausedNeedsRestart = false;

        startForegroundCompat();
        if (this.segments.isEmpty()) {
            handleSegmentsExhausted();
            return;
        }
        if (requestAudioFocus()) {
            notifyState();
            updateNotification();
            startEngineForSession(false);
        } else {
            playing = false;
            loading = false;
            lastError = "无法获取音频焦点";
            notifyState();
            updateNotification();
        }
    }

    /**
     * Creates and initializes the engine for the current session. Uses system TTS when the user
     * selected it, when forced after an OpenAI failure, or when OpenAI mode has no endpoint.
     */
    private void startEngineForSession(boolean forceSystem) {
        releaseEngine();
        boolean useSystem = forceSystem || usingFallbackSystem
                || AppPrefs.TTS_ENGINE_SYSTEM.equals(AppPrefs.getTtsEngine(this));
        if (!useSystem && AppPrefs.getTtsBaseUrl(this).trim().isEmpty()) {
            useSystem = true;
            usingFallbackSystem = true;
        }
        final TtsEngine newEngine = useSystem ? new SystemEngine() : new OpenAiEngine();
        engine = newEngine;
        engineReady = false;
        loading = true;
        lastError = null;
        notifyState();
        updateNotification();
        try {
            newEngine.init(this, new EngineListener(newEngine));
        } catch (Throwable t) {
            handleEngineError(newEngine, "朗读引擎初始化失败");
        }
    }

    /** Service-side listener bound to one engine instance; stale callbacks are ignored. */
    private final class EngineListener implements TtsEngine.Listener {
        private final TtsEngine owner;

        EngineListener(TtsEngine owner) {
            this.owner = owner;
        }

        @Override
        public void onReady() {
            mainHandler.post(() -> {
                if (!active || engine != owner) return;
                engineReady = true;
                lastError = null;
                if (playing) {
                    playCurrentSegmentInternal();
                } else {
                    loading = false;
                    pausedNeedsRestart = true;
                    notifyState();
                    updateNotification();
                }
            });
        }

        @Override
        public void onInitError(String message) {
            mainHandler.post(() -> handleEngineError(owner, message));
        }

        @Override
        public void onLoading(boolean isLoading) {
            mainHandler.post(() -> {
                if (!active || engine != owner) return;
                if (loading == isLoading) return;
                loading = isLoading;
                if (isLoading) lastError = null;
                notifyState();
                updateNotification();
            });
        }

        @Override
        public void onStarted() {
            mainHandler.post(() -> {
                if (!active || engine != owner) return;
                loading = false;
                lastError = null;
                notifyState();
                updateNotification();
            });
        }

        @Override
        public void onCompleted() {
            mainHandler.post(() -> {
                if (!active || engine != owner) return;
                handleSegmentCompleted();
            });
        }

        @Override
        public void onError(String message) {
            mainHandler.post(() -> handleEngineError(owner, message));
        }
    }

    private void handleEngineError(TtsEngine owner, String message) {
        if (!active || engine != owner) return;
        // Offline / missing key / endpoint failure in OpenAI mode: transparently fall back to
        // Android system TTS once per session and keep the current segment position.
        if (!usingFallbackSystem && owner instanceof OpenAiEngine) {
            usingFallbackSystem = true;
            if (!playing) pausedNeedsRestart = true;
            startEngineForSession(true);
            return;
        }
        loading = false;
        playing = false;
        lastError = message == null || message.trim().isEmpty() ? "朗读失败" : message;
        notifyState();
        updateNotification();
    }

    private void handleSegmentCompleted() {
        if (!active) return;
        if (timerMode == TIMER_END_OF_CHAPTER) {
            stopPlayback();
            return;
        }
        currentSegIndex++;
        if (playing) {
            playCurrentSegmentInternal();
        }
    }

    private void handleSegmentsExhausted() {
        if (timerMode == TIMER_END_OF_CHAPTER) {
            stopPlayback();
            return;
        }
        Listener l = activeListener;
        if (l != null) {
            loading = true;
            notifyState();
            updateNotification();
            l.onRequestNextChapter(bookId, chapterIndex);
        } else {
            stopPlayback();
        }
    }

    private void playCurrentSegmentInternal() {
        if (!active || segments.isEmpty()) return;
        if (currentSegIndex < 0) currentSegIndex = 0;
        if (currentSegIndex >= segments.size()) {
            handleSegmentsExhausted();
            return;
        }
        if (engine == null) {
            startEngineForSession(false);
            return;
        }
        if (!engineReady) {
            loading = true;
            notifyState();
            updateNotification();
            return;
        }
        loading = true;
        lastError = null;
        notifyState();
        updateNotification();
        try {
            engine.stop();
        } catch (Throwable ignored) {
        }
        String text = segments.get(currentSegIndex).text;
        String nextText = currentSegIndex + 1 < segments.size()
                ? segments.get(currentSegIndex + 1).text : null;
        engine.speak(text, speed, nextText);
    }

    private void togglePlayPauseInternal() {
        if (!active) return;
        if (playing) {
            pausePlayback();
            return;
        }
        if (!requestAudioFocus()) {
            lastError = "无法获取音频焦点";
            notifyState();
            updateNotification();
            return;
        }
        playing = true;
        lastError = null;
        if (engine == null) {
            startEngineForSession(false);
            return;
        }
        if (!engineReady) {
            loading = true;
            notifyState();
            updateNotification();
            return;
        }
        if (pausedNeedsRestart) {
            pausedNeedsRestart = false;
            playCurrentSegmentInternal();
            return;
        }
        loading = true;
        notifyState();
        updateNotification();
        engine.resume();
    }

    private void pausePlayback() {
        playing = false;
        loading = false;
        pausedNeedsRestart = false;
        if (engine != null) {
            try {
                engine.pause();
            } catch (Throwable ignored) {
            }
        }
        notifyState();
        updateNotification();
    }

    private void prevInternal() {
        if (!active || segments.isEmpty()) return;
        currentSegIndex = Math.max(0, currentSegIndex - 1);
        playing = true;
        pausedNeedsRestart = false;
        if (engine != null) engine.stop();
        playCurrentSegmentInternal();
    }

    private void nextInternal() {
        if (!active || segments.isEmpty()) return;
        currentSegIndex = currentSegIndex + 1;
        playing = true;
        pausedNeedsRestart = false;
        if (engine != null) engine.stop();
        playCurrentSegmentInternal();
    }

    private void cycleTimerInternal() {
        mainHandler.removeCallbacks(timerCheckRunnable);
        if (timerMode == TIMER_OFF) {
            timerMode = TIMER_15_MIN;
            timerEndEpochMs = System.currentTimeMillis() + 15 * 60_000L;
            mainHandler.postDelayed(timerCheckRunnable, 1000L);
        } else if (timerMode == TIMER_15_MIN) {
            timerMode = TIMER_30_MIN;
            timerEndEpochMs = System.currentTimeMillis() + 30 * 60_000L;
            mainHandler.postDelayed(timerCheckRunnable, 1000L);
        } else if (timerMode == TIMER_30_MIN) {
            timerMode = TIMER_60_MIN;
            timerEndEpochMs = System.currentTimeMillis() + 60 * 60_000L;
            mainHandler.postDelayed(timerCheckRunnable, 1000L);
        } else if (timerMode == TIMER_60_MIN) {
            timerMode = TIMER_END_OF_CHAPTER;
            timerEndEpochMs = 0L;
        } else {
            timerMode = TIMER_OFF;
            timerEndEpochMs = 0L;
        }
        notifyState();
    }

    private void stopPlayback() {
        active = false;
        playing = false;
        loading = false;
        pausedNeedsRestart = false;
        ReadingStatsTracker.getInstance().onTtsState(getApplicationContext(), bookId, false);
        timerMode = TIMER_OFF;
        timerEndEpochMs = 0L;
        mainHandler.removeCallbacks(timerCheckRunnable);
        releaseEngine();
        abandonAudioFocus();
        lastState = TtsState.inactive();
        Listener l = activeListener;
        if (l != null) {
            l.onTtsStateChanged(lastState);
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void releaseEngine() {
        TtsEngine e = engine;
        engine = null;
        engineReady = false;
        if (e != null) {
            try {
                e.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean requestAudioFocus() {
        if (audioManager == null) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build())
                        .setOnAudioFocusChangeListener(focusListener)
                        .build();
            }
            return audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        }
        return audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonAudioFocus() {
        if (audioManager == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
            audioManager.abandonAudioFocusRequest(focusRequest);
        } else {
            audioManager.abandonAudioFocus(focusListener);
        }
    }

    private void notifyState() {
        int s = -1;
        int e = -1;
        if (active && currentSegIndex >= 0 && currentSegIndex < segments.size()) {
            TtsSplitter.Segment seg = segments.get(currentSegIndex);
            s = seg.start;
            e = seg.end;
        }
        TtsState state = new TtsState(active, playing, loading, bookId, chapterIndex,
                currentSegIndex, s, e, speed, timerMode, timerEndEpochMs, lastError);
        lastState = state;
        // Real reading-stats hook (1.8.0): count TTS playback time when it is actually playing.
        ReadingStatsTracker.getInstance().onTtsState(getApplicationContext(), bookId, active && playing);
        Listener l = activeListener;
        if (l != null) {
            l.onTtsStateChanged(state);
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "语音朗读", NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void startForegroundCompat() {
        Notification n = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
        } catch (Throwable t) {
            io.github.mcank845.reader.util.SafeLog.e("TtsPlaybackService", "startForeground failed", t);
        }
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        io.github.mcank845.reader.util.SafeLog.w("TtsPlaybackService", "FGS timeout reached, stopping TTS");
        stopPlayback();
        stopSelf(startId);
    }

    private void updateNotification() {
        if (!active) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && androidx.core.content.ContextCompat.checkSelfPermission(
                this, android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification());
        }
    }

    private Notification buildNotification() {
        String title = bookTitle.isEmpty() ? "正在朗读" : bookTitle;
        String subtitle = (playing ? (loading ? "准备中" : "朗读中") : "已暂停")
                + (chapterTitle.isEmpty() ? "" : " · " + chapterTitle);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .addAction(android.R.drawable.ic_media_previous, "上一句", actionIntent(ACTION_PREV, 1))
                .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playing ? "暂停" : "播放", actionIntent(ACTION_TOGGLE_PAUSE, 2))
                .addAction(android.R.drawable.ic_media_next, "下一句", actionIntent(ACTION_NEXT, 3))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", actionIntent(ACTION_STOP, 4))
                .build();
    }

    private PendingIntent actionIntent(String action, int reqCode) {
        Intent i = new Intent(this, TtsPlaybackService.class);
        i.setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, reqCode, i, flags);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        instance = null;
        ReadingStatsTracker.getInstance().onTtsState(getApplicationContext(), bookId, false);
        mainHandler.removeCallbacks(timerCheckRunnable);
        releaseEngine();
        abandonAudioFocus();
        if (noisyReceiverRegistered) {
            try {
                unregisterReceiver(noisyReceiver);
            } catch (Throwable ignored) {
            }
            noisyReceiverRegistered = false;
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}