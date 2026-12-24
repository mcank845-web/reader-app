package io.github.mcank845.epubkit.internal;

/**
 * EPUB 内部路径统一解析器。
 *
 * <p>背景：epubime 对 NCX 的路径是 {@code opfDir + href}，对 NAV 的 {@code src}
 * 是原样拼接，两套不一致；章节里 {@code <img src>} 又相对「章节文档所在目录」。
 * 本类统一为：
 * <ul>
 *   <li>以「基准目录」（OPF 目录 / 章节文档目录）为基准解析相对路径</li>
 *   <li>URL decode（{@code %2F} 等；注意 {@code +} 不转空格）</li>
 *   <li>去掉 {@code #锚点}（锚点单独返回）与 {@code ?query}</li>
 *   <li>规范化 {@code ./} 与 {@code ../}，越界回退到 zip 根（宽松模式）</li>
 * </ul>
 * 产出的是 zip 内条目的「正斜杠路径」，可直接查 {@link java.util.zip.ZipFile}。
 */
public final class HrefResolver {

    private HrefResolver() {
    }

    /** 去掉锚点后的路径；返回 {@code [path, anchor]}，anchor 无锚点为空串。 */
    public static String[] splitFragment(String href) {
        if (href == null) {
            return new String[]{"", ""};
        }
        int hash = href.indexOf('#');
        if (hash < 0) {
            return new String[]{href, ""};
        }
        return new String[]{href.substring(0, hash), href.substring(hash + 1)};
    }

    /**
     * 百分号解码（{@code +} 保留为字面加号，不做 query-form 解码）。
     * 字节按 UTF-8 重组（中文 %E4%B8%AD → 中）；解码失败时按 Latin-1 兜底。
     */
    public static String urlDecode(String s) {
        if (s == null || s.indexOf('%') < 0) {
            return s == null ? "" : s;
        }
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = hex(s.charAt(i + 1));
                int lo = hex(s.charAt(i + 2));
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            bytes.write(c);
        }
        byte[] raw = bytes.toByteArray();
        try {
            return new String(raw, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return new String(raw);
        }
    }

    private static int hex(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        return -1;
    }

    /** {@code OEBPS/ch1.xhtml} → {@code OEBPS/}；{@code book.opf} → {@code ""}。 */
    public static String dirOf(String path) {
        if (path == null) {
            return "";
        }
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash + 1);
    }

    /**
     * 解析相对引用：{@code baseDir + ref} → 规范化 zip 路径。
     *
     * <p>{@code ref} 会被 URL decode、去锚点与 query、规范化 {@code ../}；
     * {@code ..} 越界时按 zip 根截断（宽松，不抛异常）。返回的路径永不为 null。
     */
    public static String resolve(String baseDir, String ref) {
        if (ref == null) {
            return baseDir == null ? "" : baseDir;
        }
        String decoded = urlDecode(ref);
        // 去 query
        int q = decoded.indexOf('?');
        if (q >= 0) {
            decoded = decoded.substring(0, q);
        }
        String[] parts = splitFragment(decoded);
        String path = parts[0];
        if (path.isEmpty()) {
            return baseDir == null ? "" : baseDir;
        }
        if (path.charAt(0) == '/') {
            // 绝对路径：相对 zip 根，忽略基准目录
            return normalize(path.substring(1));
        }
        String joined = (baseDir == null ? "" : baseDir) + path;
        return normalize(joined);
    }

    /** 规范化段序列（去 ./ 与空段，.. 越界截断到根）。 */
    private static String normalize(String joined) {
        java.util.Deque<String> stack = new java.util.ArrayDeque<>();
        for (String seg : joined.split("/")) {
            if (seg.isEmpty() || ".".equals(seg)) {
                continue;
            }
            if ("..".equals(seg)) {
                if (!stack.isEmpty()) {
                    stack.pollLast();
                }
                // 越界：截断到 zip 根（宽松模式）
                continue;
            }
            stack.addLast(seg);
        }
        if (stack.isEmpty()) {
            return "";
        }
        return String.join("/", stack);
    }

    /** 解析锚点（已 decode）。无锚点返回空串。 */
    public static String anchorOf(String href) {
        return splitFragment(href)[1];
    }

    /** 路径是否像 zip 内条目名（拒绝绝对路径与反斜杠等怪异输入的粗校验）。 */
    public static boolean looksLikeZipEntry(String path) {
        if (path == null || path.isEmpty() || path.startsWith("/")) {
            return false;
        }
        return path.indexOf('\\') < 0 && path.indexOf('\0') < 0;
    }
}
