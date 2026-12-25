package io.github.mcank845.reader.util;

import android.content.Context;
import android.content.res.Resources;

import java.io.Closeable;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

import io.github.mcank845.epubkit.EpubBook;
import io.github.mcank845.epubkit.EpubKit;
import io.github.mcank845.reader.data.BookRecord;

/**
 * 1.11.0 Lazily provides plain chapter text for note/bookmark export context.
 *
 * TXT uses the same TxtEngine offsets stored in notes; EPUB uses EpubChapterRenderer (the
 * exact renderer that produced the offsets when notes were created), never raw getChapterText.
 * PDF has no character-offset model, so it simply returns null and exports keep legacy output.
 * Not thread-safe: call from a single background export thread and close() afterwards.
 */
public final class BookChapterTextProvider implements Closeable {
    private final Context appContext;
    private final BookRecord book;
    private final String format;
    private final Map<Integer, String> cache = new HashMap<>();
    private TxtEngine.Index txtIndex;
    private boolean txtIndexTried = false;
    private EpubBook epubBook;
    private boolean epubOpenTried = false;

    private BookChapterTextProvider(Context context, BookRecord book) {
        this.appContext = context.getApplicationContext();
        this.book = book;
        this.format = BookRouter.normalizeFormat(book.format, book.filePath);
    }

    public static BookChapterTextProvider open(Context context, BookRecord book) {
        return new BookChapterTextProvider(context, book);
    }

    /** Returns plain chapter text, or null when unavailable (PDF / missing file / error). */
    public String getChapterText(int chapterIndex) {
        if (chapterIndex < 0) return null;
        if (cache.containsKey(chapterIndex)) return cache.get(chapterIndex);
        String result = null;
        try {
            if ("txt".equals(format)) {
                result = readTxt(chapterIndex);
            } else if ("epub".equals(format)) {
                result = readEpub(chapterIndex);
            }
        } catch (Throwable ignored) {
            result = null;
        }
        cache.put(chapterIndex, result);
        return result;
    }

    private String readTxt(int chapterIndex) throws Exception {
        if (book.filePath == null || book.filePath.isEmpty()) return null;
        if (!txtIndexTried) {
            txtIndexTried = true;
            File file = new File(book.filePath);
            if (file.isFile()) {
                txtIndex = TxtEngine.indexFile(file);
            }
        }
        if (txtIndex == null || chapterIndex >= txtIndex.chapters.size()) return null;
        String text = TxtEngine.readChapter(txtIndex, chapterIndex);
        return text == null ? null : text;
    }

    private String readEpub(int chapterIndex) throws Exception {
        if (book.filePath == null || book.filePath.isEmpty()) return null;
        if (!epubOpenTried) {
            epubOpenTried = true;
            File file = new File(book.filePath);
            if (file.isFile()) {
                epubBook = EpubKit.open(file);
            }
        }
        if (epubBook == null || chapterIndex >= epubBook.getChapterCount()) return null;
        Resources res = appContext.getResources();
        EpubChapterRenderer.RenderedChapter rc =
                EpubChapterRenderer.render(epubBook, chapterIndex, res, 600, 800);
        return rc == null || rc.text == null ? null : rc.text.toString();
    }

    @Override
    public void close() {
        try {
            if (epubBook != null) epubBook.close();
        } catch (Throwable ignored) {
        }
        epubBook = null;
        txtIndex = null;
        cache.clear();
    }
}