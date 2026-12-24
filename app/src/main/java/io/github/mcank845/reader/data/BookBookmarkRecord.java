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

    public BookBookmarkRecord(long id, long bookId, int chapterIndex, String chapterTitle,
                              int offset, String snippet, long createdAt) {
        this(id, bookId, chapterIndex, chapterTitle, offset, offset + (snippet == null ? 0 : snippet.length()), snippet, createdAt);
    }

    public BookBookmarkRecord(long id, long bookId, int chapterIndex, String chapterTitle,
                              int offset, int endOffset, String snippet, long createdAt) {
        this.id = id;
        this.bookId = bookId;
        this.chapterIndex = chapterIndex;
        this.chapterTitle = chapterTitle == null ? "" : chapterTitle;
        this.offset = offset;
        this.endOffset = Math.max(offset, endOffset);
        this.snippet = snippet == null ? "" : snippet;
        this.createdAt = createdAt;
    }
}
