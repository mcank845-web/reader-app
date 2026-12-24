package io.github.mcank845.reader.data;

/**
 * One real reading session row in the reading_sessions table (DB v4).
 * A row represents a contiguous span of reading during which either a reader
 * activity was in the foreground or TTS playback was actively running.
 */
public final class ReadingSessionRecord {
    public final long id;
    public final long bookId;
    public final long startAt;
    public final long endAt;
    public final long durationMs;
    public final int pagesRead;
    public final int charsRead;
    public final int hourOfDay; // 0..23, local hour when the session started
    public final String dateKey; // "yyyy-MM-dd", local date when the session started

    public ReadingSessionRecord(long id, long bookId, long startAt, long endAt, long durationMs,
                                int pagesRead, int charsRead, int hourOfDay, String dateKey) {
        this.id = id;
        this.bookId = bookId;
        this.startAt = startAt;
        this.endAt = endAt;
        this.durationMs = Math.max(0L, durationMs);
        this.pagesRead = Math.max(0, pagesRead);
        this.charsRead = Math.max(0, charsRead);
        this.hourOfDay = Math.max(0, Math.min(23, hourOfDay));
        this.dateKey = dateKey == null ? "" : dateKey;
    }
}