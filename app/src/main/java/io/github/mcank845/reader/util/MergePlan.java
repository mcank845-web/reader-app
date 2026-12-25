package io.github.mcank845.reader.util;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import io.github.mcank845.reader.data.BookRecord;

/**
 * Pure Java rules for multi-select book merging (1.12.0): validation, ordering and title
 * uniquification. Kept free of Android imports so it can be covered by JVM unit tests.
 */
public final class MergePlan {
    public static final String FORMAT_TXT = "txt";
    public static final String FORMAT_EPUB = "epub";
    public static final int MIN_BOOKS = 2;
    public static final int MAX_TITLE_LENGTH = 80;
    public static final int MAX_TITLE_ATTEMPTS = 200;

    private MergePlan() {
    }

    public static boolean isSupportedFormat(String format) {
        return FORMAT_TXT.equals(format) || FORMAT_EPUB.equals(format);
    }

    /** Returns null when the selection is mergeable, otherwise a user-facing reason. */
    public static String validateSelection(List<BookRecord> books) {
        if (books == null || books.size() < MIN_BOOKS) {
            return "至少选择 2 本同系列 TXT 或 EPUB 书籍";
        }
        String format = books.get(0) == null ? "" : books.get(0).format;
        if (!isSupportedFormat(format)) {
            return "仅支持合并 TXT 或 EPUB 书籍";
        }
        for (BookRecord b : books) {
            if (b == null) return "选中的书籍数据无效";
            if (!isSupportedFormat(b.format)) {
                return "仅支持合并 TXT 或 EPUB 书籍";
            }
            if (!format.equals(b.format)) {
                return "只能合并同格式书籍（TXT 与 EPUB 不能混合）";
            }
            if (b.filePath == null || b.filePath.trim().isEmpty()) {
                return "《" + b.title + "》缺少书籍文件，无法合并";
            }
        }
        return null;
    }

    /** Returns a new list with the item at fromIndex moved to toIndex. */
    public static List<BookRecord> reorder(List<BookRecord> source, int fromIndex, int toIndex) {
        List<BookRecord> out = new ArrayList<>();
        if (source == null) return out;
        out.addAll(source);
        if (fromIndex < 0 || fromIndex >= out.size()) return out;
        int to = Math.max(0, Math.min(toIndex, out.size() - 1));
        BookRecord moved = out.remove(fromIndex);
        out.add(to, moved);
        return out;
    }

    public static String defaultTitle(List<BookRecord> books) {
        if (books == null || books.isEmpty()) return "未命名合集";
        BookRecord first = books.get(0);
        String base = first == null || first.title == null ? "" : first.title.trim();
        if (base.isEmpty()) base = "未命名书籍";
        return clampTitle(base + " 合集");
    }

    /** Returns base, or base (2), base (3)... until the predicate reports the title is free. */
    public static String uniqueTitle(String base, Predicate<String> existsInShelf) {
        String clean = clampTitle(base == null ? "" : base.trim());
        if (clean.isEmpty()) clean = "未命名合集";
        if (existsInShelf == null || !existsInShelf.test(clean)) return clean;
        for (int n = 2; n <= MAX_TITLE_ATTEMPTS; n++) {
            String suffix = " (" + n + ")";
            String prefix = clean.length() + suffix.length() > MAX_TITLE_LENGTH
                    ? clean.substring(0, Math.max(1, MAX_TITLE_LENGTH - suffix.length())) : clean;
            String candidate = prefix + suffix;
            if (!existsInShelf.test(candidate)) return candidate;
        }
        return clean + " (" + System.currentTimeMillis() + ")";
    }

    private static String clampTitle(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() > MAX_TITLE_LENGTH) t = t.substring(0, MAX_TITLE_LENGTH).trim();
        return t;
    }

    /** Makes a title safe to use as an internal file name without changing the displayed title. */
    public static String safeFileName(String title) {
        String s = title == null ? "" : title.trim();
        if (s.isEmpty()) s = "未命名合集";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean bad = c == '/' || c == '\\' || c == ':' || c == '*' || c == '?'
                    || c == '"' || c == '<' || c == '>' || c == '|' || c < 0x20;
            sb.append(bad ? '_' : c);
        }
        String out = sb.toString().trim();
        if (out.length() > 60) out = out.substring(0, 60).trim();
        return out.isEmpty() ? "未命名合集" : out;
    }

    public static String volumeHeading(int indexOneBased, String bookTitle) {
        String t = bookTitle == null ? "" : bookTitle.trim();
        return "第 " + Math.max(1, indexOneBased) + " 卷" + (t.isEmpty() ? "" : " " + t);
    }
}