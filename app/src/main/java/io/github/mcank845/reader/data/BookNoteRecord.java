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
    public final String anchorHash;     // normalized context hash around the selection (1.12.0)
    public final float anchorPercent;   // 0..1 position within chapter, -1 when unknown

    public BookNoteRecord(long id, long bookId, int chapterIndex, String chapterTitle,
                          int startOffset, int endOffset, String quoteText, String noteText,
                          long createdAt, long updatedAt) {
        this(id, bookId, chapterIndex, chapterTitle, startOffset, endOffset, quoteText, noteText,
                createdAt, updatedAt, "", -1f);
    }

    public BookNoteRecord(long id, long bookId, int chapterIndex, String chapterTitle,
                          int startOffset, int endOffset, String quoteText, String noteText,
                          long createdAt, long updatedAt, String anchorHash, float anchorPercent) {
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
        this.anchorHash = anchorHash == null ? "" : anchorHash;
        this.anchorPercent = clampPercent(anchorPercent);
    }

    private static float clampPercent(float p) {
        if (Float.isNaN(p) || p < 0f) return -1f;
        return Math.max(0f, Math.min(1f, p));
    }
}