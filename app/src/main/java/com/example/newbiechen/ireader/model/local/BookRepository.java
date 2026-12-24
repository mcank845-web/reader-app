package com.example.newbiechen.ireader.model.local;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import com.example.newbiechen.ireader.model.bean.BookChapterBean;
import com.example.newbiechen.ireader.model.bean.BookRecordBean;
import com.example.newbiechen.ireader.model.bean.CollBookBean;
import com.example.newbiechen.ireader.model.bean.ChapterInfoBean;
import com.example.newbiechen.ireader.utils.BookManager;
import com.example.newbiechen.ireader.utils.FileUtils;
import com.example.newbiechen.ireader.utils.IOUtils;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.core.SingleEmitter;
import io.reactivex.rxjava3.core.SingleOnSubscribe;

/**
 * 书籍数据仓库（书架 / 章节 / 阅读记录）。
 * 原实现基于 greendao（代码生成在 Gradle 8 下不可用），改为手写 SQLite，
 * 表结构见 {@link BookDbHelper}。接口与原版保持一致。
 */

public class BookRepository {
    private static final String TAG = "BookRepository";
    private static volatile BookRepository sInstance;
    private final SQLiteDatabase mDb;

    private BookRepository() {
        mDb = BookDbHelper.getInstance(com.example.newbiechen.ireader.App.getContext())
                .getWritableDatabase();
    }

    public static BookRepository getInstance() {
        if (sInstance == null) {
            synchronized (BookRepository.class) {
                if (sInstance == null) {
                    sInstance = new BookRepository();
                }
            }
        }
        return sInstance;
    }

    /*************************************save*******************************************/
    /** 存储已收藏书籍（可带章节） */
    public void saveCollBookWithAsync(CollBookBean bean) {
        saveCollBook(bean);
    }

    public void saveCollBooksWithAsync(List<CollBookBean> beans) {
        mDb.beginTransaction();
        try {
            for (CollBookBean bean : beans) {
                saveCollBook(bean);
            }
            mDb.setTransactionSuccessful();
        } finally {
            mDb.endTransaction();
        }
    }

    public void saveCollBook(CollBookBean bean) {
        if (bean.getBookChapters() != null) {
            saveBookChapters(bean.getBookChapters());
        }
        ContentValues values = toCollBookValues(bean);
        mDb.insertWithOnConflict("coll_book", null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void saveCollBooks(List<CollBookBean> beans) {
        mDb.beginTransaction();
        try {
            for (CollBookBean bean : beans) {
                saveCollBook(bean);
            }
            mDb.setTransactionSuccessful();
        } finally {
            mDb.endTransaction();
        }
    }

    /** 存储章节列表 */
    public void saveBookChaptersWithAsync(List<BookChapterBean> beans) {
        saveBookChapters(beans);
    }

    private void saveBookChapters(List<BookChapterBean> beans) {
        if (beans == null || beans.isEmpty()) return;
        mDb.beginTransaction();
        try {
            for (BookChapterBean bean : beans) {
                ContentValues values = new ContentValues();
                values.put("id", bean.getId());
                values.put("book_id", bean.getBookId());
                values.put("title", bean.getTitle());
                values.put("link", bean.getLink());
                values.put("unreadble", bean.isUnreadble() ? 1 : 0);
                values.put("start", bean.getStart());
                values.put("end", bean.getEnd());
                values.put("task_name", bean.getTaskName());
                mDb.insertWithOnConflict("book_chapter", null, values,
                        SQLiteDatabase.CONFLICT_REPLACE);
            }
            mDb.setTransactionSuccessful();
        } finally {
            mDb.endTransaction();
        }
    }

    /**
     * 存储章节内容到本地文件（章节正文缓存）
     */
    public void saveChapterInfo(String folderName, String fileName, String content) {
        File file = BookManager.getBookFile(folderName, fileName);
        Writer writer = null;
        try {
            writer = new BufferedWriter(new FileWriter(file));
            writer.write(content);
            writer.flush();
        } catch (IOException e) {
            e.printStackTrace();
            IOUtils.close(writer);
        }
    }

    public void saveBookRecord(BookRecordBean bean) {
        ContentValues values = new ContentValues();
        values.put("book_id", bean.getBookId());
        values.put("chapter", bean.getChapter());
        values.put("page_pos", bean.getPagePos());
        mDb.insertWithOnConflict("book_record", null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    /*****************************get************************************************/
    public CollBookBean getCollBook(String bookId) {
        Cursor cursor = mDb.query("coll_book", null, "_id=?", new String[]{bookId}, null, null, null);
        try {
            if (cursor != null && cursor.moveToFirst()) {
                return readCollBook(cursor);
            }
        } finally {
            if (cursor != null) cursor.close();
        }
        return null;
    }

    public List<CollBookBean> getCollBooks() {
        List<CollBookBean> list = new ArrayList<>();
        Cursor cursor = mDb.query("coll_book", null, null, null, null, null,
                "last_read DESC");
        try {
            while (cursor != null && cursor.moveToNext()) {
                list.add(readCollBook(cursor));
            }
        } finally {
            if (cursor != null) cursor.close();
        }
        return list;
    }

    public Single<List<BookChapterBean>> getBookChaptersInRx(String bookId) {
        return Single.create(new SingleOnSubscribe<List<BookChapterBean>>() {
            @Override
            public void subscribe(SingleEmitter<List<BookChapterBean>> e) throws Exception {
                e.onSuccess(getBookChapters(bookId));
            }
        });
    }

    /** 获取某本书的章节列表（同步） */
    public List<BookChapterBean> getBookChapters(String bookId) {
        List<BookChapterBean> list = new ArrayList<>();
        Cursor cursor = mDb.query("book_chapter", null, "book_id=?", new String[]{bookId},
                null, null, "start ASC");
        try {
            while (cursor != null && cursor.moveToNext()) {
                list.add(readBookChapter(cursor));
            }
        } finally {
            if (cursor != null) cursor.close();
        }
        return list;
    }

    public BookRecordBean getBookRecord(String bookId) {
        Cursor cursor = mDb.query("book_record", null, "book_id=?", new String[]{bookId},
                null, null, null);
        try {
            if (cursor != null && cursor.moveToFirst()) {
                BookRecordBean bean = new BookRecordBean();
                bean.setBookId(cursor.getString(0));
                bean.setChapter(cursor.getInt(1));
                bean.setPagePos(cursor.getInt(2));
                return bean;
            }
        } finally {
            if (cursor != null) cursor.close();
        }
        return null;
    }

    public ChapterInfoBean getChapterInfoBean(String folderName, String fileName) {
        File file = new File(com.example.newbiechen.ireader.utils.Constant.BOOK_CACHE_PATH
                + folderName + File.separator + fileName + FileUtils.SUFFIX_NB);
        if (!file.exists()) return null;
        Reader reader = null;
        String str = null;
        StringBuilder sb = new StringBuilder();
        try {
            reader = new FileReader(file);
            BufferedReader br = new BufferedReader(reader);
            while ((str = br.readLine()) != null) {
                sb.append(str);
            }
        } catch (FileNotFoundException e) {
            e.printStackTrace();
        } catch (IOException e) {
            e.printStackTrace();
        } finally {
            IOUtils.close(reader);
        }
        ChapterInfoBean bean = new ChapterInfoBean();
        bean.setTitle(fileName);
        bean.setBody(sb.toString());
        return bean;
    }

    /************************************************************/
    public Single<Void> deleteCollBookInRx(final CollBookBean bean) {
        return Single.create(new SingleOnSubscribe<Void>() {
            @Override
            public void subscribe(SingleEmitter<Void> e) throws Exception {
                deleteCollBook(bean);
                e.onSuccess(null);
            }
        });
    }

    public void deleteCollBook(CollBookBean collBook) {
        if (collBook == null) return;
        deleteBook(collBook.get_id());
        deleteBookRecord(collBook.get_id());
        deleteBookChapter(collBook.get_id());
        mDb.delete("coll_book", "_id=?", new String[]{collBook.get_id()});
    }

    /** 删除书籍文件目录 */
    public void deleteBook(String bookId) {
        FileUtils.deleteFile(com.example.newbiechen.ireader.utils.Constant.BOOK_CACHE_PATH + bookId);
    }

    public void deleteBookRecord(String id) {
        mDb.delete("book_record", "book_id=?", new String[]{id});
    }

    public void deleteBookChapter(String bookId) {
        mDb.delete("book_chapter", "book_id=?", new String[]{bookId});
    }

    /************************************************************/
    private ContentValues toCollBookValues(CollBookBean bean) {
        ContentValues values = new ContentValues();
        values.put("_id", bean.get_id());
        values.put("title", bean.getTitle());
        values.put("author", bean.getAuthor());
        values.put("short_intro", bean.getShortIntro());
        values.put("cover", bean.getCover());
        values.put("has_cp", bean.isHasCp() ? 1 : 0);
        values.put("last_read", bean.getLastRead());
        values.put("chapters_count", bean.getChaptersCount());
        values.put("last_chapter", bean.getLastChapter());
        values.put("is_local", bean.isLocal() ? 1 : 0);
        values.put("is_update", bean.isUpdate() ? 1 : 0);
        values.put("cover_image", bean.getCoverImage());
        return values;
    }

    private CollBookBean readCollBook(Cursor cursor) {
        CollBookBean bean = new CollBookBean();
        bean.set_id(cursor.getString(cursor.getColumnIndexOrThrow("_id")));
        bean.setTitle(cursor.getString(cursor.getColumnIndexOrThrow("title")));
        bean.setAuthor(cursor.getString(cursor.getColumnIndexOrThrow("author")));
        bean.setShortIntro(cursor.getString(cursor.getColumnIndexOrThrow("short_intro")));
        bean.setCover(cursor.getString(cursor.getColumnIndexOrThrow("cover")));
        bean.setHasCp(cursor.getInt(cursor.getColumnIndexOrThrow("has_cp")) != 0);
        bean.setLastRead(cursor.getString(cursor.getColumnIndexOrThrow("last_read")));
        bean.setChaptersCount(cursor.getInt(cursor.getColumnIndexOrThrow("chapters_count")));
        bean.setLastChapter(cursor.getString(cursor.getColumnIndexOrThrow("last_chapter")));
        bean.setLocal(cursor.getInt(cursor.getColumnIndexOrThrow("is_local")) != 0);
        bean.setUpdate(cursor.getInt(cursor.getColumnIndexOrThrow("is_update")) != 0);
        int imgIdx = cursor.getColumnIndex("cover_image");
        if (imgIdx >= 0) {
            bean.setCoverImage(cursor.getString(imgIdx));
        }
        return bean;
    }

    private BookChapterBean readBookChapter(Cursor cursor) {
        BookChapterBean bean = new BookChapterBean();
        bean.setId(cursor.getString(cursor.getColumnIndexOrThrow("id")));
        bean.setBookId(cursor.getString(cursor.getColumnIndexOrThrow("book_id")));
        bean.setTitle(cursor.getString(cursor.getColumnIndexOrThrow("title")));
        bean.setLink(cursor.getString(cursor.getColumnIndexOrThrow("link")));
        bean.setUnreadble(cursor.getInt(cursor.getColumnIndexOrThrow("unreadble")) != 0);
        bean.setStart(cursor.getLong(cursor.getColumnIndexOrThrow("start")));
        bean.setEnd(cursor.getLong(cursor.getColumnIndexOrThrow("end")));
        bean.setTaskName(cursor.getString(cursor.getColumnIndexOrThrow("task_name")));
        return bean;
    }
}
