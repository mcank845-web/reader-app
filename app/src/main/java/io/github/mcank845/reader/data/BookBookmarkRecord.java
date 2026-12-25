package io.github.mcank845.reader.data;

public final class BookBookmarkRecord {
    public final long id;
    public final long bookId;
    public final int chapterIndex;
    public final String chapterTitle;
    public final int offset;
    public final int endOffset;
    public final String snippet;
    public final long createdAt;
    public final String anchorHash;     // normalized context hash around the bookmark (1.12.0)
    public final float anchorPercent;   // 0..1 position within chapter, -1 when unknown

    public BookBookmarkRecord(long id, long bookId, int chapterIndex, String chapterTitle,
                              int offset, String snippet, long createdAt) {
        this(id, bookId, chapterIndex, chapterTitle, offset, offset + (snippet == null ? 0 : snippet.length()),
                snippet, createdAt, "", -1f);
    }

    public BookBookmarkRecord(long id, long bookId, int chapterIndex, String chapterTitle,
                              int offset, int endOffset, String snippet, long createdAt) {
        this(id, bookId, chapterIndex, chapterTitle, offset, endOffset, snippet, createdAt, "", -1f);
    }

    public BookBookmarkRecord(long id, long bookId, int chapterIndex, String chapterTitle,
                              int offset, int endOffset, String snippet, long createdAt,
                              String anchorHash, float anchorPercent) {
        this.id = id;
        this.bookId = bookId;
        this.chapterIndex = chapterIndex;
        this.chapterTitle = chapterTitle == null ? "" : chapterTitle;
        this.offset = offset;
        this.endOffset = Math.max(offset, endOffset);
        this.snippet = snippet == null ? "" : snippet;
        this.createdAt = createdAt;
        this.anchorHash = anchorHash == null ? "" : anchorHash;
        this.anchorPercent = clampPercent(anchorPercent);
    }

    private static float clampPercent(float p) {
        if (Float.isNaN(p) || p < 0f) return -1f;
        return Math.max(0f, Math.min(1f, p));
    }
}