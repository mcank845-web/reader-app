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
 * v3 adds notes and bookmarks.
 * v4 adds real reading_sessions for reading statistics (1.8.0).
 * v5 adds bookmark end_offset.
 * v6 (1.10.0) adds personalized shelf covers, reading status/percent sorting & filtering,
 * and soft-delete markers for undoable delete operations.
 * v7 (1.12.0) adds folder nesting (parent_id), TXT split rule, and note/bookmark anchor fields.
 */
public final class BookDatabaseHelper extends SQLiteOpenHelper {
    private static final String DB_NAME = "reader_library.db";
    private static final int DB_VERSION = 8;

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
    private static final String COL_PERSONAL_COVER_PATH = "personal_cover_path";
    private static final String COL_READING_STATUS = "reading_status";
    private static final String COL_PROGRESS_PERCENT = "progress_percent";
    private static final String COL_DELETED_AT = "deleted_at";
    private static final String COL_TXT_SPLIT_RULE = "txt_split_rule";

    private static final String TABLE_FOLDERS = "folders";
    private static final String COL_FOLDER_NAME = "name";
    private static final String COL_FOLDER_CREATED_AT = "created_at";
    private static final String COL_FOLDER_PARENT_ID = "parent_id";
    private static final String COL_ANCHOR_HASH = "anchor_hash";
    private static final String COL_ANCHOR_PERCENT = "anchor_percent";

    private static final String TABLE_COVERS = "book_covers";
    private static final String COL_COVER_BOOK_ID = "book_id";
    private static final String COL_COVER_LABEL = "label";
    private static final String COL_COVER_CREATED_AT = "created_at";

    private static final String TABLE_NOTES = "book_notes";
    private static final String TABLE_BOOKMARKS = "book_bookmarks";
    private static final String TABLE_READING_SESSIONS = "reading_sessions";

    public static final String SORT_RECENT = "recent";
    public static final String SORT_ADDED = "added";
    public static final String SORT_TITLE = "title";
    public static final String SORT_AUTHOR = "author";
    public static final String SORT_PROGRESS = "progress";

    public static final String FILTER_ALL = "all";
    public static final String FILTER_UNREAD = "unread";
    public static final String FILTER_READING = "reading";
    public static final String FILTER_FINISHED = "finished";

    public static final String STATUS_UNREAD = "unread";
    public static final String STATUS_READING = "reading";
    public static final String STATUS_FINISHED = "finished";

    public static String normalizeSortMode(String mode) {
        if (SORT_ADDED.equals(mode) || SORT_TITLE.equals(mode)
                || SORT_AUTHOR.equals(mode) || SORT_PROGRESS.equals(mode)) {
            return mode;
        }
        return SORT_RECENT;
    }

    public static String normalizeFilterMode(String mode) {
        if (FILTER_UNREAD.equals(mode) || FILTER_READING.equals(mode)
                || FILTER_FINISHED.equals(mode)) {
            return mode;
        }
        return FILTER_ALL;
    }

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
                + COL_FOLDER_ID + " INTEGER, "
                + COL_PERSONAL_COVER_PATH + " TEXT, "
                + COL_READING_STATUS + " TEXT NOT NULL DEFAULT '" + STATUS_UNREAD + "', "
                + COL_PROGRESS_PERCENT + " REAL NOT NULL DEFAULT 0, "
                + COL_DELETED_AT + " INTEGER NOT NULL DEFAULT 0, "
                + COL_TXT_SPLIT_RULE + " TEXT NOT NULL DEFAULT ''"
                + ")");
        createV2Tables(db);
        createV3Tables(db);
        createV4Tables(db);
        createV6Columns(db);
        createV7Columns(db);
        createV8Columns(db);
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
        if (oldVersion < 3) {
            createV3Tables(db);
        }
        if (oldVersion < 4) {
            createV4Tables(db);
        }
        if (oldVersion < 5) {
            try {
                db.execSQL("ALTER TABLE " + TABLE_BOOKMARKS + " ADD COLUMN end_offset INTEGER NOT NULL DEFAULT 0");
            } catch (Throwable ignored) {
            }
        }
        if (oldVersion < 6) {
            createV6Columns(db);
        }
        if (oldVersion < 7) {
            createV7Columns(db);
        }
        if (oldVersion < 8) {
            createV8Columns(db);
        }
    }

    /** 1.13.0 schema v8: separate foreground reading vs TTS listening time + indexes. */
    private static void createV8Columns(SQLiteDatabase db) {
        addColumnIfMissing(db, TABLE_READING_SESSIONS, "session_source",
                "TEXT NOT NULL DEFAULT '" + ReadingSessionRecord.SOURCE_FOREGROUND + "'");
        try {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_books_folder ON " + TABLE_BOOKS
                    + "(" + COL_FOLDER_ID + ")");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_book ON " + TABLE_NOTES + "(book_id)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_bookmarks_book ON " + TABLE_BOOKMARKS + "(book_id)");
        } catch (Throwable ignored) {
        }
    }

    /** 1.12.0 schema v7: folder nesting, per-book TXT chapter rule, robust note/bookmark anchors. */
    private static void createV7Columns(SQLiteDatabase db) {
        addColumnIfMissing(db, TABLE_FOLDERS, COL_FOLDER_PARENT_ID, "INTEGER");
        addColumnIfMissing(db, TABLE_BOOKS, COL_TXT_SPLIT_RULE, "TEXT NOT NULL DEFAULT ''");
        addColumnIfMissing(db, TABLE_NOTES, COL_ANCHOR_HASH, "TEXT NOT NULL DEFAULT ''");
        addColumnIfMissing(db, TABLE_NOTES, COL_ANCHOR_PERCENT, "REAL NOT NULL DEFAULT -1");
        addColumnIfMissing(db, TABLE_BOOKMARKS, COL_ANCHOR_HASH, "TEXT NOT NULL DEFAULT ''");
        addColumnIfMissing(db, TABLE_BOOKMARKS, COL_ANCHOR_PERCENT, "REAL NOT NULL DEFAULT -1");
        try {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_folders_parent ON " + TABLE_FOLDERS
                    + "(" + COL_FOLDER_PARENT_ID + ")");
        } catch (Throwable ignored) {
        }
    }

    /** 1.10.0 schema v6: personalized covers, reading status/percent, and undoable soft-delete columns. */
    private static void createV6Columns(SQLiteDatabase db) {
        addColumnIfMissing(db, TABLE_BOOKS, COL_PERSONAL_COVER_PATH, "TEXT");
        addColumnIfMissing(db, TABLE_BOOKS, COL_READING_STATUS,
                "TEXT NOT NULL DEFAULT '" + STATUS_UNREAD + "'");
        addColumnIfMissing(db, TABLE_BOOKS, COL_PROGRESS_PERCENT, "REAL NOT NULL DEFAULT 0");
        addColumnIfMissing(db, TABLE_BOOKS, COL_DELETED_AT, "INTEGER NOT NULL DEFAULT 0");
        addColumnIfMissing(db, TABLE_FOLDERS, COL_PERSONAL_COVER_PATH, "TEXT");
        addColumnIfMissing(db, TABLE_FOLDERS, COL_DELETED_AT, "INTEGER NOT NULL DEFAULT 0");
        try {
            db.execSQL("UPDATE " + TABLE_BOOKS + " SET " + COL_READING_STATUS + " = '"
                    + STATUS_READING + "' WHERE " + COL_LAST_READ_AT + " > 0 AND ("
                    + COL_READING_STATUS + " IS NULL OR " + COL_READING_STATUS + " = '' OR "
                    + COL_READING_STATUS + " = '" + STATUS_UNREAD + "')");
        } catch (Throwable ignored) {
        }
        try {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_books_deleted ON " + TABLE_BOOKS
                    + "(" + COL_DELETED_AT + ")");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_folders_deleted ON " + TABLE_FOLDERS
                    + "(" + COL_DELETED_AT + ")");
        } catch (Throwable ignored) {
        }
    }

    private static void addColumnIfMissing(SQLiteDatabase db, String table, String column, String definition) {
        try {
            db.execSQL("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
        } catch (Throwable ignored) {
            // Column already exists (fresh onCreate includes it; ALTER is only for upgrades).
        }
    }

    private static void createV4Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_READING_SESSIONS + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "book_id INTEGER NOT NULL, "
                + "start_at INTEGER NOT NULL DEFAULT 0, "
                + "end_at INTEGER NOT NULL DEFAULT 0, "
                + "duration_ms INTEGER NOT NULL DEFAULT 0, "
                + "pages_read INTEGER NOT NULL DEFAULT 0, "
                + "chars_read INTEGER NOT NULL DEFAULT 0, "
                + "hour_of_day INTEGER NOT NULL DEFAULT 0, "
                + "date_key TEXT NOT NULL DEFAULT ''"
                + ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_reading_sessions_book ON "
                + TABLE_READING_SESSIONS + "(book_id)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_reading_sessions_date ON "
                + TABLE_READING_SESSIONS + "(date_key)");
    }

    private static void createV3Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_NOTES + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "book_id INTEGER NOT NULL, "
                + "chapter_index INTEGER NOT NULL, "
                + "chapter_title TEXT NOT NULL DEFAULT '', "
                + "start_offset INTEGER NOT NULL DEFAULT 0, "
                + "end_offset INTEGER NOT NULL DEFAULT 0, "
                + "quote_text TEXT NOT NULL DEFAULT '', "
                + "note_text TEXT NOT NULL DEFAULT '', "
                + "created_at INTEGER NOT NULL DEFAULT 0, "
                + "updated_at INTEGER NOT NULL DEFAULT 0"
                + ")");
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_BOOKMARKS + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "book_id INTEGER NOT NULL, "
                + "chapter_index INTEGER NOT NULL, "
                + "chapter_title TEXT NOT NULL DEFAULT '', "
                + "offset INTEGER NOT NULL DEFAULT 0, "
                + "end_offset INTEGER NOT NULL DEFAULT 0, "
                + "snippet TEXT NOT NULL DEFAULT '', "
                + "created_at INTEGER NOT NULL DEFAULT 0"
                + ")");
    }

    private static void createV2Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_FOLDERS + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                + COL_FOLDER_NAME + " TEXT NOT NULL, "
                + COL_FOLDER_CREATED_AT + " INTEGER NOT NULL DEFAULT 0, "
                + COL_PERSONAL_COVER_PATH + " TEXT, "
                + COL_DELETED_AT + " INTEGER NOT NULL DEFAULT 0"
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
        if (book.personalCoverPath != null && !book.personalCoverPath.isEmpty()) {
            cv.put(COL_PERSONAL_COVER_PATH, book.personalCoverPath);
        } else {
            cv.putNull(COL_PERSONAL_COVER_PATH);
        }
        cv.put(COL_READING_STATUS, book.readingStatus);
        cv.put(COL_PROGRESS_PERCENT, book.progressPercent);
        cv.put(COL_DELETED_AT, 0L);
        cv.put(COL_TXT_SPLIT_RULE, book.txtSplitRule == null ? "" : book.txtSplitRule);
        return db.insert(TABLE_BOOKS, null, cv);
    }

    public synchronized void updateBookTxtSplitRule(long bookId, String ruleSpec) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_TXT_SPLIT_RULE, ruleSpec == null ? "" : ruleSpec.trim());
        db.update(TABLE_BOOKS, cv, COL_ID + "=?", new String[]{String.valueOf(bookId)});
    }

    public synchronized BookRecord findBySha256(String sha256) {
        if (sha256 == null || sha256.isEmpty()) {
            return null;
        }
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query(TABLE_BOOKS, null, COL_SHA256 + "=? AND " + COL_DELETED_AT + "=0",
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

    /** Returns ALL active books (including books inside folders). Used by dedup & DevDebug state. */
    public synchronized List<BookRecord> listBooks() {
        return queryBooks(COL_LAST_READ_AT + " DESC, " + COL_ADDED_AT + " DESC, " + COL_ID + " DESC",
                COL_DELETED_AT + "=0");
    }

    public synchronized List<BookRecord> listBooks(String sortMode) {
        return listBooks(sortMode, FILTER_ALL);
    }

    /** Sort + SQLite WHERE filter for the bookshelf (1.10.0). */
    public synchronized List<BookRecord> listBooks(String sortMode, String filterMode) {
        return queryBooks(orderByForSort(sortMode), bookWhereForFilter(filterMode));
    }

    private List<BookRecord> queryBooks(String orderBy, String selection) {
        SQLiteDatabase db = getReadableDatabase();
        List<BookRecord> result = new ArrayList<>();
        try (Cursor c = db.query(TABLE_BOOKS, null, selection, null, null, null, orderBy)) {
            while (c.moveToNext()) {
                result.add(fromCursor(c));
            }
        }
        return result;
    }

    /** Returns active books on the outer/root bookshelf (not inside any folder). */
    public synchronized List<BookRecord> listRootBooks() {
        return listRootBooks(SORT_RECENT, FILTER_ALL);
    }

    public synchronized List<BookRecord> listRootBooks(String sortMode) {
        return listRootBooks(sortMode, FILTER_ALL);
    }

    public synchronized List<BookRecord> listRootBooks(String sortMode, String filterMode) {
        String base = COL_DELETED_AT + "=0 AND " + COL_FOLDER_ID + " IS NULL";
        String where = appendStatusFilter(base, filterMode);
        return queryBooks(orderByForSort(sortMode), where);
    }

    /** Returns active books belonging to the given folder. */
    public synchronized List<BookRecord> listBooksInFolder(long folderId) {
        return listBooksInFolder(folderId, SORT_RECENT, FILTER_ALL);
    }

    public synchronized List<BookRecord> listBooksInFolder(long folderId, String sortMode, String filterMode) {
        SQLiteDatabase db = getReadableDatabase();
        String base = COL_DELETED_AT + "=0 AND " + COL_FOLDER_ID + "=?";
        String where = appendStatusFilter(base, filterMode);
        String orderBy = orderByForSort(sortMode);
        List<BookRecord> result = new ArrayList<>();
        try (Cursor c = db.query(TABLE_BOOKS, null, where,
                new String[]{String.valueOf(folderId)}, null, null, orderBy)) {
            while (c.moveToNext()) {
                result.add(fromCursor(c));
            }
        }
        return result;
    }

    /** Total active books (used by header subtitle). */
    public synchronized int countActiveBooks() {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM " + TABLE_BOOKS + " WHERE "
                + COL_DELETED_AT + "=0", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    private static String bookWhereForFilter(String filterMode) {
        return appendStatusFilter(COL_DELETED_AT + "=0", filterMode);
    }

    private static String appendStatusFilter(String baseWhere, String filterMode) {
        String filter = normalizeFilterMode(filterMode);
        if (FILTER_UNREAD.equals(filter)) {
            return baseWhere + " AND " + COL_READING_STATUS + "='" + STATUS_UNREAD + "'";
        }
        if (FILTER_READING.equals(filter)) {
            return baseWhere + " AND " + COL_READING_STATUS + "='" + STATUS_READING + "'";
        }
        if (FILTER_FINISHED.equals(filter)) {
            return baseWhere + " AND " + COL_READING_STATUS + "='" + STATUS_FINISHED + "'";
        }
        return baseWhere;
    }

    private static String orderByForSort(String sortMode) {
        String sort = normalizeSortMode(sortMode);
        if (SORT_ADDED.equals(sort)) {
            return COL_ADDED_AT + " DESC, " + COL_ID + " DESC";
        }
        if (SORT_TITLE.equals(sort)) {
            return COL_TITLE + " COLLATE NOCASE ASC, " + COL_ADDED_AT + " DESC";
        }
        if (SORT_AUTHOR.equals(sort)) {
            return "CASE WHEN TRIM(" + COL_AUTHOR + ")='' THEN 1 ELSE 0 END ASC, "
                    + COL_AUTHOR + " COLLATE NOCASE ASC, " + COL_TITLE + " COLLATE NOCASE ASC";
        }
        if (SORT_PROGRESS.equals(sort)) {
            return COL_PROGRESS_PERCENT + " DESC, " + COL_LAST_READ_AT + " DESC, "
                    + COL_ADDED_AT + " DESC";
        }
        return COL_LAST_READ_AT + " DESC, " + COL_ADDED_AT + " DESC, " + COL_ID + " DESC";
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
                "SELECT 1 FROM " + TABLE_BOOKS + " WHERE TRIM(" + COL_TITLE + ") = ? COLLATE NOCASE AND "
                        + COL_ID + " != ? AND " + COL_DELETED_AT + "=0 LIMIT 1",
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
        cv.put(COL_READING_STATUS, STATUS_READING);
        db.update(TABLE_BOOKS, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    /**
     * 1.10.0 progress write including completion ratio (0..100). Drives the progress sort
     * and SQLite reading-status filter; reaching 100% marks the book as finished.
     */
    public synchronized void updateProgress(long id, int chapter, int offset, String label, float percent) {
        SQLiteDatabase db = getWritableDatabase();
        float pct = Math.max(0f, Math.min(100f, Float.isNaN(percent) ? 0f : percent));
        ContentValues cv = new ContentValues();
        cv.put(COL_PROGRESS_CHAPTER, Math.max(0, chapter));
        cv.put(COL_PROGRESS_OFFSET, Math.max(0, offset));
        cv.put(COL_PROGRESS_LABEL, label == null ? "" : label);
        cv.put(COL_LAST_READ_AT, System.currentTimeMillis());
        cv.put(COL_PROGRESS_PERCENT, pct);
        cv.put(COL_READING_STATUS, pct >= 99.5f ? STATUS_FINISHED : STATUS_READING);
        db.update(TABLE_BOOKS, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    /** Personalized full-row shelf background; never touches coverPath/originalCoverPath. */
    public synchronized void updatePersonalCover(long bookId, String personalCoverPath) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        if (personalCoverPath != null && !personalCoverPath.trim().isEmpty()) {
            cv.put(COL_PERSONAL_COVER_PATH, personalCoverPath.trim());
        } else {
            cv.putNull(COL_PERSONAL_COVER_PATH);
        }
        db.update(TABLE_BOOKS, cv, COL_ID + "=?", new String[]{String.valueOf(bookId)});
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
        db.delete(TABLE_NOTES, "book_id=?", new String[]{String.valueOf(id)});
        db.delete(TABLE_BOOKMARKS, "book_id=?", new String[]{String.valueOf(id)});
        db.delete(TABLE_BOOKS, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    // ---- 1.10.0 Undo support: soft-delete markers + finalization ----

    /** Marks books as soft-deleted so the shelf hides them while undo is available. */
    public synchronized void softDeleteBooks(Collection<Long> bookIds) {
        if (bookIds == null || bookIds.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        ContentValues cv = new ContentValues();
        cv.put(COL_DELETED_AT, now);
        for (Long id : bookIds) {
            if (id != null) {
                db.update(TABLE_BOOKS, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
            }
        }
    }

    public synchronized void restoreSoftDeletedBooks(Collection<Long> bookIds) {
        if (bookIds == null || bookIds.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_DELETED_AT, 0L);
        for (Long id : bookIds) {
            if (id != null) {
                db.update(TABLE_BOOKS, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
            }
        }
    }

    public synchronized List<BookRecord> listSoftDeletedBooks() {
        return queryBooks(COL_DELETED_AT + " ASC, " + COL_ID + " ASC", COL_DELETED_AT + ">0");
    }

    public synchronized void finalizeDeletedBook(long id) {
        deleteBook(id);
    }

    /** Marks a folder as soft-deleted and releases its books/subfolders to its parent (root when top-level). */
    public synchronized void softDeleteFolder(long folderId) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            FolderRecord folder = getFolderById(folderId);
            Long parentId = folder == null ? null : folder.parentId;
            ContentValues cv = new ContentValues();
            cv.put(COL_DELETED_AT, System.currentTimeMillis());
            db.update(TABLE_FOLDERS, cv, COL_ID + "=?", new String[]{String.valueOf(folderId)});
            ContentValues release = new ContentValues();
            if (parentId != null) {
                release.put(COL_FOLDER_ID, parentId);
            } else {
                release.putNull(COL_FOLDER_ID);
            }
            db.update(TABLE_BOOKS, release, COL_FOLDER_ID + "=?", new String[]{String.valueOf(folderId)});
            ContentValues releaseChild = new ContentValues();
            if (parentId != null) {
                releaseChild.put(COL_FOLDER_PARENT_ID, parentId);
            } else {
                releaseChild.putNull(COL_FOLDER_PARENT_ID);
            }
            db.update(TABLE_FOLDERS, releaseChild, COL_FOLDER_PARENT_ID + "=? AND " + COL_DELETED_AT + "=0",
                    new String[]{String.valueOf(folderId)});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Undoes softDeleteFolder: restores the folder and moves its captured books back into it. */
    public synchronized void restoreSoftDeletedFolder(long folderId, Collection<Long> bookIds) {
        restoreSoftDeletedFolder(folderId, bookIds, null);
    }

    /** 1.12.0 nested-aware undo: also restores captured child folders under the restored folder. */
    public synchronized void restoreSoftDeletedFolder(long folderId, Collection<Long> bookIds,
                                                      Collection<Long> childFolderIds) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues cv = new ContentValues();
            cv.put(COL_DELETED_AT, 0L);
            db.update(TABLE_FOLDERS, cv, COL_ID + "=?", new String[]{String.valueOf(folderId)});
            if (bookIds != null && !bookIds.isEmpty()) {
                ContentValues back = new ContentValues();
                back.put(COL_FOLDER_ID, folderId);
                for (Long id : bookIds) {
                    if (id != null) {
                        db.update(TABLE_BOOKS, back, COL_ID + "=? AND " + COL_DELETED_AT + "=0",
                                new String[]{String.valueOf(id)});
                    }
                }
            }
            if (childFolderIds != null && !childFolderIds.isEmpty()) {
                ContentValues backChild = new ContentValues();
                backChild.put(COL_FOLDER_PARENT_ID, folderId);
                for (Long id : childFolderIds) {
                    if (id != null) {
                        db.update(TABLE_FOLDERS, backChild,
                                COL_ID + "=? AND " + COL_DELETED_AT + "=0",
                                new String[]{String.valueOf(id)});
                    }
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized List<Long> listChildFolderIds(long folderId) {
        List<Long> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query(TABLE_FOLDERS, new String[]{COL_ID},
                COL_FOLDER_PARENT_ID + "=? AND " + COL_DELETED_AT + "=0",
                new String[]{String.valueOf(folderId)}, null, null, null)) {
            while (c.moveToNext()) out.add(c.getLong(0));
        }
        return out;
    }

    public synchronized List<Long> listBookIdsInFolder(long folderId) {
        List<Long> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query(TABLE_BOOKS, new String[]{COL_ID},
                COL_FOLDER_ID + "=? AND " + COL_DELETED_AT + "=0",
                new String[]{String.valueOf(folderId)}, null, null, null)) {
            while (c.moveToNext()) {
                out.add(c.getLong(0));
            }
        }
        return out;
    }

    public synchronized List<FolderRecord> listSoftDeletedFolders() {
        SQLiteDatabase db = getReadableDatabase();
        List<FolderRecord> result = new ArrayList<>();
        String sql = "SELECT f." + COL_ID + ", f." + COL_FOLDER_NAME + ", f." + COL_FOLDER_CREATED_AT
                + ", 0, f." + COL_PERSONAL_COVER_PATH + ", f." + COL_DELETED_AT
                + ", f." + COL_FOLDER_PARENT_ID
                + " FROM " + TABLE_FOLDERS + " f WHERE f." + COL_DELETED_AT + ">0 ORDER BY f." + COL_ID + " ASC";
        try (Cursor c = db.rawQuery(sql, null)) {
            while (c.moveToNext()) {
                result.add(new FolderRecord(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3),
                        c.isNull(4) ? null : c.getString(4), c.getLong(5),
                        c.isNull(6) ? null : c.getLong(6)));
            }
        }
        return result;
    }

    public synchronized void finalizeDeletedFolder(long folderId) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete(TABLE_FOLDERS, COL_ID + "=? AND " + COL_DELETED_AT + ">0",
                new String[]{String.valueOf(folderId)});
    }

    /** Personalized full-row folder background; independent from books' covers. */
    public synchronized void updateFolderPersonalCover(long folderId, String personalCoverPath) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        if (personalCoverPath != null && !personalCoverPath.trim().isEmpty()) {
            cv.put(COL_PERSONAL_COVER_PATH, personalCoverPath.trim());
        } else {
            cv.putNull(COL_PERSONAL_COVER_PATH);
        }
        db.update(TABLE_FOLDERS, cv, COL_ID + "=?", new String[]{String.valueOf(folderId)});
    }

    // ---- Atomic restore transaction bridge (used by BackupHelper rollback) ----

    public synchronized void beginRestoreBatch() {
        getWritableDatabase().beginTransaction();
    }

    public synchronized void markRestoreBatchSuccessful() {
        getWritableDatabase().setTransactionSuccessful();
    }

    public synchronized void endRestoreBatch() {
        getWritableDatabase().endTransaction();
    }

    /** Deletes all rows without opening an inner transaction (caller owns the transaction). */
    public synchronized void clearAllDataInBatch() {
        SQLiteDatabase db = getWritableDatabase();
        db.delete(TABLE_COVERS, null, null);
        db.delete(TABLE_NOTES, null, null);
        db.delete(TABLE_BOOKMARKS, null, null);
        db.delete(TABLE_READING_SESSIONS, null, null);
        db.delete(TABLE_BOOKS, null, null);
        db.delete(TABLE_FOLDERS, null, null);
    }

    // ---- Folders (1.2.0) ----

    public synchronized List<FolderRecord> listFolders() {
        SQLiteDatabase db = getReadableDatabase();
        List<FolderRecord> result = new ArrayList<>();
        String sql = "SELECT f." + COL_ID + ", f." + COL_FOLDER_NAME + ", f." + COL_FOLDER_CREATED_AT
                + ", (SELECT COUNT(*) FROM " + TABLE_BOOKS + " b WHERE b." + COL_FOLDER_ID + " = f." + COL_ID
                + " AND b." + COL_DELETED_AT + "=0) AS cnt, f." + COL_PERSONAL_COVER_PATH + ", f." + COL_DELETED_AT
                + ", f." + COL_FOLDER_PARENT_ID
                + " FROM " + TABLE_FOLDERS + " f WHERE f." + COL_DELETED_AT + "=0"
                + " ORDER BY f." + COL_FOLDER_CREATED_AT + " DESC, f." + COL_ID + " DESC";
        try (Cursor c = db.rawQuery(sql, null)) {
            while (c.moveToNext()) {
                result.add(readFolderRow(c));
            }
        }
        return result;
    }

    /** 1.12.0: direct child folders of parentId (null = top-level folders). */
    public synchronized List<FolderRecord> listChildFolders(Long parentId) {
        SQLiteDatabase db = getReadableDatabase();
        List<FolderRecord> result = new ArrayList<>();
        String sql = "SELECT f." + COL_ID + ", f." + COL_FOLDER_NAME + ", f." + COL_FOLDER_CREATED_AT
                + ", (SELECT COUNT(*) FROM " + TABLE_BOOKS + " b WHERE b." + COL_FOLDER_ID + " = f." + COL_ID
                + " AND b." + COL_DELETED_AT + "=0) AS cnt, f." + COL_PERSONAL_COVER_PATH + ", f." + COL_DELETED_AT
                + ", f." + COL_FOLDER_PARENT_ID
                + " FROM " + TABLE_FOLDERS + " f WHERE f." + COL_DELETED_AT + "=0 AND "
                + (parentId == null ? "f." + COL_FOLDER_PARENT_ID + " IS NULL"
                : "f." + COL_FOLDER_PARENT_ID + " = ?")
                + " ORDER BY f." + COL_FOLDER_CREATED_AT + " DESC, f." + COL_ID + " DESC";
        String[] args = parentId == null ? null : new String[]{String.valueOf(parentId)};
        try (Cursor c = db.rawQuery(sql, args)) {
            while (c.moveToNext()) {
                result.add(readFolderRow(c));
            }
        }
        return result;
    }

    /** Root-to-folder path (inclusive). Returns empty when folder does not exist. */
    public synchronized List<FolderRecord> listFolderPath(long folderId) {
        List<FolderRecord> path = new ArrayList<>();
        long curId = folderId;
        for (int guard = 0; guard < 64 && curId > 0; guard++) {
            FolderRecord f = getFolderById(curId);
            if (f == null) break;
            path.add(0, f);
            if (f.parentId == null) break;
            curId = f.parentId;
        }
        return path;
    }

    private static FolderRecord readFolderRow(Cursor c) {
        Long parentId = c.isNull(6) ? null : c.getLong(6);
        return new FolderRecord(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3),
                c.isNull(4) ? null : c.getString(4), c.getLong(5), parentId);
    }

    public synchronized FolderRecord getFolderById(long id) {
        SQLiteDatabase db = getReadableDatabase();
        String sql = "SELECT f." + COL_ID + ", f." + COL_FOLDER_NAME + ", f." + COL_FOLDER_CREATED_AT
                + ", (SELECT COUNT(*) FROM " + TABLE_BOOKS + " b WHERE b." + COL_FOLDER_ID + " = f." + COL_ID
                + " AND b." + COL_DELETED_AT + "=0) AS cnt, f." + COL_PERSONAL_COVER_PATH + ", f." + COL_DELETED_AT
                + ", f." + COL_FOLDER_PARENT_ID
                + " FROM " + TABLE_FOLDERS + " f WHERE f." + COL_ID + " = ? AND f." + COL_DELETED_AT + "=0 LIMIT 1";
        try (Cursor c = db.rawQuery(sql, new String[]{String.valueOf(id)})) {
            if (c.moveToFirst()) {
                return readFolderRow(c);
            }
            return null;
        }
    }

    public synchronized boolean existsFolderByNameExcludingIdInParent(String name, long excludeId, Long parentId) {
        if (name == null) return false;
        String trimmed = name.trim();
        if (trimmed.isEmpty()) return false;
        SQLiteDatabase db = getReadableDatabase();
        String sql = "SELECT 1 FROM " + TABLE_FOLDERS + " WHERE TRIM(" + COL_FOLDER_NAME + ") = ? COLLATE NOCASE AND "
                + COL_ID + " != ? AND " + COL_DELETED_AT + "=0 AND "
                + (parentId == null ? COL_FOLDER_PARENT_ID + " IS NULL" : COL_FOLDER_PARENT_ID + " = ?")
                + " LIMIT 1";
        String[] args = parentId == null
                ? new String[]{trimmed, String.valueOf(excludeId)}
                : new String[]{trimmed, String.valueOf(excludeId), String.valueOf(parentId)};
        try (Cursor c = db.rawQuery(sql, args)) {
            return c.moveToFirst();
        }
    }

    public synchronized boolean existsFolderByNameExcludingId(String name, long excludeId) {
        if (name == null) return false;
        String trimmed = name.trim();
        if (trimmed.isEmpty()) return false;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT 1 FROM " + TABLE_FOLDERS + " WHERE TRIM(" + COL_FOLDER_NAME + ") = ? COLLATE NOCASE AND "
                        + COL_ID + " != ? AND " + COL_DELETED_AT + "=0 LIMIT 1",
                new String[]{trimmed, String.valueOf(excludeId)})) {
            return c.moveToFirst();
        }
    }

    public synchronized long createFolder(String name) {
        return createFolder(name, null);
    }

    /** 1.12.0: create a top-level folder (parentId == null) or a nested subfolder. */
    public synchronized long createFolder(String name, Long parentId) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_FOLDER_NAME, name.trim());
        cv.put(COL_FOLDER_CREATED_AT, System.currentTimeMillis());
        if (parentId != null) {
            cv.put(COL_FOLDER_PARENT_ID, parentId);
        } else {
            cv.putNull(COL_FOLDER_PARENT_ID);
        }
        return db.insert(TABLE_FOLDERS, null, cv);
    }

    public synchronized void updateFolderParent(long folderId, Long parentId) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        if (parentId != null) {
            cv.put(COL_FOLDER_PARENT_ID, parentId);
        } else {
            cv.putNull(COL_FOLDER_PARENT_ID);
        }
        db.update(TABLE_FOLDERS, cv, COL_ID + "=?", new String[]{String.valueOf(folderId)});
    }

    public synchronized FolderRecord findFolderByName(String name) {
        if (name == null || name.trim().isEmpty()) return null;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT " + COL_ID + "," + COL_FOLDER_NAME + "," + COL_FOLDER_CREATED_AT + "," + COL_FOLDER_PARENT_ID
                        + " FROM " + TABLE_FOLDERS + " WHERE TRIM(" + COL_FOLDER_NAME + ") = ? COLLATE NOCASE AND "
                        + COL_DELETED_AT + "=0 LIMIT 1",
                new String[]{name.trim()})) {
            if (c.moveToFirst()) {
                return new FolderRecord(c.getLong(0), c.getString(1), c.getLong(2), 0,
                        null, 0L, c.isNull(3) ? null : c.getLong(3));
            }
            return null;
        }
    }

    public synchronized void clearAllData() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(TABLE_COVERS, null, null);
            db.delete(TABLE_NOTES, null, null);
            db.delete(TABLE_BOOKMARKS, null, null);
            db.delete(TABLE_READING_SESSIONS, null, null);
            db.delete(TABLE_BOOKS, null, null);
            db.delete(TABLE_FOLDERS, null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized long insertNote(long bookId, int chapterIndex, String chapterTitle,
                                        int startOffset, int endOffset, String quoteText, String noteText) {
        return insertNote(bookId, chapterIndex, chapterTitle, startOffset, endOffset, quoteText, noteText, "", -1f);
    }

    /** 1.12.0 anchor-aware note insert. */
    public synchronized long insertNote(long bookId, int chapterIndex, String chapterTitle,
                                        int startOffset, int endOffset, String quoteText, String noteText,
                                        String anchorHash, float anchorPercent) {
        long now = System.currentTimeMillis();
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("book_id", bookId);
        cv.put("chapter_index", chapterIndex);
        cv.put("chapter_title", chapterTitle == null ? "" : chapterTitle);
        cv.put("start_offset", startOffset);
        cv.put("end_offset", endOffset);
        cv.put("quote_text", quoteText == null ? "" : quoteText);
        cv.put("note_text", noteText == null ? "" : noteText);
        cv.put("created_at", now);
        cv.put("updated_at", now);
        cv.put(COL_ANCHOR_HASH, anchorHash == null ? "" : anchorHash);
        cv.put(COL_ANCHOR_PERCENT, Float.isNaN(anchorPercent) ? -1f : Math.max(-1f, Math.min(1f, anchorPercent)));
        return db.insert(TABLE_NOTES, null, cv);
    }

    public synchronized void updateNote(long noteId, String noteText) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("note_text", noteText == null ? "" : noteText);
        cv.put("updated_at", System.currentTimeMillis());
        db.update(TABLE_NOTES, cv, COL_ID + "=?", new String[]{String.valueOf(noteId)});
    }

    public synchronized void updateNoteAnchor(long noteId, int chapterIndex, String chapterTitle,
                                               int startOffset, int endOffset, String anchorHash, float anchorPercent) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("chapter_index", Math.max(0, chapterIndex));
        cv.put("chapter_title", chapterTitle == null ? "" : chapterTitle);
        cv.put("start_offset", Math.max(0, startOffset));
        cv.put("end_offset", Math.max(startOffset, endOffset));
        cv.put(COL_ANCHOR_HASH, anchorHash == null ? "" : anchorHash);
        cv.put(COL_ANCHOR_PERCENT, Float.isNaN(anchorPercent) ? -1f : Math.max(-1f, Math.min(1f, anchorPercent)));
        db.update(TABLE_NOTES, cv, COL_ID + "=?", new String[]{String.valueOf(noteId)});
    }

    public synchronized void deleteNote(long noteId) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete(TABLE_NOTES, COL_ID + "=?", new String[]{String.valueOf(noteId)});
    }

    public synchronized List<BookNoteRecord> listNotes(long bookId) {
        List<BookNoteRecord> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, book_id, chapter_index, chapter_title, start_offset, end_offset, quote_text, note_text, created_at, updated_at, "
                        + COL_ANCHOR_HASH + ", " + COL_ANCHOR_PERCENT
                        + " FROM " + TABLE_NOTES + " WHERE book_id=? ORDER BY chapter_index ASC, start_offset ASC, id DESC",
                new String[]{String.valueOf(bookId)})) {
            while (c.moveToNext()) {
                out.add(readNoteRow(c));
            }
        }
        return out;
    }

    public synchronized List<BookNoteRecord> listNotesForChapter(long bookId, int chapterIndex) {
        List<BookNoteRecord> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, book_id, chapter_index, chapter_title, start_offset, end_offset, quote_text, note_text, created_at, updated_at, "
                        + COL_ANCHOR_HASH + ", " + COL_ANCHOR_PERCENT
                        + " FROM " + TABLE_NOTES + " WHERE book_id=? AND chapter_index=? ORDER BY start_offset ASC",
                new String[]{String.valueOf(bookId), String.valueOf(chapterIndex)})) {
            while (c.moveToNext()) {
                out.add(readNoteRow(c));
            }
        }
        return out;
    }

    private static BookNoteRecord readNoteRow(Cursor c) {
        return new BookNoteRecord(c.getLong(0), c.getLong(1), c.getInt(2), c.getString(3),
                c.getInt(4), c.getInt(5), c.getString(6), c.getString(7), c.getLong(8), c.getLong(9),
                c.isNull(10) ? "" : c.getString(10), c.getFloat(11));
    }

    public synchronized long insertBookmark(long bookId, int chapterIndex, String chapterTitle,
                                            int offset, String snippet) {
        int endOff = offset + (snippet == null ? 0 : snippet.length());
        return insertBookmark(bookId, chapterIndex, chapterTitle, offset, endOff, snippet);
    }

    public synchronized long insertBookmark(long bookId, int chapterIndex, String chapterTitle,
                                            int offset, int endOffset, String snippet) {
        return insertBookmark(bookId, chapterIndex, chapterTitle, offset, endOffset, snippet, "", -1f);
    }

    /** 1.12.0 anchor-aware bookmark insert. */
    public synchronized long insertBookmark(long bookId, int chapterIndex, String chapterTitle,
                                            int offset, int endOffset, String snippet,
                                            String anchorHash, float anchorPercent) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("book_id", bookId);
        cv.put("chapter_index", chapterIndex);
        cv.put("chapter_title", chapterTitle == null ? "" : chapterTitle);
        cv.put("offset", offset);
        cv.put("end_offset", Math.max(offset, endOffset));
        cv.put("snippet", snippet == null ? "" : snippet);
        cv.put("created_at", System.currentTimeMillis());
        cv.put(COL_ANCHOR_HASH, anchorHash == null ? "" : anchorHash);
        cv.put(COL_ANCHOR_PERCENT, Float.isNaN(anchorPercent) ? -1f : Math.max(-1f, Math.min(1f, anchorPercent)));
        return db.insert(TABLE_BOOKMARKS, null, cv);
    }

    public synchronized void updateBookmarkAnchor(long bookmarkId, int chapterIndex, String chapterTitle,
                                                  int offset, int endOffset, String snippet,
                                                  String anchorHash, float anchorPercent) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("chapter_index", Math.max(0, chapterIndex));
        cv.put("chapter_title", chapterTitle == null ? "" : chapterTitle);
        cv.put("offset", Math.max(0, offset));
        cv.put("end_offset", Math.max(offset, endOffset));
        cv.put("snippet", snippet == null ? "" : snippet);
        cv.put(COL_ANCHOR_HASH, anchorHash == null ? "" : anchorHash);
        cv.put(COL_ANCHOR_PERCENT, Float.isNaN(anchorPercent) ? -1f : Math.max(-1f, Math.min(1f, anchorPercent)));
        db.update(TABLE_BOOKMARKS, cv, COL_ID + "=?", new String[]{String.valueOf(bookmarkId)});
    }

    public synchronized void deleteBookmark(long bookmarkId) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete(TABLE_BOOKMARKS, COL_ID + "=?", new String[]{String.valueOf(bookmarkId)});
    }

    public synchronized BookBookmarkRecord findBookmarkAt(long bookId, int chapterIndex, int pageStart, int pageEnd) {
        return findBookmarkOverlapping(bookId, chapterIndex, pageStart, Math.max(pageStart + 1, pageEnd));
    }

    public synchronized BookBookmarkRecord findBookmarkOverlapping(long bookId, int chapterIndex, int startOffset, int endOffset) {
        int safeEnd = Math.max(startOffset + 1, endOffset);
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, book_id, chapter_index, chapter_title, offset, end_offset, snippet, created_at, "
                        + COL_ANCHOR_HASH + ", " + COL_ANCHOR_PERCENT
                        + " FROM " + TABLE_BOOKMARKS + " WHERE book_id=? AND chapter_index=? "
                        + "AND ((end_offset > ? AND offset < ?) OR (offset >= ? AND offset < ?)) LIMIT 1",
                new String[]{String.valueOf(bookId), String.valueOf(chapterIndex),
                        String.valueOf(startOffset), String.valueOf(safeEnd),
                        String.valueOf(startOffset), String.valueOf(safeEnd)})) {
            if (c.moveToFirst()) {
                return readBookmarkRow(c);
            }
        }
        return null;
    }

    public synchronized List<BookBookmarkRecord> listBookmarks(long bookId) {
        List<BookBookmarkRecord> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, book_id, chapter_index, chapter_title, offset, end_offset, snippet, created_at, "
                        + COL_ANCHOR_HASH + ", " + COL_ANCHOR_PERCENT
                        + " FROM " + TABLE_BOOKMARKS + " WHERE book_id=? ORDER BY chapter_index ASC, offset ASC",
                new String[]{String.valueOf(bookId)})) {
            while (c.moveToNext()) {
                out.add(readBookmarkRow(c));
            }
        }
        return out;
    }

    public synchronized List<BookBookmarkRecord> listBookmarksForChapter(long bookId, int chapterIndex) {
        List<BookBookmarkRecord> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, book_id, chapter_index, chapter_title, offset, end_offset, snippet, created_at, "
                        + COL_ANCHOR_HASH + ", " + COL_ANCHOR_PERCENT
                        + " FROM " + TABLE_BOOKMARKS + " WHERE book_id=? AND chapter_index=? ORDER BY offset ASC",
                new String[]{String.valueOf(bookId), String.valueOf(chapterIndex)})) {
            while (c.moveToNext()) {
                out.add(readBookmarkRow(c));
            }
        }
        return out;
    }

    private static BookBookmarkRecord readBookmarkRow(Cursor c) {
        int off = c.getInt(4);
        int endOff = c.getInt(5);
        String snippet = c.getString(6);
        if (endOff <= off && snippet != null) {
            endOff = off + snippet.length();
        }
        String hash = c.getColumnCount() > 8 && !c.isNull(8) ? c.getString(8) : "";
        float pct = c.getColumnCount() > 9 ? c.getFloat(9) : -1f;
        return new BookBookmarkRecord(c.getLong(0), c.getLong(1), c.getInt(2), c.getString(3),
                off, endOff, snippet, c.getLong(7), hash, pct);
    }

    public synchronized void renameFolder(long id, String newName) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_FOLDER_NAME, newName.trim());
        db.update(TABLE_FOLDERS, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    /** Deletes folder and moves its books/subfolders to parent (root when top-level). */
    public synchronized void deleteFolder(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            FolderRecord folder = getFolderById(id);
            Long parentId = folder == null ? null : folder.parentId;
            ContentValues cv = new ContentValues();
            if (parentId != null) {
                cv.put(COL_FOLDER_ID, parentId);
            } else {
                cv.putNull(COL_FOLDER_ID);
            }
            db.update(TABLE_BOOKS, cv, COL_FOLDER_ID + "=?", new String[]{String.valueOf(id)});
            ContentValues child = new ContentValues();
            if (parentId != null) {
                child.put(COL_FOLDER_PARENT_ID, parentId);
            } else {
                child.putNull(COL_FOLDER_PARENT_ID);
            }
            db.update(TABLE_FOLDERS, child, COL_FOLDER_PARENT_ID + "=?", new String[]{String.valueOf(id)});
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

    // ---- Reading sessions (1.8.0) ----

    public synchronized long insertReadingSession(long bookId, long startAt, long endAt, long durationMs,
                                                  int pagesRead, int charsRead, int hourOfDay, String dateKey) {
        return insertReadingSession(bookId, startAt, endAt, durationMs, pagesRead, charsRead, hourOfDay,
                dateKey, ReadingSessionRecord.SOURCE_FOREGROUND);
    }

    public synchronized long insertReadingSession(long bookId, long startAt, long endAt, long durationMs,
                                                  int pagesRead, int charsRead, int hourOfDay, String dateKey,
                                                  String source) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("book_id", bookId);
        cv.put("start_at", Math.max(0L, startAt));
        cv.put("end_at", Math.max(0L, endAt));
        cv.put("duration_ms", Math.max(0L, durationMs));
        cv.put("pages_read", Math.max(0, pagesRead));
        cv.put("chars_read", Math.max(0, charsRead));
        cv.put("hour_of_day", Math.max(0, Math.min(23, hourOfDay)));
        cv.put("date_key", dateKey == null ? "" : dateKey);
        cv.put("session_source", ReadingSessionRecord.SOURCE_TTS.equals(source)
                ? ReadingSessionRecord.SOURCE_TTS : ReadingSessionRecord.SOURCE_FOREGROUND);
        return db.insert(TABLE_READING_SESSIONS, null, cv);
    }

    public synchronized List<ReadingSessionRecord> listReadingSessions() {
        List<ReadingSessionRecord> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, book_id, start_at, end_at, duration_ms, pages_read, chars_read, hour_of_day, date_key, session_source "
                        + "FROM " + TABLE_READING_SESSIONS + " ORDER BY start_at ASC, id ASC", null)) {
            while (c.moveToNext()) {
                out.add(new ReadingSessionRecord(
                        c.getLong(0),
                        c.getLong(1),
                        c.getLong(2),
                        c.getLong(3),
                        c.getLong(4),
                        c.getInt(5),
                        c.getInt(6),
                        c.getInt(7),
                        c.getString(8),
                        c.getString(9)));
            }
        }
        return out;
    }

    private static BookRecord fromCursor(Cursor c) {
        int origCoverIdx = c.getColumnIndex(COL_ORIGINAL_COVER_PATH);
        int folderIdx = c.getColumnIndex(COL_FOLDER_ID);
        int personalIdx = c.getColumnIndex(COL_PERSONAL_COVER_PATH);
        int statusIdx = c.getColumnIndex(COL_READING_STATUS);
        int percentIdx = c.getColumnIndex(COL_PROGRESS_PERCENT);
        int deletedIdx = c.getColumnIndex(COL_DELETED_AT);
        int txtRuleIdx = c.getColumnIndex(COL_TXT_SPLIT_RULE);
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
                        ? null : c.getLong(folderIdx),
                (personalIdx < 0 || c.isNull(personalIdx)) ? null : c.getString(personalIdx),
                statusIdx < 0 ? STATUS_UNREAD : c.getString(statusIdx),
                percentIdx < 0 ? 0f : c.getFloat(percentIdx),
                deletedIdx < 0 ? 0L : c.getLong(deletedIdx),
                (txtRuleIdx < 0 || c.isNull(txtRuleIdx)) ? "" : c.getString(txtRuleIdx)
        );
    }
}
