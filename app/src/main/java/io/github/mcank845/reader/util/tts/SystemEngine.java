package io.github.mcank845.reader.util.tts;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import java.util.Locale;

/**
 * Offline fallback engine backed by android.speech.tts.TextToSpeech.
 * Supports speech-rate changes (0.5x..2.0x), pause/resume (system TTS restarts the current
 * segment on resume), completion/error callbacks and proper shutdown.
 */
public final class SystemEngine implements TtsEngine {
    private static final String TAG = "SystemEngine";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private Listener listener;
    private boolean ready;
    private boolean released;
    private boolean paused;
    private int generation = 0;
    private String currentUtteranceId;
    private String lastText;
    private float lastSpeed = 1.0f;
    private String lastNextText;

    @Override
    public void init(Context context, Listener listener) {
        this.listener = listener;
        this.released = false;
        this.ready = false;
        try {
            tts = new TextToSpeech(context.getApplicationContext(), status -> mainHandler.post(() -> {
                if (released) {
                    shutdownTtsQuietly();
                    return;
                }
                if (status != TextToSpeech.SUCCESS || tts == null) {
                    notifyInitError("系统 TTS 初始化失败，请检查系统语音服务");
                    return;
                }
                try {
                    int langResult = tts.setLanguage(Locale.getDefault());
                    if (langResult == TextToSpeech.LANG_MISSING_DATA
                            || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                        langResult = tts.setLanguage(Locale.CHINA);
                    }
                    if (langResult == TextToSpeech.LANG_MISSING_DATA
                            || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                        langResult = tts.setLanguage(Locale.US);
                    }
                    if (langResult == TextToSpeech.LANG_MISSING_DATA
                            || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                        notifyInitError("系统 TTS 缺少可用语言数据，请在系统设置中安装语音包");
                        return;
                    }
                    tts.setAudioAttributes(new AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build());
                    tts.setPitch(1.0f);
                    tts.setSpeechRate(1.0f);
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override
                        public void onStart(String utteranceId) {
                            mainHandler.post(() -> {
                                if (!released && utteranceId != null
                                        && utteranceId.equals(currentUtteranceId) && listener != null) {
                                    listener.onStarted();
                                }
                            });
                        }

                        @Override
                        public void onDone(String utteranceId) {
                            mainHandler.post(() -> {
                                if (!released && utteranceId != null
                                        && utteranceId.equals(currentUtteranceId) && listener != null) {
                                    currentUtteranceId = null;
                                    listener.onCompleted();
                                }
                            });
                        }

                        @Override
                        public void onError(String utteranceId) {
                            postUtteranceError(utteranceId);
                        }

                        @Override
                        public void onError(String utteranceId, int errorCode) {
                            postUtteranceError(utteranceId);
                        }

                        @Override
                        public void onStop(String utteranceId, boolean interrupted) {
                            // Manual stop/pause is handled by the service; do not advance segments.
                        }
                    });
                    ready = true;
                    if (listener != null) listener.onReady();
                } catch (Throwable t) {
                    Log.w(TAG, "init setup failed: " + t.getClass().getSimpleName());
                    notifyInitError("系统 TTS 不可用");
                }
            }));
        } catch (Throwable t) {
            Log.w(TAG, "TextToSpeech construct failed: " + t.getClass().getSimpleName());
            notifyInitError("系统 TTS 不可用");
        }
    }

    private void postUtteranceError(String utteranceId) {
        mainHandler.post(() -> {
            if (!released && utteranceId != null && utteranceId.equals(currentUtteranceId)
                    && listener != null) {
                currentUtteranceId = null;
                listener.onError("系统 TTS 朗读失败");
            }
        });
    }

    private void notifyInitError(String msg) {
        mainHandler.post(() -> {
            if (!released && listener != null) listener.onInitError(msg);
        });
    }

    @Override
    public void speak(String text, float speed, String nextText) {
        if (released) return;
        if (!ready || tts == null) {
            if (listener != null) listener.onInitError("系统 TTS 尚未就绪");
            return;
        }
        if (text == null || text.trim().isEmpty()) {
            mainHandler.post(() -> {
                if (!released && listener != null) listener.onCompleted();
            });
            return;
        }
        paused = false;
        lastText = text;
        lastSpeed = clampSpeed(speed);
        lastNextText = nextText;
        startUtterance(text, lastSpeed);
    }

    private void startUtterance(String text, float speed) {
        try {
            tts.setSpeechRate(clampSpeed(speed));
            tts.setPitch(1.0f);
            currentUtteranceId = "sys_" + (++generation) + "_" + System.currentTimeMillis();
            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
            if (listener != null) listener.onLoading(true);
            int result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, currentUtteranceId);
            if (result == TextToSpeech.ERROR) {
                currentUtteranceId = null;
                if (listener != null) listener.onError("系统 TTS 朗读失败");
            }
        } catch (Throwable t) {
            currentUtteranceId = null;
            if (listener != null) listener.onError("系统 TTS 朗读失败");
        }
    }

    @Override
    public void pause() {
        paused = true;
        currentUtteranceId = null;
        if (tts != null) {
            try {
                tts.stop();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void resume() {
        paused = false;
        if (released) return;
        if (tts == null) {
            if (listener != null) listener.onError("系统 TTS 不可用");
            return;
        }
        if (lastText != null && !lastText.isEmpty()) {
            startUtterance(lastText, lastSpeed);
        } else if (listener != null) {
            listener.onError("没有可继续朗读的内容");
        }
    }

    @Override
    public void stop() {
        paused = false;
        generation++;
        currentUtteranceId = null;
        lastText = null;
        lastNextText = null;
        if (tts != null) {
            try {
                tts.stop();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void release() {
        released = true;
        ready = false;
        paused = false;
        currentUtteranceId = null;
        lastText = null;
        lastNextText = null;
        listener = null;
        shutdownTtsQuietly();
    }

    private void shutdownTtsQuietly() {
        if (tts != null) {
            try {
                tts.stop();
            } catch (Throwable ignored) {
            }
            try {
                tts.shutdown();
            } catch (Throwable ignored) {
            }
            tts = null;
        }
    }

    private static float clampSpeed(float speed) {
        return Math.max(0.5f, Math.min(2.0f, speed));
    }
}