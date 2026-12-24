package io.github.mcank845.reader.util;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Strips leading inline TOC spine pages (e.g. TomatoNovelDownloader's "目录 / 点击章节标题可跳转到
 * 对应正文位置。" XHTML page or EPUB 3 nav document listed in spine) ONLY during Tomato
 * auto-import. Manual SAF imports are never passed through this cleaner.
 *
 * Pure JDK implementation (zero extra dependencies). Removes only the matching {@code <itemref>}
 * entries from OPF {@code <spine>} while keeping manifest/nav/NCX/cover/body chapters intact
 * and preserving EPUB {@code mimetype} as the first STORED zip entry.
 */
public final class TomatoTocCleaner {
    private static final int MAX_LEADING_SPINE_SCAN = 5;
    private static final String TOMATO_TOC_HINT = "点击章节标题可跳转到对应正文位置";
    private static final String TOMATO_TOC_HINT_ALT = "点击章节标题";

    private static final Pattern ROOTFILE_PATTERN =
            Pattern.compile("(?is)<(?:[a-zA-Z0-9_.-]+:)?rootfile\\b[^>]*>");
    private static final Pattern ITEM_PATTERN =
            Pattern.compile("(?is)<(?:[a-zA-Z0-9_.-]+:)?item\\b([^>]*?)/?>");
    private static final Pattern ITEMREF_PATTERN =
            Pattern.compile("(?is)<(?:[a-zA-Z0-9_.-]+:)?itemref\\b([^>]*?)(?:/>|>\\s*</(?:[a-zA-Z0-9_.-]+:)?itemref\\s*>)");
    private static final Pattern ATTR_PATTERN =
            Pattern.compile("(?is)([a-zA-Z0-9_.:-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");

    private static final Pattern STRIP_NON_VISIBLE =
            Pattern.compile("(?is)<!--.*?-->|<script\\b[^>]*>.*?</script>|<style\\b[^>]*>.*?</style>|<head\\b[^>]*>.*?</head>");
    private static final Pattern ANCHOR_PATTERN =
            Pattern.compile("(?is)<a\\b[^>]*\\bhref\\s*=\\s*(?:\"[^\"]*\"|'[^']*')[^>]*>(.*?)</a>");
    private static final Pattern HEADING_PATTERN =
            Pattern.compile("(?is)<h[1-3]\\b[^>]*>(.*?)</h[1-3]>");
    private static final Pattern TITLE_PATTERN =
            Pattern.compile("(?is)<title\\b[^>]*>(.*?)</title>");
    private static final Pattern BODY_PATTERN =
            Pattern.compile("(?is)<body\\b[^>]*>(.*)</body>");
    private static final Pattern TAG_PATTERN =
            Pattern.compile("(?is)<[^>]+>");
    private static final Pattern BLOCK_BREAK_PATTERN =
            Pattern.compile("(?is)</?(?:p|div|li|br|h[1-6]|tr|section|article)\\b[^>]*>");
    private static final Pattern NUMERIC_ENTITY_PATTERN =
            Pattern.compile("&#(x?[0-9a-fA-F]+);");

    static final class ManifestItem {
        final String id;
        final String href;
        final String properties;

        ManifestItem(String id, String href, String properties) {
            this.id = id;
            this.href = href;
            this.properties = properties == null ? "" : properties;
        }

        boolean hasProperty(String name) {
            if (properties.isEmpty()) {
                return false;
            }
            for (String token : properties.trim().split("\\s+")) {
                if (name.equals(token)) {
                    return true;
                }
            }
            return false;
        }
    }

    private TomatoTocCleaner() {
    }

    /**
     * Inspects {@code sourceEpub} and, if leading inline TOC spine item(s) are detected, writes a
     * cleaned copy to {@code destEpub} with only those {@code <itemref>} entries removed.
     *
     * @return number of removed spine itemrefs (0 if no changes were needed or file is encrypted/invalid)
     */
    public static int stripInlineTocFromEpub(File sourceEpub, File destEpub) throws IOException {
        if (sourceEpub == null || destEpub == null || !sourceEpub.isFile()) {
            return 0;
        }

        String opfPath;
        String updatedOpf;
        int removedCount;

        try (ZipFile zip = new ZipFile(sourceEpub)) {
            if (findEntry(zip, "META-INF/encryption.xml") != null) {
                return 0;
            }
            ZipEntry containerEntry = findEntry(zip, "META-INF/container.xml");
            if (containerEntry == null) {
                return 0;
            }
            String containerXml = readUtf8(zip, containerEntry);
            opfPath = extractOpfPath(containerXml);
            if (opfPath == null || opfPath.isEmpty()) {
                return 0;
            }
            ZipEntry opfEntry = findEntry(zip, opfPath);
            if (opfEntry == null) {
                return 0;
            }
            String opfContent = readUtf8(zip, opfEntry);
            String opfDir = dirOf(opfPath);

            Map<String, ManifestItem> manifest = parseManifest(opfContent);
            List<String> spineIds = parseSpineIds(opfContent);
            if (spineIds.size() <= 1) {
                return 0;
            }

            int scanLimit = Math.min(MAX_LEADING_SPINE_SCAN, spineIds.size());
            Set<String> removeIds = new LinkedHashSet<>();

            for (int i = 0; i < scanLimit; i++) {
                // Always keep at least one readable spine item.
                if (spineIds.size() - removeIds.size() <= 1) {
                    break;
                }
                String idref = spineIds.get(i);
                ManifestItem item = manifest.get(idref);
                if (item == null) {
                    continue;
                }
                String chapterPath = resolvePath(opfDir, item.href);
                ZipEntry chEntry = findEntry(zip, chapterPath);
                if (chEntry == null) {
                    continue;
                }
                String html = readUtf8(zip, chEntry);
                if (isInlineTocPage(html, item, chapterPath)) {
                    removeIds.add(idref);
                }
            }

            if (removeIds.isEmpty()) {
                return 0;
            }

            updatedOpf = removeSpineItemRefs(opfContent, removeIds);
            if (updatedOpf.equals(opfContent)) {
                return 0;
            }
            removedCount = removeIds.size();

            writeCleanedZip(zip, opfEntry.getName(), updatedOpf.getBytes(StandardCharsets.UTF_8), destEpub);
        }

        return removedCount;
    }

    static boolean isInlineTocPage(String html, ManifestItem item, String zipPath) {
        if (html == null) {
            return false;
        }
        // EPUB 3 navigation document placed directly in spine is always a TOC page.
        if (item != null && item.hasProperty("nav")) {
            return true;
        }

        String visibleAll = extractVisibleText(html, false);
        String bodyHtml = extractBodyHtml(html);
        String visibleBody = extractVisibleText(bodyHtml, false);
        String visibleLines = extractVisibleText(bodyHtml, true);

        int anchorCount = 0;
        int anchorTextLen = 0;
        Matcher am = ANCHOR_PATTERN.matcher(bodyHtml);
        while (am.find()) {
            anchorCount++;
            anchorTextLen += stripTagsAndNormalize(am.group(1)).length();
        }

        // Signal A: exact Tomato inline TOC page instruction text + at least 1 chapter link.
        if ((visibleBody.contains(TOMATO_TOC_HINT)
                || (visibleBody.contains(TOMATO_TOC_HINT_ALT) && visibleBody.contains("跳转")))
                && anchorCount >= 1) {
            return true;
        }

        // Signal B: heading/title/first line (or toc filename) says "目录"/"Contents" + link-dense body.
        boolean headingIsToc = hasTocHeadingOrTitle(html, bodyHtml, visibleLines) || hasTocFileName(zipPath);
        if (headingIsToc && anchorCount >= 3) {
            int bodyLen = visibleBody.length();
            if (bodyLen == 0) {
                return false;
            }
            if (anchorTextLen * 100 >= bodyLen * 45) {
                return true;
            }
            // Fallback when short volume headers / hint text surround links.
            int nonLinkLen = Math.max(0, bodyLen - anchorTextLen);
            return nonLinkLen <= 120;
        }

        // Signal C: very short leading page titled exactly "目录" with 2+ links (e.g. short test book).
        if (headingIsToc && anchorCount >= 2 && visibleAll.length() <= 400
                && anchorTextLen * 100 >= Math.max(1, visibleBody.length()) * 40) {
            return true;
        }

        return false;
    }

    private static boolean hasTocHeadingOrTitle(String fullHtml, String bodyHtml, String visibleLines) {
        Matcher hm = HEADING_PATTERN.matcher(bodyHtml);
        if (hm.find()) {
            String h = stripTagsAndNormalize(hm.group(1));
            if (isTocLabel(h)) {
                return true;
            }
        }
        Matcher tm = TITLE_PATTERN.matcher(fullHtml);
        if (tm.find()) {
            String t = stripTagsAndNormalize(tm.group(1));
            if (isTocLabel(t)) {
                return true;
            }
        }
        for (String line : visibleLines.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                return isTocLabel(trimmed);
            }
        }
        return false;
    }

    private static boolean isTocLabel(String raw) {
        if (raw == null) {
            return false;
        }
        String norm = raw.replaceAll("[\\s\\p{Punct}：:·•—–-]+", "").toLowerCase(Locale.ROOT);
        return "目录".equals(norm)
                || "章节目录".equals(norm)
                || "正文目录".equals(norm)
                || "contents".equals(norm)
                || "tableofcontents".equals(norm);
    }

    private static boolean hasTocFileName(String zipPath) {
        if (zipPath == null || zipPath.isEmpty()) {
            return false;
        }
        String lower = zipPath.toLowerCase(Locale.ROOT);
        int slash = lower.lastIndexOf('/');
        String file = slash >= 0 ? lower.substring(slash + 1) : lower;
        return file.matches("(?:.*[_-])?(?:toc|nav|contents|mulu)\\.(?:xhtml|html|htm)");
    }

    private static String extractOpfPath(String containerXml) {
        if (containerXml == null) {
            return null;
        }
        Matcher rm = ROOTFILE_PATTERN.matcher(containerXml);
        while (rm.find()) {
            Map<String, String> attrs = parseAttrs(rm.group());
            String fp = attrs.get("full-path");
            if (fp != null && !fp.trim().isEmpty()) {
                return urlDecode(fp.trim());
            }
        }
        return null;
    }

    private static Map<String, ManifestItem> parseManifest(String opf) {
        Map<String, ManifestItem> map = new LinkedHashMap<>();
        int start = indexOfTag(opf, "manifest", true);
        int end = indexOfTag(opf, "manifest", false);
        String section = (start >= 0 && end > start) ? opf.substring(start, end) : opf;
        Matcher m = ITEM_PATTERN.matcher(section);
        while (m.find()) {
            Map<String, String> attrs = parseAttrs(m.group(1));
            String id = attrs.get("id");
            String href = attrs.get("href");
            if (id != null && !id.isEmpty() && href != null && !href.isEmpty()) {
                map.put(id, new ManifestItem(id, href, attrs.get("properties")));
            }
        }
        return map;
    }

    private static List<String> parseSpineIds(String opf) {
        List<String> ids = new ArrayList<>();
        int start = indexOfTag(opf, "spine", true);
        int end = indexOfTag(opf, "spine", false);
        if (start < 0 || end <= start) {
            return ids;
        }
        String section = opf.substring(start, end);
        Matcher m = ITEMREF_PATTERN.matcher(section);
        while (m.find()) {
            Map<String, String> attrs = parseAttrs(m.group(1));
            String idref = attrs.get("idref");
            if (idref != null && !idref.isEmpty()) {
                ids.add(idref);
            }
        }
        return ids;
    }

    private static String removeSpineItemRefs(String opf, Set<String> removeIds) {
        int start = indexOfTag(opf, "spine", true);
        int end = indexOfTag(opf, "spine", false);
        if (start < 0 || end <= start) {
            return opf;
        }
        String before = opf.substring(0, start);
        String spine = opf.substring(start, end);
        String after = opf.substring(end);

        for (String id : removeIds) {
            Pattern p = Pattern.compile(
                    "[ \\t]*<(?:[a-zA-Z0-9_.-]+:)?itemref\\b[^>]*\\sidref\\s*=\\s*[\"']"
                            + Pattern.quote(id)
                            + "[\"'][^>]*?(?:/>|>\\s*</(?:[a-zA-Z0-9_.-]+:)?itemref\\s*>)\\r?\\n?",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL
            );
            spine = p.matcher(spine).replaceAll("");
        }
        return before + spine + after;
    }

    private static int indexOfTag(String xml, String localName, boolean open) {
        Pattern p = open
                ? Pattern.compile("(?is)<(?:[a-zA-Z0-9_.-]+:)?" + Pattern.quote(localName) + "\\b[^>]*>")
                : Pattern.compile("(?is)</(?:[a-zA-Z0-9_.-]+:)?" + Pattern.quote(localName) + "\\s*>");
        Matcher m = p.matcher(xml);
        if (!m.find()) {
            return -1;
        }
        return open ? m.end() : m.start();
    }

    private static Map<String, String> parseAttrs(String tagText) {
        Map<String, String> map = new HashMap<>();
        Matcher m = ATTR_PATTERN.matcher(tagText);
        while (m.find()) {
            String key = m.group(1).toLowerCase(Locale.ROOT);
            String val = m.group(2) != null ? m.group(2) : m.group(3);
            map.put(key, val == null ? "" : val);
        }
        return map;
    }

    private static void writeCleanedZip(ZipFile src, String opfEntryName, byte[] newOpfBytes, File dest)
            throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(dest))) {
            // EPUB spec: mimetype MUST be first entry and STORED (uncompressed).
            ZipEntry mimeSrc = findEntry(src, "mimetype");
            if (mimeSrc != null) {
                byte[] mimeBytes = readBytes(src, mimeSrc);
                writeStoredEntry(zos, "mimetype", mimeBytes);
            }
            Enumeration<? extends ZipEntry> entries = src.entries();
            byte[] buf = new byte[16 * 1024];
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();
                if ("mimetype".equalsIgnoreCase(name)) {
                    continue;
                }
                if (e.isDirectory()) {
                    ZipEntry dirEntry = new ZipEntry(name);
                    zos.putNextEntry(dirEntry);
                    zos.closeEntry();
                    continue;
                }
                ZipEntry outEntry = new ZipEntry(name);
                zos.putNextEntry(outEntry);
                if (name.equals(opfEntryName)) {
                    zos.write(newOpfBytes);
                } else {
                    try (InputStream in = src.getInputStream(e)) {
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            zos.write(buf, 0, n);
                        }
                    }
                }
                zos.closeEntry();
            }
        }
    }

    private static void writeStoredEntry(ZipOutputStream zos, String name, byte[] data) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(data.length);
        entry.setCompressedSize(data.length);
        CRC32 crc = new CRC32();
        crc.update(data);
        entry.setCrc(crc.getValue());
        zos.putNextEntry(entry);
        zos.write(data);
        zos.closeEntry();
    }

    private static ZipEntry findEntry(ZipFile zip, String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        ZipEntry exact = zip.getEntry(path);
        if (exact != null) {
            return exact;
        }
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (e.getName().equalsIgnoreCase(path)) {
                return e;
            }
        }
        return null;
    }

    private static String readUtf8(ZipFile zip, ZipEntry entry) throws IOException {
        return new String(readBytes(zip, entry), StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream in = zip.getInputStream(entry);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static String extractBodyHtml(String html) {
        Matcher m = BODY_PATTERN.matcher(html);
        return m.find() ? m.group(1) : html;
    }

    private static String extractVisibleText(String html, boolean keepLineBreaks) {
        String s = STRIP_NON_VISIBLE.matcher(html).replaceAll(" ");
        if (keepLineBreaks) {
            s = BLOCK_BREAK_PATTERN.matcher(s).replaceAll("\n");
            s = TAG_PATTERN.matcher(s).replaceAll("");
            s = decodeEntities(s);
            return s.replaceAll("[ \\t\\r]+", " ").replaceAll("\\n+", "\n").trim();
        }
        return stripTagsAndNormalize(s);
    }

    private static String stripTagsAndNormalize(String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }
        String s = TAG_PATTERN.matcher(html).replaceAll(" ");
        s = decodeEntities(s);
        return s.replaceAll("\\s+", " ").trim();
    }

    private static String decodeEntities(String s) {
        if (s.indexOf('&') < 0) {
            return s;
        }
        String out = s.replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'");
        if (out.indexOf("&#") >= 0) {
            Matcher m = NUMERIC_ENTITY_PATTERN.matcher(out);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                try {
                    String num = m.group(1);
                    int cp = (num.startsWith("x") || num.startsWith("X"))
                            ? Integer.parseInt(num.substring(1), 16)
                            : Integer.parseInt(num, 10);
                    m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
                } catch (Throwable ignored) {
                    m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
                }
            }
            m.appendTail(sb);
            out = sb.toString();
        }
        return out;
    }

    private static String dirOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash + 1);
    }

    private static String resolvePath(String baseDir, String rawHref) {
        if (rawHref == null || rawHref.isEmpty()) {
            return "";
        }
        String h = rawHref;
        int hash = h.indexOf('#');
        if (hash >= 0) {
            h = h.substring(0, hash);
        }
        int q = h.indexOf('?');
        if (q >= 0) {
            h = h.substring(0, q);
        }
        h = urlDecode(h).replace('\\', '/');
        String combined = h.startsWith("/") ? h.substring(1) : (baseDir + h);
        Deque<String> stack = new ArrayDeque<>();
        for (String seg : combined.split("/")) {
            if (seg.isEmpty() || ".".equals(seg)) {
                continue;
            }
            if ("..".equals(seg)) {
                if (!stack.isEmpty()) {
                    stack.removeLast();
                }
            } else {
                stack.addLast(seg);
            }
        }
        return String.join("/", stack);
    }

    private static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8.name());
        } catch (Throwable ignored) {
            return s;
        }
    }
}
