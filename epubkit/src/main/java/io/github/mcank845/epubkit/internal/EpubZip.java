package io.github.mcank845.epubkit.internal;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.zip.ZipFile;

/**
 * 持有一个 EPUB zip 的句柄（{@link java.util.zip.ZipFile} 随机访问，
 * 按需读条目，不整本进内存）。由 {@link io.github.mcank845.epubkit.EpubBook}
 * 持有并在 {@code close()} 时确定性关闭。
 *
 * <p>不用 vendored epubime 的 {@code ZipUtils}：它把 ZipFile 放在
 * ThreadLocal 里（{@code ZipFileManager}），跨线程/生命周期管理不确定，
 * 不适合按书实例持有。PathValidator 思路在本类的白名单校验里保留。
 */
public final class EpubZip implements Closeable {

    /** zip 打开失败：不是 zip / 坏包。 */
    static final int ERR_NOT_EPUB = 0;
    /** IO 错误。 */
    static final int ERR_IO = 1;

    private final File file;
    private final ZipFile zip;

    private EpubZip(File file, ZipFile zip) {
        this.file = file;
        this.zip = zip;
    }

    /** 打开 zip；失败抛 {@link io.github.mcank845.epubkit.EpubKitException}。 */
    public static EpubZip open(File file) throws io.github.mcank845.epubkit.EpubKitException {
        if (file == null) {
            throw new io.github.mcank845.epubkit.EpubKitException(
                    io.github.mcank845.epubkit.EpubKitException.Code.NOT_EPUB.name(),
                    "epub file is null");
        }
        if (!file.isFile()) {
            throw new io.github.mcank845.epubkit.EpubKitException(
                    io.github.mcank845.epubkit.EpubKitException.Code.IO.name(),
                    "EPUB file not found or not a regular file: " + file.getPath());
        }
        try {
            return new EpubZip(file, new ZipFile(file));
        } catch (java.util.zip.ZipException e) {
            // 坏包：能打开但不是 zip，或 zip 结构损坏
            throw new io.github.mcank845.epubkit.EpubKitException(
                    io.github.mcank845.epubkit.EpubKitException.Code.NOT_EPUB.name(),
                    "not a valid zip / EPUB container: " + file.getName(), e);
        } catch (IOException e) {
            throw new io.github.mcank845.epubkit.EpubKitException(
                    io.github.mcank845.epubkit.EpubKitException.Code.IO.name(),
                    "failed to open EPUB file: " + file.getPath(), e);
        }
    }

    public File file() {
        return file;
    }

    public boolean hasEntry(String entryName) {
        if (!HrefResolver.looksLikeZipEntry(entryName)) {
            return false;
        }
        try {
            return zip.getEntry(entryName) != null;
        } catch (Exception e) {
            return false;
        }
    }

    /** 读文本（UTF-8）；条目不存在返回 null；IO 错误抛异常。 */
    public String readText(String entryName)
            throws io.github.mcank845.epubkit.EpubKitException {
        byte[] data = readBytes(entryName);
        return data == null ? null : new String(data, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 读字节；条目不存在返回 null；IO 错误抛异常。 */
    public byte[] readBytes(String entryName)
            throws io.github.mcank845.epubkit.EpubKitException {
        if (!HrefResolver.looksLikeZipEntry(entryName)) {
            return null;
        }
        try {
            java.util.zip.ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                return null;
            }
            try (java.io.InputStream in = zip.getInputStream(entry)) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(
                        (int) Math.min(Math.max(entry.getSize(), 0L), 8 * 1024 * 1024));
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            }
        } catch (IOException e) {
            throw new io.github.mcank845.epubkit.EpubKitException(
                    io.github.mcank845.epubkit.EpubKitException.Code.IO.name(),
                    "failed to read '" + entryName + "' from " + file.getName(), e);
        }
    }

    @Override
    public void close() {
        try {
            zip.close();
        } catch (IOException ignored) {
            // 关闭失败不掩盖业务错误
        }
    }
}
