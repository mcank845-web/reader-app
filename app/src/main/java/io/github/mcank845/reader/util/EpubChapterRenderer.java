package io.github.mcank845.reader.util;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.Html;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.URLSpan;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.mcank845.epubkit.ChapterRef;
import io.github.mcank845.epubkit.EpubBook;
import io.github.mcank845.epubkit.EpubKitException;

/**
 * App-layer EPUB chapter renderer that reuses epubkit's getChapterHtml/getResource APIs
 * without modifying the epubkit module. Fixes two rendering gaps:
 * 1) Uses BitmapDrawable(Resources, Bitmap) (epubkit's ChapterTextRenderer uses no-arg BitmapDrawable()).
 * 2) Scales ImageSpan bounds proportionally to fit contentWidthPx (and maxHeightPx).
 * Also records anchor (#id) character offsets so nested TOC jumps land on the exact section.
 */
public final class EpubChapterRenderer {
    private static final int MAX_DECODE_DIM = 1600;
    private static final String SENTINEL_PREFIX = "\uE000";
    private static final String SENTINEL_SUFFIX = "\uE001";
    private static final Pattern ID_TAG_PATTERN = Pattern.compile(
            "(<[a-zA-Z][a-zA-Z0-9:-]*[^>]*?\\b(?:id|name)\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>)",
            Pattern.CASE_INSENSITIVE
    );

    public static final class LinkSpan {
        public final int start;
        public final int end;
        public final String href;
        public final int chapterIndex; // -1 when unresolved / external
        public final String anchor;    // decoded fragment without '#', "" when none
        public final boolean external;

        public LinkSpan(int start, int end, String href, int chapterIndex, String anchor, boolean external) {
            this.start = start;
            this.end = end;
            this.href = href == null ? "" : href;
            this.chapterIndex = chapterIndex;
            this.anchor = anchor == null ? "" : anchor;
            this.external = external;
        }
    }

    public static final class RenderedChapter {
        public final Spanned text;
        public final Map<String, Integer> anchorOffsets;
        public final List<LinkSpan> links;

        public RenderedChapter(Spanned text, Map<String, Integer> anchorOffsets) {
            this(text, anchorOffsets, Collections.emptyList());
        }

        public RenderedChapter(Spanned text, Map<String, Integer> anchorOffsets, List<LinkSpan> links) {
            this.text = text;
            this.anchorOffsets = anchorOffsets;
            this.links = links == null ? Collections.emptyList() : links;
        }

        public int findAnchorOffset(String anchor) {
            if (anchor == null || anchor.isEmpty()) {
                return 0;
            }
            Integer off = anchorOffsets.get(anchor);
            return off == null ? 0 : Math.max(0, Math.min(off, text.length()));
        }

        /** Returns the link span covering the chapter-absolute character offset, or null. */
        public LinkSpan findLinkAt(int absoluteOffset) {
            for (LinkSpan link : links) {
                if (absoluteOffset >= link.start && absoluteOffset < link.end) {
                    return link;
                }
            }
            return null;
        }
    }

    private EpubChapterRenderer() {
    }

    public static RenderedChapter render(
            EpubBook book,
            int chapterIndex,
            Resources resources,
            int maxContentWidthPx,
            int maxContentHeightPx
    ) throws EpubKitException {
        ChapterRef ref = book.getChapter(chapterIndex);
        String html = book.getChapterHtml(chapterIndex);
        String chapterDir = dirOf(ref.getHref());

        // Inject temporary sentinel markers right after opening tags with id/name attributes.
        List<String> anchorIds = new ArrayList<>();
        StringBuffer marked = new StringBuffer();
        Matcher matcher = ID_TAG_PATTERN.matcher(html);
        while (matcher.find()) {
            String tag = matcher.group(1);
            String id = matcher.group(2);
            if (tag != null && id != null && !id.isEmpty() && !tag.endsWith("/>")) {
                int idx = anchorIds.size();
                anchorIds.add(id);
                String marker = SENTINEL_PREFIX + idx + SENTINEL_SUFFIX;
                matcher.appendReplacement(marked, Matcher.quoteReplacement(tag + marker));
            }
        }
        matcher.appendTail(marked);

        final int safeMaxW = Math.max(120, maxContentWidthPx);
        final int safeMaxH = Math.max(160, (int) (maxContentHeightPx * 0.85f));

        Html.ImageGetter getter = src -> loadScaledDrawable(book, chapterDir, src, resources, safeMaxW, safeMaxH);
        Spanned raw;
        try {
            raw = Html.fromHtml(marked.toString(), Html.FROM_HTML_MODE_COMPACT, getter, null);
        } catch (Throwable t) {
            // Fallback to epubkit's own renderer if Html.fromHtml throws on malformed XHTML
            raw = book.getChapterText(chapterIndex);
            return new RenderedChapter(raw, new HashMap<>());
        }

        // Extract sentinel positions and strip them cleanly from the SpannableStringBuilder.
        SpannableStringBuilder ssb = new SpannableStringBuilder(raw == null ? "" : raw);
        Map<String, Integer> anchorOffsets = new HashMap<>();
        int searchFrom = 0;
        while (searchFrom < ssb.length()) {
            int pStart = indexOf(ssb, SENTINEL_PREFIX, searchFrom);
            if (pStart < 0) break;
            int pEnd = indexOf(ssb, SENTINEL_SUFFIX, pStart + 1);
            if (pEnd < 0) break;
            String numStr = ssb.subSequence(pStart + 1, pEnd).toString();
            try {
                int idx = Integer.parseInt(numStr);
                if (idx >= 0 && idx < anchorIds.size()) {
                    anchorOffsets.putIfAbsent(anchorIds.get(idx), pStart);
                }
                ssb.delete(pStart, pEnd + 1);
                searchFrom = pStart;
            } catch (NumberFormatException ignored) {
                searchFrom = pEnd + 1;
            }
        }

        // Collect internal/external link spans after sentinel removal (ranges are already shifted).
        List<LinkSpan> links = new ArrayList<>();
        URLSpan[] urlSpans = ssb.getSpans(0, ssb.length(), URLSpan.class);
        Map<String, Integer> hrefToChapter = null;
        for (URLSpan us : urlSpans) {
            if (us == null) continue;
            int ls = Math.max(0, ssb.getSpanStart(us));
            int le = Math.min(ssb.length(), ssb.getSpanEnd(us));
            if (le <= ls) continue;
            String rawHref = us.getURL();
            if (rawHref == null || rawHref.trim().isEmpty()) continue;
            rawHref = rawHref.trim();
            String lower = rawHref.toLowerCase(Locale.ROOT);
            boolean external = lower.startsWith("http://") || lower.startsWith("https://")
                    || lower.startsWith("mailto:") || lower.startsWith("tel:") || lower.startsWith("javascript:");
            if (external) {
                links.add(new LinkSpan(ls, le, rawHref, -1, "", true));
                continue;
            }
            String pathPart = rawHref;
            String fragment = "";
            int hashIdx = rawHref.indexOf('#');
            if (hashIdx >= 0) {
                fragment = rawHref.substring(hashIdx + 1);
                pathPart = rawHref.substring(0, hashIdx);
            }
            int qIdx = pathPart.indexOf('?');
            if (qIdx >= 0) pathPart = pathPart.substring(0, qIdx);
            try {
                if (fragment.indexOf('%') >= 0) {
                    fragment = URLDecoder.decode(fragment.replace("+", "%2B"), StandardCharsets.UTF_8.name());
                }
            } catch (Throwable ignored) {
            }
            int targetChapter = chapterIndex;
            if (!pathPart.isEmpty()) {
                if (hrefToChapter == null) {
                    hrefToChapter = new HashMap<>();
                    for (int i = 0; i < book.getChapterCount(); i++) {
                        String href = book.getChapter(i).getHref();
                        if (href != null) {
                            String norm = resolveHref("", href);
                            hrefToChapter.putIfAbsent(norm, i);
                        }
                    }
                }
                String resolved = resolveHref(chapterDir, pathPart);
                Integer target = hrefToChapter.get(resolved);
                targetChapter = target == null ? -1 : target;
            }
            links.add(new LinkSpan(ls, le, rawHref, targetChapter, fragment, false));
        }

        return new RenderedChapter(ssb, anchorOffsets, links);
    }

    private static Drawable loadScaledDrawable(
            EpubBook book,
            String chapterDir,
            String src,
            Resources resources,
            int maxWidthPx,
            int maxHeightPx
    ) {
        if (src == null || src.isEmpty()) {
            return null;
        }
        try {
            String resolved = resolveHref(chapterDir, src);
            byte[] data = book.getResource(resolved);
            if (data == null || data.length == 0) {
                return null;
            }
            Bitmap bmp = decodeSampled(data, Math.min(MAX_DECODE_DIM, Math.max(maxWidthPx * 2, 800)));
            if (bmp == null) {
                return null;
            }
            int bw = bmp.getWidth();
            int bh = bmp.getHeight();
            if (bw <= 0 || bh <= 0) {
                bmp.recycle();
                return null;
            }

            // Scale down proportionally to fit within content area width (and 85% height).
            float scale = 1f;
            if (bw > maxWidthPx) {
                scale = Math.min(scale, maxWidthPx / (float) bw);
            }
            if (bh > maxHeightPx) {
                scale = Math.min(scale, maxHeightPx / (float) bh);
            }
            int drawW = Math.max(1, Math.round(bw * scale));
            int drawH = Math.max(1, Math.round(bh * scale));

            BitmapDrawable drawable = new BitmapDrawable(resources, bmp);
            drawable.setBounds(0, 0, drawW, drawH);
            return drawable;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap decodeSampled(byte[] data, int maxDim) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        int w = bounds.outWidth;
        int h = bounds.outHeight;
        if (w <= 0 || h <= 0) {
            return null;
        }
        int sample = 1;
        while (w > maxDim || h > maxDim) {
            w >>>= 1;
            h >>>= 1;
            sample <<= 1;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = Math.max(1, sample);
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    }

    private static String dirOf(String path) {
        if (path == null || path.isEmpty()) return "";
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash + 1);
    }

    public static String resolveHref(String baseDir, String rawHref) {
        String href = rawHref;
        int hash = href.indexOf('#');
        if (hash >= 0) href = href.substring(0, hash);
        int q = href.indexOf('?');
        if (q >= 0) href = href.substring(0, q);
        if (href.indexOf('%') >= 0) {
            try {
                // Preserve literal '+'
                String safe = href.replace("+", "%2B");
                href = URLDecoder.decode(safe, StandardCharsets.UTF_8.name());
            } catch (Throwable ignored) {
            }
        }
        String combined = href.startsWith("/") ? href.substring(1) : (baseDir + href);
        String[] parts = combined.split("/");
        List<String> norm = new ArrayList<>();
        for (String p : parts) {
            if (p.isEmpty() || ".".equals(p)) {
                continue;
            }
            if ("..".equals(p)) {
                if (!norm.isEmpty()) {
                    norm.remove(norm.size() - 1);
                }
            } else {
                norm.add(p);
            }
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < norm.size(); i++) {
            if (i > 0) out.append('/');
            out.append(norm.get(i));
        }
        return out.toString();
    }

    private static int indexOf(CharSequence text, String needle, int fromIndex) {
        int max = text.length() - needle.length();
        for (int i = Math.max(0, fromIndex); i <= max; i++) {
            boolean match = true;
            for (int j = 0; j < needle.length(); j++) {
                if (text.charAt(i + j) != needle.charAt(j)) {
                    match = false;
                    break;
                }
            }
            if (match) return i;
        }
        return -1;
    }
}
