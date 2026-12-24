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
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.data.ReadingStatsTracker;
import io.github.mcank845.reader.util.TtsHttpClient;
import io.github.mcank845.reader.util.TtsSplitter;

/**
 * Foreground service handling OpenAI-compatible TTS synthesis, audio focus, sleep timer, and notification controls.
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
    private final ExecutorService synthExecutor = Executors.newFixedThreadPool(2);
    private final ConcurrentHashMap<Integer, File> audioCache = new ConcurrentHashMap<>();
    private final AtomicInteger sessionGeneration = new AtomicInteger(0);

    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private MediaPlayer mediaPlayer;
    private boolean noisyReceiverRegistered = false;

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
                svc.speed = clamped;
                svc.audioCache.clear();
                svc.notifyState();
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
        this.bookId = bId;
        this.bookTitle = bTitle == null ? "" : bTitle;
        this.chapterIndex = cIdx;
        this.chapterTitle = cTitle == null ? "" : cTitle;
        this.segments = segs == null ? new ArrayList<>() : segs;
        this.currentSegIndex = Math.max(0, Math.min(startIdx, Math.max(0, this.segments.size() - 1)));
        this.active = true;
        this.playing = true;
        this.lastError = null;

        startForegroundCompat();
        if (this.segments.isEmpty()) {
            Listener l = activeListener;
            if (l != null) {
                l.onRequestNextChapter(bookId, chapterIndex);
            } else {
                stopPlayback();
            }
            return;
        }
        if (requestAudioFocus()) {
            playCurrentSegment();
        } else {
            playing = false;
            lastError = "无法获取音频焦点";
            notifyState();
        }
    }

    private void playCurrentSegment() {
        if (!active || segments.isEmpty()) return;
        if (currentSegIndex < 0) currentSegIndex = 0;
        if (currentSegIndex >= segments.size()) {
            if (timerMode == TIMER_END_OF_CHAPTER) {
                stopPlayback();
                return;
            }
            Listener l = activeListener;
            if (l != null) {
                loading = true;
                notifyState();
                l.onRequestNextChapter(bookId, chapterIndex);
            } else {
                stopPlayback();
            }
            return;
        }

        stopMediaPlayerOnly();
        final int gen = sessionGeneration.incrementAndGet();
        final int segIdx = currentSegIndex;
        loading = true;
        lastError = null;
        notifyState();
        updateNotification();

        File cached = audioCache.get(segIdx);
        if (cached != null && cached.exists() && cached.length() > 0) {
            startMediaPlayer(cached, gen, segIdx);
            prefetchSegment(segIdx + 1, gen);
            return;
        }

        final String baseUrl = AppPrefs.getTtsBaseUrl(this);
        final String apiKey = AppPrefs.getTtsApiKey(this);
        final String model = AppPrefs.getTtsModel(this);
        final String voice = AppPrefs.getTtsVoice(this);
        final float curSpeed = this.speed;
        final String text = segments.get(segIdx).text;

        synthExecutor.execute(() -> {
            try {
                byte[] audio = TtsHttpClient.synthesize(baseUrl, apiKey, model, voice, curSpeed, text);
                File f = writeCacheFile(gen, segIdx, audio);
                audioCache.put(segIdx, f);
                mainHandler.post(() -> {
                    if (!active || sessionGeneration.get() != gen || !playing) return;
                    startMediaPlayer(f, gen, segIdx);
                    prefetchSegment(segIdx + 1, gen);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (!active || sessionGeneration.get() != gen) return;
                    loading = false;
                    playing = false;
                    lastError = e.getMessage() == null ? "朗读请求失败" : e.getMessage();
                    notifyState();
                    updateNotification();
                });
            }
        });
    }

    private void prefetchSegment(int segIdx, int gen) {
        if (!active || segIdx < 0 || segIdx >= segments.size() || audioCache.containsKey(segIdx)) {
            return;
        }
        final String baseUrl = AppPrefs.getTtsBaseUrl(this);
        final String apiKey = AppPrefs.getTtsApiKey(this);
        final String model = AppPrefs.getTtsModel(this);
        final String voice = AppPrefs.getTtsVoice(this);
        final float curSpeed = this.speed;
        final String text = segments.get(segIdx).text;
        synthExecutor.execute(() -> {
            try {
                if (!active || sessionGeneration.get() != gen) return;
                byte[] audio = TtsHttpClient.synthesize(baseUrl, apiKey, model, voice, curSpeed, text);
                File f = writeCacheFile(gen, segIdx, audio);
                audioCache.put(segIdx, f);
            } catch (Throwable ignored) {
            }
        });
    }

    private File writeCacheFile(int gen, int segIdx, byte[] data) throws Exception {
        File dir = new File(getCacheDir(), "tts");
        if (!dir.exists()) dir.mkdirs();
        File f = new File(dir, "seg_" + gen + "_" + segIdx + ".mp3");
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(data);
        }
        return f;
    }

    private void startMediaPlayer(File file, int gen, int segIdx) {
        try {
            stopMediaPlayerOnly();
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build());
            mp.setDataSource(file.getAbsolutePath());
            mp.setOnPreparedListener(player -> {
                if (!active || sessionGeneration.get() != gen) {
                    player.release();
                    return;
                }
                loading = false;
                if (playing) {
                    player.start();
                }
                notifyState();
                updateNotification();
            });
            mp.setOnCompletionListener(player -> {
                if (!active || sessionGeneration.get() != gen) return;
                currentSegIndex = segIdx + 1;
                playCurrentSegment();
            });
            mp.setOnErrorListener((player, what, extra) -> {
                if (!active || sessionGeneration.get() != gen) return true;
                loading = false;
                playing = false;
                lastError = "音频播放失败 (" + what + ")";
                notifyState();
                updateNotification();
                return true;
            });
            mediaPlayer = mp;
            mp.prepareAsync();
        } catch (Exception e) {
            loading = false;
            playing = false;
            lastError = "音频初始化失败";
            notifyState();
        }
    }

    private void togglePlayPauseInternal() {
        if (!active) return;
        if (playing) {
            pausePlayback();
        } else {
            if (!requestAudioFocus()) {
                lastError = "无法获取音频焦点";
                notifyState();
                return;
            }
            playing = true;
            lastError = null;
            if (mediaPlayer != null) {
                try {
                    mediaPlayer.start();
                    notifyState();
                    updateNotification();
                    return;
                } catch (Throwable ignored) {
                }
            }
            playCurrentSegment();
        }
    }

    private void pausePlayback() {
        playing = false;
        loading = false;
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) {
                    mediaPlayer.pause();
                }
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
        playCurrentSegment();
    }

    private void nextInternal() {
        if (!active || segments.isEmpty()) return;
        currentSegIndex = currentSegIndex + 1;
        playing = true;
        playCurrentSegment();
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
        ReadingStatsTracker.getInstance().onTtsState(getApplicationContext(), bookId, false);
        timerMode = TIMER_OFF;
        timerEndEpochMs = 0L;
        sessionGeneration.incrementAndGet();
        mainHandler.removeCallbacks(timerCheckRunnable);
        stopMediaPlayerOnly();
        abandonAudioFocus();
        clearCacheFiles();
        lastState = TtsState.inactive();
        Listener l = activeListener;
        if (l != null) {
            l.onTtsStateChanged(lastState);
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void stopMediaPlayerOnly() {
        if (mediaPlayer != null) {
            try {
                mediaPlayer.reset();
            } catch (Throwable ignored) {
            }
            try {
                mediaPlayer.release();
            } catch (Throwable ignored) {
            }
            mediaPlayer = null;
        }
    }

    private void clearCacheFiles() {
        audioCache.clear();
        File dir = new File(getCacheDir(), "tts");
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    private void updateNotification() {
        if (!active) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification());
        }
    }

    private Notification buildNotification() {
        String title = bookTitle.isEmpty() ? "正在朗读" : bookTitle;
        String subtitle = (playing ? "朗读中" : "已暂停")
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
        stopMediaPlayerOnly();
        abandonAudioFocus();
        clearCacheFiles();
        synthExecutor.shutdownNow();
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
