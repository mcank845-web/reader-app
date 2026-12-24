package io.github.mcank845.reader.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import io.github.mcank845.reader.R;

/**
 * Native Canvas 24-hour clock dial: one radial spoke per hour (0 at top, clockwise),
 * spoke length proportional to real reading duration recorded in that hour of day.
 */
public class ReadingHourDialView extends View {
    private final long[] hourMs = new long[24];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int colorAccent;
    private int colorNormal;
    private int colorTrack;
    private int colorPrimary;
    private int colorMuted;

    public ReadingHourDialView(Context context) {
        this(context, null);
    }

    public ReadingHourDialView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ReadingHourDialView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        colorAccent = ContextCompat.getColor(context, R.color.archive_accent);
        colorNormal = ContextCompat.getColor(context, R.color.archive_text_primary);
        colorTrack = ContextCompat.getColor(context, R.color.archive_surface_elevated);
        colorPrimary = ContextCompat.getColor(context, R.color.archive_text_primary);
        colorMuted = ContextCompat.getColor(context, R.color.archive_text_muted);
    }

    public void setData(long[] data) {
        for (int i = 0; i < 24; i++) {
            hourMs[i] = (data != null && i < data.length) ? Math.max(0L, data[i]) : 0L;
        }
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
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        float cx = w / 2f;
        float cy = h / 2f;
        float outerR = Math.min(w, h) / 2f - dp(30f);
        if (outerR <= dp(20f)) return;
        float innerR = outerR * 0.56f;
        float maxLen = outerR - innerR;

        long max = 0L;
        long total = 0L;
        for (int i = 0; i < 24; i++) {
            if (hourMs[i] > max) max = hourMs[i];
            total += hourMs[i];
        }
        int peak = -1;
        if (max > 0L) {
            for (int i = 0; i < 24; i++) {
                if (hourMs[i] == max) {
                    peak = i;
                    break;
                }
            }
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(8f));
        for (int i = 0; i < 24; i++) {
            double angle = Math.toRadians(-90.0 + i * 15.0);
            float cos = (float) Math.cos(angle);
            float sin = (float) Math.sin(angle);
            float len;
            int color;
            if (hourMs[i] > 0L && max > 0L) {
                len = Math.max(dp(6f), maxLen * ((float) hourMs[i] / (float) max));
                color = i == peak ? colorAccent : colorNormal;
            } else {
                len = dp(4f);
                color = colorTrack;
            }
            float startR = innerR;
            float endR = innerR + len;
            paint.setColor(color);
            canvas.drawLine(cx + cos * startR, cy + sin * startR,
                    cx + cos * endR, cy + sin * endR, paint);
        }

        // Hour labels every 3 hours
        float labelR = outerR + dp(15f);
        textPaint.setTypeface(Typeface.DEFAULT);
        textPaint.setTextSize(sp(10f));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(colorMuted);
        for (int i = 0; i < 24; i += 3) {
            double angle = Math.toRadians(-90.0 + i * 15.0);
            float lx = cx + (float) Math.cos(angle) * labelR;
            float ly = cy + (float) Math.sin(angle) * labelR + sp(3.5f);
            canvas.drawText(String.valueOf(i), lx, ly, textPaint);
        }

        // Center label
        textPaint.setColor(colorPrimary);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setTextSize(sp(14f));
        canvas.drawText("24 小时", cx, cy + sp(1f), textPaint);

        textPaint.setTypeface(Typeface.DEFAULT);
        textPaint.setTextSize(sp(10f));
        textPaint.setColor(total > 0L ? colorAccent : colorMuted);
        canvas.drawText(total > 0L ? "阅读时段" : "暂无记录", cx, cy + sp(17f), textPaint);
    }
}