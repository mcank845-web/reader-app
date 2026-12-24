package io.github.mcank845.pdfkit;

/**
 * 一页的尺寸，单位 pt（points，1/72 英寸），与 {@code PdfRenderer.Page} 的
 * {@code getWidth()/getHeight()} 一致。不可变。
 */
public final class PageSize {

    /** 页宽（pt）。 */
    public final int width;
    /** 页高（pt）。 */
    public final int height;

    public PageSize(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    @Override
    public String toString() {
        return width + "x" + height + "pt";
    }
}
