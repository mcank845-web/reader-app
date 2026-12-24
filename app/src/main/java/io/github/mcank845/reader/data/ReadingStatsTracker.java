package io.github.mcank845.reader.data;

import android.content.Context;
import android.os.SystemClock;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Real reading-session tracker shared by the TXT / EPUB / PDF reader activities and
 * the TTS playback service.
 *
 * Time is counted only while a reader activity is resumed OR TTS is actively playing,
 * and a given wall-clock moment is never counted twice when both are active for the
 * same book. Duration uses the monotonic clock; start_at / end_at use wall time.
 * Each completed span becomes one reading_sessions row with the local start hour and
 * local date; hourly / daily reporting splits spans across natural boundaries later.
 */
public final class ReadingStatsTracker {
    /** Spans shorter than this are treated as accidental taps and are never recorded. */
    static final long MIN_SESSION_MS = 1000L;

    private static final ReadingStatsTracker INSTANCE = new ReadingStatsTracker();

    public static ReadingStatsTracker getInstance() {
        return INSTANCE;
    }

    private Context appContext;

    // Currently open session (single book at a time)
    private long sessionBookId = -1L;
    private long sessionStartMono = 0L;
    private long sessionStartWall = 0L;
    private int pendingPages = 0;
    private int pendingChars = 0;

    // Foreground reader state
    private boolean screenActive = false;
    private long screenBookId = -1L;

    // TTS playback state (service-reported)
    private boolean ttsPlaying = false;
    private long ttsBookId = -1L;

    private ReadingStatsTracker() {
    }

    private void ensureContext(Context ctx) {
        if (ctx != null && appContext == null) {
            appContext = ctx.getApplicationContext();
        }
    }

    private long nowMono() {
        return SystemClock.elapsedRealtime();
    }

    private long nowWall() {
        return System.currentTimeMillis();
    }

    /** Called from reader activities in onResume(). */
    public synchronized void onReaderResumed(Context ctx, long bookId) {
        ensureContext(ctx);
        if (bookId < 0L) return;
        screenActive = true;
        screenBookId = bookId;
        if (sessionBookId != bookId) {
            long mono = nowMono();
            long wall = nowWall();
            flushAndCloseLocked(mono, wall);
            openSessionLocked(bookId, mono, wall);
        }
    }

    /** Called from reader activities in onPause(). */
    public synchronized void onReaderPaused(Context ctx, long bookId) {
        ensureContext(ctx);
        if (bookId < 0L) return;
        if (!screenActive || screenBookId != bookId) return;
        screenActive = false;
        screenBookId = -1L;
        if (ttsPlaying && ttsBookId == sessionBookId && sessionBookId >= 0L) {
            // Background TTS keeps reading the same book; keep the session running.
            return;
        }
        long mono = nowMono();
        long wall = nowWall();
        flushAndCloseLocked(mono, wall);
        if (ttsPlaying && ttsBookId >= 0L) {
            openSessionLocked(ttsBookId, mono, wall);
        }
    }

    /**
     * Called by TtsPlaybackService whenever playback starts / pauses / stops / fails.
     * bookId is the book currently loaded in the TTS service.
     */
    public synchronized void onTtsState(Context ctx, long bookId, boolean playing) {
        ensureContext(ctx);
        if (playing) {
            if (bookId < 0L) return;
            if (ttsPlaying && ttsBookId == bookId) return;
            ttsPlaying = true;
            ttsBookId = bookId;
            if (!screenActive && sessionBookId != bookId) {
                long mono = nowMono();
                long wall = nowWall();
                flushAndCloseLocked(mono, wall);
                openSessionLocked(bookId, mono, wall);
            }
        } else {
            if (!ttsPlaying) return;
            if (bookId >= 0L && bookId != ttsBookId) return;
            ttsPlaying = false;
            ttsBookId = -1L;
            if (screenActive && screenBookId == sessionBookId && sessionBookId >= 0L) {
                // Foreground reading continues; the open session already covers this time.
                return;
            }
            flushAndCloseLocked(nowMono(), nowWall());
        }
    }

    /** Called whenever the reader shows a new page because of a page turn / chapter jump / TTS auto-flip. */
    public synchronized void onPageTurn(long bookId) {
        if (bookId < 0L || sessionBookId != bookId) return;
        pendingPages++;
    }

    /** Called with the real character count of the page that was just turned to. */
    public synchronized void onCharsRead(long bookId, int chars) {
        if (bookId < 0L || chars <= 0 || sessionBookId != bookId) return;
        pendingChars += chars;
    }

    private void openSessionLocked(long bookId, long mono, long wall) {
        sessionBookId = bookId;
        sessionStartMono = mono;
        sessionStartWall = wall;
        pendingPages = 0;
        pendingChars = 0;
    }

    private void flushAndCloseLocked(long mono, long wall) {
        if (sessionBookId >= 0L) {
            long duration = Math.max(0L, mono - sessionStartMono);
            long startAt = sessionStartWall;
            int pages = pendingPages;
            int chars = pendingChars;
            long bookId = sessionBookId;
            if (duration >= MIN_SESSION_MS && appContext != null) {
                long endAt = startAt + duration;
                ZonedDateTime zdt = Instant.ofEpochMilli(startAt).atZone(ZoneId.systemDefault());
                String dateKey = zdt.toLocalDate().toString();
                int hour = zdt.getHour();
                try {
                    BookDatabaseHelper.getInstance(appContext).insertReadingSession(
                            bookId, startAt, endAt, duration, pages, chars, hour, dateKey);
                } catch (Throwable ignored) {
                }
            }
        }
        sessionBookId = -1L;
        sessionStartMono = 0L;
        sessionStartWall = 0L;
        pendingPages = 0;
        pendingChars = 0;
    }
}