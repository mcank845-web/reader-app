package io.github.mcank845.reader.data;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 1.10.0 reading-position durability helper.
 * Writes progress to SQLite immediately AND mirrors the latest position into a synchronous
 * SharedPreferences journal so a process kill right after a page turn cannot lose progress.
 */
public final class ReadingPositionStore {
    private static final String PREF_NAME = "reader_position_journal";

    public static final class Position {
        public final int chapter;
        public final int offset;
        public final String label;
        public final float percent;
        public final long savedAt;

        public Position(int chapter, int offset, String label, float percent, long savedAt) {
            this.chapter = Math.max(0, chapter);
            this.offset = Math.max(0, offset);
            this.label = label == null ? "" : label;
            this.percent = Math.max(0f, Math.min(100f, percent));
            this.savedAt = savedAt;
        }
    }

    private ReadingPositionStore() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    /** Persists progress to SQLite and synchronously mirrors it to disk. */
    public static void save(Context ctx, long bookId, int chapter, int offset, String label, float percent) {
        if (ctx == null || bookId <= 0) return;
        float safePercent = Math.max(0f, Math.min(100f, Float.isNaN(percent) ? 0f : percent));
        BookDatabaseHelper.getInstance(ctx).updateProgress(bookId, chapter, offset, label, safePercent);
        long now = System.currentTimeMillis();
        prefs(ctx).edit()
                .putInt(key(bookId, "ch"), Math.max(0, chapter))
                .putInt(key(bookId, "off"), Math.max(0, offset))
                .putString(key(bookId, "label"), label == null ? "" : label)
                .putFloat(key(bookId, "pct"), safePercent)
                .putLong(key(bookId, "at"), now)
                .commit();
    }

    /** Latest journal entry, or null when none exists for this book. */
    public static Position peek(Context ctx, long bookId) {
        if (ctx == null || bookId <= 0) return null;
        SharedPreferences sp = prefs(ctx);
        long at = sp.getLong(key(bookId, "at"), 0L);
        if (at <= 0L) return null;
        return new Position(
                sp.getInt(key(bookId, "ch"), 0),
                sp.getInt(key(bookId, "off"), 0),
                sp.getString(key(bookId, "label"), ""),
                sp.getFloat(key(bookId, "pct"), 0f),
                at);
    }

    /**
     * Picks the newest known position on reader launch. The journal only wins when it is
     * strictly newer than the row's last_read_at (e.g. DB write lagged behind a kill).
     */
    public static Position resolveInitial(Context ctx, BookRecord book) {
        if (book == null) return new Position(0, 0, "", 0f, 0L);
        Position local = new Position(book.progressChapter, book.progressOffset,
                book.progressLabel, book.progressPercent, book.lastReadAt);
        Position journal = peek(ctx, book.id);
        if (journal != null && journal.savedAt > local.savedAt) {
            return journal;
        }
        return local;
    }

    public static void clearBook(Context ctx, long bookId) {
        if (ctx == null || bookId <= 0) return;
        SharedPreferences sp = prefs(ctx);
        sp.edit()
                .remove(key(bookId, "ch"))
                .remove(key(bookId, "off"))
                .remove(key(bookId, "label"))
                .remove(key(bookId, "pct"))
                .remove(key(bookId, "at"))
                .apply();
    }

    public static void clearAll(Context ctx) {
        if (ctx == null) return;
        prefs(ctx).edit().clear().apply();
    }

    private static String key(long bookId, String suffix) {
        return "book_" + bookId + "_" + suffix;
    }
}