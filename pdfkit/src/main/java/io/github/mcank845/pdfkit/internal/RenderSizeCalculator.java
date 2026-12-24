package io.github.mcank845.pdfkit.internal;

/**
 * 页面渲染尺寸计算：把页面 pt 尺寸等比适配进 {@code [boxW, boxH]} 框，
 * 不拉伸。纯算术，无 Android 依赖，可单测。
 *
 * <p>规则：
 * <ul>
 *   <li>{@code boxW / boxH} 为负 → {@link IllegalArgumentException}（调用方 bug）；</li>
 *   <li>某轴传 0 = 该轴不约束（用页面原始 pt）；两轴都 0 = 页面原始 pt 取整；</li>
 *   <li>scale = min(boxW/pageW, boxH/pageH)，结果四舍五入；</li>
 *   <li>页面 pt 尺寸非正 → {@link IllegalArgumentException}（由上层映射为 CORRUPT）。</li>
 * </ul>
 */
public final class RenderSizeCalculator {

    private RenderSizeCalculator() {
    }

    /**
     * @return {@code int[] {width, height}}，目标 Bitmap 尺寸（px）
     */
    public static int[] fitSize(int pageWidthPt, int pageHeightPt,
                                int boxWidthPx, int boxHeightPx) {
        if (pageWidthPt <= 0 || pageHeightPt <= 0) {
            throw new IllegalArgumentException("page size must be positive: "
                    + pageWidthPt + "x" + pageHeightPt);
        }
        if (boxWidthPx < 0 || boxHeightPx < 0) {
            throw new IllegalArgumentException("target size must not be negative: "
                    + boxWidthPx + "x" + boxHeightPx);
        }
        int effectiveBoxW = boxWidthPx == 0 ? pageWidthPt : boxWidthPx;
        int effectiveBoxH = boxHeightPx == 0 ? pageHeightPt : boxHeightPx;

        double scaleW = (double) effectiveBoxW / pageWidthPt;
        double scaleH = (double) effectiveBoxH / pageHeightPt;
        double scale = Math.min(scaleW, scaleH);

        return new int[] {
                (int) Math.round(pageWidthPt * scale),
                (int) Math.round(pageHeightPt * scale)
        };
    }
}
