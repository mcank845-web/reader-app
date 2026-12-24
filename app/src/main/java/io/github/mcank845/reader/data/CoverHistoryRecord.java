package io.github.mcank845.reader.data;

public final class CoverHistoryRecord {
    public final long id;
    public final long bookId;
    public final String coverPath;
    public final String label;
    public final long createdAt;

    public CoverHistoryRecord(long id, long bookId, String coverPath, String label, long createdAt) {
        this.id = id;
        this.bookId = bookId;
        this.coverPath = coverPath == null ? "" : coverPath;
        this.label = label == null ? "" : label;
        this.createdAt = createdAt;
    }
}
