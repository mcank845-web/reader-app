package io.github.mcank845.epubkit.internal;

import fun.lzwi.epubime.epub.EpubChapter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 nav / NCX 目录树映射成 {@link io.github.mcank845.epubkit.TocNode}：
 * 每个目录项的 href 以「导航文件所在目录」为基准解析后，在 spine 里
 * 找同 href 的章节下标；找不到为 -1（目录缺章 / 乱序都不影响 spine 顺序）。
 * 锚点（{@code #sec2}）单独保留，同章多目录项靠它区分。
 */
public final class TocMapper {

    private TocMapper() {
    }

    /**
     * @param tocNodes   nav/ncx 顶层节点树（vendored NavigationParser 的产出）
     * @param tocBaseDir 导航文件所在目录（相对 zip 根，如 {@code OEBPS/}）
     * @param spineHrefs spine 各章节的规范化 zip 路径
     */
    public static List<io.github.mcank845.epubkit.TocNode> map(List<EpubChapter> tocNodes,
                                                              String tocBaseDir,
                                                              List<String> spineHrefs) {
        Map<String, Integer> indexByHref = new HashMap<>();
        for (int i = 0; i < spineHrefs.size(); i++) {
            // 首个命中优先（spine 里同文档多次 itemref 时取第一次）
            indexByHref.putIfAbsent(spineHrefs.get(i), i);
        }
        List<io.github.mcank845.epubkit.TocNode> result = new ArrayList<>();
        if (tocNodes == null) {
            return result;
        }
        for (EpubChapter node : tocNodes) {
            io.github.mcank845.epubkit.TocNode mapped = mapNode(node, tocBaseDir, indexByHref);
            if (mapped != null) {
                result.add(mapped);
            }
        }
        return result;
    }

    private static io.github.mcank845.epubkit.TocNode mapNode(EpubChapter node,
                                                             String tocBaseDir,
                                                             Map<String, Integer> indexByHref) {
        String content = node.getContent();
        String title = node.getTitle();
        String href = "";
        String anchor = "";
        if (content != null && !content.isEmpty()) {
            String[] parts = HrefResolver.splitFragment(content);
            href = HrefResolver.resolve(tocBaseDir, parts[0]);
            anchor = HrefResolver.urlDecode(parts[1]);
        }
        List<io.github.mcank845.epubkit.TocNode> children = new ArrayList<>();
        if (node.hasChildren()) {
            for (EpubChapter child : node.getChildren()) {
                io.github.mcank845.epubkit.TocNode mapped = mapNode(child, tocBaseDir, indexByHref);
                if (mapped != null) {
                    children.add(mapped);
                }
            }
        }
        if (title == null) {
            title = "";
        }
        return new io.github.mcank845.epubkit.TocNode(
                title.trim(), indexByHref.getOrDefault(href, -1), anchor, children);
    }

    /**
     * 从已映射的 TOC 里收集「chapterIndex → 标题」（首个命中优先），
     * 供 spine 章节标题兜底使用。
     */
    public static Map<Integer, String> collectTitles(List<io.github.mcank845.epubkit.TocNode> toc) {
        Map<Integer, String> byChapter = new HashMap<>();
        collectTitlesRec(toc, byChapter);
        return byChapter;
    }

    private static void collectTitlesRec(List<io.github.mcank845.epubkit.TocNode> nodes,
                                         Map<Integer, String> byChapter) {
        if (nodes == null) {
            return;
        }
        for (io.github.mcank845.epubkit.TocNode node : nodes) {
            int idx = node.getChapterIndex();
            if (idx >= 0 && node.getTitle() != null && !node.getTitle().isEmpty()
                    && !byChapter.containsKey(idx)) {
                byChapter.put(idx, node.getTitle());
            }
            collectTitlesRec(node.getChildren(), byChapter);
        }
    }
}
