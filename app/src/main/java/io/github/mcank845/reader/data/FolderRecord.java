package io.github.mcank845.reader.data;

public final class FolderRecord {
    public final long id;
    public final String name;
    public final long createdAt;
    public final int bookCount;

    public FolderRecord(long id, String name, long createdAt, int bookCount) {
        this.id = id;
        this.name = name == null ? "" : name;
        this.createdAt = createdAt;
        this.bookCount = Math.max(0, bookCount);
    }
}
