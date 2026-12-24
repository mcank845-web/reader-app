package io.github.mcank845.reader.util;

import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import java.io.File;
import java.util.Locale;

import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.ui.EpubReadActivity;
import io.github.mcank845.reader.ui.PdfReadActivity;
import io.github.mcank845.reader.ui.TxtReadActivity;

/**
 * Single authoritative format router used by both bookshelf clicks and import flow.
 */
public final class BookRouter {
    public static final String EXTRA_BOOK_ID = "extra_book_id";

    private BookRouter() {
    }

    public static String normalizeFormat(String format, String fileNameOrPath) {
        if (format != null) {
            String f = format.trim().toLowerCase(Locale.ROOT);
            if ("txt".equals(f) || "epub".equals(f) || "pdf".equals(f)) {
                return f;
            }
        }
        if (fileNameOrPath != null) {
            String lower = fileNameOrPath.trim().toLowerCase(Locale.ROOT);
            if (lower.endsWith(".epub")) return "epub";
            if (lower.endsWith(".pdf")) return "pdf";
            if (lower.endsWith(".txt")) return "txt";
        }
        return "";
    }

    public static void open(Context context, BookRecord book) {
        if (book == null) {
            return;
        }
        File file = new File(book.filePath);
        if (!file.exists() || !file.isFile()) {
            Toast.makeText(context, "书籍文件不存在，请重新导入", Toast.LENGTH_SHORT).show();
            return;
        }
        String fmt = normalizeFormat(book.format, book.filePath);
        Intent intent;
        switch (fmt) {
            case "txt":
                intent = new Intent(context, TxtReadActivity.class);
                break;
            case "epub":
                intent = new Intent(context, EpubReadActivity.class);
                break;
            case "pdf":
                intent = new Intent(context, PdfReadActivity.class);
                break;
            default:
                Toast.makeText(context, "不支持的文件格式：" + fmt, Toast.LENGTH_SHORT).show();
                return;
        }
        intent.putExtra(EXTRA_BOOK_ID, book.id);
        context.startActivity(intent);
    }
}
