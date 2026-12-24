package io.github.mcank845.reader.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits chapter text into speakable sentence/paragraph segments while preserving exact character offsets.
 */
public final class TtsSplitter {
    private static final int MAX_SEGMENT_CHARS = 180;

    public static final class Segment {
        public final int start;
        public final int end;
        public final String text;

        public Segment(int start, int end, String text) {
            this.start = start;
            this.end = end;
            this.text = text;
        }
    }

    private TtsSplitter() {
    }

    public static List<Segment> split(CharSequence source) {
        List<Segment> out = new ArrayList<>();
        if (source == null || source.length() == 0) {
            return out;
        }
        String text = source.toString();
        int len = text.length();
        int segStart = -1;

        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (segStart < 0) {
                if (Character.isWhitespace(c)) {
                    continue;
                }
                segStart = i;
            }
            boolean isNewline = (c == '\n');
            boolean isSentenceEnd = isSentenceDelimiter(c);
            int curLen = i - segStart + 1;
            boolean tooLongSoft = curLen >= MAX_SEGMENT_CHARS && (c == '，' || c == ',' || c == '、' || c == ' ');
            boolean tooLongHard = curLen >= MAX_SEGMENT_CHARS + 60;

            if (isNewline || isSentenceEnd || tooLongSoft || tooLongHard) {
                int end = isNewline ? i : i + 1;
                addTrimmedSegment(out, text, segStart, end);
                segStart = -1;
            }
        }
        if (segStart >= 0 && segStart < len) {
            addTrimmedSegment(out, text, segStart, len);
        }
        return out;
    }

    private static void addTrimmedSegment(List<Segment> out, String text, int start, int end) {
        int s = start;
        int e = end;
        while (s < e && Character.isWhitespace(text.charAt(s))) s++;
        while (e > s && Character.isWhitespace(text.charAt(e - 1))) e--;
        if (e > s) {
            String sub = text.substring(s, e);
            if (hasSpeakableChar(sub)) {
                out.add(new Segment(s, e, sub));
            }
        }
    }

    private static boolean hasSpeakableChar(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c) || Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSentenceDelimiter(char c) {
        return c == '。' || c == '！' || c == '？' || c == '；'
                || c == '.' || c == '!' || c == '?' || c == ';';
    }

    public static int findSegmentIndexAtOffset(List<Segment> segments, int offset) {
        if (segments == null || segments.isEmpty()) return 0;
        for (int i = 0; i < segments.size(); i++) {
            if (segments.get(i).end > offset) {
                return i;
            }
        }
        return 0;
    }
}
