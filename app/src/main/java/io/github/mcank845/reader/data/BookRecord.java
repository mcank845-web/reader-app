package io.github.mcank845.reader.data;

/**
 * Bookshelf item. filePath, coverPath, originalCoverPath and personalCoverPath are strictly
 * separated columns: personalCoverPath is the full-row personalized shelf background and never
 * touches the 54x72 book cover.
 * folderId == null means the book lives on the root bookshelf.
 */
public final class BookRecord {
    public final long id;
    public final String title;
    public final String author;
    public final String format; // "txt", "epub", "pdf"
    public final String filePath;
    public final String coverPath;         // active cover path (nullable)
    public final String originalCoverPath; // embedded EPUB cover path (nullable)
    public final String sourceUri;
    public final String sha256;
    public final long fileSize;
    public final int progressChapter; // chapter index for txt/epub; 0-based page for pdf
    public final int progressOffset;  // char offset within chapter for txt/epub; 0 for pdf
    public final String progressLabel;
    public final long lastReadAt;
    public final long addedAt;
    public final Long folderId; // nullable; null = root bookshelf
    public final String personalCoverPath; // nullable; full-row personalized background (1.10.0)
    public final String readingStatus;     // unread | reading | finished
    public final float progressPercent;    // 0..100
    public final long deletedAt;           // 0 = active; >0 = soft-deleted pending undo finalization
    public final String txtSplitRule;      // "" default | "preset:<id>" | "custom:<regex>" (1.12.0)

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
        this(id, title, author, format, filePath, coverPath, coverPath, sourceUri, sha256,
                fileSize, progressChapter, progressOffset, progressLabel, lastReadAt, addedAt, null);
    }

    public BookRecord(
            long id,
            String title,
            String author,
            String format,
            String filePath,
            String coverPath,
            String originalCoverPath,
            String sourceUri,
            String sha256,
            long fileSize,
            int progressChapter,
            int progressOffset,
            String progressLabel,
            long lastReadAt,
            long addedAt,
            Long folderId
    ) {
        this(id, title, author, format, filePath, coverPath, originalCoverPath, sourceUri, sha256,
                fileSize, progressChapter, progressOffset, progressLabel, lastReadAt, addedAt, folderId,
                null, BookDatabaseHelper.STATUS_UNREAD, 0f, 0L);
    }

    public BookRecord(
            long id,
            String title,
            String author,
            String format,
            String filePath,
            String coverPath,
            String originalCoverPath,
            String sourceUri,
            String sha256,
            long fileSize,
            int progressChapter,
            int progressOffset,
            String progressLabel,
            long lastReadAt,
            long addedAt,
            Long folderId,
            String personalCoverPath,
            String readingStatus,
            float progressPercent,
            long deletedAt
    ) {
        this(id, title, author, format, filePath, coverPath, originalCoverPath, sourceUri, sha256,
                fileSize, progressChapter, progressOffset, progressLabel, lastReadAt, addedAt,
                folderId, personalCoverPath, readingStatus, progressPercent, deletedAt, "");
    }

    public BookRecord(
            long id,
            String title,
            String author,
            String format,
            String filePath,
            String coverPath,
            String originalCoverPath,
            String sourceUri,
            String sha256,
            long fileSize,
            int progressChapter,
            int progressOffset,
            String progressLabel,
            long lastReadAt,
            long addedAt,
            Long folderId,
            String personalCoverPath,
            String readingStatus,
            float progressPercent,
            long deletedAt,
            String txtSplitRule
    ) {
        this.id = id;
        this.title = title == null ? "" : title;
        this.author = author == null ? "" : author;
        this.format = format == null ? "" : format;
        this.filePath = filePath == null ? "" : filePath;
        this.coverPath = coverPath;
        this.originalCoverPath = originalCoverPath;
        this.sourceUri = sourceUri == null ? "" : sourceUri;
        this.sha256 = sha256 == null ? "" : sha256;
        this.fileSize = fileSize;
        this.progressChapter = Math.max(0, progressChapter);
        this.progressOffset = Math.max(0, progressOffset);
        this.progressLabel = progressLabel == null ? "" : progressLabel;
        this.lastReadAt = lastReadAt;
        this.addedAt = addedAt;
        this.folderId = folderId;
        this.personalCoverPath = (personalCoverPath == null || personalCoverPath.trim().isEmpty())
                ? null : personalCoverPath.trim();
        this.readingStatus = normalizeStatus(readingStatus);
        this.progressPercent = Math.max(0f, Math.min(100f, progressPercent));
        this.deletedAt = Math.max(0L, deletedAt);
        this.txtSplitRule = txtSplitRule == null ? "" : txtSplitRule.trim();
    }

    private static String normalizeStatus(String status) {
        if (BookDatabaseHelper.STATUS_READING.equals(status)) return BookDatabaseHelper.STATUS_READING;
        if (BookDatabaseHelper.STATUS_FINISHED.equals(status)) return BookDatabaseHelper.STATUS_FINISHED;
        return BookDatabaseHelper.STATUS_UNREAD;
    }
}