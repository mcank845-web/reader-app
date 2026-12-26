package io.github.mcank845.reader.data;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Immutable snapshot of reading statistics computed by {@link ReadingStatsCalculator}
 * strictly from real reading_sessions rows and the local books table.
 */
public final class ReadingStats {
    public static final String[] SESSION_BUCKET_LABELS = {
            "不足 5 分钟",
            "5–15 分钟",
            "15–30 分钟",
            "30–60 分钟",
            "60 分钟及以上"
    };

    public long totalDurationMs;
    public long foregroundDurationMs;
    public long ttsDurationMs;
    public long totalPages;
    public long totalChars;
    public int sessionCount;
    public int bookCountWithRecords; // distinct books that own at least one real reading session
    public int libraryBookCount;     // total books currently in the local library

    public int currentStreakDays;
    public int longestStreakDays;

    public long todayDurationMs;
    public long weekDurationMs;
    public long monthDurationMs;
    public long yearDurationMs;

    public long nightDurationMs; // 22:00-06:00
    public float nightRatio;     // 0..1, 0 when totalDurationMs == 0
    public int peakHour;         // 0..23, or -1 when there is no record
    public long peakHourMs;

    public final long[] hourDurationsMs = new long[24];
    public final long[] dailyDurations7 = new long[7];   // oldest -> today
    public final long[] dailyDurations30 = new long[30]; // oldest -> today
    public final int[] sessionBucketCounts = new int[SESSION_BUCKET_LABELS.length];
    public long maxSessionMs;

    public LocalDate today;

    public final List<BookContribution> bookContributions = new ArrayList<>();
    public final List<Milestone> milestones = new ArrayList<>();
    public final List<TimelineEntry> timeline = new ArrayList<>();

    public boolean hasAnyRecord() {
        return totalDurationMs > 0L || sessionCount > 0;
    }

    public static final class BookContribution {
        public final long bookId;
        public final String title;
        public final long durationMs;
        public final long pagesRead;
        public final long charsRead;
        public final int sessionCount;
        public final float ratio; // durationMs / totalDurationMs

        public BookContribution(long bookId, String title, long durationMs, long pagesRead,
                                long charsRead, int sessionCount, float ratio) {
            this.bookId = bookId;
            this.title = title == null || title.trim().isEmpty() ? "未命名" : title;
            this.durationMs = durationMs;
            this.pagesRead = pagesRead;
            this.charsRead = charsRead;
            this.sessionCount = sessionCount;
            this.ratio = ratio;
        }
    }

    public static final class Milestone {
        public final String id;
        public final String title;
        public final String description;
        public final boolean achieved;
        public final String achievedDateKey; // "yyyy-MM-dd" or ""
        public final String progressText;    // e.g. "已达成 · 2026.12.24" or "42 分钟 / 60 分钟"
        public final float progress;         // 0..1

        public Milestone(String id, String title, String description, boolean achieved,
                         String achievedDateKey, String progressText, float progress) {
            this.id = id;
            this.title = title;
            this.description = description;
            this.achieved = achieved;
            this.achievedDateKey = achievedDateKey == null ? "" : achievedDateKey;
            this.progressText = progressText;
            this.progress = progress;
        }
    }

    public static final class TimelineEntry {
        public final long bookId;
        public final String bookTitle;
        public final long startAt;
        public final long endAt;
        public final long durationMs;
        public final int pagesRead;
        public final int charsRead;
        public final String source;

        public TimelineEntry(long bookId, String bookTitle, long startAt, long endAt,
                             long durationMs, int pagesRead, int charsRead) {
            this(bookId, bookTitle, startAt, endAt, durationMs, pagesRead, charsRead,
                    ReadingSessionRecord.SOURCE_FOREGROUND);
        }

        public TimelineEntry(long bookId, String bookTitle, long startAt, long endAt,
                             long durationMs, int pagesRead, int charsRead, String source) {
            this.bookId = bookId;
            this.bookTitle = bookTitle;
            this.startAt = startAt;
            this.endAt = endAt;
            this.durationMs = durationMs;
            this.pagesRead = pagesRead;
            this.charsRead = charsRead;
            this.source = ReadingSessionRecord.SOURCE_TTS.equals(source)
                    ? ReadingSessionRecord.SOURCE_TTS : ReadingSessionRecord.SOURCE_FOREGROUND;
        }
    }
}