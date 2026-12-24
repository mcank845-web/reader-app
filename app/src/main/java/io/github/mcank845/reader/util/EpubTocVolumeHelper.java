package io.github.mcank845.reader.util;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * App-layer workaround for epubkit's vendored NavigationParser.parseNavList():
 * when an EPUB 3 nav.xhtml volume uses {@code <li><span>Volume 1</span><ol><li><a href="...">Ch1</a></li>...},
 * epubime calls selectFirst(li, "a") and mistakes the first child chapter title for the volume title.
 *
 * This helper maps each volume's first-child link text -> actual preceding {@code <span>} volume title
 * without modifying epubkit/.
 */
public final class EpubTocVolumeHelper {
    private static final Pattern SPAN_BEFORE_OL_FIRST_A = Pattern.compile(
            "(?is)<li\\b[^>]*>\\s*<span\\b[^>]*>(.*?)</span>\\s*<(?:ol|ul)\\b[^>]*>\\s*<li\\b[^>]*>\\s*<a\\b[^>]*>(.*?)</a>");
    private static final Pattern TAG_STRIP = Pattern.compile("(?is)<[^>]+>");
    private static final Pattern NAV_ITEM_PATTERN = Pattern.compile("(?is)<(?:[a-zA-Z0-9_.-]+:)?item\\b([^>]*?)/?>");
    private static final Pattern ATTR_PATTERN = Pattern.compile("(?is)([a-zA-Z0-9_.:-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");
    private static final Pattern ROOTFILE_PATTERN = Pattern.compile("(?is)<(?:[a-zA-Z0-9_.-]+:)?rootfile\\b[^>]*full-path\\s*=\\s*[\"']([^\"']+)[\"']");

    private EpubTocVolumeHelper() {
    }

    public static Map<String, String> readEpub3SpanVolumeTitles(File epubFile) {
        Map<String, String> result = new HashMap<>();
        if (epubFile == null || !epubFile.isFile()) {
            return result;
        }
        try (ZipFile zip = new ZipFile(epubFile)) {
            ZipEntry container = findEntry(zip, "META-INF/container.xml");
            if (container == null) return result;
            Matcher rfm = ROOTFILE_PATTERN.matcher(readUtf8(zip, container));
            if (!rfm.find()) return result;
            String opfPath = rfm.group(1).trim();
            ZipEntry opfEntry = findEntry(zip, opfPath);
            if (opfEntry == null) return result;
            String opf = readUtf8(zip, opfEntry);
            int slash = opfPath.lastIndexOf('/');
            String opfDir = slash < 0 ? "" : opfPath.substring(0, slash + 1);

            String navPath = null;
            Matcher im = NAV_ITEM_PATTERN.matcher(opf);
            while (im.find()) {
                Map<String, String> attrs = parseAttrs(im.group(1));
                String props = attrs.get("properties");
                String href = attrs.get("href");
                if (props != null && href != null) {
                    for (String tok : props.trim().split("\\s+")) {
                        if ("nav".equals(tok)) {
                            navPath = opfDir + href.trim();
                            break;
                        }
                    }
                }
                if (navPath != null) break;
            }
            if (navPath == null) return result;
            ZipEntry navEntry = findEntry(zip, navPath);
            if (navEntry == null) return result;
            String navHtml = readUtf8(zip, navEntry);

            Matcher m = SPAN_BEFORE_OL_FIRST_A.matcher(navHtml);
            while (m.find()) {
                String volTitle = clean(m.group(1));
                String firstChildTitle = clean(m.group(2));
                if (!volTitle.isEmpty() && !firstChildTitle.isEmpty()) {
                    result.putIfAbsent(firstChildTitle, volTitle);
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    private static String clean(String raw) {
        if (raw == null) return "";
        return TAG_STRIP.matcher(raw).replaceAll(" ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static Map<String, String> parseAttrs(String s) {
        Map<String, String> map = new HashMap<>();
        Matcher m = ATTR_PATTERN.matcher(s);
        while (m.find()) {
            map.put(m.group(1).toLowerCase(), m.group(2) != null ? m.group(2) : m.group(3));
        }
        return map;
    }

    private static ZipEntry findEntry(ZipFile zip, String path) {
        ZipEntry exact = zip.getEntry(path);
        if (exact != null) return exact;
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (e.getName().equalsIgnoreCase(path)) {
                return e;
            }
        }
        return null;
    }

    private static String readUtf8(ZipFile zip, ZipEntry entry) throws Exception {
        try (InputStream in = zip.getInputStream(entry);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
