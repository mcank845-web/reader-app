package io.github.mcank845.reader.data;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.mcank845.reader.util.ReadingFormat;

/**
 * Pure-Java aggregation of real reading_sessions rows.
 *
 * Sessions store start_at / end_at wall timestamps (end_at - start_at == duration_ms).
 * For hourly and daily buckets a session that crosses an hour or midnight boundary is
 * split across the natural hours / dates it actually covers, so no time is invented
 * and no time is counted twice.
 */
public final class ReadingStatsCalculator {
    public static final int NIGHT_START_HOUR = 22;
    public static final int NIGHT_END_HOUR = 6;

    private static final long MINUTE_MS = 60_000L;
    private static final long HOUR_MS = 60L * MINUTE_MS;

    private ReadingStatsCalculator() {
    }

    public static ReadingStats compute(List<ReadingSessionRecord> sessions,
                                       List<BookRecord> books, long nowMs) {
        return compute(sessions, books, nowMs, ZoneId.systemDefault());
    }

    public static ReadingStats compute(List<ReadingSessionRecord> sessions,
                                       List<BookRecord> books, long nowMs, ZoneId zone) {
        ZoneId tz = zone == null ? ZoneId.systemDefault() : zone;
        List<ReadingSessionRecord> sortedAsc = new ArrayList<>();
        if (sessions != null) {
            for (ReadingSessionRecord s : sessions) {
                if (s != null && s.durationMs > 0L) sortedAsc.add(s);
            }
        }
        Collections.sort(sortedAsc, new Comparator<ReadingSessionRecord>() {
            @Override
            public int compare(ReadingSessionRecord a, ReadingSessionRecord b) {
                int c = Long.compare(a.startAt, b.startAt);
                if (c != 0) return c;
                return Long.compare(a.id, b.id);
            }
        });

        Map<Long, BookRecord> bookMap = new HashMap<>();
        if (books != null) {
            for (BookRecord b : books) {
                if (b != null) bookMap.put(b.id, b);
            }
        }

        ZonedDateTime nowZdt = Instant.ofEpochMilli(nowMs).atZone(tz);
        LocalDate today = nowZdt.toLocalDate();
        LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate monthStart = today.withDayOfMonth(1);
        LocalDate yearStart = today.withDayOfYear(1);
        LocalDate start7 = today.minusDays(6);
        LocalDate start29 = today.minusDays(29);

        ReadingStats stats = new ReadingStats();
        stats.today = today;
        stats.libraryBookCount = books == null ? 0 : books.size();

        Map<LocalDate, Long> perDay = new HashMap<>();
        Map<Long, BookAgg> aggMap = new LinkedHashMap<>();
        final long[] nightAcc = new long[1];
        long maxSessionMs = 0L;

        for (ReadingSessionRecord s : sortedAsc) {
            long dur = s.durationMs;
            stats.totalDurationMs += dur;
            if (s.isTts()) {
                stats.ttsDurationMs += dur;
            } else {
                stats.foregroundDurationMs += dur;
            }
            stats.totalPages += Math.max(0, s.pagesRead);
            stats.totalChars += Math.max(0, s.charsRead);
            stats.sessionCount++;
            if (dur > maxSessionMs) maxSessionMs = dur;
            stats.sessionBucketCounts[bucketIndex(dur)]++;

            BookAgg agg = aggMap.get(s.bookId);
            if (agg == null) {
                agg = new BookAgg(s.bookId);
                aggMap.put(s.bookId, agg);
            }
            agg.durationMs += dur;
            agg.pagesRead += Math.max(0, s.pagesRead);
            agg.charsRead += Math.max(0, s.charsRead);
            agg.sessionCount++;

            forEachSlice(s, tz, new SliceVisitor() {
                @Override
                public void onSlice(LocalDate date, int hour, long sliceDurationMs) {
                    stats.hourDurationsMs[hour] += sliceDurationMs;
                    Long prev = perDay.get(date);
                    perDay.put(date, (prev == null ? 0L : prev) + sliceDurationMs);
                    if (isNightHour(hour)) {
                        nightAcc[0] += sliceDurationMs;
                    }
                }
            });
        }
        stats.maxSessionMs = maxSessionMs;
        stats.nightDurationMs = nightAcc[0];
        stats.nightRatio = stats.totalDurationMs > 0L
                ? (float) ((double) stats.nightDurationMs / (double) stats.totalDurationMs) : 0f;
        stats.bookCountWithRecords = aggMap.size();

        // Peak hour (first hour with the highest duration wins)
        long peakMs = 0L;
        int peakHour = -1;
        for (int h = 0; h < 24; h++) {
            if (stats.hourDurationsMs[h] > peakMs) {
                peakMs = stats.hourDurationsMs[h];
                peakHour = h;
            }
        }
        stats.peakHour = peakHour;
        stats.peakHourMs = peakMs;

        // Daily buckets (natural week / month / year + rolling 7 / 30 day bars)
        Set<LocalDate> activeDates = new HashSet<>();
        for (Map.Entry<LocalDate, Long> entry : perDay.entrySet()) {
            LocalDate d = entry.getKey();
            long v = entry.getValue() == null ? 0L : entry.getValue();
            if (v <= 0L) continue;
            activeDates.add(d);
            if (d.isAfter(today)) continue;
            if (!d.isBefore(start7)) {
                long idx = ChronoUnit.DAYS.between(start7, d);
                if (idx >= 0 && idx < 7) stats.dailyDurations7[(int) idx] += v;
            }
            if (!d.isBefore(start29)) {
                long idx = ChronoUnit.DAYS.between(start29, d);
                if (idx >= 0 && idx < 30) stats.dailyDurations30[(int) idx] += v;
            }
            if (!d.isBefore(weekStart)) stats.weekDurationMs += v;
            if (!d.isBefore(monthStart)) stats.monthDurationMs += v;
            if (!d.isBefore(yearStart)) stats.yearDurationMs += v;
        }
        Long todayVal = perDay.get(today);
        stats.todayDurationMs = todayVal == null ? 0L : todayVal;

        // Streaks
        List<LocalDate> sortedDates = new ArrayList<>(activeDates);
        Collections.sort(sortedDates);
        int longest = 0;
        int run = 0;
        LocalDate prev = null;
        for (LocalDate d : sortedDates) {
            if (d.isAfter(today)) continue;
            if (prev != null && d.equals(prev.plusDays(1))) {
                run++;
            } else {
                run = 1;
            }
            if (run > longest) longest = run;
            prev = d;
        }
        stats.longestStreakDays = longest;
        int current = 0;
        LocalDate cursor = null;
        if (activeDates.contains(today)) {
            cursor = today;
        } else if (activeDates.contains(today.minusDays(1))) {
            cursor = today.minusDays(1);
        }
        while (cursor != null && activeDates.contains(cursor)) {
            current++;
            cursor = cursor.minusDays(1);
        }
        stats.currentStreakDays = current;

        buildBookContributions(stats, sortedAsc, aggMap, bookMap);
        buildMilestones(stats, sortedAsc, sortedDates, tz);
        buildTimeline(stats, sortedAsc, bookMap);
        return stats;
    }

    // ---- Slicing helpers ----

    private interface SliceVisitor {
        void onSlice(LocalDate date, int hour, long sliceDurationMs);
    }

    public static boolean isNightHour(int hour) {
        return hour >= NIGHT_START_HOUR || hour < NIGHT_END_HOUR;
    }

    /**
     * Splits one session across natural local-hour boundaries. Total visited duration always
     * equals the session's duration_ms.
     */
    private static void forEachSlice(ReadingSessionRecord s, ZoneId zone, SliceVisitor visitor) {
        long dur = s.durationMs;
        if (dur <= 0L) return;
        long start = s.startAt;
        long end = s.endAt;
        if (end <= start || (end - start) != dur) {
            // Clock anomaly or hand-edited row: keep the full real duration in the recorded hour/date.
            ZonedDateTime zdt = Instant.ofEpochMilli(start).atZone(zone);
            int hour = s.hourOfDay >= 0 && s.hourOfDay <= 23 ? s.hourOfDay : zdt.getHour();
            LocalDate date = ReadingFormat.parseDateKey(s.dateKey);
            if (date == null) date = zdt.toLocalDate();
            visitor.onSlice(date, hour, dur);
            return;
        }
        long cursor = start;
        while (cursor < end) {
            ZonedDateTime zdt = Instant.ofEpochMilli(cursor).atZone(zone);
            long nextBoundary = zdt.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli();
            long sliceEnd = Math.min(end, nextBoundary);
            if (sliceEnd <= cursor) sliceEnd = end;
            visitor.onSlice(zdt.toLocalDate(), zdt.getHour(), sliceEnd - cursor);
            cursor = sliceEnd;
        }
    }

    private static long nightMsOf(ReadingSessionRecord s, ZoneId zone) {
        final long[] acc = new long[1];
        forEachSlice(s, zone, new SliceVisitor() {
            @Override
            public void onSlice(LocalDate date, int hour, long sliceDurationMs) {
                if (isNightHour(hour)) acc[0] += sliceDurationMs;
            }
        });
        return acc[0];
    }

    public static int bucketIndex(long durationMs) {
        if (durationMs < 5L * MINUTE_MS) return 0;
        if (durationMs < 15L * MINUTE_MS) return 1;
        if (durationMs < 30L * MINUTE_MS) return 2;
        if (durationMs < 60L * MINUTE_MS) return 3;
        return 4;
    }

    // ---- Books ----

    private static final class BookAgg {
        final long bookId;
        long durationMs;
        long pagesRead;
        long charsRead;
        int sessionCount;

        BookAgg(long bookId) {
            this.bookId = bookId;
        }
    }

    private static void buildBookContributions(ReadingStats stats,
                                               List<ReadingSessionRecord> sortedAsc,
                                               Map<Long, BookAgg> aggMap,
                                               Map<Long, BookRecord> bookMap) {
        long total = stats.totalDurationMs;
        BookAgg removedAgg = null;
        for (BookAgg agg : aggMap.values()) {
            BookRecord rec = bookMap.get(agg.bookId);
            if (rec == null) {
                if (removedAgg == null) removedAgg = new BookAgg(0L);
                removedAgg.durationMs += agg.durationMs;
                removedAgg.pagesRead += agg.pagesRead;
                removedAgg.charsRead += agg.charsRead;
                removedAgg.sessionCount += agg.sessionCount;
                continue;
            }
            stats.bookContributions.add(new ReadingStats.BookContribution(
                    agg.bookId,
                    rec.title,
                    agg.durationMs,
                    agg.pagesRead,
                    agg.charsRead,
                    agg.sessionCount,
                    total > 0L ? (float) ((double) agg.durationMs / (double) total) : 0f));
        }
        if (removedAgg != null && removedAgg.durationMs > 0L) {
            stats.bookContributions.add(new ReadingStats.BookContribution(
                    0L,
                    "已移除的书籍",
                    removedAgg.durationMs,
                    removedAgg.pagesRead,
                    removedAgg.charsRead,
                    removedAgg.sessionCount,
                    total > 0L ? (float) ((double) removedAgg.durationMs / (double) total) : 0f));
        }
        Collections.sort(stats.bookContributions, new Comparator<ReadingStats.BookContribution>() {
            @Override
            public int compare(ReadingStats.BookContribution a, ReadingStats.BookContribution b) {
                int c = Long.compare(b.durationMs, a.durationMs);
                if (c != 0) return c;
                return a.title.compareToIgnoreCase(b.title);
            }
        });
    }

    // ---- Milestones ----

    private static String achievedLabel(String dateKey) {
        if (dateKey == null || dateKey.isEmpty()) return "已达成";
        return "已达成 · " + ReadingFormat.dateKeyDot(dateKey);
    }

    private static String dateKeyAt(long epochMs, ZoneId zone) {
        return Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate().toString();
    }

    private static void buildMilestones(ReadingStats stats, List<ReadingSessionRecord> sortedAsc,
                                        List<LocalDate> sortedActiveDates, ZoneId zone) {
        // 1. First read
        String firstDate = sortedAsc.isEmpty() ? "" : dateKeyAt(sortedAsc.get(0).startAt, zone);
        boolean firstAchieved = !sortedAsc.isEmpty();
        stats.milestones.add(new ReadingStats.Milestone(
                "first_read",
                "初次翻开",
                "留下第一条真实阅读记录",
                firstAchieved,
                firstDate,
                firstAchieved ? achievedLabel(firstDate) : "0 / 1 次",
                firstAchieved ? 1f : 0f));

        addDurationMilestone(stats, "total_1h", "累计阅读 1 小时", "全部书籍累计阅读满 60 分钟",
                HOUR_MS, sortedAsc, zone);
        addDurationMilestone(stats, "total_10h", "累计阅读 10 小时", "全部书籍累计阅读满 10 小时",
                10L * HOUR_MS, sortedAsc, zone);
        addDurationMilestone(stats, "total_100h", "累计阅读 100 小时", "全部书籍累计阅读满 100 小时",
                100L * HOUR_MS, sortedAsc, zone);

        addStreakMilestone(stats, "streak_3", "连续阅读 3 天", "连续 3 天留下阅读记录",
                3, sortedActiveDates, stats.today);
        addStreakMilestone(stats, "streak_7", "连续阅读 7 天", "连续 7 天留下阅读记录",
                7, sortedActiveDates, stats.today);
        addStreakMilestone(stats, "streak_30", "连续阅读 30 天", "连续 30 天留下阅读记录",
                30, sortedActiveDates, stats.today);

        addPagesMilestone(stats, "pages_100", "翻页 100 页", "累计翻过 100 页书页", 100L, sortedAsc, zone);
        addPagesMilestone(stats, "pages_1000", "翻页 1000 页", "累计翻过 1000 页书页", 1000L, sortedAsc, zone);

        addBooksMilestone(stats, "books_3", "读过 3 本书", "在 3 本不同的书里留下阅读记录", 3, sortedAsc, zone);
        addBooksMilestone(stats, "books_10", "读过 10 本书", "在 10 本不同的书里留下阅读记录", 10, sortedAsc, zone);

        addFocusMilestone(stats, "focus_30m", "单次专注 30 分钟", "单次连续阅读达到 30 分钟",
                30L * MINUTE_MS, sortedAsc, zone);
        addNightMilestone(stats, "night_1h", "夜读 1 小时", "22:00–06:00 夜间阅读累计 60 分钟",
                HOUR_MS, sortedAsc, zone);
        addSessionCountMilestone(stats, "sessions_50", "阅读 50 次", "累计完成 50 次阅读会话",
                50, sortedAsc, zone);
    }

    private static float ratio(long current, long target) {
        if (target <= 0L) return 1f;
        float r = (float) ((double) Math.max(0L, current) / (double) target);
        return Math.max(0f, Math.min(1f, r));
    }

    private static void addDurationMilestone(ReadingStats stats, String id, String title, String desc,
                                             long targetMs, List<ReadingSessionRecord> sortedAsc, ZoneId zone) {
        long current = stats.totalDurationMs;
        boolean achieved = current >= targetMs;
        String dateKey = "";
        if (achieved) {
            long cum = 0L;
            for (ReadingSessionRecord s : sortedAsc) {
                cum += s.durationMs;
                if (cum >= targetMs) {
                    dateKey = dateKeyAt(s.startAt, zone);
                    break;
                }
            }
        }
        stats.milestones.add(new ReadingStats.Milestone(
                id, title, desc, achieved, dateKey,
                achieved ? achievedLabel(dateKey)
                        : ReadingFormat.duration(current) + " / " + ReadingFormat.duration(targetMs),
                achieved ? 1f : ratio(current, targetMs)));
    }

    private static void addStreakMilestone(ReadingStats stats, String id, String title, String desc,
                                           int targetDays, List<LocalDate> sortedActiveDates, LocalDate today) {
        int longest = stats.longestStreakDays;
        boolean achieved = longest >= targetDays;
        String dateKey = "";
        if (achieved) {
            int run = 0;
            LocalDate prev = null;
            for (LocalDate d : sortedActiveDates) {
                if (d.isAfter(today)) continue;
                if (prev != null && d.equals(prev.plusDays(1))) {
                    run++;
                } else {
                    run = 1;
                }
                if (run >= targetDays) {
                    dateKey = d.toString();
                    break;
                }
                prev = d;
            }
        }
        stats.milestones.add(new ReadingStats.Milestone(
                id, title, desc, achieved, dateKey,
                achieved ? achievedLabel(dateKey) : longest + " / " + targetDays + " 天",
                achieved ? 1f : ratio(longest, targetDays)));
    }

    private static void addPagesMilestone(ReadingStats stats, String id, String title, String desc,
                                          long targetPages, List<ReadingSessionRecord> sortedAsc, ZoneId zone) {
        long current = stats.totalPages;
        boolean achieved = current >= targetPages;
        String dateKey = "";
        if (achieved) {
            long cum = 0L;
            for (ReadingSessionRecord s : sortedAsc) {
                cum += Math.max(0, s.pagesRead);
                if (cum >= targetPages) {
                    dateKey = dateKeyAt(s.startAt, zone);
                    break;
                }
            }
        }
        stats.milestones.add(new ReadingStats.Milestone(
                id, title, desc, achieved, dateKey,
                achieved ? achievedLabel(dateKey)
                        : ReadingFormat.count(current) + " / " + ReadingFormat.count(targetPages) + " 页",
                achieved ? 1f : ratio(current, targetPages)));
    }

    private static void addBooksMilestone(ReadingStats stats, String id, String title, String desc,
                                          int targetBooks, List<ReadingSessionRecord> sortedAsc, ZoneId zone) {
        int current = stats.bookCountWithRecords;
        boolean achieved = current >= targetBooks;
        String dateKey = "";
        if (achieved) {
            Set<Long> seen = new HashSet<>();
            for (ReadingSessionRecord s : sortedAsc) {
                seen.add(s.bookId);
                if (seen.size() >= targetBooks) {
                    dateKey = dateKeyAt(s.startAt, zone);
                    break;
                }
            }
        }
        stats.milestones.add(new ReadingStats.Milestone(
                id, title, desc, achieved, dateKey,
                achieved ? achievedLabel(dateKey) : current + " / " + targetBooks + " 本",
                achieved ? 1f : ratio(current, targetBooks)));
    }

    private static void addFocusMilestone(ReadingStats stats, String id, String title, String desc,
                                          long targetMs, List<ReadingSessionRecord> sortedAsc, ZoneId zone) {
        long current = stats.maxSessionMs;
        boolean achieved = current >= targetMs;
        String dateKey = "";
        if (achieved) {
            for (ReadingSessionRecord s : sortedAsc) {
                if (s.durationMs >= targetMs) {
                    dateKey = dateKeyAt(s.startAt, zone);
                    break;
                }
            }
        }
        stats.milestones.add(new ReadingStats.Milestone(
                id, title, desc, achieved, dateKey,
                achieved ? achievedLabel(dateKey)
                        : ReadingFormat.duration(current) + " / " + ReadingFormat.duration(targetMs),
                achieved ? 1f : ratio(current, targetMs)));
    }

    private static void addNightMilestone(ReadingStats stats, String id, String title, String desc,
                                          long targetMs, List<ReadingSessionRecord> sortedAsc, ZoneId zone) {
        long current = stats.nightDurationMs;
        boolean achieved = current >= targetMs;
        String dateKey = "";
        if (achieved) {
            long cum = 0L;
            for (ReadingSessionRecord s : sortedAsc) {
                cum += nightMsOf(s, zone);
                if (cum >= targetMs) {
                    dateKey = dateKeyAt(s.startAt, zone);
                    break;
                }
            }
        }
        stats.milestones.add(new ReadingStats.Milestone(
                id, title, desc, achieved, dateKey,
                achieved ? achievedLabel(dateKey)
                        : ReadingFormat.duration(current) + " / " + ReadingFormat.duration(targetMs),
                achieved ? 1f : ratio(current, targetMs)));
    }

    private static void addSessionCountMilestone(ReadingStats stats, String id, String title, String desc,
                                                 int targetCount, List<ReadingSessionRecord> sortedAsc, ZoneId zone) {
        int current = stats.sessionCount;
        boolean achieved = current >= targetCount;
        String dateKey = "";
        if (achieved && sortedAsc.size() >= targetCount) {
            dateKey = dateKeyAt(sortedAsc.get(targetCount - 1).startAt, zone);
        }
        stats.milestones.add(new ReadingStats.Milestone(
                id, title, desc, achieved, dateKey,
                achieved ? achievedLabel(dateKey) : current + " / " + targetCount + " 次",
                achieved ? 1f : ratio(current, targetCount)));
    }

    // ---- Timeline ----

    private static void buildTimeline(ReadingStats stats, List<ReadingSessionRecord> sortedAsc,
                                      Map<Long, BookRecord> bookMap) {
        for (int i = sortedAsc.size() - 1; i >= 0; i--) {
            ReadingSessionRecord s = sortedAsc.get(i);
            BookRecord rec = bookMap.get(s.bookId);
            String title = rec == null ? "已移除的书籍"
                    : (rec.title == null || rec.title.trim().isEmpty() ? "未命名" : rec.title);
            stats.timeline.add(new ReadingStats.TimelineEntry(
                    s.bookId, title, s.startAt, s.endAt, s.durationMs, s.pagesRead, s.charsRead, s.source));
        }
    }
}