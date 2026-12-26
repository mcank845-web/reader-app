package io.github.mcank845.reader.util;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Recursively scans a SAF document tree URI for .txt, .epub, and .pdf files without external dependencies.
 * 1.13.0: skips hidden entries, prevents directory cycles, supports cancellation and progress callbacks.
 */
public final class TreeImportHelper {
    public interface ScanListener {
        void onProgress(int dirsScanned, int filesFound, String currentName);
    }

    private static final int MAX_DIRS = 2000;

    private TreeImportHelper() {
    }

    public static final class ScanResult {
        public final List<Uri> uris;
        public final int dirsScanned;
        public final int skippedHidden;
        public final int failedDirs;
        public final boolean cancelled;

        public ScanResult(List<Uri> uris, int dirsScanned, int skippedHidden, int failedDirs, boolean cancelled) {
            this.uris = uris;
            this.dirsScanned = dirsScanned;
            this.skippedHidden = skippedHidden;
            this.failedDirs = failedDirs;
            this.cancelled = cancelled;
        }
    }

    public static List<Uri> collectBookUris(Context context, Uri treeUri) {
        return scanBookUris(context, treeUri, null, null).uris;
    }

    public static ScanResult scanBookUris(Context context, Uri treeUri,
                                          AtomicBoolean cancelFlag, ScanListener listener) {
        List<Uri> results = new ArrayList<>();
        if (context == null || treeUri == null) {
            return new ScanResult(results, 0, 0, 0, false);
        }

        ContentResolver resolver = context.getContentResolver();
        String rootDocId;
        try {
            rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        } catch (Throwable t) {
            return new ScanResult(results, 0, 0, 1, false);
        }

        Deque<String> queue = new ArrayDeque<>();
        Set<String> visitedDirs = new HashSet<>();
        queue.add(rootDocId);
        visitedDirs.add(rootDocId);

        int dirsScanned = 0;
        int skippedHidden = 0;
        int failedDirs = 0;
        boolean cancelled = false;

        String[] projection = new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
        };

        while (!queue.isEmpty()) {
            if (cancelFlag != null && cancelFlag.get()) {
                cancelled = true;
                break;
            }
            if (dirsScanned >= MAX_DIRS) {
                break;
            }
            String dirDocId = queue.poll();
            dirsScanned++;
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirDocId);
            try (Cursor c = resolver.query(childrenUri, projection, null, null, null)) {
                if (c == null) continue;
                while (c.moveToNext()) {
                    if (cancelFlag != null && cancelFlag.get()) {
                        cancelled = true;
                        break;
                    }
                    String docId = c.getString(0);
                    String name = c.getString(1);
                    String mime = c.getString(2);
                    if (name != null && name.startsWith(".")) {
                        skippedHidden++;
                        continue;
                    }
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                        if (docId != null && visitedDirs.add(docId)) {
                            queue.add(docId);
                        }
                    } else if (isSupportedBook(name, mime)) {
                        Uri fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                        if (fileUri != null) {
                            results.add(fileUri);
                            if (listener != null) {
                                listener.onProgress(dirsScanned, results.size(), name == null ? "" : name);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                failedDirs++;
            }
        }
        return new ScanResult(results, dirsScanned, skippedHidden, failedDirs, cancelled);
    }

    public static boolean isSupportedBookName(String name, String mime) {
        return isSupportedBook(name, mime);
    }

    private static boolean isSupportedBook(String name, String mime) {
        if (name != null) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".txt") || lower.endsWith(".epub") || lower.endsWith(".pdf")) {
                return true;
            }
        }
        return "text/plain".equals(mime)
                || "application/epub+zip".equals(mime)
                || "application/pdf".equals(mime);
    }
}
