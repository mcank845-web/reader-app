package io.github.mcank845.reader.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Private SQLite library index stored in app-internal database directory.
 */
public final class BookDatabaseHelper extends SQLiteOpenHelper {
    private static final String DB_NAME = "reader_library.db";
    private static final int DB_VERSION = 1;

    private static final String TABLE_BOOKS = "books";
    private static final String COL_ID = "id";
    private static final String COL_TITLE = "title";
    private static final String COL_AUTHOR = "author";
    private static final String COL_FORMAT = "format";
    private static final String COL_FILE_PATH = "file_path";
    private static final String COL_COVER_PATH = "cover_path";
    private static final String COL_SOURCE_URI = "source_uri";
    private static final String COL_SHA256 = "sha256";
    private static final String COL_FILE_SIZE = "file_size";
    private static final String COL_PROGRESS_CHAPTER = "progress_chapter";
    private static final String COL_PROGRESS_OFFSET = "progress_offset";
    private static final String COL_PROGRESS_LABEL = "progress_label";
    private static final String COL_LAST_READ_AT = "last_read_at";
    private static final String COL_ADDED_AT = "added_at";

    public static final String SORT_RECENT = "recent";
    public static final String SORT_TITLE = "title";

    private static volatile BookDatabaseHelper instance;

    public static BookDatabaseHelper getInstance(Context context) {
        if (instance == null) {
            synchronized (BookDatabaseHelper.class) {
                if (instance == null) {
                    instance = new BookDatabaseHelper(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private BookDatabaseHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_BOOKS + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                + COL_TITLE + " TEXT NOT NULL, "
                + COL_AUTHOR + " TEXT NOT NULL DEFAULT '', "
                + COL_FORMAT + " TEXT NOT NULL, "
                + COL_FILE_PATH + " TEXT NOT NULL, "
                + COL_COVER_PATH + " TEXT, "
                + COL_SOURCE_URI + " TEXT NOT NULL DEFAULT '', "
                + COL_SHA256 + " TEXT NOT NULL UNIQUE, "
                + COL_FILE_SIZE + " INTEGER NOT NULL DEFAULT 0, "
                + COL_PROGRESS_CHAPTER + " INTEGER NOT NULL DEFAULT 0, "
                + COL_PROGRESS_OFFSET + " INTEGER NOT NULL DEFAULT 0, "
                + COL_PROGRESS_LABEL + " TEXT NOT NULL DEFAULT '', "
                + COL_LAST_READ_AT + " INTEGER NOT NULL DEFAULT 0, "
                + COL_ADDED_AT + " INTEGER NOT NULL DEFAULT 0"
                + ")");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Initial clean schema; add explicit migrations here if version increments.
    }

    public synchronized long insertBook(BookRecord book) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_TITLE, book.title);
        cv.put(COL_AUTHOR, book.author);
        cv.put(COL_FORMAT, book.format);
        cv.put(COL_FILE_PATH, book.filePath);
        if (book.coverPath != null && !book.coverPath.isEmpty()) {
            cv.put(COL_COVER_PATH, book.coverPath);
        } else {
            cv.putNull(COL_COVER_PATH);
        }
        cv.put(COL_SOURCE_URI, book.sourceUri);
        cv.put(COL_SHA256, book.sha256);
        cv.put(COL_FILE_SIZE, book.fileSize);
        cv.put(COL_PROGRESS_CHAPTER, book.progressChapter);
        cv.put(COL_PROGRESS_OFFSET, book.progressOffset);
        cv.put(COL_PROGRESS_LABEL, book.progressLabel);
        cv.put(COL_LAST_READ_AT, book.lastReadAt);
        cv.put(COL_ADDED_AT, book.addedAt);
        return db.insert(TABLE_BOOKS, null, cv);
    }

    public synchronized BookRecord findBySha256(String sha256) {
        if (sha256 == null || sha256.isEmpty()) {
            return null;
        }
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query(TABLE_BOOKS, null, COL_SHA256 + "=?",
                new String[]{sha256}, null, null, null, "1")) {
            if (c.moveToFirst()) {
                return fromCursor(c);
            }
            return null;
        }
    }

    public synchronized BookRecord getById(long id) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query(TABLE_BOOKS, null, COL_ID + "=?",
                new String[]{String.valueOf(id)}, null, null, null, "1")) {
            if (c.moveToFirst()) {
                return fromCursor(c);
            }
            return null;
        }
    }

    public synchronized List<BookRecord> listBooks() {
        SQLiteDatabase db = getReadableDatabase();
        String orderBy = COL_LAST_READ_AT + " DESC, " + COL_ADDED_AT + " DESC";
        List<BookRecord> result = new ArrayList<>();
        try (Cursor c = db.query(TABLE_BOOKS, null, null, null, null, null, orderBy)) {
            while (c.moveToNext()) {
                result.add(fromCursor(c));
            }
        }
        return result;
    }

    public synchronized List<BookRecord> listBooks(String sortMode) {
        // Requirement change (1.0.2): title sort removed; always order by most recently read.
        return listBooks();
    }

    public synchronized boolean existsByTitleExcludingId(String title, long excludeId) {
        if (title == null) {
            return false;
        }
        String trimmed = title.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT 1 FROM " + TABLE_BOOKS + " WHERE TRIM(" + COL_TITLE + ") = ? COLLATE NOCASE AND " + COL_ID + " != ? LIMIT 1",
                new String[]{trimmed, String.valueOf(excludeId)})) {
            return c.moveToFirst();
        }
    }

    public synchronized void updateProgress(long id, int chapter, int offset, String label) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_PROGRESS_CHAPTER, Math.max(0, chapter));
        cv.put(COL_PROGRESS_OFFSET, Math.max(0, offset));
        cv.put(COL_PROGRESS_LABEL, label == null ? "" : label);
        cv.put(COL_LAST_READ_AT, System.currentTimeMillis());
        db.update(TABLE_BOOKS, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    public synchronized void renameBook(long id, String newTitle) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_TITLE, newTitle);
        db.update(TABLE_BOOKS, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    public synchronized void updateCoverPath(long id, String coverPath) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        if (coverPath != null && !coverPath.isEmpty()) {
            cv.put(COL_COVER_PATH, coverPath);
        } else {
            cv.putNull(COL_COVER_PATH);
        }
        db.update(TABLE_BOOKS, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    public synchronized void deleteBook(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete(TABLE_BOOKS, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    private static BookRecord fromCursor(Cursor c) {
        return new BookRecord(
                c.getLong(c.getColumnIndexOrThrow(COL_ID)),
                c.getString(c.getColumnIndexOrThrow(COL_TITLE)),
                c.getString(c.getColumnIndexOrThrow(COL_AUTHOR)),
                c.getString(c.getColumnIndexOrThrow(COL_FORMAT)),
                c.getString(c.getColumnIndexOrThrow(COL_FILE_PATH)),
                c.isNull(c.getColumnIndexOrThrow(COL_COVER_PATH))
                        ? null : c.getString(c.getColumnIndexOrThrow(COL_COVER_PATH)),
                c.getString(c.getColumnIndexOrThrow(COL_SOURCE_URI)),
                c.getString(c.getColumnIndexOrThrow(COL_SHA256)),
                c.getLong(c.getColumnIndexOrThrow(COL_FILE_SIZE)),
                c.getInt(c.getColumnIndexOrThrow(COL_PROGRESS_CHAPTER)),
                c.getInt(c.getColumnIndexOrThrow(COL_PROGRESS_OFFSET)),
                c.getString(c.getColumnIndexOrThrow(COL_PROGRESS_LABEL)),
                c.getLong(c.getColumnIndexOrThrow(COL_LAST_READ_AT)),
                c.getLong(c.getColumnIndexOrThrow(COL_ADDED_AT))
        );
    }
}
