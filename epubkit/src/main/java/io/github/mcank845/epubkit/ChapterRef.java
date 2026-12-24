package io.github.mcank845.epubkit;

/**
 * 一个 spine 章节的引用：标题 + 章节文档在 zip 内的路径。
 *
 * <p>{@code href} 为「相对 OPF 所在目录」的规范化路径（已 URL decode、
 * 去 {@code #锚点}、规范化 {@code ../}），可直接传给
 * {@link EpubBook#getResource(String)}。
 */
public final class ChapterRef {
    private final String title;
    private final String href;

    public ChapterRef(String title, String href) {
        this.title = title;
        this.href = href;
    }

    /** 章节标题（目录标题 / 文档 {@code <title>} / 「第 N 章」兜底，见 README）。 */
    public String getTitle() {
        return title;
    }

    /** 相对 OPF 目录的 zip 内路径（已去锚点）。 */
    public String getHref() {
        return href;
    }

    @Override
    public String toString() {
        return "ChapterRef{title='" + title + "', href='" + href + "'}";
    }
}
