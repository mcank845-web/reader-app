package io.github.mcank845.reader.util;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.UUID;

import io.github.mcank845.epubkit.BookInfo;
import io.github.mcank845.epubkit.EpubBook;
import io.github.mcank845.epubkit.EpubKit;
import io.github.mcank845.epubkit.EpubKitException;
import io.github.mcank845.pdfkit.PdfBook;
import io.github.mcank845.pdfkit.PdfKit;
import io.github.mcank845.pdfkit.PdfKitException;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookRecord;

/**
 * Copies SAF URIs into app-private book_cache/<id>/ with SHA-256 deduplication.
 * Never logs book titles, full URIs, or content.
 */
public final class BookImporter {
    private static final String TAG = "BookImporter";

    public static final class ImportResult {
        public final boolean ok;
        public final boolean duplicate;
        public final BookRecord book;
        public final String error;

        private ImportResult(boolean ok, boolean duplicate, BookRecord book, String error) {
            this.ok = ok;
            this.duplicate = duplicate;
            this.book = book;
            this.error = error;
        }

        static ImportResult success(BookRecord book) {
            return new ImportResult(true, false, book, null);
        }

        static ImportResult duplicateOf(BookRecord existing) {
            return new ImportResult(false, true, existing, null);
        }

        static ImportResult fail(String message) {
            return new ImportResult(false, false, null, message);
        }
    }

    private BookImporter() {
    }

    public static ImportResult importUri(Context context, Uri uri) {
        if (uri == null) {
            return ImportResult.fail("无效的文件选择");
        }

        // Persist read permission (best effort; some providers may not grant persistable).
        try {
            int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
            context.getContentResolver().takePersistableUriPermission(uri, flags);
        } catch (Throwable ignored) {
        }

        ContentResolver resolver = context.getContentResolver();
        String displayName = queryDisplayName(resolver, uri);
        String mimeType = resolver.getType(uri);
        String format = detectFormat(displayName, mimeType);
        if (format.isEmpty()) {
            return ImportResult.fail("仅支持 TXT / EPUB / PDF 文件");
        }

        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                return ImportResult.fail("无法读取所选文件");
            }
            return importStream(context, in, format, displayName, uri.toString());
        } catch (SecurityException se) {
            return ImportResult.fail("没有读取该文件的权限，请重新选择文件");
        } catch (java.io.FileNotFoundException fe) {
            return ImportResult.fail("文件不存在或已被移除");
        } catch (Throwable t) {
            Log.w(TAG, "copy failed: " + t.getClass().getSimpleName());
            return ImportResult.fail("复制文件失败");
        }
    }

    /** Returns null when the URI can be opened by this process (content:// or file://). */
    public static String checkReadableUri(Context context, Uri uri) {
        if (uri == null) return "无效的文件链接";
        String scheme = uri.getScheme();
        if (scheme == null) return "无效的文件链接";
        String lower = scheme.toLowerCase(Locale.ROOT);
        if (!"content".equals(lower) && !"file".equals(lower)) {
            return "仅支持 content:// 或 file:// 文件链接";
        }
        if ("file".equals(lower)) {
            String path = uri.getPath();
            if (path == null || path.isEmpty()) return "文件路径无效";
            File f = new File(path);
            if (!f.exists() || !f.isFile()) return "文件不存在或已被移除";
            if (!f.canRead()) return "没有读取该文件的权限";
        }
        return null;
    }

    /**
     * Imports a local file (e.g. from Tomato download directory) using the same
     * private copy, SHA-256 deduplication, and validation pipeline as SAF imports.
     */
    public static ImportResult importFile(Context context, File sourceFile, String displayName) {
        if (sourceFile == null || !sourceFile.exists() || !sourceFile.isFile()) {
            return ImportResult.fail("文件不存在");
        }
        String name = (displayName == null || displayName.isEmpty()) ? sourceFile.getName() : displayName;
        String format = detectFormat(name, null);
        if (format.isEmpty()) {
            return ImportResult.fail("仅支持 TXT / EPUB / PDF 文件");
        }
        if (!sourceFile.canRead()) {
            return ImportResult.fail("没有读取该文件的权限");
        }
        try (InputStream in = new FileInputStream(sourceFile)) {
            return importStream(context, in, format, name, sourceFile.toURI().toString());
        } catch (Throwable t) {
            Log.w(TAG, "importFile failed: " + t.getClass().getSimpleName());
            return ImportResult.fail("读取文件失败");
        }
    }

    private static ImportResult importStream(
            Context context,
            InputStream in,
            String format,
            String displayName,
            String sourceUri
    ) {
        String dirId = UUID.randomUUID().toString();
        File bookDir = new File(new File(context.getFilesDir(), "book_cache"), dirId);
        if (!bookDir.exists() && !bookDir.mkdirs()) {
            return ImportResult.fail("无法创建私有书籍缓存目录");
        }

        File targetFile = new File(bookDir, "book." + format);
        String sha256;
        long totalBytes = 0;

        try (OutputStream out = new FileOutputStream(targetFile)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                md.update(buf, 0, n);
                totalBytes += n;
            }
            sha256 = toHex(md.digest());
        } catch (Throwable t) {
            deleteDir(bookDir);
            Log.w(TAG, "copy failed: " + t.getClass().getSimpleName());
            return ImportResult.fail("复制文件失败");
        }

        if (totalBytes == 0) {
            deleteDir(bookDir);
            return ImportResult.fail("文件内容为空");
        }

        BookDatabaseHelper db = BookDatabaseHelper.getInstance(context);
        BookRecord existing = db.findBySha256(sha256);
        if (existing != null) {
            deleteDir(bookDir);
            return ImportResult.duplicateOf(existing);
        }

        String title = stripExtension(displayName);
        if (title.isEmpty()) {
            title = "未命名书籍";
        }
        String author = "";
        String coverPath = null;
        String progressLabel = "未读";

        if ("epub".equals(format)) {
            try (EpubBook epub = EpubKit.open(targetFile)) {
                BookInfo info = epub.getInfo();
                if (info.getTitle() != null && !info.getTitle().trim().isEmpty()) {
                    title = info.getTitle().trim();
                }
                if (info.getAuthor() != null && !info.getAuthor().trim().isEmpty()) {
                    author = info.getAuthor().trim();
                }
                byte[] coverBytes = epub.getCover();
                if (coverBytes != null && coverBytes.length > 0) {
                    File coverFile = new File(bookDir, "cover.img");
                    try (FileOutputStream fos = new FileOutputStream(coverFile)) {
                        fos.write(coverBytes);
                        coverPath = coverFile.getAbsolutePath();
                    } catch (Throwable ignored) {
                        coverPath = null;
                    }
                }
            } catch (EpubKitException e) {
                deleteDir(bookDir);
                Log.w(TAG, "epub validation failed: " + e.code);
                return ImportResult.fail(mapEpubError(e.code));
            } catch (Throwable t) {
                deleteDir(bookDir);
                return ImportResult.fail("EPUB 解析失败");
            }
        } else if ("pdf".equals(format)) {
            try (PdfBook pdf = PdfKit.open(targetFile)) {
                int count = pdf.getPageCount();
                progressLabel = "共 " + count + " 页";
            } catch (PdfKitException e) {
                deleteDir(bookDir);
                Log.w(TAG, "pdf validation failed: " + e.code);
                return ImportResult.fail(mapPdfError(e.code));
            } catch (Throwable t) {
                deleteDir(bookDir);
                return ImportResult.fail("PDF 打开失败");
            }
        }

        long now = System.currentTimeMillis();
        BookRecord draft = new BookRecord(
                0,
                title,
                author,
                format,
                targetFile.getAbsolutePath(),
                coverPath,
                coverPath,
                sourceUri,
                sha256,
                totalBytes,
                0,
                0,
                progressLabel,
                0,
                now,
                null
        );
        long id = db.insertBook(draft);
        if (id < 0) {
            deleteDir(bookDir);
            return ImportResult.fail("写入书库失败");
        }
        Log.i(TAG, "imported format=" + format + " bytes=" + totalBytes);
        return ImportResult.success(db.getById(id));
    }

    public static void deleteBookFiles(Context context, BookRecord book) {
        if (context != null && book != null) {
            CoverManager.deleteAllForBook(context, book.id);
            CoverManager.deletePersonalCoverFile(context, book.personalCoverPath);
        }
        deleteBookFiles(book);
    }

    public static void deleteBookFiles(BookRecord book) {
        if (book == null || book.filePath.isEmpty()) {
            return;
        }
        File bookFile = new File(book.filePath);
        File parent = bookFile.getParentFile();
        if (parent != null && "book_cache".equals(parent.getParentFile() == null ? "" : parent.getParentFile().getName())) {
            deleteDir(parent);
        } else {
            if (bookFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                bookFile.delete();
            }
            if (book.coverPath != null && !book.coverPath.isEmpty()) {
                File cf = new File(book.coverPath);
                if (cf.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    cf.delete();
                }
            }
        }
    }

    public static String mapEpubError(String code) {
        if (code == null) return "EPUB 打开失败";
        switch (code) {
            case "NOT_EPUB":
                return "该文件不是有效的 EPUB 电子书";
            case "ENCRYPTED":
                return "不支持打开已加密的 EPUB";
            case "CORRUPT":
                return "EPUB 文件已损坏";
            case "IO":
                return "EPUB 文件读取失败";
            default:
                return "EPUB 错误：" + code;
        }
    }

    public static String mapPdfError(String code) {
        if (code == null) return "PDF 打开失败";
        switch (code) {
            case "NOT_PDF":
                return "该文件不是有效的 PDF 文档";
            case "ENCRYPTED":
                return "不支持打开已加密的 PDF";
            case "CORRUPT":
                return "PDF 文件已损坏";
            case "IO":
                return "PDF 文件读取失败";
            case "BAD_INDEX":
                return "PDF 页码超出范围";
            default:
                return "PDF 错误：" + code;
        }
    }

    private static String detectFormat(String displayName, String mimeType) {
        String fmt = BookRouter.normalizeFormat(null, displayName);
        if (!fmt.isEmpty()) {
            return fmt;
        }
        if (mimeType != null) {
            String m = mimeType.toLowerCase(Locale.ROOT);
            if (m.contains("epub")) return "epub";
            if (m.contains("pdf")) return "pdf";
            if (m.startsWith("text/")) return "txt";
        }
        return "";
    }

    private static String queryDisplayName(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = cursor.getString(idx);
                    if (name != null && !name.isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        String last = uri.getLastPathSegment();
        return last == null ? "" : last;
    }

    private static String stripExtension(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            return name.substring(0, dot).trim();
        }
        return name.trim();
    }

    private static String toHex(byte[] bytes) {
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    private static void deleteDir(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File c : children) {
                if (c.isDirectory()) {
                    deleteDir(c);
                } else {
                    //noinspection ResultOfMethodCallIgnored
                    c.delete();
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }
}
