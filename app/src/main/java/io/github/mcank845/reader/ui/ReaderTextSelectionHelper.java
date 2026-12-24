package io.github.mcank845.reader.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.UnderlineSpan;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import io.github.mcank845.reader.data.BookBookmarkRecord;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookNoteRecord;
import io.github.mcank845.reader.data.BookRecord;

/**
 * Handles native long-press text selection (with draggable selection handles & ActionMode menu),
 * tapping highlighted notes to view/edit/delete, and single-tap / horizontal-swipe page navigation.
 */
public final class ReaderTextSelectionHelper {
    public interface Callbacks {
        BookRecord getBook();
        int getCurrentChapter();
        String getCurrentChapterTitle();
        int getCurrentPageStart();
        void onTapPrev();
        void onTapCenter();
        void onTapNext();
        void onSwipeNextPage();
        void onSwipePrevPage();
        void onNotesOrBookmarksChanged();
    }

    private static final int ID_WRITE_NOTE = 1001;
    private static final int ID_MARK_PARAGRAPH = 1002;
    private static final int ID_COPY_TEXT = 1003;

    private static final int NOTE_BG_COLOR = 0x4D38BDF8;
    private static final int BOOKMARK_BG_COLOR = 0x2AE68A5C;

    private ReaderTextSelectionHelper() {
    }

    @SuppressLint("ClickableViewAccessibility")
    public static void attach(Activity activity, TextView tvContent, Callbacks cb) {
        if (activity == null || tvContent == null || cb == null) return;

        tvContent.setFocusable(true);
        tvContent.setFocusableInTouchMode(true);
        tvContent.setDefaultFocusHighlightEnabled(false);
        tvContent.setLongClickable(true);
        tvContent.setTextIsSelectable(true);
        tvContent.setVerticalScrollBarEnabled(false);
        tvContent.setHighlightColor(0x66E68A5C);

        final BookDatabaseHelper db = BookDatabaseHelper.getInstance(activity);

        tvContent.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                menu.clear();
                menu.add(0, ID_WRITE_NOTE, 0, "写备注");
                menu.add(0, ID_MARK_PARAGRAPH, 1, "标记段落");
                menu.add(0, ID_COPY_TEXT, 2, "复制");
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                BookRecord book = cb.getBook();
                MenuItem bmItem = menu.findItem(ID_MARK_PARAGRAPH);
                if (bmItem != null && book != null) {
                    int[] range = getSelectedAbsRange(tvContent, cb.getCurrentPageStart());
                    if (range != null) {
                        BookBookmarkRecord existing = db.findBookmarkOverlapping(
                                book.id, cb.getCurrentChapter(), range[0], range[1]);
                        bmItem.setTitle(existing != null ? "取消标记" : "标记段落");
                    } else {
                        bmItem.setTitle("标记段落");
                    }
                }
                return true;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                int sRaw = tvContent.getSelectionStart();
                int eRaw = tvContent.getSelectionEnd();
                int selStart = Math.max(0, Math.min(sRaw, eRaw));
                int selEnd = Math.max(selStart, Math.max(sRaw, eRaw));
                CharSequence cs = tvContent.getText();
                if (cs == null || selEnd <= selStart || selEnd > cs.length()) {
                    mode.finish();
                    return true;
                }
                String selected = cs.subSequence(selStart, selEnd).toString().trim();
                int pageStart = cb.getCurrentPageStart();
                int absStart = pageStart + selStart;
                int absEnd = pageStart + selEnd;
                BookRecord book = cb.getBook();

                int id = item.getItemId();
                mode.finish();

                if (selected.isEmpty() || book == null) {
                    return true;
                }

                if (id == ID_WRITE_NOTE) {
                    NotesBookmarksDialog.showAddNoteDialogForSelection(
                            activity, book, cb.getCurrentChapter(), cb.getCurrentChapterTitle(),
                            absStart, absEnd, selected, cb::onNotesOrBookmarksChanged);
                    return true;
                } else if (id == ID_MARK_PARAGRAPH) {
                    BookBookmarkRecord existing = db.findBookmarkOverlapping(
                            book.id, cb.getCurrentChapter(), absStart, absEnd);
                    if (existing != null) {
                        db.deleteBookmark(existing.id);
                        Toast.makeText(activity, "已取消段落书签", Toast.LENGTH_SHORT).show();
                    } else {
                        String snippet = selected.length() > 64
                                ? selected.substring(0, 64).replace('\n', ' ') + "…"
                                : selected.replace('\n', ' ');
                        db.insertBookmark(book.id, cb.getCurrentChapter(),
                                cb.getCurrentChapterTitle(), absStart, absEnd, snippet);
                        Toast.makeText(activity, "已标记段落书签", Toast.LENGTH_SHORT).show();
                    }
                    cb.onNotesOrBookmarksChanged();
                    return true;
                } else if (id == ID_COPY_TEXT) {
                    ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("reader_quote", selected));
                    }
                    Toast.makeText(activity, "已复制", Toast.LENGTH_SHORT).show();
                    return true;
                }
                return false;
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
            }
        });

        final float density = tvContent.getResources().getDisplayMetrics().density;
        final float swipeThresholdPx = 48f * density;
        final int touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();

        tvContent.setOnTouchListener(new android.view.View.OnTouchListener() {
            private float downX;
            private float downY;
            private boolean hadSelectionOnDown;
            private boolean swipeConsumed;

            @Override
            public boolean onTouch(android.view.View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        hadSelectionOnDown = tvContent.hasSelection();
                        swipeConsumed = false;
                        // Return false so TextView handles long-press selection + handles natively.
                        return false;

                    case MotionEvent.ACTION_MOVE:
                        if (!hadSelectionOnDown && !tvContent.hasSelection() && !swipeConsumed) {
                            float dx = event.getRawX() - downX;
                            float dy = event.getRawY() - downY;
                            float absX = Math.abs(dx);
                            float absY = Math.abs(dy);
                            if (absX >= swipeThresholdPx && absX > absY * 1.2f) {
                                swipeConsumed = true;
                                tvContent.cancelLongPress();
                                if (dx < 0) {
                                    cb.onSwipeNextPage();
                                } else {
                                    cb.onSwipePrevPage();
                                }
                                return true;
                            }
                        }
                        return swipeConsumed;

                    case MotionEvent.ACTION_UP: {
                        if (swipeConsumed) {
                            return true;
                        }
                        if (hadSelectionOnDown || tvContent.hasSelection()) {
                            return false;
                        }
                        float dx = event.getRawX() - downX;
                        float dy = event.getRawY() - downY;
                        if (Math.abs(dx) <= touchSlop * 1.5f && Math.abs(dy) <= touchSlop * 1.5f) {
                            // 1) Check if tap landed on an existing highlighted note.
                            BookRecord book = cb.getBook();
                            if (book != null) {
                                int absOff = resolveTappedOffset(tvContent, event.getX(), event.getY(), cb.getCurrentPageStart());
                                if (absOff >= 0) {
                                    List<BookNoteRecord> chNotes = db.listNotesForChapter(book.id, cb.getCurrentChapter());
                                    for (BookNoteRecord note : chNotes) {
                                        if (absOff >= note.startOffset && absOff < note.endOffset) {
                                            NotesBookmarksDialog.showViewEditDeleteNoteDialog(
                                                    activity, note, cb::onNotesOrBookmarksChanged);
                                            return false;
                                        }
                                    }
                                }
                            }
                            // 2) Otherwise zone tap (left = prev, center = menu, right = next).
                            int w = Math.max(1, tvContent.getWidth());
                            float ratio = event.getX() / w;
                            if (ratio < 0.31f) {
                                cb.onTapPrev();
                            } else if (ratio > 0.69f) {
                                cb.onTapNext();
                            } else {
                                cb.onTapCenter();
                            }
                        }
                        return false;
                    }

                    default:
                        return false;
                }
            }
        });
    }

    public static CharSequence decoratePageText(Context ctx, long bookId, int chapterIndex,
                                              CharSequence pageText, int pageStart, int pageEnd) {
        if (pageText == null || pageText.length() == 0 || bookId <= 0) {
            return pageText;
        }
        BookDatabaseHelper db = BookDatabaseHelper.getInstance(ctx);
        List<BookNoteRecord> notes = db.listNotesForChapter(bookId, chapterIndex);
        List<BookBookmarkRecord> bookmarks = db.listBookmarksForChapter(bookId, chapterIndex);
        if (notes.isEmpty() && bookmarks.isEmpty()) {
            return pageText;
        }

        SpannableStringBuilder ssb = new SpannableStringBuilder(pageText);
        int len = ssb.length();

        for (BookBookmarkRecord bm : bookmarks) {
            int bs = Math.max(pageStart, bm.offset) - pageStart;
            int be = Math.min(pageEnd, bm.endOffset) - pageStart;
            if (be <= bs && bm.offset >= pageStart && bm.offset < pageEnd) {
                bs = bm.offset - pageStart;
                be = Math.min(len, bs + Math.max(1, Math.min(24, len - bs)));
            }
            if (be > bs && bs >= 0 && be <= len) {
                ssb.setSpan(new BackgroundColorSpan(BOOKMARK_BG_COLOR), bs, be,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new UnderlineSpan(), bs, be, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }

        for (BookNoteRecord n : notes) {
            int ns = Math.max(pageStart, n.startOffset) - pageStart;
            int ne = Math.min(pageEnd, n.endOffset) - pageStart;
            if (ne > ns && ns >= 0 && ne <= len) {
                ssb.setSpan(new BackgroundColorSpan(NOTE_BG_COLOR), ns, ne,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return ssb;
    }

    private static int[] getSelectedAbsRange(TextView tv, int pageStart) {
        int s = tv.getSelectionStart();
        int e = tv.getSelectionEnd();
        int min = Math.max(0, Math.min(s, e));
        int max = Math.max(min, Math.max(s, e));
        if (max <= min) return null;
        return new int[]{pageStart + min, pageStart + max};
    }

    private static int resolveTappedOffset(TextView tv, float x, float y, int pageStart) {
        Layout layout = tv.getLayout();
        if (layout == null || layout.getLineCount() == 0) return -1;
        int vertical = (int) y - tv.getTotalPaddingTop();
        if (vertical < 0) return -1;
        int line = layout.getLineForVertical(vertical);
        if (line < 0 || line >= layout.getLineCount()) return -1;
        if (vertical > layout.getLineBottom(line)) return -1;
        float horizontal = x - tv.getTotalPaddingLeft();
        if (horizontal < 0 || horizontal > layout.getLineRight(line)) return -1;
        int rel = layout.getOffsetForHorizontal(line, horizontal);
        return pageStart + rel;
    }
}
