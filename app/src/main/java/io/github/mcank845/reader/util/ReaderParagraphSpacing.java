package io.github.mcank845.reader.util;

import android.graphics.Paint;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.LineHeightSpan;

/**
 * Applies extra paragraph spacing purely as a visual LineHeightSpan on lines ending with '\n',
 * keeping underlying character offsets 100% unchanged for notes, bookmarks, highlights, and search.
 */
public final class ReaderParagraphSpacing {
    private ReaderParagraphSpacing() {
    }

    public static CharSequence apply(CharSequence source, int extraParagraphPx) {
        if (source == null || extraParagraphPx <= 0 || source.length() == 0) {
            return source;
        }
        SpannableStringBuilder ssb = (source instanceof SpannableStringBuilder)
                ? (SpannableStringBuilder) source
                : new SpannableStringBuilder(source);
        int len = ssb.length();
        for (int i = 0; i < len; i++) {
            if (ssb.charAt(i) == '\n') {
                // Skip pure blank lines? Apply on the '\n' break so each paragraph has trailing space.
                int start = Math.max(0, i);
                int end = Math.min(len, i + 1);
                ssb.setSpan(new ExtraBreakSpan(extraParagraphPx), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return ssb;
    }

    private static final class ExtraBreakSpan implements LineHeightSpan {
        private final int extraPx;

        ExtraBreakSpan(int extraPx) {
            this.extraPx = extraPx;
        }

        @Override
        public void chooseHeight(CharSequence text, int start, int end, int spanstartv,
                                 int lineHeight, Paint.FontMetricsInt fm) {
            if (fm != null) {
                fm.descent += extraPx;
                fm.bottom += extraPx;
            }
        }
    }
}
