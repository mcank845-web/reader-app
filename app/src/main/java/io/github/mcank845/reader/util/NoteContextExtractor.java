package io.github.mcank845.reader.util;

/**
 * 1.11.0 Extracts up to 2 sentences of original text before and after a note/bookmark range.
 * Offsets match TxtEngine / EpubChapterRenderer text that created the record. All output is
 * whitespace-collapsed into a single line for clean Markdown / plain-text export.
 */
public final class NoteContextExtractor {
    private static final int MAX_SIDE_CHARS = 200;
    private static final int MAX_QUOTE_CHARS = 180;
    private static final int MAX_SENTENCES = 2;

    private NoteContextExtractor() {
    }

    public static final class ContextBlock {
        public final boolean available;
        public final String before;
        public final String quote;
        public final String after;

        ContextBlock(boolean available, String before, String quote, String after) {
            this.available = available;
            this.before = before == null ? "" : before;
            this.quote = quote == null ? "" : quote;
            this.after = after == null ? "" : after;
        }

        public boolean hasSurrounding() {
            return !before.isEmpty() || !after.isEmpty();
        }
    }

    /**
     * @param chapterText  plain text of the chapter, nullable
     * @param rawStart     stored start offset (may be out of range)
     * @param rawEnd       stored end offset (may be 0 / invalid)
     * @param fallbackQuote quote/snippet stored on the record; also used to relocate the range
     */
    public static ContextBlock extract(String chapterText,
                                       int rawStart,
                                       int rawEnd,
                                       String fallbackQuote) {
        if (chapterText == null || chapterText.isEmpty()) {
            return new ContextBlock(false, "", collapse(fallbackQuote), "");
        }
        int len = chapterText.length();
        int start = Math.max(0, Math.min(rawStart, len));
        int end = Math.max(0, Math.min(rawEnd, len));
        if (end < start) end = start;
        if (end == start) {
            String fb = fallbackQuote == null ? "" : fallbackQuote.trim();
            if (!fb.isEmpty()) {
                int from = Math.max(0, start - 48);
                int idx = chapterText.indexOf(fb, Math.min(from, len));
                if (idx < 0) idx = chapterText.indexOf(fb);
                if (idx >= 0) {
                    start = idx;
                    end = Math.min(len, idx + fb.length());
                }
            }
        }
        String quoteRaw = end > start ? chapterText.substring(start, end) : "";
        String quote = collapse(quoteRaw);
        if (quote.isEmpty()) quote = collapse(fallbackQuote);
        quote = cap(quote, MAX_QUOTE_CHARS, false);

        String prefix = start > 0 ? chapterText.substring(0, start) : "";
        String suffix = end < len ? chapterText.substring(end) : "";
        String before = tailSentences(prefix, MAX_SENTENCES);
        String after = headSentences(suffix, MAX_SENTENCES);
        return new ContextBlock(start < len || end > 0, before, quote, after);
    }

    private static String tailSentences(String rawPrefix, int maxSentences) {
        String text = collapse(rawPrefix);
        if (text.isEmpty()) return "";
        boolean cut = false;
        int begin = 0;
        int boundaries = 0;
        for (int i = text.length() - 1; i >= 0; i--) {
            if (isSentenceEnd(text.charAt(i))) {
                boundaries++;
                if (boundaries >= maxSentences) {
                    begin = i + 1;
                    break;
                }
            }
        }
        if (begin > 0) cut = true;
        String out = text.substring(begin).trim();
        // Drop leading closing quotes left over from a cut sentence boundary.
        while (!out.isEmpty() && isLeadingNoise(out.charAt(0))) {
            out = out.substring(1).trim();
        }
        if (out.length() > MAX_SIDE_CHARS) {
            out = out.substring(out.length() - MAX_SIDE_CHARS).trim();
            cut = true;
        }
        return out.isEmpty() ? "" : (cut ? "……" : "") + out;
    }

    private static String headSentences(String rawSuffix, int maxSentences) {
        String text = collapse(rawSuffix);
        if (text.isEmpty()) return "";
        boolean cut = false;
        int end = text.length();
        int boundaries = 0;
        for (int i = 0; i < text.length(); i++) {
            if (isSentenceEnd(text.charAt(i))) {
                boundaries++;
                if (boundaries >= maxSentences) {
                    end = i + 1;
                    break;
                }
            }
        }
        if (end < text.length()) cut = true;
        String out = text.substring(0, end).trim();
        if (out.length() > MAX_SIDE_CHARS) {
            out = out.substring(0, MAX_SIDE_CHARS).trim();
            cut = true;
        }
        return out.isEmpty() ? "" : out + (cut ? "……" : "");
    }

    private static boolean isSentenceEnd(char c) {
        return c == '。' || c == '！' || c == '？' || c == '!' || c == '?'
                || c == '；' || c == ';' || c == '…'
                || (c == '.' && true);
    }

    private static boolean isLeadingNoise(char c) {
        return c == '”' || c == '’' || c == '"' || c == '\'' || c == '）' || c == ')' || c == '」' || c == '』';
    }

    private static String collapse(String s) {
        if (s == null) return "";
        return s.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
    }

    private static String cap(String s, int max, boolean appendEllipsis) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, max).trim() + (appendEllipsis ? "……" : "……");
    }
}