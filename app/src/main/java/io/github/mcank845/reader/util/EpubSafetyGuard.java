package io.github.mcank845.reader.util;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 1.14.0 Preflight safety validator for wild EPUB files (runs in app layer without touching epubkit/).
 * Defends against:
 * - zip bombs (excessive entry count, single entry size, total uncompressed size, compression ratio)
 * - path traversal ("..", absolute paths, backslashes)
 * - XML external entity declarations (XXE: <!DOCTYPE ... <!ENTITY)
 */
public final class EpubSafetyGuard {
    public static final int MAX_ENTRIES = 5000;
    public static final long MAX_SINGLE_ENTRY_BYTES = 50L * 1024L * 1024L;
    public static final long MAX_TOTAL_UNCOMPRESSED_BYTES = 300L * 1024L * 1024L;
    public static final long RATIO_CHECK_MIN_BYTES = 1024L * 1024L;
    public static final double MAX_COMPRESSION_RATIO = 150.0;
    private static final int XML_INSPECT_LIMIT = 64 * 1024;

    public static final class CheckResult {
        public final boolean safe;
        public final String reason;

        private CheckResult(boolean safe, String reason) {
            this.safe = safe;
            this.reason = reason;
        }

        public static CheckResult ok() {
            return new CheckResult(true, null);
        }

        public static CheckResult fail(String reason) {
            return new CheckResult(false, reason);
        }
    }

    private EpubSafetyGuard() {
    }

    public static boolean isSafeEntryName(String name) {
        if (name == null || name.isEmpty()) return false;
        if (name.startsWith("/") || name.startsWith("\\")) return false;
        if (name.contains("\\")) return false;
        if (name.length() >= 2 && Character.isLetter(name.charAt(0)) && name.charAt(1) == ':') return false;
        String[] parts = name.split("/");
        for (String p : parts) {
            if ("..".equals(p)) return false;
        }
        return true;
    }

    public static boolean containsXxeDeclaration(String xmlSnippet) {
        if (xmlSnippet == null || xmlSnippet.isEmpty()) return false;
        String upper = xmlSnippet.toUpperCase(Locale.ROOT);
        if (upper.contains("<!ENTITY") && (upper.contains("SYSTEM") || upper.contains("PUBLIC"))) {
            return true;
        }
        if (upper.contains("<!DOCTYPE") && upper.contains("<!ENTITY")) {
            return true;
        }
        return false;
    }

    public static CheckResult validate(File epubFile) {
        if (epubFile == null || !epubFile.isFile()) {
            return CheckResult.fail("文件不存在");
        }
        if (epubFile.length() <= 0L) {
            return CheckResult.fail("空文件（0 字节）");
        }
        try (ZipFile zip = new ZipFile(epubFile)) {
            int count = 0;
            long totalUncompressed = 0L;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                count++;
                if (count > MAX_ENTRIES) {
                    return CheckResult.fail("EPUB 内条目过多，疑似压缩炸弹");
                }
                String name = e.getName();
                if (!isSafeEntryName(name)) {
                    return CheckResult.fail("EPUB 含非法路径条目");
                }
                if (e.isDirectory()) continue;
                long size = e.getSize();
                long comp = e.getCompressedSize();
                if (size > MAX_SINGLE_ENTRY_BYTES) {
                    return CheckResult.fail("EPUB 单条目解压体积过大");
                }
                if (size > RATIO_CHECK_MIN_BYTES && comp > 0 && ((double) size / (double) comp) > MAX_COMPRESSION_RATIO) {
                    return CheckResult.fail("EPUB 压缩比异常，疑似压缩炸弹");
                }
                if (size > 0) {
                    totalUncompressed += size;
                    if (totalUncompressed > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                        return CheckResult.fail("EPUB 解压总体积超出安全上限");
                    }
                }
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".xml") || lower.endsWith(".opf") || lower.endsWith(".ncx")
                        || lower.endsWith(".xhtml") || lower.endsWith(".html")) {
                    String head = readHeadUtf8(zip, e, XML_INSPECT_LIMIT);
                    if (containsXxeDeclaration(head)) {
                        return CheckResult.fail("EPUB 含不安全的 XML 实体声明");
                    }
                }
            }
            if (count == 0) {
                return CheckResult.fail("EPUB 压缩包为空");
            }
            return CheckResult.ok();
        } catch (IOException ex) {
            return CheckResult.fail("EPUB 格式损坏或并非有效 ZIP 文件");
        } catch (Throwable t) {
            return CheckResult.fail("EPUB 安全校验失败");
        }
    }

    private static String readHeadUtf8(ZipFile zip, ZipEntry entry, int limit) {
        try (InputStream is = zip.getInputStream(entry)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.min(limit, 8192));
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while (total < limit && (n = is.read(buf, 0, Math.min(buf.length, limit - total))) != -1) {
                bos.write(buf, 0, n);
                total += n;
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }
}
