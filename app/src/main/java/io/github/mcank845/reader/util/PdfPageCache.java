package io.github.mcank845.reader.util;

import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.util.LruCache;

/**
 * 1.14.0 Thread-safe PdfRenderer helper with a 3-page LRU bitmap cache pool.
 * Guarantees synchronized rendering and timely PdfRenderer.Page closure so native PDF memory
 * never leaks across rapid page turns, rotation, or split-screen rebuilds.
 */
public final class PdfPageCache {
    public static final int DEFAULT_POOL_SIZE = 3;

    private final Object lock = new Object();
    private final LruCache<Integer, Bitmap> pool;
    private PdfRenderer renderer;
    private boolean closed = false;

    public PdfPageCache(PdfRenderer renderer, int poolSize) {
        this.renderer = renderer;
        int cap = Math.max(1, poolSize);
        this.pool = new LruCache<Integer, Bitmap>(cap) {
            @Override
            protected void entryRemoved(boolean evicted, Integer key, Bitmap oldValue, Bitmap newValue) {
                if (evicted && oldValue != null && !oldValue.isRecycled()) {
                    oldValue.recycle();
                }
            }
        };
    }

    public int getPageCount() {
        synchronized (lock) {
            return (closed || renderer == null) ? 0 : renderer.getPageCount();
        }
    }

    public Bitmap getCached(int pageIndex) {
        synchronized (lock) {
            Bitmap b = pool.get(pageIndex);
            return (b != null && !b.isRecycled()) ? b : null;
        }
    }

    public Bitmap renderPage(int pageIndex, int maxWidth, float scaleFactor) {
        synchronized (lock) {
            if (closed || renderer == null) return null;
            int count = renderer.getPageCount();
            if (pageIndex < 0 || pageIndex >= count) return null;

            float scale = Math.max(1.0f, Math.min(3.0f, scaleFactor));
            boolean cacheable = (scale <= 1.05f);
            if (cacheable) {
                Bitmap hit = pool.get(pageIndex);
                if (hit != null && !hit.isRecycled()) {
                    return hit;
                }
            }

            PdfRenderer.Page page = null;
            try {
                page = renderer.openPage(pageIndex);
                int w = Math.max(1, Math.round(maxWidth * scale));
                int h = Math.max(1, Math.round((float) w * page.getHeight() / Math.max(1, page.getWidth())));
                // Cap single bitmap dimensions to avoid OOM on low-RAM devices.
                int maxDim = 2560;
                if (w > maxDim || h > maxDim) {
                    float down = Math.min((float) maxDim / w, (float) maxDim / h);
                    w = Math.max(1, Math.round(w * down));
                    h = Math.max(1, Math.round(h * down));
                }
                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bmp.eraseColor(0xFFFFFFFF);
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                if (cacheable) {
                    pool.put(pageIndex, bmp);
                }
                return bmp;
            } catch (OutOfMemoryError oom) {
                pool.evictAll();
                return null;
            } catch (Throwable t) {
                SafeLog.w("PdfPageCache", "render failed: " + t.getClass().getSimpleName());
                return null;
            } finally {
                if (page != null) {
                    try {
                        page.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    public void evictAll() {
        synchronized (lock) {
            pool.evictAll();
        }
    }

    public void close() {
        synchronized (lock) {
            closed = true;
            pool.evictAll();
            if (renderer != null) {
                try {
                    renderer.close();
                } catch (Throwable ignored) {
                }
                renderer = null;
            }
        }
    }
}
