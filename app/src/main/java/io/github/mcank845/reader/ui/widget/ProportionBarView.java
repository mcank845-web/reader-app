package io.github.mcank845.reader.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import io.github.mcank845.reader.R;

/**
 * Lightweight Canvas proportion bar: rounded track + rounded fill scaled by ratio (0..1).
 * Used for period comparison, session-length distribution, book contribution and milestone progress.
 */
public class ProportionBarView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float ratio = 0f;
    private int trackColor;
    private int fillColor;

    public ProportionBarView(Context context) {
        this(context, null);
    }

    public ProportionBarView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ProportionBarView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        trackColor = ContextCompat.getColor(context, R.color.archive_divider);
        fillColor = ContextCompat.getColor(context, R.color.archive_accent);
        paint.setStyle(Paint.Style.FILL);
    }

    public void setRatio(float ratio) {
        float safe = Float.isNaN(ratio) ? 0f : Math.max(0f, Math.min(1f, ratio));
        if (Math.abs(safe - this.ratio) < 0.0001f) return;
        this.ratio = safe;
        invalidate();
    }

    public void setRatioImmediate(float ratio) {
        this.ratio = Float.isNaN(ratio) ? 0f : Math.max(0f, Math.min(1f, ratio));
        invalidate();
    }

    public float getRatio() {
        return ratio;
    }

    public void setBarColors(int trackColor, int fillColor) {
        this.trackColor = trackColor;
        this.fillColor = fillColor;
        invalidate();
    }

    public void setFillColor(int fillColor) {
        this.fillColor = fillColor;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;
        float r = h / 2f;
        paint.setColor(trackColor);
        rect.set(0f, 0f, w, h);
        canvas.drawRoundRect(rect, r, r, paint);
        if (ratio > 0f) {
            float fillW = Math.max(h, w * ratio);
            if (fillW > w) fillW = w;
            paint.setColor(fillColor);
            rect.set(0f, 0f, fillW, h);
            canvas.drawRoundRect(rect, r, r, paint);
        }
    }
}