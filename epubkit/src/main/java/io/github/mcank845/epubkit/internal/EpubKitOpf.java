package io.github.mcank845.epubkit.internal;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.jsoup.parser.Parser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OPF 结构解析结果（container.xml → OPF → manifest/spine/metadata）。
 *
 * <p>epubime 完全不解析 {@code <spine><itemref>}，其「章节」= 目录（nav/ncx），
 * 于是「按阅读顺序读章节」这件事它做不到；本类补上：
 * <ul>
 *   <li>{@code manifest} 的 id → href/media-type 映射</li>
 *   <li>{@code spine itemref idref} 的阅读顺序 → {@link #spineHrefs}</li>
 *   <li>nav / ncx 导航文件路径（供 TOC 映射）</li>
 * </ul>
 */
public final class EpubKitOpf {

    /** manifest 条目。 */
    public static final class ManifestItem {
        public final String id;
        public final String href;        // 相对 OPF 目录（未规范化，读取时统一 resolve）
        public final String mediaType;
        public final String properties;  // 空格分隔，可能为空串

        ManifestItem(String id, String href, String mediaType, String properties) {
            this.id = id;
            this.href = href;
            this.mediaType = mediaType;
            this.properties = properties == null ? "" : properties;
        }

        public boolean hasProperty(String name) {
            if (properties.isEmpty()) {
                return false;
            }
            for (String p : properties.split(" ")) {
                if (p.equals(name)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** 一个 spine 章节（阅读顺序）。 */
    public static final class SpineChapter {
        public final String href;        // 相对 OPF 目录的规范化 zip 路径（已去锚点）
        public final String manifestId;

        SpineChapter(String href, String manifestId) {
            this.href = href;
            this.manifestId = manifestId;
        }
    }

    /** OPF 所在目录，如 {@code OEBPS/}。 */
    public final String opfDir;
    /** OPF 路径（zip 内）。 */
    public final String opfPath;
    /** EPUB 版本（package@version，默认 3.0）。 */
    public final String version;
    /** manifest：id → item（保持文档顺序）。 */
    public final Map<String, ManifestItem> manifest;
    /** spine 阅读顺序。 */
    public final List<SpineChapter> spine;
    /** nav 文档路径（无则 null）。 */
    public final String navPath;
    /** NCX 路径（无则 null）。 */
    public final String ncxPath;
    /** OPF 原文（元数据/封面解析复用，文件很小）。 */
    public final String opfContent;

    private EpubKitOpf(String opfDir, String opfPath, String version,
                       Map<String, ManifestItem> manifest, List<SpineChapter> spine,
                       String navPath, String ncxPath, String opfContent) {
        this.opfDir = opfDir;
        this.opfPath = opfPath;
        this.version = version;
        this.manifest = manifest;
        this.spine = spine;
        this.navPath = navPath;
        this.ncxPath = ncxPath;
        this.opfContent = opfContent;
    }

    /**
     * 解析 container.xml + OPF。
     *
     * @throws io.github.mcank845.epubkit.EpubKitException CORRUPT（结构损坏）
     */
    public static EpubKitOpf parse(EpubZip zip, String containerXml)
            throws io.github.mcank845.epubkit.EpubKitException {
        Document container = Jsoup.parse(containerXml, "", Parser.xmlParser());
        Element rootFile = container.selectFirst("rootfile");
        if (rootFile == null) {
            // 某些坏包无命名空间，退而求其次找 full-path 属性
            rootFile = container.selectFirst("[full-path]");
        }
        if (rootFile == null || rootFile.attr("full-path").isEmpty()) {
            throw new io.github.mcank845.epubkit.EpubKitException(
                    io.github.mcank845.epubkit.EpubKitException.Code.CORRUPT.name(),
                    "container.xml has no <rootfile full-path=...>");
        }
        // full-path 是 IRI 引用，规范允许 percent-encoding（如 OEBPS%2Fcontent.opf）；
        // 统一解码后再当 zip 条目名用（对无编码的路径是恒等变换）
        String opfPath = HrefResolver.urlDecode(rootFile.attr("full-path"));
        String opfDir = HrefResolver.dirOf(opfPath);

        String opfContent = zip.readText(opfPath);
        if (opfContent == null) {
            throw new io.github.mcank845.epubkit.EpubKitException(
                    io.github.mcank845.epubkit.EpubKitException.Code.CORRUPT.name(),
                    "OPF file declared by container.xml not found in zip: " + opfPath);
        }

        Document opf = Jsoup.parse(opfContent, "", Parser.xmlParser());
        Element pkg = opf.selectFirst("package");
        if (pkg == null) {
            throw new io.github.mcank845.epubkit.EpubKitException(
                    io.github.mcank845.epubkit.EpubKitException.Code.CORRUPT.name(),
                    "OPF has no <package> root element");
        }
        String version = pkg.attr("version");
        if (version == null || version.isEmpty()) {
            version = "3.0";
        }

        Map<String, ManifestItem> manifest = new LinkedHashMap<>();
        Elements items = opf.select("manifest > item");
        ManifestItem navItem = null;
        for (Element item : items) {
            String id = item.attr("id");
            String href = item.attr("href");
            if (id.isEmpty() || href.isEmpty()) {
                continue; // 坏条目跳过，不崩
            }
            ManifestItem entry = new ManifestItem(
                    id, href, item.attr("media-type"), item.attr("properties"));
            manifest.put(id, entry);
            if (entry.hasProperty("nav")) {
                navItem = entry;
            }
        }

        Element spineEl = opf.selectFirst("spine");
        if (spineEl == null) {
            throw new io.github.mcank845.epubkit.EpubKitException(
                    io.github.mcank845.epubkit.EpubKitException.Code.CORRUPT.name(),
                    "OPF has no <spine> element");
        }
        List<SpineChapter> spine = new ArrayList<>();
        for (Element itemref : spineEl.select("itemref")) {
            String idref = itemref.attr("idref");
            ManifestItem item = manifest.get(idref);
            if (item == null) {
                throw new io.github.mcank845.epubkit.EpubKitException(
                        io.github.mcank845.epubkit.EpubKitException.Code.CORRUPT.name(),
                        "spine itemref references unknown manifest id: " + idref);
            }
            String href = HrefResolver.resolve(opfDir, item.href);
            if (href.isEmpty()) {
                throw new io.github.mcank845.epubkit.EpubKitException(
                        io.github.mcank845.epubkit.EpubKitException.Code.CORRUPT.name(),
                        "spine chapter resolves to empty path: " + idref);
            }
            spine.add(new SpineChapter(href, item.id));
        }
        if (spine.isEmpty()) {
            throw new io.github.mcank845.epubkit.EpubKitException(
                    io.github.mcank845.epubkit.EpubKitException.Code.CORRUPT.name(),
                    "spine has no <itemref> chapters");
        }

        // nav / ncx 导航源
        String navPath = navItem == null ? null : HrefResolver.resolve(opfDir, navItem.href);
        String ncxPath = null;
        String tocId = spineEl.attr("toc");
        if (!tocId.isEmpty()) {
            ManifestItem item = manifest.get(tocId);
            if (item != null) {
                ncxPath = HrefResolver.resolve(opfDir, item.href);
            }
        }

        return new EpubKitOpf(opfDir, opfPath, version, manifest, spine, navPath, ncxPath,
                opfContent);
    }
}
