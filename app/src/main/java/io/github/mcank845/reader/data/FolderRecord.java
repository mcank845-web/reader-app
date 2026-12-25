package io.github.mcank845.reader.data;

public final class FolderRecord {
    public final long id;
    public final String name;
    public final long createdAt;
    public final int bookCount;
    public final String personalCoverPath; // nullable; full-row personalized folder background (1.10.0)
    public final long deletedAt;           // 0 = active; >0 = soft-deleted pending undo finalization
    public final Long parentId;            // nullable; null = top-level bookshelf folder (1.12.0)

    public FolderRecord(long id, String name, long createdAt, int bookCount) {
        this(id, name, createdAt, bookCount, null, 0L, null);
    }

    public FolderRecord(long id, String name, long createdAt, int bookCount,
                        String personalCoverPath, long deletedAt) {
        this(id, name, createdAt, bookCount, personalCoverPath, deletedAt, null);
    }

    public FolderRecord(long id, String name, long createdAt, int bookCount,
                        String personalCoverPath, long deletedAt, Long parentId) {
        this.id = id;
        this.name = name == null ? "" : name;
        this.createdAt = createdAt;
        this.bookCount = Math.max(0, bookCount);
        this.personalCoverPath = (personalCoverPath == null || personalCoverPath.trim().isEmpty())
                ? null : personalCoverPath.trim();
        this.deletedAt = Math.max(0L, deletedAt);
        this.parentId = parentId;
    }
}