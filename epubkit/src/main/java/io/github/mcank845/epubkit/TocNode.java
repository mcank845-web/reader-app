package io.github.mcank845.epubkit;

import java.util.List;

/**
 * 目录（TOC）节点，嵌套结构（nav / NCX 的层级原样保留）。
 *
 * <p>{@code chapterIndex} 指向 {@link EpubBook#getChapter(int)} 的 spine 下标；
 * 目录项在 spine 中找不到对应文档时为 {@code -1}（目录缺章、乱序都不影响
 * spine 顺序本身）。{@code anchor} 为章节内锚点（如 {@code sec2}），
 * 同章多目录项靠 anchor 区分。
 */
public final class TocNode {
    private final String title;
    private final int chapterIndex;
    private final String anchor;
    private final List<TocNode> children;

    public TocNode(String title, int chapterIndex, String anchor, List<TocNode> children) {
        this.title = title;
        this.chapterIndex = chapterIndex;
        this.anchor = anchor;
        this.children = children == null ? java.util.Collections.emptyList() : children;
    }

    /** 目录项标题（可能为空字符串，不会为 null）。 */
    public String getTitle() {
        return title;
    }

    /** 对应 spine 章节下标；找不到时为 -1。 */
    public int getChapterIndex() {
        return chapterIndex;
    }

    /** 章节内锚点（无锚点为空字符串）。 */
    public String getAnchor() {
        return anchor;
    }

    /** 子目录项（只读列表，不会为 null）。 */
    public List<TocNode> getChildren() {
        return children;
    }

    @Override
    public String toString() {
        return "TocNode{" + title + " -> ch" + chapterIndex + "#" + anchor + "}";
    }
}
