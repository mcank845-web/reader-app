package io.github.mcank845.reader.data;

import android.content.Context;
import android.os.SystemClock;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Real reading-session tracker shared by TXT / EPUB / PDF reader activities and TTS playback.
 *
 * 1.13.0口径说明：
 * - 前台阅读（source="foreground"）与后台 TTS 听书（source="tts"）严格分开记录，互不重叠计费。
 * - 当同一本书同时在前台打开且开启 TTS 时，优先计入 foreground；切到后台/锁屏后自动切为 tts 会话。
 * - 单次时长使用 SystemClock.elapsedRealtime() 单调时钟计算，避免系统时间跳变；不足 1 秒不落库。
 */
public final class ReadingStatsTracker {
    static final long MIN_SESSION_MS = 1000L;

    private static final ReadingStatsTracker INSTANCE = new ReadingStatsTracker();

    public static ReadingStatsTracker getInstance() {
        return INSTANCE;
    }

    private Context appContext;

    private long sessionBookId = -1L;
    private long sessionStartMono = 0L;
    private long sessionStartWall = 0L;
    private int pendingPages = 0;
    private int pendingChars = 0;
    private String sessionSource = ReadingSessionRecord.SOURCE_FOREGROUND;

    private boolean screenActive = false;
    private long screenBookId = -1L;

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

    public synchronized void onReaderResumed(Context ctx, long bookId) {
        ensureContext(ctx);
        if (bookId < 0L) return;
        screenActive = true;
        screenBookId = bookId;
        if (sessionBookId != bookId || !ReadingSessionRecord.SOURCE_FOREGROUND.equals(sessionSource)) {
            long mono = nowMono();
            long wall = nowWall();
            flushAndCloseLocked(mono, wall);
            openSessionLocked(bookId, mono, wall, ReadingSessionRecord.SOURCE_FOREGROUND);
        }
    }

    public synchronized void onReaderPaused(Context ctx, long bookId) {
        ensureContext(ctx);
        if (bookId < 0L) return;
        if (!screenActive || screenBookId != bookId) return;
        screenActive = false;
        screenBookId = -1L;
        long mono = nowMono();
        long wall = nowWall();
        flushAndCloseLocked(mono, wall);
        if (ttsPlaying && ttsBookId >= 0L) {
            openSessionLocked(ttsBookId, mono, wall, ReadingSessionRecord.SOURCE_TTS);
        }
    }

    public synchronized void onTtsState(Context ctx, long bookId, boolean playing) {
        ensureContext(ctx);
        if (playing) {
            if (bookId < 0L) return;
            if (ttsPlaying && ttsBookId == bookId) return;
            ttsPlaying = true;
            ttsBookId = bookId;
            if (!screenActive && (sessionBookId != bookId || !ReadingSessionRecord.SOURCE_TTS.equals(sessionSource))) {
                long mono = nowMono();
                long wall = nowWall();
                flushAndCloseLocked(mono, wall);
                openSessionLocked(bookId, mono, wall, ReadingSessionRecord.SOURCE_TTS);
            }
        } else {
            if (!ttsPlaying) return;
            if (bookId >= 0L && bookId != ttsBookId) return;
            ttsPlaying = false;
            ttsBookId = -1L;
            if (screenActive && screenBookId == sessionBookId && sessionBookId >= 0L) {
                return;
            }
            if (ReadingSessionRecord.SOURCE_TTS.equals(sessionSource)) {
                flushAndCloseLocked(nowMono(), nowWall());
            }
        }
    }

    public synchronized void onPageTurn(long bookId) {
        if (bookId < 0L || sessionBookId != bookId) return;
        pendingPages++;
    }

    public synchronized void onCharsRead(long bookId, int chars) {
        if (bookId < 0L || chars <= 0 || sessionBookId != bookId) return;
        pendingChars += chars;
    }

    private void openSessionLocked(long bookId, long mono, long wall, String source) {
        sessionBookId = bookId;
        sessionStartMono = mono;
        sessionStartWall = wall;
        pendingPages = 0;
        pendingChars = 0;
        sessionSource = ReadingSessionRecord.SOURCE_TTS.equals(source)
                ? ReadingSessionRecord.SOURCE_TTS : ReadingSessionRecord.SOURCE_FOREGROUND;
    }

    private void flushAndCloseLocked(long mono, long wall) {
        if (sessionBookId >= 0L) {
            long duration = Math.max(0L, mono - sessionStartMono);
            long startAt = sessionStartWall;
            int pages = pendingPages;
            int chars = pendingChars;
            long bookId = sessionBookId;
            String source = sessionSource;
            if (duration >= MIN_SESSION_MS && appContext != null) {
                long endAt = startAt + duration;
                ZonedDateTime zdt = Instant.ofEpochMilli(startAt).atZone(ZoneId.systemDefault());
                String dateKey = zdt.toLocalDate().toString();
                int hour = zdt.getHour();
                final Context dbCtx = appContext;
                // Record asynchronously to avoid blocking main thread (1.14 StrictMode friendly).
                new Thread(() -> {
                    try {
                        BookDatabaseHelper.getInstance(dbCtx).insertReadingSession(
                                bookId, startAt, endAt, duration, pages, chars, hour, dateKey, source);
                    } catch (Throwable ignored) {
                    }
                }, "stats-flush").start();
            }
        }
        sessionBookId = -1L;
        sessionStartMono = 0L;
        sessionStartWall = 0L;
        pendingPages = 0;
        pendingChars = 0;
        sessionSource = ReadingSessionRecord.SOURCE_FOREGROUND;
    }
}
