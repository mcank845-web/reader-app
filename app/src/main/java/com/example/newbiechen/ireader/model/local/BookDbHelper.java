package com.example.newbiechen.ireader.model.local;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/**
 * 本地书架数据库（原 greendao 的替身，Gradle 8 下 greendao-gradle-plugin 3.3.0
 * 无法运行，故改为手写 SQLite；表结构按原 greendao schema 手工还原）。
 *
 * 表：
 *  coll_book    书架上的书（_id = 书唯一 id，本地书籍为文件 md5）
 *  book_chapter 章节（本地 txt 分章结果 + 链接）
 *  book_record  阅读进度（bookId → chapter / pagePos）
 *  download_task 下载任务（在线下载，阶段 1 移除后此表保留但不再写入）
 */
public class BookDbHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "IReader_DB";
    private static final int DB_VERSION = 2;

    private static volatile BookDbHelper sInstance;

    public static BookDbHelper getInstance(Context context) {
        if (sInstance == null) {
            synchronized (BookDbHelper.class) {
                if (sInstance == null) {
                    sInstance = new BookDbHelper(context.getApplicationContext());
                }
            }
        }
        return sInstance;
    }

    private BookDbHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS coll_book ("
                + "_id TEXT PRIMARY KEY,"
                + "title TEXT,"
                + "author TEXT,"
                + "short_intro TEXT,"
                + "cover TEXT,"
                + "has_cp INTEGER,"
                + "last_read TEXT,"
                + "chapters_count INTEGER,"
                + "last_chapter TEXT,"
                + "is_local INTEGER,"
                + "is_update INTEGER,"
                + "cover_image TEXT);");
        db.execSQL("CREATE TABLE IF NOT EXISTS book_chapter ("
                + "id TEXT PRIMARY KEY,"
                + "book_id TEXT,"
                + "title TEXT,"
                + "link TEXT,"
                + "unreadble INTEGER,"
                + "start INTEGER,"
                + "end INTEGER,"
                + "task_name TEXT);");
        db.execSQL("CREATE INDEX IF NOT EXISTS index_book_chapter_book_id ON book_chapter(book_id);");
        db.execSQL("CREATE TABLE IF NOT EXISTS book_record ("
                + "book_id TEXT PRIMARY KEY,"
                + "chapter INTEGER,"
                + "page_pos INTEGER);");
        db.execSQL("CREATE TABLE IF NOT EXISTS download_task ("
                + "task_name TEXT PRIMARY KEY,"
                + "book_id TEXT,"
                + "current_chapter INTEGER,"
                + "last_chapter INTEGER,"
                + "size INTEGER,"
                + "status INTEGER);");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // v2：coll_book 加 cover_image 列（老用户库补列）
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE coll_book ADD COLUMN cover_image TEXT;");
        }
    }
}
