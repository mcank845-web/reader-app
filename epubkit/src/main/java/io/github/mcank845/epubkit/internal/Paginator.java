package io.github.mcank845.epubkit.internal;

import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import io.github.mcank845.epubkit.Page;
import io.github.mcank845.epubkit.PageParams;

import java.util.ArrayList;
import java.util.List;

/**
 * 分页器：{@code Spanned + 宽高 + 字号 + 行距} → 页列表（{@code [start,end)} 字符区间）。
 *
 * <p>正确性约束（由构造保证）：
 * <ul>
 *   <li>所有页首尾相接、无重叠、无遗漏：拼起来 == 原文；</li>
 *   <li>分页边界只落在「行」边界上，一行不会被拆到两页；</li>
 *   <li>单行高度超过页高时（超大图），该页只含这一行（不丢字）。</li>
 * </ul>
 *
 * <p>大章保护：超过 {@link #BLOCK_CHARS} 字符的文本按块测量
 * （每块独立 StaticLayout，行底坐标按块高累加为全局坐标），
 * 避免一次性全量测量卡死，同时保持全局行序连续。
 */
public final class Paginator {

    /** 单块测量字符数（约 200KB 文本/块）。 */
    static final int BLOCK_CHARS = 200_000;

    private Paginator() {
    }

    /** 一行：字符区间 + 全局行底 y。 */
    private static final class Line {
        final int start;
        final int end;
        final int bottom;

        Line(int start, int end, int bottom) {
            this.start = start;
            this.end = end;
            this.bottom = bottom;
        }
    }

    /**
     * 分页。
     *
     * @throws IllegalArgumentException 参数非法（宽高字号 ≤ 0 等）
     */
    public static List<Page> paginate(android.text.Spanned text, PageParams params) {
        if (params == null) {
            throw new IllegalArgumentException("params is null");
        }
        int width = params.getWidthPx();
        int height = params.getHeightPx();
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("widthPx/heightPx must be > 0");
        }
        if (text == null) {
            text = new android.text.SpannableStringBuilder("");
        }
        int len = text.length();
        if (len == 0) {
            return new ArrayList<>(); // 空文本 → 无页（无空页）
        }

        TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        paint.setTextSize(params.getFontSizePx());
        if (params.getTypeface() != null) {
            paint.setTypeface(params.getTypeface());
        }
        final float spacingMultiplier = params.getLineSpacingMultiplier();
        final float spacingAdd = params.getLineSpacingAddPx();

        // 1) 分块测量，收集全局行序
        List<Line> lines = new ArrayList<>();
        int globalOffset = 0;
        int offset = 0;
        while (offset < len) {
            int blockLen = Math.min(BLOCK_CHARS, len - offset);
            CharSequence block = text.subSequence(offset, offset + blockLen);
            StaticLayout layout = buildLayout(block, paint, width, spacingMultiplier, spacingAdd);
            int lineCount = layout.getLineCount();
            if (lineCount > 0) {
                for (int i = 0; i < lineCount; i++) {
                    int start = offset + layout.getLineStart(i);
                    int end = offset + layout.getLineEnd(i);
                    if (start >= end) {
                        continue; // 空行（无字符），不参与分页区间
                    }
                    lines.add(new Line(start, end, globalOffset + layout.getLineBottom(i)));
                }
                globalOffset += layout.getHeight();
            } else {
                // StaticLayout 异常防御：块有内容但零行，整块作为一行
                lines.add(new Line(offset, offset + blockLen, globalOffset + height));
                globalOffset += height;
            }
            offset += blockLen;
        }
        if (lines.isEmpty()) {
            return new ArrayList<>();
        }

        // 2) 行 → 页：页首 = 页首行上沿（前一行的行底），页高 = 末行底 - 页首上沿
        List<Page> pages = new ArrayList<>();
        int s = 0;
        while (s < lines.size()) {
            int top = lineTop(lines, s);
            int e = s;
            while (e + 1 < lines.size() && lines.get(e + 1).bottom - top <= height) {
                e++;
            }
            pages.add(new Page(lines.get(s).start, lines.get(e).end));
            s = e + 1;
        }
        return pages;
    }

    /** 行 s 的上沿 y：首行为 0，否则为前一行的行底。 */
    private static int lineTop(List<Line> lines, int s) {
        return s == 0 ? 0 : lines.get(s - 1).bottom;
    }

    @SuppressWarnings("deprecation")
    private static StaticLayout buildLayout(CharSequence text, TextPaint paint, int width,
                                            float spacingMultiplier, float spacingAdd) {
        // 兼容 API 26 的行距设置（Builder 无 setSpacing*，旧构造器仍可用）
        return new StaticLayout(text, paint, width, Layout.Alignment.ALIGN_NORMAL,
                spacingMultiplier, spacingAdd, true);
    }
}
