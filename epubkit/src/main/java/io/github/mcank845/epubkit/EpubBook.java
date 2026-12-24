package io.github.mcank845.epubkit;

import fun.lzwi.epubime.epub.EpubChapter;
import fun.lzwi.epubime.parser.MetadataParser;
import fun.lzwi.epubime.parser.NavigationParser;
import fun.lzwi.epubime.parser.ResourceParser;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import java.io.Closeable;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.mcank845.epubkit.internal.ChapterTextRenderer;
import io.github.mcank845.epubkit.internal.EpubKitOpf;
import io.github.mcank845.epubkit.internal.EpubZip;
import io.github.mcank845.epubkit.internal.HrefResolver;
import io.github.mcank845.epubkit.internal.Paginator;
import io.github.mcank845.epubkit.internal.TocMapper;

/**
 * 一本打开的 EPUB：结构查询 + 章节正文 + 渲染 + 分页。
 *
 * <p>内存模型：{@code open} 只解析结构（小文件），正文按需从 zip 读；
 * 章节渲染结果做 4 章 LRU 缓存；zip 句柄由本类持有，{@link #close()}
 * 确定性关闭。整本书不会进内存。
 *
 * <p><b>耗时方法</b>（调用方需在后台线程调用）：
 * {@link #getChapterText(int)}、{@link #paginate}、
 * {@link #getChapterHtml(int)}（大章时）与 {@link #close()}。
 */
public final class EpubBook implements Closeable {

    private final File file;
    private final EpubZip zip;
    private final EpubKitOpf opf;
    private final List<TocNode> toc;
    private final Map<Integer, String> tocTitleByChapter;
    private final List<String> spineHrefs;

    private boolean closed;

    /** 章节渲染结果 LRU（4 章）。 */
    private final LinkedHashMap<Integer, android.text.Spanned> textCache =
            new LinkedHashMap<>(4, 0.75f, true) {
                private static final long serialVersionUID = 1L;

                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, android.text.Spanned> e) {
                    return size() > 4;
                }
            };

    /** 章内 {@code <title>} 缓存（懒解析；并发安全）。 */
    private final java.util.concurrent.ConcurrentHashMap<Integer, String> docTitleCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 封面字节（懒解析）。 */
    private byte[] cover;

    private EpubBook(File file, EpubZip zip, EpubKitOpf opf, List<TocNode> toc) {
        this.file = file;
        this.zip = zip;
        this.opf = opf;
        this.toc = Collections.unmodifiableList(toc);
        this.tocTitleByChapter = TocMapper.collectTitles(toc);
        List<String> hrefs = new ArrayList<>(opf.spine.size());
        for (int i = 0; i < opf.spine.size(); i++) {
            hrefs.add(opf.spine.get(i).href);
        }
        this.spineHrefs = Collections.unmodifiableList(hrefs);
    }

    /** 见 {@link EpubKit#open(File)}。 */
    static EpubBook open(File epubFile) throws EpubKitException {
        EpubZip zip = EpubZip.open(epubFile);

        // 加密检测：encryption.xml 存在即拒绝（不做解密）
        if (zip.hasEntry("META-INF/encryption.xml")) {
            zip.close();
            throw new EpubKitException(EpubKitException.Code.ENCRYPTED.name(),
                    "encrypted EPUB (META-INF/encryption.xml present); decryption is not supported");
        }

        String containerXml = zip.readText("META-INF/container.xml");
        if (containerXml == null) {
            zip.close();
            throw new EpubKitException(EpubKitException.Code.CORRUPT.name(),
                    "META-INF/container.xml not found in zip");
        }

        EpubKitOpf opf;
        try {
            opf = EpubKitOpf.parse(zip, containerXml);
        } catch (EpubKitException e) {
            zip.close();
            throw e;
        }

        // spine 章节文档必须真实存在（结构校验，防坏包）
        for (EpubKitOpf.SpineChapter chapter : opf.spine) {
            if (!zip.hasEntry(chapter.href)) {
                zip.close();
                throw new EpubKitException(EpubKitException.Code.CORRUPT.name(),
                        "spine chapter document not found in zip: " + chapter.href);
            }
        }

        // 目录：nav 优先，其次 ncx，再退 landmarks / page-list。
        // 目录是辅助信息：解析失败不致命（空目录），绝不崩。
        List<EpubChapter> tocSource = null;
        String tocBaseDir = null;
        try {
            if (opf.navPath != null) {
                String navContent = zip.readText(opf.navPath);
                if (navContent != null) {
                    tocSource = new NavigationParser().parseNav(navContent);
                    tocBaseDir = HrefResolver.dirOf(opf.navPath);
                }
            }
            if (tocSource == null && opf.ncxPath != null) {
                String ncxContent = zip.readText(opf.ncxPath);
                if (ncxContent != null) {
                    tocSource = new NavigationParser().parseNcx(ncxContent);
                    tocBaseDir = HrefResolver.dirOf(opf.ncxPath);
                }
            }
            if (tocSource == null && opf.navPath != null) {
                // nav 存在但 toc nav 缺失/为空时，退而用地标 / 页列表
                String navContent = zip.readText(opf.navPath);
                if (navContent != null) {
                    List<EpubChapter> landmarks = new NavigationParser().parseNavByType(navContent, "landmarks");
                    if (!landmarks.isEmpty()) {
                        tocSource = landmarks;
                    } else {
                        tocSource = new NavigationParser().parseNavByType(navContent, "page-list");
                    }
                    tocBaseDir = HrefResolver.dirOf(opf.navPath);
                }
            }
        } catch (Throwable t) {
            tocSource = null; // 目录坏了不影响正文阅读
        }
        List<TocNode> toc = (tocSource == null)
                ? Collections.emptyList()
                : TocMapper.map(tocSource, tocBaseDir == null ? "" : tocBaseDir, spineHrefsOf(opf));

        return new EpubBook(epubFile, zip, opf, toc);
    }

    private static List<String> spineHrefsOf(EpubKitOpf opf) {
        List<String> hrefs = new ArrayList<>(opf.spine.size());
        for (EpubKitOpf.SpineChapter c : opf.spine) {
            hrefs.add(c.href);
        }
        return hrefs;
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("EpubBook is closed: " + file.getName());
        }
    }

    /** 书名 / 作者 / 语言 / 封面 / EPUB 版本。 */
    public BookInfo getInfo() {
        checkOpen();
        fun.lzwi.epubime.epub.Metadata metadata = new MetadataParser().parseMetadata(
                opf.opfContent, opf.version);
        return new BookInfo(
                nullSafe(metadata.getTitle()),
                nullSafe(metadata.getCreator()),
                nullSafe(metadata.getLanguage()),
                getCover(),
                opf.version);
    }

    /** 按 spine 顺序的章数。 */
    public int getChapterCount() {
        checkOpen();
        return spineHrefs.size();
    }

    /**
     * 第 index 章（spine 顺序，0 起）。
     *
     * <p>标题优先级：目录标题 → 文档 {@code <title>} → 「第 N 章」（中文数字，
     * 1–99；超出回退阿拉伯数字）。
     */
    public ChapterRef getChapter(int index) {
        checkOpen();
        if (index < 0 || index >= spineHrefs.size()) {
            throw new IndexOutOfBoundsException("chapter index out of range: " + index
                    + " (count=" + spineHrefs.size() + ")");
        }
        String title = tocTitleByChapter.get(index);
        if (title == null || title.isEmpty()) {
            title = docTitle(index);
        }
        if (title == null || title.isEmpty()) {
            title = "第" + chineseNumeral(index + 1) + "章";
        }
        return new ChapterRef(title, spineHrefs.get(index));
    }

    /** 嵌套目录树（nav/ncx 层级原样保留）。 */
    public List<TocNode> getToc() {
        checkOpen();
        return toc;
    }

    /** 第 index 章的原始 XHTML（按 href 直接从 zip 读）。 */
    public String getChapterHtml(int index) throws EpubKitException {
        checkOpen();
        if (index < 0 || index >= spineHrefs.size()) {
            throw new IndexOutOfBoundsException("chapter index out of range: " + index);
        }
        String html = zip.readText(spineHrefs.get(index));
        if (html == null) {
            throw new EpubKitException(EpubKitException.Code.CORRUPT.name(),
                    "chapter document vanished from zip: " + spineHrefs.get(index));
        }
        return html;
    }

    /**
     * 第 index 章渲染好的正文（含图片 {@code ImageSpan}）。
     *
     * <p>耗时（后台线程调用）；结果 LRU 缓存。
     */
    public android.text.Spanned getChapterText(int index) throws EpubKitException {
        checkOpen();
        if (index < 0 || index >= spineHrefs.size()) {
            throw new IndexOutOfBoundsException("chapter index out of range: " + index);
        }
        synchronized (textCache) {
            android.text.Spanned cached = textCache.get(index);
            if (cached != null) {
                return cached;
            }
        }
        String html = getChapterHtml(index);
        String chapterDir = HrefResolver.dirOf(spineHrefs.get(index));
        android.text.Spanned spanned = ChapterTextRenderer.render(html, chapterDir, zip);
        synchronized (textCache) {
            textCache.put(index, spanned);
        }
        return spanned;
    }

    /**
     * 按「相对 OPF 目录的路径」取资源字节（图片等）。
     * 兼容两种传参：相对 OPF 目录（{@code images/pic.png}）或已规范化的
     * zip 根路径（{@code OEBPS/images/pic.png}，如 {@link ChapterRef#getHref()}
     * 的返回值）。条目不存在或读取失败均返回 null（不抛异常，方便渲染侧跳过）。
     */
    public byte[] getResource(String resolvedHref) throws EpubKitException {
        checkOpen();
        if (resolvedHref == null || resolvedHref.isEmpty()) {
            return null;
        }
        String path = HrefResolver.resolve(opf.opfDir, resolvedHref);
        byte[] data = readBytesQuiet(path);
        if (data == null && !path.equals(resolvedHref)
                && HrefResolver.looksLikeZipEntry(resolvedHref)) {
            // 调用方传的是 zip 根路径（已解析），直接按原样取
            data = readBytesQuiet(resolvedHref);
        }
        return data;
    }

    private byte[] readBytesQuiet(String path) {
        try {
            return zip.readBytes(path);
        } catch (EpubKitException e) {
            return null;
        }
    }

    /**
     * 分页：{@code Spanned + 宽高 + 字号 + 行距} → 页列表。
     * 页区间首尾相接，拼起来 == 原文（不丢字、不重复）。
     *
     * <p>耗时（后台线程调用）；大章分块测量。
     */
    public List<Page> paginate(android.text.Spanned text, PageParams params)
            throws EpubKitException {
        checkOpen();
        try {
            return Paginator.paginate(text, params);
        } catch (IllegalArgumentException e) {
            throw new EpubKitException(EpubKitException.Code.UNSUPPORTED.name(),
                    "invalid pagination params: " + e.getMessage());
        }
    }

    /** 封面字节（cover-image → meta cover → 第一张图兜底）；无封面返回 null。 */
    public byte[] getCover() {
        checkOpen();
        if (cover != null) {
            return cover;
        }
        cover = resolveCover();
        return cover;
    }

    private byte[] resolveCover() {
        // 1+2：vendored ResourceParser（cover-image 属性 → meta name=cover）
        String coverId = new ResourceParser(null).getCoverResourceId(opf.opfContent);
        if (coverId != null) {
            EpubKitOpf.ManifestItem item = opf.manifest.get(coverId);
            if (item != null) {
                byte[] data = readManifestBytes(item);
                if (data != null) {
                    return data;
                }
            }
        }
        // 3：第一张图片资源兜底
        for (EpubKitOpf.ManifestItem item : opf.manifest.values()) {
            if (item.mediaType != null && item.mediaType.startsWith("image/")) {
                byte[] data = readManifestBytes(item);
                if (data != null) {
                    return data;
                }
            }
        }
        return null;
    }

    private byte[] readManifestBytes(EpubKitOpf.ManifestItem item) {
        String path = HrefResolver.resolve(opf.opfDir, item.href);
        try {
            return zip.readBytes(path);
        } catch (EpubKitException e) {
            return null;
        }
    }

    /** 章内 {@code <title>}（懒解析并缓存）。 */
    private String docTitle(int index) {
        String cached = docTitleCache.get(index);
        if (cached != null) {
            return cached;
        }
        String title = null;
        try {
            String html = getChapterHtml(index);
            if (html != null) {
                Document doc = Jsoup.parse(html, "", Parser.xmlParser());
                Element titleEl = doc.selectFirst("title");
                if (titleEl != null && titleEl.text() != null) {
                    title = titleEl.text().trim();
                }
            }
        } catch (Throwable t) {
            title = null; // 标题解析失败不影响正文
        }
        if (title != null) {
            docTitleCache.put(index, title); // ConcurrentHashMap 不允许 null 值，只缓存非空
        }
        return title;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        synchronized (textCache) {
            textCache.clear();
        }
        docTitleCache.clear();
        zip.close();
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    /** 1..99 的中文数字（章节兜底标题用）。 */
    private static String chineseNumeral(int n) {
        if (n <= 0) {
            return String.valueOf(n);
        }
        String[] digits = {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九"};
        if (n < 10) {
            return digits[n];
        }
        if (n < 20) {
            return "十" + (n % 10 == 0 ? "" : digits[n % 10]);
        }
        if (n < 100) {
            int tens = n / 10;
            int ones = n % 10;
            return digits[tens] + "十" + (ones == 0 ? "" : digits[ones]);
        }
        return String.valueOf(n);
    }
}
