package io.github.mcank845.reader.util;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import io.github.mcank845.reader.data.BookRecord;

/**
 * Exports original TXT / EPUB / PDF files into a user-selected SAF directory tree
 * without overwriting existing files (auto-suffixes " (1)", " (2)", ...).
 * Pure DocumentsContract implementation (zero extra dependencies).
 * Never logs book titles or content.
 */
public final class ExportHelper {
    private static final String TAG = "ExportHelper";

    public static final class ExportSummary {
        public final int successCount;
        public final int failCount;

        public ExportSummary(int successCount, int failCount) {
            this.successCount = successCount;
            this.failCount = failCount;
        }
    }

    private ExportHelper() {
    }

    public static ExportSummary exportBooksToTree(Context context, Uri treeUri, List<BookRecord> books) {
        if (context == null || treeUri == null || books == null || books.isEmpty()) {
            return new ExportSummary(0, 0);
        }
        ContentResolver resolver = context.getContentResolver();
        String treeDocId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId);
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId);

        Set<String> existingNames = new HashSet<>();
        try (Cursor c = resolver.query(
                childrenUri,
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    String n = c.getString(0);
                    if (n != null && !n.isEmpty()) {
                        existingNames.add(n.toLowerCase(Locale.ROOT));
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "query tree children failed: " + t.getClass().getSimpleName());
        }

        int ok = 0;
        int fail = 0;
        byte[] buf = new byte[16 * 1024];

        for (BookRecord book : books) {
            File src = new File(book.filePath);
            if (!src.isFile()) {
                fail++;
                continue;
            }
            String ext = BookRouter.normalizeFormat(book.format, book.filePath);
            if (ext.isEmpty()) {
                ext = "bin";
            }
            String safeBase = sanitizeFileName(book.title);
            if (safeBase.isEmpty()) {
                safeBase = "book_" + book.id;
            }
            String targetName = resolveUniqueFileName(existingNames, safeBase, ext);
            String mime = mimeTypeForFormat(ext);

            try {
                Uri created = DocumentsContract.createDocument(resolver, parentDocUri, mime, targetName);
                if (created == null) {
                    fail++;
                    continue;
                }
                try (InputStream in = new FileInputStream(src);
                     OutputStream out = resolver.openOutputStream(created, "w")) {
                    if (out == null) {
                        fail++;
                        continue;
                    }
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                    }
                    out.flush();
                }
                existingNames.add(targetName.toLowerCase(Locale.ROOT));
                ok++;
            } catch (Throwable t) {
                Log.w(TAG, "export item failed: " + t.getClass().getSimpleName());
                fail++;
            }
        }
        Log.i(TAG, "export done ok=" + ok + " fail=" + fail);
        return new ExportSummary(ok, fail);
    }

    /**
     * Resolves a collision-free filename against {@code existingNamesLower} (case-insensitive).
     * Example: "MyBook.txt" taken -> "MyBook (1).txt" -> "MyBook (2).txt".
     */
    public static String resolveUniqueFileName(Collection<String> existingNames, String baseName, String ext) {
        Set<String> lower = new HashSet<>();
        if (existingNames != null) {
            for (String s : existingNames) {
                if (s != null) {
                    lower.add(s.toLowerCase(Locale.ROOT));
                }
            }
        }
        String suffix = (ext == null || ext.isEmpty()) ? "" : ("." + ext);
        String candidate = baseName + suffix;
        if (!lower.contains(candidate.toLowerCase(Locale.ROOT))) {
            return candidate;
        }
        for (int i = 1; i < 10000; i++) {
            String next = baseName + " (" + i + ")" + suffix;
            if (!lower.contains(next.toLowerCase(Locale.ROOT))) {
                return next;
            }
        }
        return baseName + " (" + System.currentTimeMillis() + ")" + suffix;
    }

    public static String sanitizeFileName(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        while (cleaned.endsWith(".")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        return cleaned;
    }

    private static String mimeTypeForFormat(String ext) {
        if ("epub".equalsIgnoreCase(ext)) return "application/epub+zip";
        if ("pdf".equalsIgnoreCase(ext)) return "application/pdf";
        if ("txt".equalsIgnoreCase(ext)) return "text/plain";
        return "application/octet-stream";
    }
}
