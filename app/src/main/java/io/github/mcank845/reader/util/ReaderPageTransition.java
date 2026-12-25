package io.github.mcank845.reader.util;

import android.util.TypedValue;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;

/**
 * 1.9.3 Smooth page-turn transition for TXT / EPUB readers.
 *
 * <p>Uses the current page TextView plus a sibling "ghost" TextView underlay: the ghost keeps the
 * previous page snapshot and slides out while the real content (already updated to the new page)
 * slides in from the opposite side, giving a push-slide transition whose direction depends on
 * whether the user moved forward or backward. State, statistics and selection stay on the real
 * content view, so page numbers, progress, highlights and TTS are unaffected.</p>
 */
public final class ReaderPageTransition {
    public static final int DIRECTION_NEXT = 1;
    public static final int DIRECTION_PREV = -1;

    private static final long DURATION_MS = 260L;

    private final TextView content;
    private final TextView ghost;
    private int generation = 0;

    public ReaderPageTransition(TextView content, TextView ghost) {
        this.content = content;
        this.ghost = ghost;
    }

    /** Cancels any running transition and restores both views to their resting state. */
    public void cancel() {
        generation++;
        content.animate().cancel();
        ghost.animate().cancel();
        content.setTranslationX(0f);
        ghost.setTranslationX(0f);
        ghost.setVisibility(View.GONE);
    }

    /**
     * Runs a forward/backward page-turn transition.
     *
     * @param direction {@link #DIRECTION_NEXT} or {@link #DIRECTION_PREV}
     * @param updateContent swaps the real page content; invoked once, after the old page snapshot
     *                      has been copied to the ghost view and before both views start sliding.
     */
    public void animate(int direction, Runnable updateContent) {
        if (content == null || ghost == null || content.getWidth() <= 0) {
            cancel();
            if (updateContent != null) {
                updateContent.run();
            }
            return;
        }
        cancel();
        final int token = generation;
        final int width = content.getWidth();
        final boolean forward = direction != DIRECTION_PREV;

        // Snapshot the currently displayed page (text, color, size, font, spacing) on the underlay.
        ghost.setText(content.getText());
        ghost.setTextColor(content.getCurrentTextColor());
        ghost.setTextSize(TypedValue.COMPLEX_UNIT_PX, content.getTextSize());
        ghost.setTypeface(content.getTypeface());
        ghost.setLineSpacing(content.getLineSpacingExtra(), content.getLineSpacingMultiplier());
        ghost.setGravity(content.getGravity());
        ghost.setIncludeFontPadding(content.getIncludeFontPadding());
        ghost.setPadding(content.getPaddingLeft(), content.getPaddingTop(),
                content.getPaddingRight(), content.getPaddingBottom());
        ghost.setVisibility(View.VISIBLE);

        if (updateContent != null) {
            updateContent.run();
        }

        // Forward: old page leaves to the left, new page enters from the right.
        // Backward: old page leaves to the right, new page enters from the left.
        content.setTranslationX(forward ? width : -width);
        ghost.setTranslationX(0f);
        DecelerateInterpolator interpolator = new DecelerateInterpolator();
        content.animate()
                .translationX(0f)
                .setDuration(DURATION_MS)
                .setInterpolator(interpolator)
                .start();
        ghost.animate()
                .translationX(forward ? -width : width)
                .setDuration(DURATION_MS)
                .setInterpolator(interpolator)
                .withEndAction(() -> {
                    if (token == generation) {
                        ghost.setVisibility(View.GONE);
                        ghost.setTranslationX(0f);
                        content.setTranslationX(0f);
                    }
                })
                .start();
    }
}