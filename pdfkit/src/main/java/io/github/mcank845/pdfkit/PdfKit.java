package io.github.mcank845.pdfkit;

import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * pdfkit 入口：打开 PDF，得到可查询/渲染的 {@link PdfBook}。
 *
 * <pre>{@code
 * try (PdfBook book = PdfKit.open(new File(path))) {
 *     int pages = book.getPageCount();          // 后台线程
 *     PageSize size = book.getPageSize(0);      // 后台线程
 *     Bitmap bmp = book.renderPage(0, 600, 900); // 后台线程
 * }
 * }</pre>
 *
 * <p><b>线程约定：</b>{@code open / getPageSize / renderPage} 都是耗时方法，
 * 调用方必须在后台线程调用；{@code close()} 建议与打开在同一个线程。
 *
 * <p>模块只读不删传入的文件；SAF Uri 由调用方复制到 cache 再传 {@link File}。
 *
 * <p>错误分类（{@link PdfKitException#code}）：
 * <ul>
 *   <li>文件不存在 / 不可读 → {@code IO}</li>
 *   <li>头部不是 {@code %PDF-} → {@code NOT_PDF}</li>
 *   <li>渲染器报加密（SecurityException 或消息含 encrypt）→ {@code ENCRYPTED}</li>
 *   <li>头部对但渲染器解析失败 → {@code CORRUPT}</li>
 * </ul>
 */
public final class PdfKit {

    private static final String TAG = "PdfKit";

    /** PDF 头部 magic（"%PDF-" 前缀即认）。 */
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private PdfKit() {
    }

    /**
     * 打开 PDF：解析结构（页数、页尺寸），不渲染。
     *
     * @param pdfFile PDF 文件（调用方负责把 SAF Uri 复制到 cache 再传入；模块只读不删）
     * @throws PdfKitException NOT_PDF / CORRUPT / ENCRYPTED / IO
     * @throws IllegalArgumentException pdfFile 为 null
     */
    public static PdfBook open(File pdfFile) throws PdfKitException {
        if (pdfFile == null) {
            throw new IllegalArgumentException("pdfFile must not be null");
        }
        String name = pdfFile.getName();
        if (!pdfFile.exists() || !pdfFile.isFile() || !pdfFile.canRead()) {
            throw new PdfKitException(PdfKitException.IO, "file not readable: " + name);
        }
        if (!hasPdfMagic(pdfFile)) {
            throw new PdfKitException(PdfKitException.NOT_PDF, "not a PDF file: " + name);
        }

        ParcelFileDescriptor pfd = null;
        try {
            pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException e) {
            throw new PdfKitException(PdfKitException.IO, "open pfd failed: " + name, e);
        }

        PdfRenderer renderer = null;
        try {
            try {
                renderer = new PdfRenderer(pfd);
            } catch (SecurityException e) {
                throw encrypted(name, e);
            } catch (IOException e) {
                if (looksEncrypted(e)) {
                    throw encrypted(name, e);
                }
                throw new PdfKitException(PdfKitException.CORRUPT,
                        "PdfRenderer failed: " + name, e);
            }
            // getPageCount：native 边界，RuntimeException 归一化为 CORRUPT
            int pages = renderer.getPageCount();
            Log.i(TAG, "opened, pages=" + pages);
            return new PdfBook(renderer, pfd, pages);
        } catch (PdfKitException e) {
            closeQuietly(renderer);
            closeQuietly(pfd);
            throw e;
        } catch (RuntimeException e) {
            // new PdfRenderer / getPageCount 的 native 失败收口为 CORRUPT，
            // 不向调用方泄漏 RuntimeException（与 PdfBook 侧一致）
            closeQuietly(renderer);
            closeQuietly(pfd);
            throw new PdfKitException(PdfKitException.CORRUPT,
                    "open failed: " + name, e);
        }
    }

    /**
     * 头部是 {@code %PDF-} 才算 PDF（坏包文本文件 → NOT_PDF，不依赖渲染器报错）。
     *
     * @throws PdfKitException IO（头部读不出来）
     */
    private static boolean hasPdfMagic(File file) throws PdfKitException {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] head = new byte[PDF_MAGIC.length];
            int read = in.read(head);
            if (read != PDF_MAGIC.length) {
                return false;
            }
            for (int i = 0; i < PDF_MAGIC.length; i++) {
                if (head[i] != PDF_MAGIC[i]) {
                    return false;
                }
            }
            return true;
        } catch (IOException e) {
            // 可读性上面已查过；读头部失败按 IO 处理
            throw new PdfKitException(PdfKitException.IO, "read header failed", e);
        }
    }

    private static boolean looksEncrypted(Throwable t) {
        String message = t.getMessage();
        return message != null && message.toLowerCase().contains("encrypt");
    }

    private static PdfKitException encrypted(String name, Throwable cause) {
        return new PdfKitException(PdfKitException.ENCRYPTED,
                "PDF is encrypted: " + name, cause);
    }

    private static void closeQuietly(PdfRenderer renderer) {
        if (renderer != null) {
            try {
                renderer.close();
            } catch (RuntimeException ignored) {
                // 清理路径尽量不抛
            }
        }
    }

    private static void closeQuietly(ParcelFileDescriptor pfd) {
        if (pfd != null) {
            try {
                pfd.close();
            } catch (IOException ignored) {
                // 清理路径尽量不抛
            }
        }
    }
}
