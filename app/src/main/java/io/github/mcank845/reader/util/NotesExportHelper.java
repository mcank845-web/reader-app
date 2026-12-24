package io.github.mcank845.reader.util;

import android.content.Context;
import android.net.Uri;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import io.github.mcank845.reader.data.BookBookmarkRecord;
import io.github.mcank845.reader.data.BookNoteRecord;
import io.github.mcank845.reader.data.BookRecord;

/**
 * Exports a book's notes and bookmarks to Markdown (.md) or plain text (.txt).
 */
public final class NotesExportHelper {
    private NotesExportHelper() {
    }

    public static String formatMarkdown(BookRecord book, List<BookNoteRecord> notes, List<BookBookmarkRecord> bookmarks) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        StringBuilder sb = new StringBuilder();
        sb.append("# 《").append(book.title).append("》笔记与书签\n\n");
        if (book.author != null && !book.author.isEmpty()) {
            sb.append("作者：").append(book.author).append("\n\n");
        }
        sb.append("## 阅读笔记（").append(notes.size()).append("）\n\n");
        if (notes.isEmpty()) {
            sb.append("_暂无笔记_\n\n");
        } else {
            for (BookNoteRecord n : notes) {
                sb.append("### ").append(n.chapterTitle.isEmpty() ? ("第 " + (n.chapterIndex + 1) + " 章") : n.chapterTitle).append("\n");
                if (!n.quoteText.isEmpty()) {
                    sb.append("> ").append(n.quoteText.replace("\n", "\n> ")).append("\n\n");
                }
                if (!n.noteText.isEmpty()) {
                    sb.append(n.noteText).append("\n\n");
                }
                sb.append("记录时间：").append(sdf.format(new Date(n.createdAt))).append("\n\n---\n\n");
            }
        }
        sb.append("## 书签（").append(bookmarks.size()).append("）\n\n");
        if (bookmarks.isEmpty()) {
            sb.append("_暂无书签_\n");
        } else {
            for (BookBookmarkRecord b : bookmarks) {
                sb.append("- **")
                        .append(b.chapterTitle.isEmpty() ? ("第 " + (b.chapterIndex + 1) + " 章") : b.chapterTitle)
                        .append("**（").append(sdf.format(new Date(b.createdAt))).append("）：")
                        .append(b.snippet).append("\n");
            }
        }
        return sb.toString();
    }

    public static String formatPlainText(BookRecord book, List<BookNoteRecord> notes, List<BookBookmarkRecord> bookmarks) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        StringBuilder sb = new StringBuilder();
        sb.append("《").append(book.title).append("》笔记与书签\n");
        sb.append("========================================\n\n");
        sb.append("【阅读笔记（").append(notes.size()).append("）】\n\n");
        if (notes.isEmpty()) {
            sb.append("暂无笔记\n\n");
        } else {
            for (BookNoteRecord n : notes) {
                sb.append("[").append(n.chapterTitle.isEmpty() ? ("第 " + (n.chapterIndex + 1) + " 章") : n.chapterTitle).append("] ");
                sb.append(sdf.format(new Date(n.createdAt))).append("\n");
                if (!n.quoteText.isEmpty()) {
                    sb.append("摘录：").append(n.quoteText).append("\n");
                }
                if (!n.noteText.isEmpty()) {
                    sb.append("批注：").append(n.noteText).append("\n");
                }
                sb.append("\n");
            }
        }
        sb.append("【书签（").append(bookmarks.size()).append("）】\n\n");
        if (bookmarks.isEmpty()) {
            sb.append("暂无书签\n");
        } else {
            for (BookBookmarkRecord b : bookmarks) {
                sb.append("- ").append(b.chapterTitle.isEmpty() ? ("第 " + (b.chapterIndex + 1) + " 章") : b.chapterTitle)
                        .append("（").append(sdf.format(new Date(b.createdAt))).append("）: ")
                        .append(b.snippet).append("\n");
            }
        }
        return sb.toString();
    }

    public static void writeToUri(Context ctx, Uri uri, String content) throws Exception {
        try (OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
            if (os == null) throw new IllegalStateException("无法写入目标文件");
            os.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
