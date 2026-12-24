package io.github.mcank845.reader.data;

public final class BookNoteRecord {
    public final long id;
    public final long bookId;
    public final int chapterIndex;
    public final String chapterTitle;
    public final int startOffset;
    public final int endOffset;
    public final String quoteText;
    public final String noteText;
    public final long createdAt;
    public final long updatedAt;

    public BookNoteRecord(long id, long bookId, int chapterIndex, String chapterTitle,
                          int startOffset, int endOffset, String quoteText, String noteText,
                          long createdAt, long updatedAt) {
        this.id = id;
        this.bookId = bookId;
        this.chapterIndex = chapterIndex;
        this.chapterTitle = chapterTitle == null ? "" : chapterTitle;
        this.startOffset = startOffset;
        this.endOffset = endOffset;
        this.quoteText = quoteText == null ? "" : quoteText;
        this.noteText = noteText == null ? "" : noteText;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }
}
