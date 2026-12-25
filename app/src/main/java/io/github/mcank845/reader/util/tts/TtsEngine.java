package io.github.mcank845.reader.util.tts;

import android.content.Context;

/**
 * 1.10.0 abstraction for speech playback engines used by TtsPlaybackService.
 * Implementations: OpenAiEngine (HTTP synthesis + MediaPlayer) and SystemEngine
 * (Android TextToSpeech offline fallback). Both call back on the main thread.
 */
public interface TtsEngine {
    interface Listener {
        /** Engine initialized and ready to speak. */
        void onReady();

        /** Engine could not be initialized (missing system TTS data etc.). */
        void onInitError(String message);

        /** Loading/synthesizing state changed. */
        void onLoading(boolean loading);

        /** Current utterance/audio actually started playing. */
        void onStarted();

        /** Current utterance/audio completed naturally. */
        void onCompleted();

        /** Playback or synthesis failed. */
        void onError(String message);
    }

    /** Initializes the engine. Listener callbacks are delivered on the Android main thread. */
    void init(Context context, Listener listener);

    /**
     * Speaks one segment. nextText is an optional prefetch hint (may be null).
     * Implementations must cancel any previous utterance/playback before starting.
     */
    void speak(String text, float speed, String nextText);

    /** Pauses current playback; resume() continues or restarts the current segment. */
    void pause();

    /** Resumes after pause(); may restart the current segment for system TTS. */
    void resume();

    /** Stops current utterance/playback but keeps the engine ready for more segments. */
    void stop();

    /** Releases all native/player/executor/cache resources. Engine is unusable afterwards. */
    void release();
}