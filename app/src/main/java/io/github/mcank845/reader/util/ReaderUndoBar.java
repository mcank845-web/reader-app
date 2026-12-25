package io.github.mcank845.reader.util;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import io.github.mcank845.reader.R;

/**
 * 1.11.0 Reader "回到上次位置" floating bar. Shown for ~4 seconds after a cross-chapter
 * jump or a progress-bar seek; tapping it immediately invokes the rollback action.
 */
public final class ReaderUndoBar {
    public static final long SHOW_DURATION_MS = 4000L;

    private TextView bar;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoHide = () -> {
        action = null;
        bar.setVisibility(View.GONE);
    };
    private Runnable action;

    public ReaderUndoBar(Activity activity) {
        TextView view = activity.findViewById(R.id.tv_undo_jump);
        this.bar = view;
        if (bar != null) {
            SystemBarsHelper.applyBottomFloatInset(bar);
            bar.setOnClickListener(v -> {
                Runnable pending = action;
                hide();
                if (pending != null) pending.run();
            });
        }
    }

    public void show(Runnable undoAction) {
        if (bar == null) return;
        action = undoAction;
        bar.setVisibility(View.VISIBLE);
        bar.bringToFront();
        handler.removeCallbacks(autoHide);
        handler.postDelayed(autoHide, SHOW_DURATION_MS);
    }

    public void hide() {
        handler.removeCallbacks(autoHide);
        action = null;
        if (bar != null) bar.setVisibility(View.GONE);
    }

    public boolean isShowing() {
        return bar != null && bar.getVisibility() == View.VISIBLE;
    }

    public void release() {
        handler.removeCallbacksAndMessages(null);
        action = null;
    }
}