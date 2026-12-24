package io.github.mcank845.reader.util;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Pure-Java formatting helpers shared by the reading statistics calculator and UI.
 */
public final class ReadingFormat {
    private static final DateTimeFormatter DATE_DOT = DateTimeFormatter.ofPattern("yyyy.MM.dd", Locale.US);
    private static final DateTimeFormatter MONTH_DAY_DOT = DateTimeFormatter.ofPattern("MM.dd", Locale.US);
    private static final DateTimeFormatter CLOCK_HM = DateTimeFormatter.ofPattern("HH:mm", Locale.US);

    private ReadingFormat() {
    }

    /** Human readable duration, e.g. "0 分钟", "不足 1 分钟", "42 分钟", "2 小时 15 分钟". */
    public static String duration(long ms) {
        if (ms <= 0L) return "0 分钟";
        if (ms < 60_000L) return "不足 1 分钟";
        long totalMinutes = ms / 60_000L;
        long hours = totalMinutes / 60L;
        long minutes = totalMinutes % 60L;
        if (hours <= 0L) return minutes + " 分钟";
        if (minutes == 0L) return hours + " 小时";
        return hours + " 小时 " + minutes + " 分钟";
    }

    /** Compact minute label used above chart bars. */
    public static String minutesLabel(long ms) {
        if (ms <= 0L) return "0";
        if (ms < 60_000L) return "<1";
        return String.valueOf(ms / 60_000L);
    }

    /** Percentage with one decimal, e.g. "0.0%", "65.4%". */
    public static String percent(double ratio) {
        double safe = Double.isNaN(ratio) ? 0.0 : Math.max(0.0, Math.min(1.0, ratio));
        return String.format(Locale.US, "%.1f%%", safe * 100.0);
    }

    /** Thousands separated integer, e.g. "12,345". */
    public static String count(long value) {
        return String.format(Locale.US, "%,d", Math.max(0L, value));
    }

    /** Character count in a compact form, e.g. "0 字", "8,420 字", "1.2 万字". */
    public static String chars(long value) {
        long v = Math.max(0L, value);
        if (v < 10_000L) return count(v) + " 字";
        return String.format(Locale.US, "%.1f 万字", v / 10_000.0);
    }

    public static String dateDot(LocalDate date) {
        return date == null ? "" : DATE_DOT.format(date);
    }

    public static String monthDayDot(LocalDate date) {
        return date == null ? "" : MONTH_DAY_DOT.format(date);
    }

    public static LocalDate parseDateKey(String dateKey) {
        if (dateKey == null || dateKey.isEmpty()) return null;
        try {
            return LocalDate.parse(dateKey);
        } catch (Throwable t) {
            return null;
        }
    }

    public static String dateKeyDot(String dateKey) {
        LocalDate d = parseDateKey(dateKey);
        if (d != null) return DATE_DOT.format(d);
        return dateKey == null ? "" : dateKey;
    }

    /** "21:00–22:00" for an hour bucket. */
    public static String hourRange(int hour) {
        int h = ((hour % 24) + 24) % 24;
        return String.format(Locale.US, "%02d:00–%02d:00", h, (h + 1) % 24);
    }

    public static String clockHm(long epochMs) {
        return CLOCK_HM.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()));
    }

    public static String dateKeyOf(long epochMs, ZoneId zone) {
        ZoneId z = zone == null ? ZoneId.systemDefault() : zone;
        return Instant.ofEpochMilli(epochMs).atZone(z).toLocalDate().toString();
    }
}