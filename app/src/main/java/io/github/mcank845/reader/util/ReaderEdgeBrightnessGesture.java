package io.github.mcank845.reader.util;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import io.github.mcank845.reader.R;

/**
 * 1.11.0 Reader left-edge vertical swipe brightness control.
 *
 * Only a narrow strip on the left edge (32dp) is captured. Vertical drags adjust the
 * current window's screenBrightness attribute (never the system global setting); taps on
 * that strip are forwarded to the host as a left-zone tap. The right-hand tap/swipe page
 * turn area is completely untouched. While the floating overlays are visible or text is
 * selected the gesture yields, so buttons and selection handles keep working.
 */
public final class ReaderEdgeBrightnessGesture {
    public interface Host {
        /** False when overlays are visible or text selection is active. */
        boolean canStartEdgeGesture();

        /** A plain tap (no vertical drag) started on the left edge strip. */
        void onEdgeTap();
    }

    private static final float EDGE_WIDTH_DP = 32f;
    private static final float TOUCH_SLOP_DP = 6f;
    private static final long HUD_HIDE_DELAY_MS = 800L;

    private final Activity activity;
    private final Host host;
    private final float edgeWidthPx;
    private final float slopPx;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView hud;
    private final Runnable hideHud = () -> {
        if (hud != null) hud.setVisibility(View.GONE);
    };

    private boolean tracking = false;
    private boolean dragging = false;
    private float downX;
    private float downY;
    private float totalDy;
    private float startBrightness = 0.5f;
    private float currentBrightness = 0.5f;

    public ReaderEdgeBrightnessGesture(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        float density = activity.getResources().getDisplayMetrics().density;
        this.edgeWidthPx = EDGE_WIDTH_DP * density;
        this.slopPx = TOUCH_SLOP_DP * density;
        this.hud = createHud(activity);
    }

    private TextView createHud(Activity activity) {
        try {
            TextView tv = new TextView(activity);
            float density = activity.getResources().getDisplayMetrics().density;
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tv.setTextColor(ContextCompat.getColor(activity, R.color.archive_text_primary));
            tv.setBackgroundResource(R.drawable.bg_reader_overlay_card);
            int padH = Math.round(14f * density);
            int padV = Math.round(9f * density);
            tv.setPadding(padH, padV, padH, padV);
            tv.setElevation(12f * density);
            tv.setClickable(false);
            tv.setFocusable(false);
            tv.setVisibility(View.GONE);
            ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
            lp.leftMargin = Math.round(16f * density);
            decor.addView(tv, lp);
            return tv;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Call first from Activity.dispatchTouchEvent; returns true when the event was consumed. */
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev == null) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            tracking = false;
            dragging = false;
            if (ev.getX() > edgeWidthPx) return false;
            if (host != null && !host.canStartEdgeGesture()) return false;
            tracking = true;
            dragging = false;
            downX = ev.getX();
            downY = ev.getY();
            totalDy = 0f;
            startBrightness = readCurrentWindowBrightness();
            currentBrightness = startBrightness;
            return true;
        }
        if (!tracking) return false;
        switch (action) {
            case MotionEvent.ACTION_MOVE: {
                float dy = ev.getY() - downY;
                float dx = ev.getX() - downX;
                totalDy = dy;
                if (!dragging) {
                    if (Math.abs(dy) > slopPx && Math.abs(dy) > Math.abs(dx) * 1.1f) {
                        dragging = true;
                    } else if (Math.abs(dx) > slopPx * 3f && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        // Horizontal swipe from the edge: not a brightness drag.
                        tracking = false;
                        return true;
                    }
                }
                if (dragging) {
                    float travel = Math.max(200f, activity.getResources().getDisplayMetrics().heightPixels * 0.65f);
                    float next = startBrightness - totalDy / travel;
                    currentBrightness = Math.max(0.01f, Math.min(1f, next));
                    applyWindowBrightness(currentBrightness);
                    showHud(Math.round(currentBrightness * 100f));
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                boolean wasDragging = dragging;
                tracking = false;
                dragging = false;
                if (wasDragging) {
                    handler.removeCallbacks(hideHud);
                    handler.postDelayed(hideHud, HUD_HIDE_DELAY_MS);
                } else if (host != null) {
                    host.onEdgeTap();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                tracking = false;
                dragging = false;
                handler.removeCallbacks(hideHud);
                handler.postDelayed(hideHud, HUD_HIDE_DELAY_MS);
                return true;
            }
            default:
                return true;
        }
    }

    private float readCurrentWindowBrightness() {
        try {
            WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
            if (lp.screenBrightness > 0f && lp.screenBrightness <= 1f) {
                return lp.screenBrightness;
            }
            float sys = Settings.System.getInt(activity.getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, 128) / 255f;
            return Math.max(0.05f, Math.min(1f, sys));
        } catch (Throwable t) {
            return 0.5f;
        }
    }

    private void applyWindowBrightness(float value) {
        try {
            WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
            lp.screenBrightness = Math.max(0.01f, Math.min(1f, value));
            activity.getWindow().setAttributes(lp);
        } catch (Throwable ignored) {
        }
    }

    private void showHud(int percent) {
        if (hud == null) return;
        handler.removeCallbacks(hideHud);
        hud.setText("亮度 " + Math.max(1, Math.min(100, percent)) + "%");
        hud.setVisibility(View.VISIBLE);
        hud.bringToFront();
    }

    public void release() {
        handler.removeCallbacksAndMessages(null);
        try {
            if (hud != null && hud.getParent() instanceof ViewGroup) {
                ((ViewGroup) hud.getParent()).removeView(hud);
            }
        } catch (Throwable ignored) {
        }
    }
}