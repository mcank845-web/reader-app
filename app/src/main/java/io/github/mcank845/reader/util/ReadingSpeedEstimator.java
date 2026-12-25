package io.github.mcank845.reader.util;

import android.content.Context;

import java.util.List;

import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.ReadingSessionRecord;

/**
 * 1.11.0 Reading time estimator shared by TXT / EPUB / PDF readers.
 *
 * Uses real reading_sessions data (recent sessions with plausible duration) to derive the
 * user's reading speed, falling back to sensible defaults when there are no usable records.
 * Estimates are cached for a few minutes so footer updates on every page turn stay cheap.
 */
public final class ReadingSpeedEstimator {
    public static final float DEFAULT_CHARS_PER_MINUTE = 300f;
    public static final float DEFAULT_PAGES_PER_MINUTE = 1.2f;

    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;
    private static final int RECENT_SESSION_WINDOW = 60;

    private static long cachedAt = 0L;
    private static float cachedCharsPerMinute = DEFAULT_CHARS_PER_MINUTE;
    private static float cachedPagesPerMinute = DEFAULT_PAGES_PER_MINUTE;

    private ReadingSpeedEstimator() {
    }

    public static float getCharsPerMinute(Context ctx) {
        ensureLoaded(ctx);
        return cachedCharsPerMinute;
    }

    public static float getPagesPerMinute(Context ctx) {
        ensureLoaded(ctx);
        return cachedPagesPerMinute;
    }

    private static synchronized void ensureLoaded(Context ctx) {
        long now = System.currentTimeMillis();
        if (ctx == null) return;
        if (cachedAt > 0L && now - cachedAt < CACHE_TTL_MS) return;
        float chars = DEFAULT_CHARS_PER_MINUTE;
        float pages = DEFAULT_PAGES_PER_MINUTE;
        try {
            List<ReadingSessionRecord> sessions = BookDatabaseHelper
                    .getInstance(ctx.getApplicationContext()).listReadingSessions();
            long charDurationMs = 0L;
            long charsRead = 0L;
            long pageDurationMs = 0L;
            long pagesRead = 0L;
            int from = Math.max(0, sessions.size() - RECENT_SESSION_WINDOW);
            for (int i = from; i < sessions.size(); i++) {
                ReadingSessionRecord s = sessions.get(i);
                long dur = s.durationMs;
                if (dur < 15_000L || dur > 3 * 60 * 60 * 1000L) continue;
                if (s.charsRead >= 50) {
                    charsRead += s.charsRead;
                    charDurationMs += dur;
                }
                if (s.pagesRead >= 1 && dur <= 60 * 60 * 1000L) {
                    pagesRead += s.pagesRead;
                    pageDurationMs += dur;
                }
            }
            if (charDurationMs >= 60_000L && charsRead >= 300L) {
                float measured = charsRead * 60000f / charDurationMs;
                chars = Math.max(80f, Math.min(1500f, measured));
            }
            if (pageDurationMs >= 30_000L && pagesRead >= 2L) {
                float measured = pagesRead * 60000f / pageDurationMs;
                pages = Math.max(0.2f, Math.min(10f, measured));
            }
        } catch (Throwable ignored) {
        }
        cachedCharsPerMinute = chars;
        cachedPagesPerMinute = pages;
        cachedAt = now;
    }

    /** Test/visibility hook: drops cached speed so the next call re-reads sessions. */
    public static synchronized void invalidateCache() {
        cachedAt = 0L;
    }

    /**
     * Formats the bottom info line: "已读 37% · 约 42 分钟".
     *
     * @param percent         displayed percentage 0..100 (pass 100 only when actually finished)
     * @param remainingMinutes estimated remaining minutes (>=0)
     * @param hasData         false when total size is unknown -> "预计 -- 分钟"
     */
    public static String formatProgressLine(int percent, float remainingMinutes, boolean hasData) {
        int pct = Math.max(0, Math.min(100, percent));
        if (pct >= 100) return "已读 100% · 已读完";
        if (!hasData) return "已读 " + pct + "% · 预计 -- 分钟";
        if (remainingMinutes < 1f) return "已读 " + pct + "% · 不到 1 分钟";
        long mins = Math.max(1L, Math.round(remainingMinutes));
        return "已读 " + pct + "% · 约 " + mins + " 分钟";
    }
}