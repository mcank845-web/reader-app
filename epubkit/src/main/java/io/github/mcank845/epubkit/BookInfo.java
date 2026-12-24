package io.github.mcank845.epubkit;

/**
 * 书籍基本信息 + 封面。
 *
 * <p>封面按以下优先级取得，任一步成功即返回：
 * <ol>
 *   <li>OPF manifest 中 {@code properties="cover-image"} 的资源</li>
 *   <li>EPUB2 的 {@code <meta name="cover" content="id"/>}</li>
 *   <li>manifest 中第一张图片资源（兜底）</li>
 *   <li>以上都无 → {@code cover == null}</li>
 * </ol>
 */
public final class BookInfo {
    private final String title;
    private final String author;
    private final String language;
    private final byte[] cover;
    private final String epubVersion;

    public BookInfo(String title, String author, String language, byte[] cover, String epubVersion) {
        this.title = title;
        this.author = author;
        this.language = language;
        this.cover = cover;
        this.epubVersion = epubVersion;
    }

    /** 书名（可能为空字符串，不会为 null）。 */
    public String getTitle() {
        return title;
    }

    /** 作者（可能为空字符串，不会为 null）。 */
    public String getAuthor() {
        return author;
    }

    /** 语言代码（如 zh-CN，可能为空字符串）。 */
    public String getLanguage() {
        return language;
    }

    /** 封面字节（PNG/JPEG 原始字节）；没有封面时为 null。 */
    public byte[] getCover() {
        return cover;
    }

    /** EPUB 版本（"2.0" / "3.0" 等）。 */
    public String getEpubVersion() {
        return epubVersion;
    }

    @Override
    public String toString() {
        return "BookInfo{title='" + title + "', author='" + author
                + "', language='" + language + "', epubVersion='" + epubVersion
                + "', cover=" + (cover == null ? "null" : (cover.length + " bytes")) + "}";
    }
}
