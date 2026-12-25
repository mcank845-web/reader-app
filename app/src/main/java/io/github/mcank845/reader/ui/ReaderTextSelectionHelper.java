package io.github.mcank845.reader.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.UnderlineSpan;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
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
        /** Full chapter text; used to clamp selection offsets (empty/cross-paragraph safe). */
        default CharSequence getCurrentChapterText() { return null; }
        void onTapPrev();
        void onTapCenter();
        void onTapNext();
        void onSwipeNextPage();
        void onSwipePrevPage();
        void onNotesOrBookmarksChanged();
        /** 1.10.0: read aloud only the selected range. */
        default void onReadAloudSelection(int absStart, int absEnd, String selected) {}
        /** 1.12.0: EPUB footnote/internal link tap. Return true when handled. */
        default boolean onLinkTap(int absOffsetInChapter) { return false; }
    }

    private static final int ID_WRITE_NOTE = 1001;
    private static final int ID_MARK_PARAGRAPH = 1002;
    private static final int ID_COPY_TEXT = 1003;
    private static final int ID_READ_ALOUD = 1004;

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

        tvContent.setCustomSelectionActionModeCallback(new ActionMode.Callback2() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                // Keep any system selection items and make sure our custom items exist.
                ensureCustomMenuItems(menu, tvContent, cb, db);
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                // 1.10.0: reorder menu in onPrepareActionMode so 写备注 / 标记段落 / 朗读 sit
                // directly on top, followed by 复制 and any system-required items (e.g. 全选/分享).
                reorderSelectionMenu(menu, tvContent, cb, db);
                return true;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                return handleSelectionAction(mode, item, activity, tvContent, cb, db);
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
            }

            @Override
            public void onGetContentRect(ActionMode mode, View view, android.graphics.Rect outRect) {
                super.onGetContentRect(mode, view, outRect);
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
                                if (absOff >= 0 && cb.onLinkTap(absOff)) {
                                    return true;
                                }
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

    private static final class SelectionInfo {
        final int relStart;
        final int relEnd;
        final int absStart;
        final int absEnd;
        final String selected;

        SelectionInfo(int relStart, int relEnd, int absStart, int absEnd, String selected) {
            this.relStart = relStart;
            this.relEnd = relEnd;
            this.absStart = absStart;
            this.absEnd = absEnd;
            this.selected = selected;
        }
    }

    private static final class SystemMenuItem {
        final int groupId;
        final int itemId;
        final int order;
        final CharSequence title;

        SystemMenuItem(int groupId, int itemId, int order, CharSequence title) {
            this.groupId = groupId;
            this.itemId = itemId;
            this.order = order;
            this.title = title;
        }
    }

    private static boolean isCustomMenuId(int id) {
        return id == ID_WRITE_NOTE || id == ID_MARK_PARAGRAPH
                || id == ID_READ_ALOUD || id == ID_COPY_TEXT;
    }

    /**
     * Bounds-safe selection read. Returns null for empty/collapsed/out-of-range selection and
     * clamps both TextView offsets and chapter absolute offsets (guards stale selection after
     * chapter change and selections spanning paragraph boundaries).
     */
    private static SelectionInfo getSafeSelection(TextView tv, Callbacks cb) {
        if (tv == null || cb == null) return null;
        CharSequence cs = tv.getText();
        if (cs == null || cs.length() == 0) return null;
        int sRaw = tv.getSelectionStart();
        int eRaw = tv.getSelectionEnd();
        if (sRaw < 0 || eRaw < 0) return null;
        int len = cs.length();
        int relStart = Math.max(0, Math.min(sRaw, eRaw));
        int relEnd = Math.min(len, Math.max(sRaw, eRaw));
        if (relEnd <= relStart) return null;

        int pageStart = Math.max(0, cb.getCurrentPageStart());
        int absStart = pageStart + relStart;
        int absEnd = pageStart + relEnd;
        CharSequence chapter = cb.getCurrentChapterText();
        if (chapter != null) {
            int chLen = chapter.length();
            if (absStart >= chLen) return null;
            absEnd = Math.min(absEnd, chLen);
            if (absEnd <= absStart) return null;
        }
        String selected;
        try {
            selected = cs.subSequence(relStart, relEnd).toString().trim();
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
        if (selected.isEmpty()) return null;
        return new SelectionInfo(relStart, relEnd, absStart, absEnd, selected);
    }

    private static String bookmarkTitleFor(TextView tv, Callbacks cb, BookDatabaseHelper db) {
        try {
            BookRecord book = cb.getBook();
            SelectionInfo info = getSafeSelection(tv, cb);
            if (book == null || info == null) return "标记段落";
            BookBookmarkRecord existing = db.findBookmarkOverlapping(
                    book.id, cb.getCurrentChapter(), info.absStart, info.absEnd);
            return existing != null ? "取消标记" : "标记段落";
        } catch (Throwable ignored) {
            return "标记段落";
        }
    }

    private static void ensureCustomMenuItems(Menu menu, TextView tv, Callbacks cb, BookDatabaseHelper db) {
        if (menu == null) return;
        if (menu.findItem(ID_WRITE_NOTE) == null) {
            menu.add(0, ID_WRITE_NOTE, 0, "写备注");
        }
        if (menu.findItem(ID_MARK_PARAGRAPH) == null) {
            menu.add(0, ID_MARK_PARAGRAPH, 1, bookmarkTitleFor(tv, cb, db));
        } else {
            MenuItem bm = menu.findItem(ID_MARK_PARAGRAPH);
            if (bm != null) bm.setTitle(bookmarkTitleFor(tv, cb, db));
        }
        if (menu.findItem(ID_READ_ALOUD) == null) {
            menu.add(0, ID_READ_ALOUD, 2, "朗读");
        }
        if (menu.findItem(ID_COPY_TEXT) == null) {
            menu.add(0, ID_COPY_TEXT, 3, "复制");
        }
    }

    private static void reorderSelectionMenu(Menu menu, TextView tv, Callbacks cb, BookDatabaseHelper db) {
        if (menu == null) return;
        List<SystemMenuItem> systemItems = new java.util.ArrayList<>();
        for (int i = 0; i < menu.size(); i++) {
            MenuItem mi = menu.getItem(i);
            if (mi == null) continue;
            int id = mi.getItemId();
            if (isCustomMenuId(id)) continue;
            // Our custom 复制 replaces the system copy so it always sits in the top group.
            if (id == android.R.id.copy) continue;
            systemItems.add(new SystemMenuItem(mi.getGroupId(), id, mi.getOrder(), mi.getTitle()));
        }
        menu.clear();
        SelectionInfo info = getSafeSelection(tv, cb);
        if (info != null) {
            menu.add(0, ID_WRITE_NOTE, 0, "写备注");
            menu.add(0, ID_MARK_PARAGRAPH, 1, bookmarkTitleFor(tv, cb, db));
            menu.add(0, ID_READ_ALOUD, 2, "朗读");
            menu.add(0, ID_COPY_TEXT, 3, "复制");
        }
        for (int i = 0; i < systemItems.size(); i++) {
            SystemMenuItem si = systemItems.get(i);
            menu.add(si.groupId, si.itemId, 4 + i, si.title);
        }
        // Degenerate/empty selection: at least keep a safe 全选 entry when text exists.
        if (menu.size() == 0 && tv.getText() != null && tv.getText().length() > 0) {
            menu.add(0, android.R.id.selectAll, 0, "全选");
        }
    }

    private static boolean handleSelectionAction(ActionMode mode, MenuItem item, Activity activity,
                                                 TextView tvContent, Callbacks cb, BookDatabaseHelper db) {
        int id = item.getItemId();
        if (id == android.R.id.selectAll) {
            selectAllSafely(tvContent);
            return true;
        }
        SelectionInfo info = getSafeSelection(tvContent, cb);
        if (info == null) {
            if (isCustomMenuId(id) || id == android.R.id.copy || id == android.R.id.shareText) {
                Toast.makeText(activity, "请先选择文本", Toast.LENGTH_SHORT).show();
                mode.finish();
                return true;
            }
            return false;
        }
        String selected = info.selected;
        int absStart = info.absStart;
        int absEnd = info.absEnd;
        BookRecord book = cb.getBook();

        if (id == ID_COPY_TEXT || id == android.R.id.copy) {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("reader_quote", selected));
            }
            Toast.makeText(activity, "已复制", Toast.LENGTH_SHORT).show();
            mode.finish();
            return true;
        }
        if (id == ID_READ_ALOUD) {
            if (book == null) {
                Toast.makeText(activity, "无法朗读：书籍未加载", Toast.LENGTH_SHORT).show();
                mode.finish();
                return true;
            }
            mode.finish();
            cb.onReadAloudSelection(absStart, absEnd, selected);
            return true;
        }
        if (id == android.R.id.shareText) {
            try {
                android.content.Intent share = new android.content.Intent(android.content.Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(android.content.Intent.EXTRA_TEXT, selected);
                activity.startActivity(android.content.Intent.createChooser(share, "分享所选文字"));
            } catch (Throwable ignored) {
            }
            mode.finish();
            return true;
        }
        if (book == null) {
            Toast.makeText(activity, "无法操作：书籍未加载", Toast.LENGTH_SHORT).show();
            mode.finish();
            return true;
        }
        if (id == ID_WRITE_NOTE) {
            mode.finish();
            NotesBookmarksDialog.showAddNoteDialogForSelection(
                    activity, book, cb.getCurrentChapter(), cb.getCurrentChapterTitle(),
                    absStart, absEnd, selected, cb.getCurrentChapterText(), cb::onNotesOrBookmarksChanged);
            return true;
        } else if (id == ID_MARK_PARAGRAPH) {
            mode.finish();
            try {
                BookBookmarkRecord existing = db.findBookmarkOverlapping(
                        book.id, cb.getCurrentChapter(), absStart, absEnd);
                if (existing != null) {
                    db.deleteBookmark(existing.id);
                    Toast.makeText(activity, "已取消段落书签", Toast.LENGTH_SHORT).show();
                } else {
                    String flat = selected.replace('\n', ' ');
                    String snippet = flat.length() > 64 ? flat.substring(0, 64) + "…" : flat;
                    CharSequence chText = cb.getCurrentChapterText();
                    String anchorHash = io.github.mcank845.reader.util.AnchorLocator
                            .computeHash(chText, absStart, absEnd, selected);
                    float anchorPercent = io.github.mcank845.reader.util.AnchorLocator
                            .percentOf(chText, absStart);
                    db.insertBookmark(book.id, cb.getCurrentChapter(),
                            cb.getCurrentChapterTitle(), absStart, absEnd, snippet, anchorHash, anchorPercent);
                    Toast.makeText(activity, "已标记段落书签", Toast.LENGTH_SHORT).show();
                }
                cb.onNotesOrBookmarksChanged();
            } catch (Throwable t) {
                Toast.makeText(activity, "操作失败，请重试", Toast.LENGTH_SHORT).show();
            }
            return true;
        }
        return false;
    }

    /**
     * 1.12.0: verifies stored note/bookmark anchors for a freshly loaded chapter against the
     * current full chapter text and persists corrections when offsets drifted.
     */
    public static void reconcileChapterAnchors(BookDatabaseHelper db, long bookId, int chapterIndex,
                                               CharSequence chapterText) {
        if (db == null || chapterText == null || chapterText.length() == 0) return;
        try {
            List<BookNoteRecord> notes = db.listNotesForChapter(bookId, chapterIndex);
            for (BookNoteRecord n : notes) {
                int[] r = io.github.mcank845.reader.util.AnchorLocator.resolveRange(
                        chapterText, n.startOffset, n.endOffset, n.quoteText, n.anchorHash, n.anchorPercent);
                String newHash = io.github.mcank845.reader.util.AnchorLocator
                        .computeHash(chapterText, r[0], r[1], n.quoteText);
                float newPct = io.github.mcank845.reader.util.AnchorLocator.percentOf(chapterText, r[0]);
                if (r[0] != n.startOffset || r[1] != n.endOffset
                        || !newHash.equals(n.anchorHash) || Math.abs(newPct - n.anchorPercent) > 0.0005f) {
                    db.updateNoteAnchor(n.id, chapterIndex, n.chapterTitle, r[0], r[1], newHash, newPct);
                }
            }
            List<BookBookmarkRecord> bookmarks = db.listBookmarksForChapter(bookId, chapterIndex);
            for (BookBookmarkRecord b : bookmarks) {
                int[] r = io.github.mcank845.reader.util.AnchorLocator.resolveRange(
                        chapterText, b.offset, b.endOffset, b.snippet, b.anchorHash, b.anchorPercent);
                String newHash = io.github.mcank845.reader.util.AnchorLocator
                        .computeHash(chapterText, r[0], r[1], b.snippet);
                float newPct = io.github.mcank845.reader.util.AnchorLocator.percentOf(chapterText, r[0]);
                if (r[0] != b.offset || r[1] != b.endOffset
                        || !newHash.equals(b.anchorHash) || Math.abs(newPct - b.anchorPercent) > 0.0005f) {
                    db.updateBookmarkAnchor(b.id, chapterIndex, b.chapterTitle, r[0], r[1], b.snippet,
                            newHash, newPct);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void selectAllSafely(TextView tv) {
        try {
            CharSequence cs = tv.getText();
            if (cs == null || cs.length() == 0) return;
            int len = cs.length();
            Spannable sp;
            if (cs instanceof Spannable) {
                sp = (Spannable) cs;
            } else {
                sp = new SpannableString(cs);
                tv.setText(sp, TextView.BufferType.SPANNABLE);
            }
            Selection.setSelection(sp, 0, len);
        } catch (Throwable ignored) {
        }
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
