package io.github.mcank845.reader.util;

import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * Combined swipe + tap gesture handler for the three reader tap zones.
 * - Horizontal swipe left  -> next page
 * - Horizontal swipe right -> previous page
 * - Clean tap              -> zone-specific action (prev / center menu / next)
 */
public final class SwipeTapHelper {
    public static final int ZONE_PREV = 0;
    public static final int ZONE_CENTER = 1;
    public static final int ZONE_NEXT = 2;

    public interface Callbacks {
        void onTapPrev();
        void onTapCenter();
        void onTapNext();
        void onSwipeNextPage();
        void onSwipePrevPage();
    }

    private SwipeTapHelper() {
    }

    public static void attachAll(View tapPrev, View tapCenter, View tapNext, Callbacks cb) {
        attach(tapPrev, ZONE_PREV, cb);
        attach(tapCenter, ZONE_CENTER, cb);
        attach(tapNext, ZONE_NEXT, cb);
    }

    @SuppressLint("ClickableViewAccessibility")
    private static void attach(View view, int zone, Callbacks cb) {
        if (view == null || cb == null) {
            return;
        }
        final float density = view.getResources().getDisplayMetrics().density;
        final float swipeThresholdPx = 48f * density;
        final int touchSlop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();

        view.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        return true;

                    case MotionEvent.ACTION_UP: {
                        float dx = event.getRawX() - downX;
                        float dy = event.getRawY() - downY;
                        float absX = Math.abs(dx);
                        float absY = Math.abs(dy);

                        if (absX >= swipeThresholdPx && absX > absY * 1.2f) {
                            if (dx < 0) {
                                cb.onSwipeNextPage();
                            } else {
                                cb.onSwipePrevPage();
                            }
                            return true;
                        }

                        if (absX <= touchSlop * 1.5f && absY <= touchSlop * 1.5f) {
                            if (zone == ZONE_PREV) {
                                cb.onTapPrev();
                            } else if (zone == ZONE_CENTER) {
                                cb.onTapCenter();
                            } else {
                                cb.onTapNext();
                            }
                            return true;
                        }
                        return true;
                    }

                    default:
                        return false;
                }
            }
        });
    }
}
