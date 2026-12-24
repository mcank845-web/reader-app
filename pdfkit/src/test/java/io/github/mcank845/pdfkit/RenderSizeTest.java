package io.github.mcank845.pdfkit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import io.github.mcank845.pdfkit.internal.RenderSizeCalculator;

/**
 * {@link RenderSizeCalculator#fitSize} 等比适配计算单测（纯算术，无 Android 依赖）。
 * 覆盖：等比不拉伸 / 0 = 原始 pt / 单轴 0 只约束另一轴 / 负数拒绝。
 */
public class RenderSizeTest {

    @Test
    public void fitsInsideBoxPreservingAspect() {
        // A4 595x842 → 框 600x900：宽先到边 → 600x849
        assertArrayEquals(new int[] {600, 849}, RenderSizeCalculator.fitSize(595, 842, 600, 900));
    }

    @Test
    public void zeroZeroUsesOriginalPageSize() {
        assertArrayEquals(new int[] {595, 842}, RenderSizeCalculator.fitSize(595, 842, 0, 0));
        assertArrayEquals(new int[] {612, 792}, RenderSizeCalculator.fitSize(612, 792, 0, 0));
        assertArrayEquals(new int[] {400, 600}, RenderSizeCalculator.fitSize(400, 600, 0, 0));
    }

    @Test
    public void zeroWidthOnlyConstrainsHeight() {
        // 宽传 0（不约束），高 300 → 按高缩放：400x600 → 200x300
        assertArrayEquals(new int[] {200, 300}, RenderSizeCalculator.fitSize(400, 600, 0, 300));
    }

    @Test
    public void zeroHeightOnlyConstrainsWidth() {
        // 高传 0（不约束），宽 300 → 按宽缩放：400x600 → 300x450
        assertArrayEquals(new int[] {300, 450}, RenderSizeCalculator.fitSize(400, 600, 300, 0));
    }

    @Test
    public void heightLimitedCase() {
        // 400x600 → 框 1000x1000：高先到边 → 667x1000
        assertArrayEquals(new int[] {667, 1000}, RenderSizeCalculator.fitSize(400, 600, 1000, 1000));
    }

    @Test
    public void squarePageInSquareBox() {
        assertArrayEquals(new int[] {50, 50}, RenderSizeCalculator.fitSize(100, 100, 50, 50));
    }

    @Test
    public void aspectRatioPreservedWithinRounding() {
        int[] size = RenderSizeCalculator.fitSize(595, 842, 600, 900);
        double actual = (double) size[0] / size[1];
        double expected = 595.0 / 842.0;
        assertTrue("aspect drifted: " + actual + " vs " + expected,
                Math.abs(actual - expected) < 0.001);
    }

    @Test
    public void neverUpscalesBeyondBox() {
        int[] size = RenderSizeCalculator.fitSize(595, 842, 300, 300);
        assertTrue(size[0] <= 300);
        assertTrue(size[1] <= 300);
    }

    @Test
    public void negativeTargetRejected() {
        try {
            RenderSizeCalculator.fitSize(595, 842, -1, 100);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok：调用方 bug，直接快速失败
        }
        try {
            RenderSizeCalculator.fitSize(595, 842, 100, -1);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    @Test
    public void nonPositivePageRejected() {
        try {
            RenderSizeCalculator.fitSize(0, 842, 100, 100);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok：坏页，上层映射为 CORRUPT
        }
        try {
            RenderSizeCalculator.fitSize(595, -842, 100, 100);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    @Test
    public void roundingIsHalfUpNotTruncation() {
        // 842 * (300/595) = 424.70… → 425（四舍五入，不是截断 424）
        assertEquals(425, RenderSizeCalculator.fitSize(595, 842, 300, 0)[1]);
    }
}
