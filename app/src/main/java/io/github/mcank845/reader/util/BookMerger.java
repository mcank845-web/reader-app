package io.github.mcank845.reader.util;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import io.github.mcank845.reader.data.BookRecord;

/**
 * Android-facing merge orchestration. Pure rules live in {@link MergePlan};
 * TXT/EPUB builders below are plain Java file writers.
 */
public final class BookMerger {
    private BookMerger() {
    }

    public static File buildMergedTempFile(File tempDir, List<BookRecord> orderedBooks, String title) throws Exception {
        if (orderedBooks == null || orderedBooks.isEmpty()) {
            throw new IllegalArgumentException("没有可合并的书籍");
        }
        String format = orderedBooks.get(0).format;
        if (!MergePlan.isSupportedFormat(format)) {
            throw new IllegalArgumentException("仅支持合并 TXT 或 EPUB 书籍");
        }
        if (tempDir == null) throw new IllegalArgumentException("临时目录无效");
        if (!tempDir.exists() && !tempDir.mkdirs()) {
            throw new IllegalStateException("无法创建临时目录");
        }
        File out = new File(tempDir, MergePlan.safeFileName(title) + "." + format);
        try {
            if (MergePlan.FORMAT_TXT.equals(format)) {
                TxtMergeBuilder.build(orderedBooks, out);
            } else {
                String author = computeCommonAuthor(orderedBooks);
                EpubMergeBuilder.build(orderedBooks, out, title, author);
            }
            return out;
        } catch (Throwable t) {
            if (out.exists()) {
                //noinspection ResultOfMethodCallIgnored
                out.delete();
            }
            if (t instanceof Exception) throw (Exception) t;
            throw new IllegalStateException(t.getMessage() == null ? "合并失败" : t.getMessage(), t);
        }
    }

    public static String computeCommonAuthor(List<BookRecord> books) {
        String common = null;
        for (BookRecord b : books) {
            String a = b == null || b.author == null ? "" : b.author.trim();
            if (a.isEmpty()) continue;
            if (common == null) common = a;
            else if (!common.equals(a)) return "";
        }
        return common == null ? "" : common;
    }

    /** Cleans a temporary merged file and its parent directory when empty. */
    public static void deleteTemp(File tempFile, File tempDir) {
        try {
            if (tempFile != null && tempFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            }
            if (tempDir != null) {
                File[] children = tempDir.listFiles();
                if (children != null && children.length == 0) {
                    //noinspection ResultOfMethodCallIgnored
                    tempDir.delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** Lists the source order used for merge tests/plans without Android dependencies. */
    public static List<BookRecord> snapshotOrder(List<BookRecord> books) {
        return new ArrayList<>(books == null ? new ArrayList<>() : books);
    }
}