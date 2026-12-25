package io.github.mcank845.reader.util.tts;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.util.TtsHttpClient;

/**
 * OpenAI-compatible TTS engine: synthesizes segments over HTTP, caches MP3 files and plays
 * them through MediaPlayer with simple next-segment prefetch.
 */
public final class OpenAiEngine implements TtsEngine {
    private static final String TAG = "OpenAiEngine";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<String, File> audioCache = new ConcurrentHashMap<>();
    private ExecutorService synthExecutor;
    private Context appContext;
    private Listener listener;
    private MediaPlayer mediaPlayer;
    private boolean released;
    private boolean paused;
    private boolean playerPrepared;
    private int generation = 0;
    private String lastText;
    private float lastSpeed = 1.0f;
    private String lastNextText;

    @Override
    public void init(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
        this.released = false;
        this.synthExecutor = Executors.newFixedThreadPool(2);
        mainHandler.post(() -> {
            if (!released && this.listener != null) {
                this.listener.onReady();
            }
        });
    }

    @Override
    public void speak(String text, float speed, String nextText) {
        if (released || appContext == null || text == null || text.isEmpty()) return;
        stopCurrentPlayer();
        final int myGen = ++generation;
        final float sp = clampSpeed(speed);
        lastText = text;
        lastSpeed = sp;
        lastNextText = nextText;
        paused = false;
        final String key = cacheKey(text, sp);
        File cached = audioCache.get(key);
        if (cached != null && cached.isFile() && cached.length() > 0) {
            mainHandler.post(() -> {
                if (released || myGen != generation) return;
                startPlayer(cached, myGen);
                prefetch(nextText, sp);
            });
            return;
        }
        notifyLoading(true);
        final String baseUrl = AppPrefs.getTtsBaseUrl(appContext);
        final String apiKey = AppPrefs.getTtsApiKey(appContext);
        final String model = AppPrefs.getTtsModel(appContext);
        final String voice = AppPrefs.getTtsVoice(appContext);
        synthExecutor.execute(() -> {
            try {
                byte[] audio = TtsHttpClient.synthesize(baseUrl, apiKey, model, voice, sp, text);
                File f = writeCacheFile(audio, key);
                audioCache.put(key, f);
                mainHandler.post(() -> {
                    if (released || myGen != generation) return;
                    startPlayer(f, myGen);
                    prefetch(nextText, sp);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (released || myGen != generation) return;
                    if (listener != null) {
                        listener.onError(e.getMessage() == null ? "朗读请求失败" : e.getMessage());
                    }
                });
            }
        });
    }

    private void prefetch(String text, float speed) {
        if (released || appContext == null || text == null || text.isEmpty()) return;
        final String key = cacheKey(text, speed);
        if (audioCache.containsKey(key)) return;
        final String baseUrl = AppPrefs.getTtsBaseUrl(appContext);
        final String apiKey = AppPrefs.getTtsApiKey(appContext);
        final String model = AppPrefs.getTtsModel(appContext);
        final String voice = AppPrefs.getTtsVoice(appContext);
        final float sp = speed;
        final ExecutorService exec = synthExecutor;
        if (exec == null || exec.isShutdown()) return;
        exec.execute(() -> {
            try {
                if (released || audioCache.containsKey(key)) return;
                byte[] audio = TtsHttpClient.synthesize(baseUrl, apiKey, model, voice, sp, text);
                File f = writeCacheFile(audio, key);
                if (!released) audioCache.put(key, f);
            } catch (Throwable ignored) {
                // Prefetch failures are non-fatal; the real speak request will retry.
            }
        });
    }

    private void startPlayer(File file, int myGen) {
        if (released || myGen != generation) return;
        stopCurrentPlayerOnly();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build());
            mp.setDataSource(file.getAbsolutePath());
            mp.setOnPreparedListener(player -> {
                if (released || myGen != generation) {
                    releasePlayer(player);
                    return;
                }
                playerPrepared = true;
                notifyLoading(false);
                if (!paused) {
                    try {
                        player.start();
                        notifyStarted();
                    } catch (Throwable t) {
                        notifyError("音频播放失败");
                    }
                }
            });
            mp.setOnCompletionListener(player -> {
                if (released || myGen != generation) return;
                if (listener != null) listener.onCompleted();
            });
            mp.setOnErrorListener((player, what, extra) -> {
                if (released || myGen != generation) return true;
                notifyLoading(false);
                notifyError("音频播放失败 (" + what + ")");
                return true;
            });
            mediaPlayer = mp;
            playerPrepared = false;
            mp.prepareAsync();
        } catch (Exception e) {
            notifyLoading(false);
            notifyError("音频初始化失败");
        }
    }

    @Override
    public void pause() {
        paused = true;
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.pause();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void resume() {
        paused = false;
        if (released) return;
        if (mediaPlayer != null) {
            if (playerPrepared) {
                try {
                    if (!mediaPlayer.isPlaying()) mediaPlayer.start();
                    notifyLoading(false);
                    notifyStarted();
                    return;
                } catch (Throwable ignored) {
                }
            }
            // Still preparing; onPrepared will start because paused == false.
            notifyLoading(true);
            return;
        }
        if (lastText != null && !lastText.isEmpty()) {
            speak(lastText, lastSpeed, lastNextText);
        } else if (listener != null) {
            listener.onError("没有可继续朗读的内容");
        }
    }

    @Override
    public void stop() {
        generation++;
        paused = false;
        stopCurrentPlayer();
    }

    private void stopCurrentPlayer() {
        generation++;
        stopCurrentPlayerOnly();
        playerPrepared = false;
    }

    private void stopCurrentPlayerOnly() {
        if (mediaPlayer != null) {
            releasePlayer(mediaPlayer);
            mediaPlayer = null;
        }
        playerPrepared = false;
    }

    private void releasePlayer(MediaPlayer mp) {
        try {
            mp.reset();
        } catch (Throwable ignored) {
        }
        try {
            mp.release();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void release() {
        released = true;
        generation++;
        paused = false;
        stopCurrentPlayerOnly();
        ExecutorService exec = synthExecutor;
        synthExecutor = null;
        if (exec != null) {
            try {
                exec.shutdownNow();
            } catch (Throwable ignored) {
            }
        }
        audioCache.clear();
        if (appContext != null) {
            File dir = new File(appContext.getCacheDir(), "tts");
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
        lastText = null;
        lastNextText = null;
        listener = null;
    }

    private File writeCacheFile(byte[] data, String key) throws Exception {
        File dir = new File(appContext.getCacheDir(), "tts");
        if (!dir.exists()) dir.mkdirs();
        String safe = Integer.toHexString(key.hashCode());
        File f = new File(dir, "seg_" + safe + ".mp3");
        if (!f.exists() || f.length() != data.length) {
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(data);
                fos.flush();
            }
        }
        return f;
    }

    private static String cacheKey(String text, float speed) {
        String sp = String.format(java.util.Locale.US, "%.2f", speed);
        return sp + "|" + text;
    }

    private static float clampSpeed(float speed) {
        return Math.max(0.5f, Math.min(2.0f, speed));
    }

    private void notifyLoading(boolean loading) {
        mainHandler.post(() -> {
            if (!released && listener != null) listener.onLoading(loading);
        });
    }

    private void notifyStarted() {
        mainHandler.post(() -> {
            if (!released && listener != null) listener.onStarted();
        });
    }

    private void notifyError(String message) {
        Log.w(TAG, "error: " + message);
        mainHandler.post(() -> {
            if (!released && listener != null) listener.onError(message);
        });
    }
}