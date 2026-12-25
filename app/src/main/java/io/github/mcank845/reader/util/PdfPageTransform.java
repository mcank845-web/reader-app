package io.github.mcank845.reader.util;

/**
 * Pure math helpers for PDF dark inversion and pinch-zoom high-resolution rendering (1.12.0).
 */
public final class PdfPageTransform {
    public static final float MIN_ZOOM = 1f;
    public static final float MAX_ZOOM = 4f;
    public static final float RESET_ZOOM_THRESHOLD = 1.05f;
    public static final int MAX_RENDER_DIM = 3072;
    public static final long MAX_RENDER_PIXELS = 8_000_000L;

    // Warm dark paper (#26231F = 38,35,31) and warm light ink (#DCD5C8 = 220,213,200).
    private static final int BG_R = 38, BG_G = 35, BG_B = 31;
    private static final int FG_R = 220, FG_G = 213, FG_B = 200;

    private PdfPageTransform() {
    }

    /**
     * 4x5 Android ColorMatrix values: black text -> warm light ink; white paper -> warm dark paper.
     * Uses soft endpoints to avoid harsh pure-black backgrounds in dark mode.
     */
    public static float[] warmInvertMatrix() {
        return new float[]{
                -(FG_R - BG_R) / 255f, 0f, 0f, 0f, FG_R,
                0f, -(FG_G - BG_G) / 255f, 0f, 0f, FG_G,
                0f, 0f, -(FG_B - BG_B) / 255f, 0f, FG_B,
                0f, 0f, 0f, 1f, 0f
        };
    }

    /** Applies the matrix to a single 0..255 channel value (used for verification and tests). */
    public static float applyChannel(float[] matrix, int row, float channel255) {
        int offset = row * 5;
        return matrix[offset + row] * channel255 + matrix[offset + 4];
    }

    public static float clampZoom(float zoom) {
        if (Float.isNaN(zoom)) return MIN_ZOOM;
        return Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom));
    }

    public static float multiplyZoom(float currentZoom, float scaleFactor) {
        if (Float.isNaN(scaleFactor) || scaleFactor <= 0f) return clampZoom(currentZoom);
        return clampZoom(currentZoom * scaleFactor);
    }

    public static boolean shouldResetZoom(float zoom) {
        return clampZoom(zoom) < RESET_ZOOM_THRESHOLD;
    }

    /**
     * Computes PDF render target size for the current zoom. Keeps aspect ratio implied by the
     * canvas box and caps extreme memory usage.
     */
    public static int[] computeRenderTarget(int baseWidth, int baseHeight, float zoom) {
        int baseW = Math.max(120, baseWidth);
        int baseH = Math.max(160, baseHeight);
        float z = clampZoom(zoom);
        double w = baseW * (double) z;
        double h = baseH * (double) z;
        double scale = 1.0;
        if (w > MAX_RENDER_DIM) scale = Math.min(scale, MAX_RENDER_DIM / w);
        if (h > MAX_RENDER_DIM) scale = Math.min(scale, MAX_RENDER_DIM / h);
        double pixels = w * h;
        if (pixels > MAX_RENDER_PIXELS) {
            scale = Math.min(scale, Math.sqrt(MAX_RENDER_PIXELS / pixels));
        }
        int outW = Math.max(1, (int) Math.round(w * scale));
        int outH = Math.max(1, (int) Math.round(h * scale));
        return new int[]{outW, outH};
    }
}