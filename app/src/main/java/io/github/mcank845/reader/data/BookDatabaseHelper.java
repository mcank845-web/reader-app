package io.github.mcank845.reader.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Private SQLite library index stored in app-internal database directory.
 * v2 adds bookshelf folders and per-book custom cover history with safe ALTER migration.
 */
public final class BookDatabaseHelper extends SQLiteOpenHelper {
    private static final String DB_NAME = "reader_library.db";
    private static final int DB_VERSION = 2;

    private static final String TABLE_BOOKS = "books";
    private static final String COL_ID = "id";
    private static final String COL_TITLE = "title";
    private static final String COL_AUTHOR = "author";
    private static final String COL_FORMAT = "format";
    private static final String COL_FILE_PATH = "file_path";
    private static final String COL_COVER_PATH = "cover_path";
    private static final String COL_ORIGINAL_COVER_PATH = "original_cover_path";
    private static final String COL_SOURCE_URI = "source_uri";
    private static final String COL_SHA256 = "sha256";
    private static final String COL_FILE_SIZE = "file_size";
    private static final String COL_PROGRESS_CHAPTER = "progress_chapter";
    private static final String COL_PROGRESS_OFFSET = "progress_offset";
    private static final String COL_PROGRESS_LABEL = "progress_label";
    private static final String COL_LAST_READ_AT = "last_read_at";
    private static final String COL_ADDED_AT = "added_at";
    private static final String COL_FOLDER_ID = "folder_id";

    private static final String TABLE_FOLDERS = "folders";
    private static final String COL_FOLDER_NAME = "name";
    private static final String COL_FOLDER_CREATED_AT = "created_at";

    private static final String TABLE_COVERS = "book_covers";
    private static final String COL_COVER_BOOK_ID = "book_id";
    private static final String COL_COVER_LABEL = "label";
    private static final String COL_COVER_CREATED_AT = "created_at";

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
                + COL_ORIGINAL_COVER_PATH + " TEXT, "
                + COL_SOURCE_URI + " TEXT NOT NULL DEFAULT '', "
                + COL_SHA256 + " TEXT NOT NULL UNIQUE, "
                + COL_FILE_SIZE + " INTEGER NOT NULL DEFAULT 0, "
                + COL_PROGRESS_CHAPTER + " INTEGER NOT NULL DEFAULT 0, "
                + COL_PROGRESS_OFFSET + " INTEGER NOT NULL DEFAULT 0, "
                + COL_PROGRESS_LABEL + " TEXT NOT NULL DEFAULT '', "
                + COL_LAST_READ_AT + " INTEGER NOT NULL DEFAULT 0, "
                + COL_ADDED_AT + " INTEGER NOT NULL DEFAULT 0, "
                + COL_FOLDER_ID + " INTEGER"
                + ")");
        createV2Tables(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            try {
                db.execSQL("ALTER TABLE " + TABLE_BOOKS + " ADD COLUMN " + COL_FOLDER_ID + " INTEGER");
            } catch (Throwable ignored) {
            }
            try {
                db.execSQL("ALTER TABLE " + TABLE_BOOKS + " ADD COLUMN " + COL_ORIGINAL_COVER_PATH + " TEXT");
                db.execSQL("UPDATE " + TABLE_BOOKS + " SET " + COL_ORIGINAL_COVER_PATH + " = " + COL_COVER_PATH
                        + " WHERE " + COL_COVER_PATH + " IS NOT NULL");
            } catch (Throwable ignored) {
            }
            createV2Tables(db);
        }
    }

    private static void createV2Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_FOLDERS + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                + COL_FOLDER_NAME + " TEXT NOT NULL, "
                + COL_FOLDER_CREATED_AT + " INTEGER NOT NULL DEFAULT 0"
                + ")");
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_COVERS + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                + COL_COVER_BOOK_ID + " INTEGER NOT NULL, "
                + COL_COVER_PATH + " TEXT NOT NULL, "
                + COL_COVER_LABEL + " TEXT NOT NULL DEFAULT '', "
                + COL_COVER_CREATED_AT + " INTEGER NOT NULL DEFAULT 0"
                + ")");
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
        if (book.originalCoverPath != null && !book.originalCoverPath.isEmpty()) {
            cv.put(COL_ORIGINAL_COVER_PATH, book.originalCoverPath);
        } else {
            cv.putNull(COL_ORIGINAL_COVER_PATH);
        }
        cv.put(COL_SOURCE_URI, book.sourceUri);
        cv.put(COL_SHA256, book.sha256);
        cv.put(COL_FILE_SIZE, book.fileSize);
        cv.put(COL_PROGRESS_CHAPTER, book.progressChapter);
        cv.put(COL_PROGRESS_OFFSET, book.progressOffset);
        cv.put(COL_PROGRESS_LABEL, book.progressLabel);
        cv.put(COL_LAST_READ_AT, book.lastReadAt);
        cv.put(COL_ADDED_AT, book.addedAt);
        if (book.folderId != null) {
            cv.put(COL_FOLDER_ID, book.folderId);
        } else {
            cv.putNull(COL_FOLDER_ID);
        }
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

    /** Returns ALL books (including books inside folders). Used by dedup & DevDebug state. */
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
        return listBooks();
    }

    /** Returns books on the outer/root bookshelf (not inside any folder). */
    public synchronized List<BookRecord> listRootBooks() {
        SQLiteDatabase db = getReadableDatabase();
        String orderBy = COL_LAST_READ_AT + " DESC, " + COL_ADDED_AT + " DESC";
        List<BookRecord> result = new ArrayList<>();
        try (Cursor c = db.query(TABLE_BOOKS, null, COL_FOLDER_ID + " IS NULL", null, null, null, orderBy)) {
            while (c.moveToNext()) {
                result.add(fromCursor(c));
            }
        }
        return result;
    }

    /** Returns books belonging to the given folder. */
    public synchronized List<BookRecord> listBooksInFolder(long folderId) {
        SQLiteDatabase db = getReadableDatabase();
        String orderBy = COL_LAST_READ_AT + " DESC, " + COL_ADDED_AT + " DESC";
        List<BookRecord> result = new ArrayList<>();
        try (Cursor c = db.query(TABLE_BOOKS, null, COL_FOLDER_ID + "=?",
                new String[]{String.valueOf(folderId)}, null, null, orderBy)) {
            while (c.moveToNext()) {
                result.add(fromCursor(c));
            }
        }
        return result;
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
        db.delete(TABLE_COVERS, COL_COVER_BOOK_ID + "=?", new String[]{String.valueOf(id)});
        db.delete(TABLE_BOOKS, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    // ---- Folders (1.2.0) ----

    public synchronized List<FolderRecord> listFolders() {
        SQLiteDatabase db = getReadableDatabase();
        List<FolderRecord> result = new ArrayList<>();
        String sql = "SELECT f." + COL_ID + ", f." + COL_FOLDER_NAME + ", f." + COL_FOLDER_CREATED_AT
                + ", (SELECT COUNT(*) FROM " + TABLE_BOOKS + " b WHERE b." + COL_FOLDER_ID + " = f." + COL_ID + ") AS cnt "
                + "FROM " + TABLE_FOLDERS + " f ORDER BY f." + COL_FOLDER_CREATED_AT + " DESC, f." + COL_ID + " DESC";
        try (Cursor c = db.rawQuery(sql, null)) {
            while (c.moveToNext()) {
                result.add(new FolderRecord(
                        c.getLong(0),
                        c.getString(1),
                        c.getLong(2),
                        c.getInt(3)
                ));
            }
        }
        return result;
    }

    public synchronized FolderRecord getFolderById(long id) {
        SQLiteDatabase db = getReadableDatabase();
        String sql = "SELECT f." + COL_ID + ", f." + COL_FOLDER_NAME + ", f." + COL_FOLDER_CREATED_AT
                + ", (SELECT COUNT(*) FROM " + TABLE_BOOKS + " b WHERE b." + COL_FOLDER_ID + " = f." + COL_ID + ") AS cnt "
                + "FROM " + TABLE_FOLDERS + " f WHERE f." + COL_ID + " = ? LIMIT 1";
        try (Cursor c = db.rawQuery(sql, new String[]{String.valueOf(id)})) {
            if (c.moveToFirst()) {
                return new FolderRecord(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3));
            }
            return null;
        }
    }

    public synchronized boolean existsFolderByNameExcludingId(String name, long excludeId) {
        if (name == null) return false;
        String trimmed = name.trim();
        if (trimmed.isEmpty()) return false;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT 1 FROM " + TABLE_FOLDERS + " WHERE TRIM(" + COL_FOLDER_NAME + ") = ? COLLATE NOCASE AND " + COL_ID + " != ? LIMIT 1",
                new String[]{trimmed, String.valueOf(excludeId)})) {
            return c.moveToFirst();
        }
    }

    public synchronized long createFolder(String name) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_FOLDER_NAME, name.trim());
        cv.put(COL_FOLDER_CREATED_AT, System.currentTimeMillis());
        return db.insert(TABLE_FOLDERS, null, cv);
    }

    public synchronized FolderRecord findFolderByName(String name) {
        if (name == null || name.trim().isEmpty()) return null;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT " + COL_ID + "," + COL_FOLDER_NAME + "," + COL_FOLDER_CREATED_AT
                        + " FROM " + TABLE_FOLDERS + " WHERE TRIM(" + COL_FOLDER_NAME + ") = ? COLLATE NOCASE LIMIT 1",
                new String[]{name.trim()})) {
            if (c.moveToFirst()) {
                return new FolderRecord(c.getLong(0), c.getString(1), c.getLong(2), 0);
            }
            return null;
        }
    }

    public synchronized void clearAllData() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(TABLE_COVERS, null, null);
            db.delete(TABLE_BOOKS, null, null);
            db.delete(TABLE_FOLDERS, null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void renameFolder(long id, String newName) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_FOLDER_NAME, newName.trim());
        db.update(TABLE_FOLDERS, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    /** Deletes folder and releases all its books back to the root bookshelf (never deletes books). */
    public synchronized void deleteFolder(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues cv = new ContentValues();
            cv.putNull(COL_FOLDER_ID);
            db.update(TABLE_BOOKS, cv, COL_FOLDER_ID + "=?", new String[]{String.valueOf(id)});
            db.delete(TABLE_FOLDERS, COL_ID + "=?", new String[]{String.valueOf(id)});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Moves selected books into target folder, or back to root bookshelf if folderId is null. */
    public synchronized void moveBooksToFolder(Collection<Long> bookIds, Long folderId) {
        if (bookIds == null || bookIds.isEmpty()) {
            return;
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues cv = new ContentValues();
            if (folderId != null) {
                cv.put(COL_FOLDER_ID, folderId);
            } else {
                cv.putNull(COL_FOLDER_ID);
            }
            for (Long id : bookIds) {
                if (id != null) {
                    db.update(TABLE_BOOKS, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ---- Custom cover history (1.2.0) ----

    public synchronized long addCoverHistory(long bookId, String coverPath, String label) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_COVER_BOOK_ID, bookId);
        cv.put(COL_COVER_PATH, coverPath);
        cv.put(COL_COVER_LABEL, label == null ? "" : label);
        cv.put(COL_COVER_CREATED_AT, System.currentTimeMillis());
        return db.insert(TABLE_COVERS, null, cv);
    }

    public synchronized List<CoverHistoryRecord> listCoverHistory(long bookId) {
        SQLiteDatabase db = getReadableDatabase();
        List<CoverHistoryRecord> result = new ArrayList<>();
        try (Cursor c = db.query(TABLE_COVERS, null, COL_COVER_BOOK_ID + "=?",
                new String[]{String.valueOf(bookId)}, null, null,
                COL_COVER_CREATED_AT + " DESC, " + COL_ID + " DESC")) {
            while (c.moveToNext()) {
                result.add(new CoverHistoryRecord(
                        c.getLong(c.getColumnIndexOrThrow(COL_ID)),
                        c.getLong(c.getColumnIndexOrThrow(COL_COVER_BOOK_ID)),
                        c.getString(c.getColumnIndexOrThrow(COL_COVER_PATH)),
                        c.getString(c.getColumnIndexOrThrow(COL_COVER_LABEL)),
                        c.getLong(c.getColumnIndexOrThrow(COL_COVER_CREATED_AT))
                ));
            }
        }
        return result;
    }

    private static BookRecord fromCursor(Cursor c) {
        int origCoverIdx = c.getColumnIndex(COL_ORIGINAL_COVER_PATH);
        int folderIdx = c.getColumnIndex(COL_FOLDER_ID);
        return new BookRecord(
                c.getLong(c.getColumnIndexOrThrow(COL_ID)),
                c.getString(c.getColumnIndexOrThrow(COL_TITLE)),
                c.getString(c.getColumnIndexOrThrow(COL_AUTHOR)),
                c.getString(c.getColumnIndexOrThrow(COL_FORMAT)),
                c.getString(c.getColumnIndexOrThrow(COL_FILE_PATH)),
                c.isNull(c.getColumnIndexOrThrow(COL_COVER_PATH))
                        ? null : c.getString(c.getColumnIndexOrThrow(COL_COVER_PATH)),
                (origCoverIdx < 0 || c.isNull(origCoverIdx))
                        ? null : c.getString(origCoverIdx),
                c.getString(c.getColumnIndexOrThrow(COL_SOURCE_URI)),
                c.getString(c.getColumnIndexOrThrow(COL_SHA256)),
                c.getLong(c.getColumnIndexOrThrow(COL_FILE_SIZE)),
                c.getInt(c.getColumnIndexOrThrow(COL_PROGRESS_CHAPTER)),
                c.getInt(c.getColumnIndexOrThrow(COL_PROGRESS_OFFSET)),
                c.getString(c.getColumnIndexOrThrow(COL_PROGRESS_LABEL)),
                c.getLong(c.getColumnIndexOrThrow(COL_LAST_READ_AT)),
                c.getLong(c.getColumnIndexOrThrow(COL_ADDED_AT)),
                (folderIdx < 0 || c.isNull(folderIdx))
                        ? null : c.getLong(folderIdx)
        );
    }
}
