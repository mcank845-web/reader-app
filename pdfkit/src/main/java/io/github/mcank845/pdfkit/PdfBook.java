package io.github.mcank845.pdfkit;

import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.Closeable;
import java.io.IOException;

import io.github.mcank845.pdfkit.internal.RenderSizeCalculator;

/**
 * 一本打开的 PDF：页数 / 页尺寸查询 + 页面渲染。
 *
 * <p>底层是 {@link PdfRenderer}（Android 系统自带），本类只做接口包装：
 * 打开时持有 {@link PdfRenderer} 与 {@link ParcelFileDescriptor}，
 * {@link #close()} 两个都确定性关闭（文件描述符不泄漏）。
 *
 * <p><b>耗时方法</b>（调用方必须在后台线程调用）：
 * {@link #getPageSize(int)}、{@link #renderPage(int, int, int)}、{@link #close()}。
 *
 * <p><b>线程约定：</b>{@code PdfRenderer} 不是线程安全的 ——
 * <b>一个 {@code PdfBook} 同一时刻只能在一个线程里使用</b>（打开、查询、渲染、
 * close 都在同一线程完成最稳）。跨线程请各自 open。
 *
 * <p>页码一律 0 基。页码越界抛 {@link PdfKitException}（code = {@code BAD_INDEX}），
 * 不抛 {@link ArrayIndexOutOfBoundsException}。
 */
public final class PdfBook implements Closeable {

    private static final String TAG = "PdfKit";

    private final PdfRenderer renderer;

    private final ParcelFileDescriptor pfd;

    private final int pageCount;

    private boolean closed;

    /**
     * package-private：生产路径由 {@link PdfKit#open} 调用（renderer 非空）；
     * JVM 单测可传 {@code null} renderer 只测不碰渲染器的方法
     * （页码校验 / close 幂等 / closed 后行为）。
     */
    PdfBook(PdfRenderer renderer, ParcelFileDescriptor pfd, int pageCount) {
        this.renderer = renderer;
        this.pfd = pfd;
        this.pageCount = pageCount;
    }

    /** 页数（0 基页码的上界）。 */
    public int getPageCount() {
        checkOpen();
        return pageCount;
    }

    /**
     * 第 pageIndex 页的尺寸（pt）。内部 openPage → 取宽高 → close page，
     * 不残留打开的页。
     *
     * @throws PdfKitException BAD_INDEX（页码越界）/ CORRUPT（页打不开）/ closed 后抛 IllegalStateException
     */
    public PageSize getPageSize(int pageIndex) throws PdfKitException {
        checkOpen();
        checkPageIndex(pageIndex);
        PdfRenderer.Page page = null;
        try {
            page = renderer.openPage(pageIndex);
            return new PageSize(page.getWidth(), page.getHeight());
        } catch (RuntimeException e) {
            // openPage 不声明受检异常；native 渲染器失败（结构损坏等）
            // 在这一侧归一化为 CORRUPT，不向调用方泄漏 RuntimeException
            throw new PdfKitException(PdfKitException.CORRUPT,
                    "open page failed: " + pageIndex, e);
        } finally {
            if (page != null) {
                page.close();
            }
        }
    }

    /**
     * 渲染第 pageIndex 页为 ARGB_8888 Bitmap。
     *
     * <p>目标尺寸按 {@code [targetWidthPx, targetHeightPx]} 做<b>等比适配</b>
     * （整页放进框内，不拉伸变形）；传 0 表示该轴用页面原始 pt 取整（另一轴
     * 仍参与约束）。返回的 Bitmap 由调用方持有与回收。
     *
     * @param targetWidthPx  目标宽（px），0 = 页面原始宽
     * @param targetHeightPx 目标高（px），0 = 页面原始高
     * @throws PdfKitException BAD_INDEX（页码越界）/ CORRUPT（页打不开或无可渲染尺寸）
     * @throws IllegalArgumentException 目标尺寸为负（调用方 bug，透传快速失败）
     */
    public Bitmap renderPage(int pageIndex, int targetWidthPx, int targetHeightPx)
            throws PdfKitException {
        checkOpen();
        checkPageIndex(pageIndex);
        PdfRenderer.Page page = null;
        try {
            page = renderer.openPage(pageIndex);
            int pageWidth = page.getWidth();
            int pageHeight = page.getHeight();
            int[] size = RenderSizeCalculator.fitSize(
                    pageWidth, pageHeight, targetWidthPx, targetHeightPx);
            if (size[0] <= 0 || size[1] <= 0) {
                throw new PdfKitException(PdfKitException.CORRUPT,
                        "page has no renderable size: " + pageIndex);
            }
            Bitmap bitmap = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            Log.i(TAG, "rendered page=" + pageIndex + " size=" + size[0] + "x" + size[1]);
            return bitmap;
        } catch (IllegalArgumentException e) {
            // 调用方 bug（负目标尺寸等）：透传，快速失败
            throw e;
        } catch (RuntimeException e) {
            // native 渲染器失败归一化为 CORRUPT（见 getPageSize 注释）
            throw new PdfKitException(PdfKitException.CORRUPT,
                    "render page failed: " + pageIndex, e);
        } finally {
            if (page != null) {
                page.close();
            }
        }
    }

    /**
     * 关闭：renderer + 文件描述符都确定性关闭。幂等，连调多次不崩、不重复关。
     * close 之后调其它方法 → {@link IllegalStateException}。
     */
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
        }
        PdfRenderer r = renderer;
        if (r != null) {
            r.close();
        }
        ParcelFileDescriptor p = pfd;
        if (p != null) {
            try {
                p.close();
            } catch (IOException e) {
                Log.w(TAG, "close pfd failed", e);
            }
        }
        Log.i(TAG, "closed");
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("PdfBook is closed");
        }
    }

    private void checkPageIndex(int pageIndex) throws PdfKitException {
        if (pageIndex < 0 || pageIndex >= pageCount) {
            throw new PdfKitException(PdfKitException.BAD_INDEX,
                    "page index out of range: " + pageIndex + " (pages: " + pageCount + ")");
        }
    }
}
