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
import io.github.mcank845.reader.util.ReadingFormat;

/**
 * Native Canvas vertical bar chart for daily reading duration (last 7 / 30 days).
 * Draws real values only; an all-zero range renders a real empty-state message.
 */
public class ReadingBarChartView extends View {
    private long[] values = new long[0];
    private String[] labels = new String[0];
    private int accentIndex = -1;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();

    private int colorBar;
    private int colorAccent;
    private int colorMuted;
    private int colorSecondary;
    private int colorLine;
    private int colorEmpty;

    public ReadingBarChartView(Context context) {
        this(context, null);
    }

    public ReadingBarChartView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ReadingBarChartView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        colorBar = ContextCompat.getColor(context, R.color.archive_text_primary);
        colorAccent = ContextCompat.getColor(context, R.color.archive_accent);
        colorMuted = ContextCompat.getColor(context, R.color.archive_text_muted);
        colorSecondary = ContextCompat.getColor(context, R.color.archive_text_secondary);
        colorLine = ContextCompat.getColor(context, R.color.archive_divider);
        colorEmpty = ContextCompat.getColor(context, R.color.archive_text_muted);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setData(long[] values, String[] labels, int accentIndex) {
        this.values = values == null ? new long[0] : values.clone();
        this.labels = labels == null ? new String[0] : labels.clone();
        this.accentIndex = accentIndex;
        invalidate();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private float sp(float value) {
        return value * getResources().getDisplayMetrics().scaledDensity;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int n = values.length;
        float w = getWidth();
        float h = getHeight();
        if (n <= 0 || w <= 0f || h <= 0f) return;

        float padLeft = dp(6f);
        float padRight = dp(6f);
        float padTop = dp(24f);
        float padBottom = dp(24f);
        float chartW = w - padLeft - padRight;
        float chartBottom = h - padBottom;
        float chartTop = padTop;
        float chartH = chartBottom - chartTop;
        if (chartW <= 0f || chartH <= 0f) return;

        long max = 0L;
        for (long v : values) {
            if (v > max) max = v;
        }

        // Baseline + top guide
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, dp(0.75f)));
        paint.setColor(colorLine);
        canvas.drawLine(padLeft, chartBottom, w - padRight, chartBottom, paint);
        canvas.drawLine(padLeft, chartTop, w - padRight, chartTop, paint);

        if (max <= 0L) {
            textPaint.setColor(colorEmpty);
            textPaint.setTextSize(sp(12f));
            textPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("该区间暂无阅读记录", w / 2f, chartTop + chartH / 2f, textPaint);
        }

        float slot = chartW / n;
        float barW = Math.min(Math.max(dp(4f), slot * 0.5f), dp(22f));
        if (n > 14) {
            barW = Math.max(dp(3f), Math.min(slot * 0.62f, dp(8f)));
        }
        boolean showValues = n <= 10;

        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < n; i++) {
            float cx = padLeft + slot * (i + 0.5f);
            long v = values[i];
            if (v > 0L && max > 0L) {
                float barH = Math.max(dp(3f), chartH * ((float) v / (float) max));
                float top = chartBottom - barH;
                barRect.set(cx - barW / 2f, top, cx + barW / 2f, chartBottom);
                paint.setColor(i == accentIndex ? colorAccent : colorBar);
                canvas.drawRoundRect(barRect, dp(2f), dp(2f), paint);
                if (showValues) {
                    textPaint.setColor(i == accentIndex ? colorAccent : colorSecondary);
                    textPaint.setTextSize(sp(9f));
                    textPaint.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(ReadingFormat.minutesLabel(v), cx, top - dp(6f), textPaint);
                }
            }
            String label = i < labels.length && labels[i] != null ? labels[i] : "";
            if (!label.isEmpty()) {
                textPaint.setColor(i == accentIndex ? colorAccent : colorMuted);
                textPaint.setTextSize(sp(10f));
                textPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(label, cx, chartBottom + dp(15f), textPaint);
            }
        }
    }
}