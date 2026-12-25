package io.github.mcank845.reader.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/**
 * 1.10.0 horizontal crop view for personalized shelf covers.
 * - Fixed crop window locked to the widened bookshelf row's actual width/height ratio.
 * - Single-finger drag pans the image; two-finger pinch zooms (clamped so the crop is always covered).
 * - Draws a dim scrim outside the crop window, white border, grid and corner brackets so it is
 *   clearly usable on both light and dark app themes.
 */
public final class PersonalCoverCropView extends View {
    private Bitmap source;
    private float aspectRatio = 3.0f; // default row width/height, replaced by Activity with actual ratio
    private final Matrix matrix = new Matrix();
    private final Matrix inverse = new Matrix();
    private final RectF cropRect = new RectF();
    private final RectF mappedRect = new RectF();
    private final RectF sourceRect = new RectF();
    private final RectF outputRect = new RectF();

    private float minScale = 1f;
    private float maxScale = 6f;
    private float currentScale = 1f;

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint scrimPaint = new Paint();
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bracketPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderUnderlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bracketUnderlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    private final ScaleGestureDetector scaleDetector;
    private boolean dragging = false;
    private float lastX;
    private float lastY;

    public PersonalCoverCropView(Context context) {
        this(context, null);
    }

    public PersonalCoverCropView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        scrimPaint.setColor(0xA6000000);
        borderPaint.setColor(Color.WHITE);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(2f * density);
        gridPaint.setColor(0x66FFFFFF);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1f * density);
        bracketPaint.setColor(Color.WHITE);
        bracketPaint.setStyle(Paint.Style.STROKE);
        bracketPaint.setStrokeWidth(4f * density);
        bracketPaint.setStrokeCap(Paint.Cap.ROUND);
        // Dark underlay strokes keep the white frame/grid readable on bright photos in both themes.
        borderUnderlayPaint.setColor(0x99000000);
        borderUnderlayPaint.setStyle(Paint.Style.STROKE);
        borderUnderlayPaint.setStrokeWidth(4.5f * density);
        bracketUnderlayPaint.setColor(0x99000000);
        bracketUnderlayPaint.setStyle(Paint.Style.STROKE);
        bracketUnderlayPaint.setStrokeWidth(7f * density);
        bracketUnderlayPaint.setStrokeCap(Paint.Cap.ROUND);
        setBackgroundColor(0xFF141416);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                dragging = false;
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                scaleBy(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                dragging = false;
            }
        });
    }

    public void setAspectRatio(float ratio) {
        if (ratio > 0.3f && ratio <= 20f && !Float.isNaN(ratio)) {
            aspectRatio = ratio;
            computeCropRect(getWidth(), getHeight());
            resetTransform();
            invalidate();
        }
    }

    public void setSourceBitmap(Bitmap bitmap) {
        if (source != null && source != bitmap && !source.isRecycled()) {
            source.recycle();
        }
        source = bitmap;
        computeCropRect(getWidth(), getHeight());
        resetTransform();
        invalidate();
    }

    public Bitmap getSourceBitmap() {
        return source;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        computeCropRect(w, h);
        resetTransform();
    }

    private void computeCropRect(int w, int h) {
        if (w <= 0 || h <= 0) return;
        float pad = 12f * density;
        float availW = Math.max(1f, w - pad * 2f);
        float availH = Math.max(1f, h - pad * 2f);
        float cw;
        float ch;
        if (availW / availH > aspectRatio) {
            ch = availH;
            cw = ch * aspectRatio;
        } else {
            cw = availW;
            ch = cw / aspectRatio;
        }
        float left = (w - cw) / 2f;
        float top = (h - ch) / 2f;
        cropRect.set(left, top, left + cw, top + ch);
    }

    private void resetTransform() {
        matrix.reset();
        if (source == null || source.isRecycled() || cropRect.isEmpty()) {
            currentScale = 1f;
            minScale = 1f;
            maxScale = 6f;
            return;
        }
        int sw = source.getWidth();
        int sh = source.getHeight();
        float fit = Math.max(cropRect.width() / sw, cropRect.height() / sh);
        minScale = fit;
        maxScale = fit * 6f;
        currentScale = fit;
        matrix.postTranslate(-sw / 2f, -sh / 2f);
        matrix.postScale(currentScale, currentScale);
        matrix.postTranslate(cropRect.centerX(), cropRect.centerY());
        clampTranslation();
    }

    private void scaleBy(float factor, float focusX, float focusY) {
        if (source == null || source.isRecycled() || cropRect.isEmpty()) return;
        float newScale = Math.max(minScale, Math.min(maxScale, currentScale * factor));
        if (Math.abs(newScale - currentScale) < 0.0001f) return;
        float f = newScale / currentScale;
        matrix.postScale(f, f, focusX, focusY);
        currentScale = newScale;
        clampTranslation();
        invalidate();
    }

    private void clampTranslation() {
        if (source == null || source.isRecycled() || cropRect.isEmpty()) return;
        mappedRect.set(0, 0, source.getWidth(), source.getHeight());
        matrix.mapRect(mappedRect);
        float dx = 0f;
        float dy = 0f;
        if (mappedRect.width() >= cropRect.width()) {
            if (mappedRect.left > cropRect.left) {
                dx = cropRect.left - mappedRect.left;
            } else if (mappedRect.right < cropRect.right) {
                dx = cropRect.right - mappedRect.right;
            }
        } else {
            dx = cropRect.centerX() - mappedRect.centerX();
        }
        if (mappedRect.height() >= cropRect.height()) {
            if (mappedRect.top > cropRect.top) {
                dy = cropRect.top - mappedRect.top;
            } else if (mappedRect.bottom < cropRect.bottom) {
                dy = cropRect.bottom - mappedRect.bottom;
            }
        } else {
            dy = cropRect.centerY() - mappedRect.centerY();
        }
        if (dx != 0f || dy != 0f) {
            matrix.postTranslate(dx, dy);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (source != null && !source.isRecycled() && !cropRect.isEmpty()) {
            canvas.drawBitmap(source, matrix, bitmapPaint);
        }
        if (cropRect.isEmpty()) return;

        // Dim outside the fixed crop window.
        if (cropRect.top > 0) {
            canvas.drawRect(0, 0, w, cropRect.top, scrimPaint);
        }
        if (cropRect.bottom < h) {
            canvas.drawRect(0, cropRect.bottom, w, h, scrimPaint);
        }
        if (cropRect.left > 0) {
            canvas.drawRect(0, cropRect.top, cropRect.left, cropRect.bottom, scrimPaint);
        }
        if (cropRect.right < w) {
            canvas.drawRect(cropRect.right, cropRect.top, w, cropRect.bottom, scrimPaint);
        }

        // Rule-of-thirds grid.
        float cw = cropRect.width();
        float ch = cropRect.height();
        canvas.drawLine(cropRect.left + cw / 3f, cropRect.top, cropRect.left + cw / 3f, cropRect.bottom, gridPaint);
        canvas.drawLine(cropRect.left + cw * 2f / 3f, cropRect.top, cropRect.left + cw * 2f / 3f, cropRect.bottom, gridPaint);
        canvas.drawLine(cropRect.left, cropRect.top + ch / 3f, cropRect.right, cropRect.top + ch / 3f, gridPaint);
        canvas.drawLine(cropRect.left, cropRect.top + ch * 2f / 3f, cropRect.right, cropRect.top + ch * 2f / 3f, gridPaint);

        // Border + corner brackets (dark underlay first so they stay visible on bright images).
        float len = Math.min(22f * density, Math.min(cw, ch) * 0.22f);
        drawCropChrome(canvas, borderUnderlayPaint, bracketUnderlayPaint, len);
        drawCropChrome(canvas, borderPaint, bracketPaint, len);
    }

    private void drawCropChrome(Canvas canvas, Paint border, Paint bracket, float len) {
        canvas.drawRect(cropRect, border);
        float l = cropRect.left;
        float t = cropRect.top;
        float r = cropRect.right;
        float b = cropRect.bottom;
        canvas.drawLine(l, t, l + len, t, bracket);
        canvas.drawLine(l, t, l, t + len, bracket);
        canvas.drawLine(r - len, t, r, t, bracket);
        canvas.drawLine(r, t, r, t + len, bracket);

        canvas.drawLine(l, b - len, l, b, bracket);
        canvas.drawLine(l, b, l + len, b, bracket);
        canvas.drawLine(r, b - len, r, b, bracket);
        canvas.drawLine(r - len, b, r, b, bracket);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (source == null || source.isRecycled()) return false;
        scaleDetector.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = event.getX();
                lastY = event.getY();
                dragging = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!scaleDetector.isInProgress() && event.getPointerCount() == 1 && dragging) {
                    float x = event.getX();
                    float y = event.getY();
                    float dx = x - lastX;
                    float dy = y - lastY;
                    lastX = x;
                    lastY = y;
                    if (dx != 0f || dy != 0f) {
                        matrix.postTranslate(dx, dy);
                        clampTranslation();
                        invalidate();
                    }
                } else if (event.getPointerCount() >= 2) {
                    lastX = event.getX(0);
                    lastY = event.getY(0);
                }
                return true;
            case MotionEvent.ACTION_POINTER_UP: {
                int upIndex = event.getActionIndex();
                int remain = upIndex == 0 ? 1 : 0;
                if (remain < event.getPointerCount()) {
                    lastX = event.getX(remain);
                    lastY = event.getY(remain);
                }
                dragging = true;
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    /**
     * Renders the crop window to a horizontal bitmap using the current pan/zoom transform.
     * Output aspect ratio is locked to the shelf row ratio passed via setAspectRatio().
     */
    public Bitmap exportCroppedBitmap(int outWidth) {
        if (source == null || source.isRecycled() || cropRect.isEmpty() || aspectRatio <= 0f) return null;
        int sw = source.getWidth();
        int sh = source.getHeight();
        if (!matrix.invert(inverse)) return null;
        sourceRect.set(cropRect);
        inverse.mapRect(sourceRect);
        // Clamp tiny rounding overflow to source bounds.
        sourceRect.left = Math.max(0f, sourceRect.left);
        sourceRect.top = Math.max(0f, sourceRect.top);
        sourceRect.right = Math.min(sw, sourceRect.right);
        sourceRect.bottom = Math.min(sh, sourceRect.bottom);
        if (sourceRect.width() < 1f || sourceRect.height() < 1f) return null;

        int w = Math.max(240, Math.min(1600, outWidth));
        int h = Math.max(1, Math.round(w / aspectRatio));
        try {
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            outputRect.set(0, 0, w, h);
            Matrix outMatrix = new Matrix();
            outMatrix.setRectToRect(sourceRect, outputRect, Matrix.ScaleToFit.FILL);
            c.drawBitmap(source, outMatrix, bitmapPaint);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    public void recycleSource() {
        if (source != null && !source.isRecycled()) {
            source.recycle();
        }
        source = null;
    }
}