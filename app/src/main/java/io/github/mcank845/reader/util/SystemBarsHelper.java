package io.github.mcank845.reader.util;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/**
 * Edge-to-edge system bar & display cutout inset helper for Android 15+ (targetSdk 35)
 * and Android 16/17 devices. Prevents toolbars, content, and bottom controls from
 * overlapping the status bar, punch-hole camera cutout, or gesture navigation bar.
 */
public final class SystemBarsHelper {
    private static final WeakHashMap<Activity, boolean[]> DESIRED_BAR_ICONS = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> FOCUS_LISTENER_ATTACHED = new WeakHashMap<>();

    private SystemBarsHelper() {
    }

    /**
     * Enables edge-to-edge drawing and sets transparent system bar backgrounds.
     */
    public static void enableEdgeToEdge(Activity activity, boolean lightStatusBarIcons, boolean lightNavBarIcons) {
        Window window = activity.getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        setSystemBarAppearance(activity, lightStatusBarIcons, lightNavBarIcons);
    }

    /** True when the current activity configuration uses the night (dark) resource set. */
    public static boolean isNightTheme(Activity activity) {
        int uiMode = activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return uiMode == Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * Edge-to-edge for app-theme-driven (non-paper) screens: dark theme keeps light system bar
     * icons, light theme switches them to dark icons so they stay readable on the light palette.
     */
    public static void applyAppThemeSystemBars(Activity activity) {
        boolean lightIcons = isNightTheme(activity);
        enableEdgeToEdge(activity, lightIcons, lightIcons);
    }

    public static void setSystemBarAppearance(Activity activity, boolean lightStatusBarIcons, boolean lightNavBarIcons) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        DESIRED_BAR_ICONS.put(activity, new boolean[]{lightStatusBarIcons, lightNavBarIcons});
        applySystemBarAppearanceNow(activity, lightStatusBarIcons, lightNavBarIcons);

        Window window = activity.getWindow();
        if (window == null) return;
        View decorView = window.getDecorView();
        WeakReference<Activity> ref = new WeakReference<>(activity);
        // Re-apply after setContentView/first layout pass in case this was called early in onCreate.
        decorView.post(() -> {
            Activity a = ref.get();
            if (a != null) reapplySystemBarAppearance(a);
        });
        if (!Boolean.TRUE.equals(FOCUS_LISTENER_ATTACHED.get(activity))) {
            FOCUS_LISTENER_ATTACHED.put(activity, Boolean.TRUE);
            ViewTreeObserver vto = decorView.getViewTreeObserver();
            if (vto != null && vto.isAlive()) {
                vto.addOnWindowFocusChangeListener(hasFocus -> {
                    if (hasFocus) {
                        Activity a = ref.get();
                        if (a != null) reapplySystemBarAppearance(a);
                    }
                });
            }
        }
    }

    /** Re-applies the last requested system bar icon polarity (safe on resume / focus / SystemUI restart). */
    public static void reapplySystemBarAppearance(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        boolean[] desired = DESIRED_BAR_ICONS.get(activity);
        if (desired == null || desired.length < 2) return;
        applySystemBarAppearanceNow(activity, desired[0], desired[1]);
    }

    public static void clearActivity(Activity activity) {
        if (activity == null) return;
        DESIRED_BAR_ICONS.remove(activity);
        FOCUS_LISTENER_ATTACHED.remove(activity);
    }

    private static void applySystemBarAppearanceNow(Activity activity, boolean lightStatusBarIcons, boolean lightNavBarIcons) {
        Window window = activity.getWindow();
        if (window == null) return;
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
        if (controller != null) {
            // Note: API flag "lightStatusBars" means DARK icons on a LIGHT background.
            controller.setAppearanceLightStatusBars(!lightStatusBarIcons);
            controller.setAppearanceLightNavigationBars(!lightNavBarIcons);
        }
    }

    /**
     * For standard screens with a colored top toolbar and a bottom area (nav bar / scroll content).
     * Expands toolbar height/top-padding by systemBars.top + cutout.top so toolbar background
     * fills behind the status bar cleanly while title & icons sit below it.
     */
    public static void applyStandardInsets(View root, View toolbar, View bottomTarget) {
        final int toolbarBaseTop = toolbar == null ? 0 : toolbar.getPaddingTop();
        final int toolbarBaseLeft = toolbar == null ? 0 : toolbar.getPaddingLeft();
        final int toolbarBaseRight = toolbar == null ? 0 : toolbar.getPaddingRight();
        final int toolbarBaseHeight = toolbar == null ? 0 : toolbar.getLayoutParams().height;

        final int bottomBaseBottom = bottomTarget == null ? 0 : bottomTarget.getPaddingBottom();
        final int bottomBaseLeft = bottomTarget == null ? 0 : bottomTarget.getPaddingLeft();
        final int bottomBaseRight = bottomTarget == null ? 0 : bottomTarget.getPaddingRight();

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets imeInsets = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            int bottomInset = Math.max(insets.bottom, imeInsets.bottom);
            if (toolbar != null) {
                toolbar.setPadding(
                        toolbarBaseLeft + insets.left,
                        toolbarBaseTop + insets.top,
                        toolbarBaseRight + insets.right,
                        toolbar.getPaddingBottom());
                if (toolbarBaseHeight > 0) {
                    ViewGroup.LayoutParams lp = toolbar.getLayoutParams();
                    lp.height = toolbarBaseHeight + insets.top;
                    toolbar.setLayoutParams(lp);
                }
            }
            if (bottomTarget != null) {
                bottomTarget.setPadding(
                        bottomBaseLeft + insets.left,
                        bottomTarget.getPaddingTop(),
                        bottomBaseRight + insets.right,
                        bottomBaseBottom + bottomInset);
            }
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(root);
    }

    /**
     * 1.11.0: keeps a floating bottom view (e.g. the "回到上次位置" undo bar) above the
     * navigation bar / gesture inset while preserving its design-time bottom margin.
     */
    public static void applyBottomFloatInset(View target) {
        if (target == null) return;
        if (!(target.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return;
        final ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) target.getLayoutParams();
        final int baseBottom = mlp.bottomMargin;
        ViewCompat.setOnApplyWindowInsetsListener(target, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            mlp.bottomMargin = baseBottom + insets.bottom;
            v.setLayoutParams(mlp);
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(target);
    }

    /**
     * For reader screens with full-bleed content background and overlay top/bottom bars.
     * Pads the content wrapper away from system bars/cutouts AND pads the overlay toolbar
     * and bottom control bar so interactive buttons never hide under system chrome.
     */
    public static void applyReaderInsets(View root, View contentWrapper, View overlayToolbar, View overlayBottomBar) {
        final int cLeft = contentWrapper.getPaddingLeft();
        final int cTop = contentWrapper.getPaddingTop();
        final int cRight = contentWrapper.getPaddingRight();
        final int cBottom = contentWrapper.getPaddingBottom();

        final int tLeft = overlayToolbar.getPaddingLeft();
        final int tTop = overlayToolbar.getPaddingTop();
        final int tRight = overlayToolbar.getPaddingRight();
        final int tHeight = overlayToolbar.getLayoutParams().height;
        final ViewGroup.MarginLayoutParams tMlp =
                overlayToolbar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams
                        ? (ViewGroup.MarginLayoutParams) overlayToolbar.getLayoutParams() : null;
        final int tBaseMarginTop = tMlp == null ? 0 : tMlp.topMargin;
        final int tBaseMarginLeft = tMlp == null ? 0 : tMlp.leftMargin;
        final int tBaseMarginRight = tMlp == null ? 0 : tMlp.rightMargin;
        final boolean floatingTop = "floating".equals(overlayToolbar.getTag());

        final int bLeft = overlayBottomBar.getPaddingLeft();
        final int bBottom = overlayBottomBar.getPaddingBottom();
        final int bRight = overlayBottomBar.getPaddingRight();
        final ViewGroup.MarginLayoutParams bMlp =
                overlayBottomBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams
                        ? (ViewGroup.MarginLayoutParams) overlayBottomBar.getLayoutParams() : null;
        final int bBaseMarginBottom = bMlp == null ? 0 : bMlp.bottomMargin;
        final int bBaseMarginLeft = bMlp == null ? 0 : bMlp.leftMargin;
        final int bBaseMarginRight = bMlp == null ? 0 : bMlp.rightMargin;
        final boolean floatingBottom = "floating".equals(overlayBottomBar.getTag());

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            contentWrapper.setPadding(
                    cLeft + insets.left,
                    cTop + insets.top,
                    cRight + insets.right,
                    cBottom + insets.bottom);

            if (floatingTop && tMlp != null) {
                tMlp.topMargin = tBaseMarginTop + insets.top;
                tMlp.leftMargin = tBaseMarginLeft + insets.left;
                tMlp.rightMargin = tBaseMarginRight + insets.right;
                overlayToolbar.setLayoutParams(tMlp);
            } else {
                overlayToolbar.setPadding(
                        tLeft + insets.left,
                        tTop + insets.top,
                        tRight + insets.right,
                        overlayToolbar.getPaddingBottom());
                if (tHeight > 0) {
                    ViewGroup.LayoutParams lp = overlayToolbar.getLayoutParams();
                    lp.height = tHeight + insets.top;
                    overlayToolbar.setLayoutParams(lp);
                }
            }

            if (floatingBottom && bMlp != null) {
                bMlp.bottomMargin = bBaseMarginBottom + insets.bottom;
                bMlp.leftMargin = bBaseMarginLeft + insets.left;
                bMlp.rightMargin = bBaseMarginRight + insets.right;
                overlayBottomBar.setLayoutParams(bMlp);
            } else {
                overlayBottomBar.setPadding(
                        bLeft + insets.left,
                        overlayBottomBar.getPaddingTop(),
                        bRight + insets.right,
                        bBottom + insets.bottom);
            }
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(root);
    }

    /**
     * 1.10.0 PDF reader insets: applies WindowInsets (systemBars + displayCutout +
     * mandatorySystemGestures + tappableElement) directly so the bottom page-indicator bar and
     * floating control bar always clear the Android 15 gesture capsule / 3-button nav under
     * targetSdk 35 edge-to-edge. The page bar's background extends to the screen bottom while
     * its text is padded above the safe area.
     */
    public static void applyPdfReaderInsets(View root, View contentWrapper, View overlayToolbar,
                                            View overlayBottomBar, View bottomPageBar) {
        final int cLeft = contentWrapper.getPaddingLeft();
        final int cTop = contentWrapper.getPaddingTop();
        final int cRight = contentWrapper.getPaddingRight();
        final int cBottom = contentWrapper.getPaddingBottom();

        final int tLeft = overlayToolbar.getPaddingLeft();
        final int tTop = overlayToolbar.getPaddingTop();
        final int tRight = overlayToolbar.getPaddingRight();
        final int tHeight = overlayToolbar.getLayoutParams().height;
        final ViewGroup.MarginLayoutParams tMlp =
                overlayToolbar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams
                        ? (ViewGroup.MarginLayoutParams) overlayToolbar.getLayoutParams() : null;
        final int tBaseMarginTop = tMlp == null ? 0 : tMlp.topMargin;
        final int tBaseMarginLeft = tMlp == null ? 0 : tMlp.leftMargin;
        final int tBaseMarginRight = tMlp == null ? 0 : tMlp.rightMargin;

        final int bLeft = overlayBottomBar.getPaddingLeft();
        final int bBottom = overlayBottomBar.getPaddingBottom();
        final int bRight = overlayBottomBar.getPaddingRight();
        final ViewGroup.MarginLayoutParams bMlp =
                overlayBottomBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams
                        ? (ViewGroup.MarginLayoutParams) overlayBottomBar.getLayoutParams() : null;
        final int bBaseMarginBottom = bMlp == null ? 0 : bMlp.bottomMargin;
        final int bBaseMarginLeft = bMlp == null ? 0 : bMlp.leftMargin;
        final int bBaseMarginRight = bMlp == null ? 0 : bMlp.rightMargin;

        final int pLeft = bottomPageBar == null ? 0 : bottomPageBar.getPaddingLeft();
        final int pTop = bottomPageBar == null ? 0 : bottomPageBar.getPaddingTop();
        final int pRight = bottomPageBar == null ? 0 : bottomPageBar.getPaddingRight();
        final int pBottom = bottomPageBar == null ? 0 : bottomPageBar.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets gestures = windowInsets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures());
            Insets tappable = windowInsets.getInsets(WindowInsetsCompat.Type.tappableElement());
            int safeBottom = Math.max(bars.bottom, Math.max(gestures.bottom, tappable.bottom));
            int safeTop = bars.top;
            int safeLeft = Math.max(bars.left, Math.max(gestures.left, tappable.left));
            int safeRight = Math.max(bars.right, Math.max(gestures.right, tappable.right));

            contentWrapper.setPadding(
                    cLeft + safeLeft,
                    cTop + safeTop,
                    cRight + safeRight,
                    cBottom);
            if (bottomPageBar != null) {
                bottomPageBar.setPadding(pLeft + safeLeft, pTop, pRight + safeRight,
                        pBottom + safeBottom);
            }
            if (tMlp != null) {
                tMlp.topMargin = tBaseMarginTop + safeTop;
                tMlp.leftMargin = tBaseMarginLeft + safeLeft;
                tMlp.rightMargin = tBaseMarginRight + safeRight;
                overlayToolbar.setLayoutParams(tMlp);
            } else {
                overlayToolbar.setPadding(tLeft + safeLeft, tTop + safeTop, tRight + safeRight,
                        overlayToolbar.getPaddingBottom());
                if (tHeight > 0) {
                    ViewGroup.LayoutParams lp = overlayToolbar.getLayoutParams();
                    lp.height = tHeight + safeTop;
                    overlayToolbar.setLayoutParams(lp);
                }
            }
            if (bMlp != null) {
                bMlp.bottomMargin = bBaseMarginBottom + safeBottom;
                bMlp.leftMargin = bBaseMarginLeft + safeLeft;
                bMlp.rightMargin = bBaseMarginRight + safeRight;
                overlayBottomBar.setLayoutParams(bMlp);
            } else {
                overlayBottomBar.setPadding(bLeft + safeLeft, overlayBottomBar.getPaddingTop(),
                        bRight + safeRight, bBottom + safeBottom);
            }
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(root);
    }
}
