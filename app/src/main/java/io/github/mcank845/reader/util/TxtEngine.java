package io.github.mcank845.reader.util;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Streaming TXT chapter indexer and reader designed for large files (>= 10 MB)
 * without loading the whole book into memory at once.
 */
public final class TxtEngine {
    public static final int FALLBACK_CHUNK_CHARS = 16000;
    private static final int MAX_HEADING_LEN = 48;

    private static final Pattern CHAPTER_PATTERN = Pattern.compile(
            "^\\s*(?:"
                    + "第\\s*[零一二三四五六七八九十百千万〇0-9]{1,9}\\s*[章节回卷部篇集](?:[\\s:：—\\-·、\\u3000].*)?"
                    + "|(?:序章|楔子|前言|引子|尾声|后记|番外)(?:[\\s:：].*)?"
                    + "|[Cc][Hh][Aa][Pp][Tt][Ee][Rr]\\s+\\d+(?:[\\s:：—\\-].*)?"
                    + ")\\s*$"
    );

    public static final class Chapter {
        public final String title;
        public final long startChar;
        public final long endChar; // exclusive

        public Chapter(String title, long startChar, long endChar) {
            this.title = title;
            this.startChar = startChar;
            this.endChar = endChar;
        }
    }

    public static final class Index {
        public final File file;
        public final Charset charset;
        public final int bomSkipBytes;
        public final List<Chapter> chapters;
        public final long totalChars;

        public Index(File file, Charset charset, int bomSkipBytes, List<Chapter> chapters, long totalChars) {
            this.file = file;
            this.charset = charset;
            this.bomSkipBytes = bomSkipBytes;
            this.chapters = chapters;
            this.totalChars = totalChars;
        }
    }

    private TxtEngine() {
    }

    /** Default rule index (kept for all existing callers and unit tests). */
    public static Index indexFile(File file) throws IOException {
        return indexFile(file, TxtChapterRules.SPEC_DEFAULT);
    }

    /** 1.12.0: index using a stored TXT chapter-rule spec (preset or custom regex). */
    public static Index indexFile(File file, String ruleSpec) throws IOException {
        CharsetInfo info = detectCharset(file);
        TxtChapterRules.Rule rule = TxtChapterRules.resolve(ruleSpec);
        Pattern pattern = Pattern.compile(rule.regex);
        boolean custom = "custom".equals(rule.id);
        int maxHeadingLen = TxtChapterRules.maxHeadingLength(ruleSpec);
        int captureLimit = maxHeadingLen + 16;
        List<Chapter> headings = new ArrayList<>();
        long pos = 0;

        try (BufferedReader reader = openReader(file, info.charset, info.skipBytes)) {
            char[] chunk = new char[64 * 1024];
            char[] lineBuf = new char[Math.max(256, captureLimit + 8)];
            int lineLen = 0;
            boolean lineOverflow = false;
            long lineStart = 0;
            int read;
            while ((read = reader.read(chunk)) != -1) {
                for (int i = 0; i < read; i++) {
                    char ch = chunk[i];
                    if (ch == '\n') {
                        if (lineLen > 0 && !lineOverflow) {
                            String trimmed = trimSlice(lineBuf, lineLen);
                            if (isHeading(trimmed, rule, pattern, maxHeadingLen, custom)) {
                                if (!headings.isEmpty()) {
                                    Chapter prev = headings.get(headings.size() - 1);
                                    headings.set(headings.size() - 1, new Chapter(prev.title, prev.startChar, lineStart));
                                } else if (lineStart > 0) {
                                    headings.add(new Chapter("开头", 0, lineStart));
                                }
                                headings.add(new Chapter(trimmed, lineStart, -1));
                            }
                        }
                        pos++;
                        lineStart = pos;
                        lineLen = 0;
                        lineOverflow = false;
                    } else {
                        if (ch != '\r') {
                            if (lineLen < captureLimit) {
                                if (lineLen >= lineBuf.length) {
                                    char[] grown = new char[lineBuf.length * 2];
                                    System.arraycopy(lineBuf, 0, grown, 0, lineBuf.length);
                                    lineBuf = grown;
                                }
                                lineBuf[lineLen++] = ch;
                            } else {
                                lineOverflow = true;
                            }
                        }
                        pos++;
                    }
                }
            }
            // Handle final line without trailing newline
            if (lineLen > 0 && !lineOverflow) {
                String trimmed = trimSlice(lineBuf, lineLen);
                if (isHeading(trimmed, rule, pattern, maxHeadingLen, custom)) {
                    if (!headings.isEmpty()) {
                        Chapter prev = headings.get(headings.size() - 1);
                        headings.set(headings.size() - 1, new Chapter(prev.title, prev.startChar, lineStart));
                    } else if (lineStart > 0) {
                        headings.add(new Chapter("开头", 0, lineStart));
                    }
                    headings.add(new Chapter(trimmed, lineStart, pos));
                }
            }
        }

        if (!headings.isEmpty()) {
            Chapter last = headings.get(headings.size() - 1);
            if (last.endChar < 0) {
                headings.set(headings.size() - 1, new Chapter(last.title, last.startChar, pos));
            }
            return new Index(file, info.charset, info.skipBytes, headings, pos);
        }

        // No chapter headings found: slice into manageable virtual chunks so even huge TXT files read smoothly.
        List<Chapter> chunks = new ArrayList<>();
        if (pos == 0) {
            chunks.add(new Chapter("全文", 0, 0));
        } else {
            long start = 0;
            int idx = 1;
            while (start < pos) {
                long end = Math.min(pos, start + FALLBACK_CHUNK_CHARS);
                chunks.add(new Chapter("第 " + idx + " 段", start, end));
                start = end;
                idx++;
            }
        }
        return new Index(file, info.charset, info.skipBytes, chunks, pos);
    }

    /** 1.12.0 preview: counts matched chapter heading lines without building the full index. */
    public static int previewMatchCount(File file, String ruleSpec) throws IOException {
        CharsetInfo info = detectCharset(file);
        TxtChapterRules.Rule rule = TxtChapterRules.resolve(ruleSpec);
        Pattern pattern = Pattern.compile(rule.regex);
        boolean custom = "custom".equals(rule.id);
        int maxHeadingLen = TxtChapterRules.maxHeadingLength(ruleSpec);
        int captureLimit = maxHeadingLen + 16;
        int count = 0;
        try (BufferedReader reader = openReader(file, info.charset, info.skipBytes)) {
            char[] chunk = new char[64 * 1024];
            char[] lineBuf = new char[Math.max(256, captureLimit + 8)];
            int lineLen = 0;
            boolean lineOverflow = false;
            int read;
            while ((read = reader.read(chunk)) != -1) {
                for (int i = 0; i < read; i++) {
                    char ch = chunk[i];
                    if (ch == '\n') {
                        if (lineLen > 0 && !lineOverflow) {
                            String trimmed = trimSlice(lineBuf, lineLen);
                            if (isHeading(trimmed, rule, pattern, maxHeadingLen, custom)) count++;
                        }
                        lineLen = 0;
                        lineOverflow = false;
                    } else if (ch != '\r') {
                        if (lineLen < captureLimit) {
                            if (lineLen >= lineBuf.length) {
                                char[] grown = new char[lineBuf.length * 2];
                                System.arraycopy(lineBuf, 0, grown, 0, lineBuf.length);
                                lineBuf = grown;
                            }
                            lineBuf[lineLen++] = ch;
                        } else {
                            lineOverflow = true;
                        }
                    }
                }
            }
            if (lineLen > 0 && !lineOverflow) {
                String trimmed = trimSlice(lineBuf, lineLen);
                if (isHeading(trimmed, rule, pattern, maxHeadingLen, custom)) count++;
            }
        }
        return count;
    }

    private static boolean isHeading(String trimmed, TxtChapterRules.Rule rule, Pattern pattern,
                                     int maxHeadingLen, boolean custom) {
        if (trimmed.isEmpty() || trimmed.length() > maxHeadingLen) {
            return false;
        }
        if (!custom && !mightBeChapterHeading(trimmed)) {
            return false;
        }
        return custom ? pattern.matcher(trimmed).find() : pattern.matcher(trimmed).matches();
    }

    public static String readChapter(Index index, int chapterIndex) throws IOException {
        if (chapterIndex < 0 || chapterIndex >= index.chapters.size()) {
            return "";
        }
        Chapter ch = index.chapters.get(chapterIndex);
        long toRead = Math.max(0, ch.endChar - ch.startChar);
        if (toRead == 0) {
            return "";
        }
        try (BufferedReader reader = openReader(index.file, index.charset, index.bomSkipBytes)) {
            long skipped = 0;
            while (skipped < ch.startChar) {
                long s = reader.skip(ch.startChar - skipped);
                if (s <= 0) {
                    if (reader.read() == -1) break;
                    skipped++;
                } else {
                    skipped += s;
                }
            }
            StringBuilder sb = new StringBuilder((int) Math.min(toRead, 256 * 1024));
            char[] buf = new char[8192];
            long remaining = toRead;
            while (remaining > 0) {
                int want = (int) Math.min(buf.length, remaining);
                int n = reader.read(buf, 0, want);
                if (n == -1) break;
                sb.append(buf, 0, n);
                remaining -= n;
            }
            return sb.toString().replace("\r\n", "\n").replace("\r", "\n");
        }
    }

    private static String trimSlice(char[] buf, int len) {
        int start = 0;
        while (start < len && buf[start] <= ' ') start++;
        int end = len;
        while (end > start && buf[end - 1] <= ' ') end--;
        if (start >= end) return "";
        return new String(buf, start, end - start);
    }

    private static boolean mightBeChapterHeading(String trimmed) {
        if (trimmed.isEmpty() || trimmed.length() > MAX_HEADING_LEN) {
            return false;
        }
        char c = trimmed.charAt(0);
        return c == '第' || c == '序' || c == '楔' || c == '前' || c == '引'
                || c == '尾' || c == '后' || c == '番' || c == 'C' || c == 'c';
    }

    private static boolean isChapterHeading(String trimmed) {
        if (trimmed.isEmpty() || trimmed.length() > MAX_HEADING_LEN) {
            return false;
        }
        return CHAPTER_PATTERN.matcher(trimmed).matches();
    }

    private static BufferedReader openReader(File file, Charset charset, int skipBytes) throws IOException {
        FileInputStream fis = new FileInputStream(file);
        if (skipBytes > 0) {
            long skipped = 0;
            while (skipped < skipBytes) {
                long s = fis.skip(skipBytes - skipped);
                if (s <= 0) break;
                skipped += s;
            }
        }
        return new BufferedReader(new InputStreamReader(new BufferedInputStream(fis, 32 * 1024), charset), 32 * 1024);
    }

    private static final class CharsetInfo {
        final Charset charset;
        final int skipBytes;

        CharsetInfo(Charset charset, int skipBytes) {
            this.charset = charset;
            this.skipBytes = skipBytes;
        }
    }

    public static CharsetInfo detectCharset(File file) throws IOException {
        byte[] sample = new byte[64 * 1024];
        int read;
        try (FileInputStream fis = new FileInputStream(file)) {
            read = fis.read(sample);
        }
        if (read <= 0) {
            return new CharsetInfo(StandardCharsets.UTF_8, 0);
        }
        // BOM checks
        if (read >= 3 && (sample[0] & 0xFF) == 0xEF && (sample[1] & 0xFF) == 0xBB && (sample[2] & 0xFF) == 0xBF) {
            return new CharsetInfo(StandardCharsets.UTF_8, 3);
        }
        if (read >= 2 && (sample[0] & 0xFF) == 0xFF && (sample[1] & 0xFF) == 0xFE) {
            return new CharsetInfo(StandardCharsets.UTF_16LE, 2);
        }
        if (read >= 2 && (sample[0] & 0xFF) == 0xFE && (sample[1] & 0xFF) == 0xFF) {
            return new CharsetInfo(StandardCharsets.UTF_16BE, 2);
        }

        // Trim potential incomplete multi-byte UTF-8 sequence at sample tail
        int testLen = read;
        if (file.length() > read) {
            int back = 0;
            while (back < 3 && testLen > 0 && (sample[testLen - 1] & 0xC0) == 0x80) {
                testLen--;
                back++;
            }
            if (testLen > 0 && (sample[testLen - 1] & 0x80) != 0) {
                testLen--;
            }
        }

        if (isValidUtf8(sample, testLen)) {
            return new CharsetInfo(StandardCharsets.UTF_8, 0);
        }
        return new CharsetInfo(Charset.forName("GB18030"), 0);
    }

    /**
     * 1.14.0 Pure-Java cross-chunk byte decoder that carries incomplete trailing multi-byte
     * sequences into the next chunk so UTF-8 / GB18030 / GBK text never garbles at chunk edges.
     */
    public static final class ChunkDecodeResult {
        public final String text;
        public final byte[] carry;

        public ChunkDecodeResult(String text, byte[] carry) {
            this.text = text;
            this.carry = carry;
        }
    }

    public static ChunkDecodeResult decodeChunkWithCarry(byte[] chunk, int chunkLen,
                                                         byte[] prevCarry, Charset charset) {
        int cLen = prevCarry == null ? 0 : prevCarry.length;
        int bLen = chunk == null ? 0 : Math.max(0, Math.min(chunk.length, chunkLen));
        byte[] merged = new byte[cLen + bLen];
        if (cLen > 0) System.arraycopy(prevCarry, 0, merged, 0, cLen);
        if (bLen > 0) System.arraycopy(chunk, 0, merged, cLen, bLen);
        if (merged.length == 0) return new ChunkDecodeResult("", new byte[0]);

        Charset cs = charset == null ? StandardCharsets.UTF_8 : charset;
        CharsetDecoder decoder = cs.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        ByteBuffer in = ByteBuffer.wrap(merged);
        java.nio.CharBuffer out = java.nio.CharBuffer.allocate(merged.length + 16);
        decoder.decode(in, out, false);
        int leftover = in.remaining();
        byte[] carry = new byte[leftover];
        if (leftover > 0) {
            in.get(carry);
        }
        out.flip();
        return new ChunkDecodeResult(out.toString(), carry);
    }

    private static boolean isValidUtf8(byte[] data, int len) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            decoder.decode(ByteBuffer.wrap(data, 0, len));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }
}
