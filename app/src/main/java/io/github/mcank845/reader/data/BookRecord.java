package io.github.mcank845.reader.data;

/**
 * Bookshelf item. filePath and coverPath are strictly separated columns
 * to prevent the v1.0.0 bug where cover doubled as the book file path.
 */
public final class BookRecord {
    public final long id;
    public final String title;
    public final String author;
    public final String format; // "txt", "epub", "pdf"
    public final String filePath;
    public final String coverPath; // nullable
    public final String sourceUri;
    public final String sha256;
    public final long fileSize;
    public final int progressChapter; // chapter index for txt/epub; 0-based page for pdf
    public final int progressOffset;  // char offset within chapter for txt/epub; 0 for pdf
    public final String progressLabel;
    public final long lastReadAt;
    public final long addedAt;

    public BookRecord(
            long id,
            String title,
            String author,
            String format,
            String filePath,
            String coverPath,
            String sourceUri,
            String sha256,
            long fileSize,
            int progressChapter,
            int progressOffset,
            String progressLabel,
            long lastReadAt,
            long addedAt
    ) {
        this.id = id;
        this.title = title == null ? "" : title;
        this.author = author == null ? "" : author;
        this.format = format == null ? "" : format;
        this.filePath = filePath == null ? "" : filePath;
        this.coverPath = coverPath;
        this.sourceUri = sourceUri == null ? "" : sourceUri;
        this.sha256 = sha256 == null ? "" : sha256;
        this.fileSize = fileSize;
        this.progressChapter = Math.max(0, progressChapter);
        this.progressOffset = Math.max(0, progressOffset);
        this.progressLabel = progressLabel == null ? "" : progressLabel;
        this.lastReadAt = lastReadAt;
        this.addedAt = addedAt;
    }
}
