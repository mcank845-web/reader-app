package io.github.mcank845.epubkit;

/**
 * 分页结果中的一页：{@code [start, end)} 字符区间（左闭右开）。
 *
 * <p>所有页的区间首尾相接、无重叠、无遗漏：
 * {@code page[0].start == 0}，{@code page[i].end == page[i+1].start}，
 * 最后一页的 {@code end == text.length()}。把每页
 * {@link #extract(CharSequence)} 拼起来就是原文（不丢字、不重复）。
 */
public final class Page {
    private final int start;
    private final int end;

    public Page(int start, int end) {
        this.start = start;
        this.end = end;
    }

    /** 本页第一个字符下标（含）。 */
    public int getStart() {
        return start;
    }

    /** 本页最后一个字符下标（不含）。 */
    public int getEnd() {
        return end;
    }

    /** 本页是否为空区间（end &lt; start 的非法构造；正常分页不产出空页）。 */
    public boolean isEmpty() {
        return end < start;
    }

    /** 取出本页文本。 */
    public String extract(CharSequence text) {
        if (text == null) {
            return "";
        }
        int s = Math.max(0, start);
        int e = Math.min(text.length(), end);
        if (s >= e) {
            return "";
        }
        return text.subSequence(s, e).toString();
    }

    @Override
    public String toString() {
        return "Page[" + start + "," + end + ")";
    }
}
