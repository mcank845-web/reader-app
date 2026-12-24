package io.github.mcank845.reader.util;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * Recursively scans a SAF document tree URI for .txt, .epub, and .pdf files without external dependencies.
 */
public final class TreeImportHelper {
    private TreeImportHelper() {
    }

    public static List<Uri> collectBookUris(Context context, Uri treeUri) {
        List<Uri> results = new ArrayList<>();
        if (context == null || treeUri == null) return results;

        ContentResolver resolver = context.getContentResolver();
        String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        Deque<String> queue = new ArrayDeque<>();
        queue.add(rootDocId);

        String[] projection = new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
        };

        while (!queue.isEmpty()) {
            String dirDocId = queue.poll();
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirDocId);
            try (Cursor c = resolver.query(childrenUri, projection, null, null, null)) {
                if (c == null) continue;
                while (c.moveToNext()) {
                    String docId = c.getString(0);
                    String name = c.getString(1);
                    String mime = c.getString(2);
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                        if (docId != null) queue.add(docId);
                    } else if (isSupportedBook(name, mime)) {
                        Uri fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                        if (fileUri != null) results.add(fileUri);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return results;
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
