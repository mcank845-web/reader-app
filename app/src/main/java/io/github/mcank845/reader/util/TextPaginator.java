package io.github.mcank845.reader.util;

import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.util.ArrayList;
import java.util.List;

/**
 * Exact line-boundary paginator for TXT chapters using StaticLayout (API 26+).
 * Pages tile [0, text.length()) without gaps, overlaps, or empty pages.
 */
public final class TextPaginator {
    public static final class PageSpan {
        public final int start;
        public final int end;

        public PageSpan(int start, int end) {
            this.start = start;
            this.end = end;
        }
    }

    private static final int CHUNK_SIZE = 120_000;

    private TextPaginator() {
    }

    public static List<PageSpan> paginate(
            CharSequence text,
            int widthPx,
            int heightPx,
            TextPaint paint,
            float lineSpacingMult
    ) {
        List<PageSpan> pages = new ArrayList<>();
        if (text == null || text.length() == 0) {
            pages.add(new PageSpan(0, 0));
            return pages;
        }
        int w = Math.max(1, widthPx);
        int h = Math.max(1, heightPx);
        int total = text.length();
        int offset = 0;

        while (offset < total) {
            int end = Math.min(total, offset + CHUNK_SIZE);
            if (end < total) {
                int nl = lastNewline(text, offset + CHUNK_SIZE / 2, end);
                if (nl > offset) {
                    end = nl + 1;
                }
            }
            CharSequence slice = text.subSequence(offset, end);
            @SuppressWarnings("deprecation")
            StaticLayout layout = new StaticLayout(
                    slice, paint, w, Layout.Alignment.ALIGN_NORMAL,
                    lineSpacingMult, 0f, false);
            int lineCount = layout.getLineCount();
            int pageStartLine = 0;
            while (pageStartLine < lineCount) {
                int topY = layout.getLineTop(pageStartLine);
                int bottomLimit = topY + h;
                int lastFitLine = pageStartLine;
                while (lastFitLine + 1 < lineCount && layout.getLineBottom(lastFitLine + 1) <= bottomLimit) {
                    lastFitLine++;
                }
                int s = offset + layout.getLineStart(pageStartLine);
                int e = offset + layout.getLineEnd(lastFitLine);
                if (e > s) {
                    pages.add(new PageSpan(s, e));
                }
                pageStartLine = lastFitLine + 1;
            }
            offset = end;
        }

        if (pages.isEmpty()) {
            pages.add(new PageSpan(0, total));
        }
        return pages;
    }

    public static int findPageForOffset(List<PageSpan> pages, int charOffset) {
        if (pages == null || pages.isEmpty()) {
            return 0;
        }
        for (int i = 0; i < pages.size(); i++) {
            PageSpan p = pages.get(i);
            if (charOffset >= p.start && charOffset < p.end) {
                return i;
            }
        }
        return charOffset <= 0 ? 0 : pages.size() - 1;
    }

    private static int lastNewline(CharSequence text, int from, int to) {
        for (int i = to - 1; i >= from; i--) {
            if (text.charAt(i) == '\n') {
                return i;
            }
        }
        return -1;
    }
}
