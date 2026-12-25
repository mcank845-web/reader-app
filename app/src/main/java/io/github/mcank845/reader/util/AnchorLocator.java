package io.github.mcank845.reader.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * Robust note/bookmark anchor helper (1.12.0).
 * Anchor fields: chapter index + character offset + context hash + percentage.
 * When text/layout is re-rendered or re-split, the stored offset is verified against the context
 * hash; if it drifted, the quote is searched near the expected position (or resolved by percent).
 */
public final class AnchorLocator {
    private static final int CONTEXT_CHARS = 24;
    private static final int MAX_SEARCH_HITS = 200;

    private AnchorLocator() {
    }

    public static float percentOf(CharSequence chapterText, int offset) {
        if (chapterText == null) return 0f;
        int len = chapterText.length();
        if (len <= 0) return 0f;
        float p = Math.max(0, Math.min(len, offset)) / (float) len;
        return Math.max(0f, Math.min(1f, p));
    }

    /** Stable short SHA-256 hex digest of normalized before-context + selected text + after-context. */
    public static String computeHash(CharSequence chapterText, int start, int end, String quote) {
        if (chapterText == null) {
            return "";
        }
        int len = chapterText.length();
        int s = Math.max(0, Math.min(len, start));
        int e = Math.max(s, Math.min(len, end));
        String selected = e > s ? chapterText.subSequence(s, e).toString() : (quote == null ? "" : quote);
        String before = s > 0 ? chapterText.subSequence(Math.max(0, s - CONTEXT_CHARS), s).toString() : "";
        String after = e < len ? chapterText.subSequence(e, Math.min(len, e + CONTEXT_CHARS)).toString() : "";
        String payload = normalize(before) + "|" + normalize(selected) + "|" + normalize(after);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8 && i < digest.length; i++) {
                hex.append(String.format("%02x", digest[i] & 0xFF));
            }
            return hex.toString();
        } catch (Throwable t) {
            return Integer.toHexString(payload.hashCode());
        }
    }

    /** Result range [start, end) in chapter coordinates. */
    public static int[] resolveRange(CharSequence chapterText, int savedStart, int savedEnd,
                                     String quote, String anchorHash, float anchorPercent) {
        if (chapterText == null) return new int[]{Math.max(0, savedStart), Math.max(0, savedEnd)};
        int len = chapterText.length();
        if (len == 0) return new int[]{0, 0};
        int s = Math.max(0, Math.min(len, savedStart));
        int e = Math.max(s, Math.min(len, savedEnd));
        if (e <= s) e = Math.min(len, s + Math.max(1, quote == null ? 0 : quote.length()));
        int length = Math.max(1, e - s);

        boolean hashPresent = anchorHash != null && !anchorHash.isEmpty();
        if (s < len) {
            String currentHash = computeHash(chapterText, s, e, quote);
            if (hashPresent) {
                if (anchorHash.equals(currentHash)) {
                    return new int[]{s, e};
                }
            } else if (quoteMatchesAt(chapterText, s, e, quote)) {
                return new int[]{s, e};
            }
        }

        String cleanQuote = cleanQuote(quote);
        if (!cleanQuote.isEmpty()) {
            int targetCenter = (hashPresent || anchorPercent < 0f) ? s : Math.round(anchorPercent * len);
            int hit = findClosestQuote(chapterText, cleanQuote, targetCenter);
            if (hit >= 0) {
                return clampRange(chapterText, hit, hit + Math.max(1, cleanQuote.length()));
            }
        }

        if (!hashPresent && savedStart >= 0 && savedStart <= len) {
            // Legacy anchor without hash/percent: keep the original offset rather than guessing.
            return new int[]{s, e};
        }
        int byPercent = anchorPercent >= 0f
                ? Math.round(anchorPercent * len)
                : s;
        byPercent = Math.max(0, Math.min(len, byPercent));
        return clampRange(chapterText, byPercent, byPercent + length);
    }

    /** Resolves a point (bookmark start) with the same hash/quote/percent fallback chain. */
    public static int resolvePoint(CharSequence chapterText, int savedOffset, String snippet,
                                   String anchorHash, float anchorPercent) {
        int[] r = resolveRange(chapterText, savedOffset, savedOffset + Math.max(1, snippet == null ? 0 : snippet.length()),
                snippet, anchorHash, anchorPercent);
        return r[0];
    }

    public static boolean quoteMatchesAt(CharSequence text, int start, int end, String quote) {
        if (text == null || quote == null) return false;
        int len = text.length();
        int s = Math.max(0, Math.min(len, start));
        int e = Math.max(s, Math.min(len, end));
        String a = normalize(stripEllipsis(quote));
        String b = normalize(text.subSequence(s, e).toString());
        if (a.isEmpty() || b.isEmpty()) return false;
        return a.equals(b) || b.startsWith(a) || a.startsWith(b);
    }

    private static int[] clampRange(CharSequence text, int start, int end) {
        int len = text.length();
        int s = Math.max(0, Math.min(len, start));
        int e = Math.max(s, Math.min(len, end));
        if (e == s && len > 0) e = Math.min(len, s + 1);
        return new int[]{s, e};
    }

    private static int findClosestQuote(CharSequence text, String cleanQuote, int expectedPos) {
        String normQuote = normalize(cleanQuote);
        if (normQuote.isEmpty()) return -1;

        // 1) Exact search first (fast, preserves exact original offsets).
        String raw = text.toString();
        List<Integer> hits = new ArrayList<>();
        int from = 0;
        while (hits.size() < MAX_SEARCH_HITS) {
            int idx = raw.indexOf(cleanQuote, from);
            if (idx < 0) break;
            hits.add(idx);
            from = idx + Math.max(1, cleanQuote.length());
        }
        if (!hits.isEmpty()) {
            return closest(hits, expectedPos);
        }

        // 2) Whitespace-normalized search: maps normalized characters back to original offsets.
        StringBuilder norm = new StringBuilder(raw.length());
        int[] mapStart = new int[raw.length() + 1];
        int[] mapEnd = new int[raw.length() + 1];
        int count = 0;
        boolean lastSpace = true; // trims leading whitespace
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!lastSpace) {
                    norm.append(' ');
                    mapStart[count] = i;
                    mapEnd[count] = i + 1;
                    count++;
                    lastSpace = true;
                }
            } else {
                norm.append(c);
                mapStart[count] = i;
                mapEnd[count] = i + 1;
                count++;
                lastSpace = false;
            }
        }
        while (norm.length() > 0 && norm.charAt(norm.length() - 1) == ' ') {
            norm.setLength(norm.length() - 1);
            count--;
        }
        String normText = norm.toString();
        hits.clear();
        from = 0;
        while (hits.size() < MAX_SEARCH_HITS) {
            int idx = normText.indexOf(normQuote, from);
            if (idx < 0) break;
            int origStart = mapStart[idx];
            int origEnd = mapEnd[idx + normQuote.length() - 1];
            hits.add(origStart);
            // Reuse expected position closest to original offset; encode end via raw length not needed here.
            from = idx + Math.max(1, normQuote.length());
            if (origEnd <= origStart) break;
        }
        if (!hits.isEmpty()) {
            // For normalized matches, return closest start; caller computes length from cleanQuote,
            // which is a close approximation across collapsed newlines.
            return closest(hits, expectedPos);
        }
        return -1;
    }

    private static int closest(List<Integer> hits, int expectedPos) {
        int best = hits.get(0);
        int bestDist = Integer.MAX_VALUE;
        for (int h : hits) {
            int d = Math.abs(h - expectedPos);
            if (d < bestDist) {
                bestDist = d;
                best = h;
            }
        }
        return best;
    }

    private static String cleanQuote(String quote) {
        if (quote == null) return "";
        String q = stripEllipsis(quote).trim();
        // Quotes stored with ellipsis may be truncated previews; drop trailing ellipsis only.
        return q;
    }

    private static String stripEllipsis(String s) {
        if (s == null) return "";
        String q = s.trim();
        while (q.endsWith("…") || q.endsWith("...")) {
            q = q.endsWith("…") ? q.substring(0, q.length() - 1).trim()
                    : q.substring(0, q.length() - 3).trim();
        }
        return q;
    }

    public static String normalize(CharSequence s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        boolean lastSpace = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || c == '\u3000') {
                if (!lastSpace) {
                    sb.append(' ');
                    lastSpace = true;
                }
            } else {
                sb.append(c);
                lastSpace = false;
            }
        }
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == ' ') end--;
        sb.setLength(end);
        return sb.toString();
    }
}