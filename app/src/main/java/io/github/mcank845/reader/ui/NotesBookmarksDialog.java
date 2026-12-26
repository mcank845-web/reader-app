package io.github.mcank845.reader.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.BookBookmarkRecord;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookNoteRecord;
import io.github.mcank845.reader.data.BookRecord;

/**
 * Dark archive notes & paragraph bookmarks manager, editor, highlight viewer, and MD/TXT exporter.
 */
public final class NotesBookmarksDialog {
    public interface Host {
        BookRecord getBook();
        int getCurrentChapter();
        String getCurrentChapterTitle();
        int getCurrentPageStart();
        int getCurrentPageEnd();
        CharSequence getCurrentPageText();
        void jumpToPosition(int chapterIndex, int offset);
        void onNotesChanged();
        void requestExportNotes(boolean markdown);
        /** Full chapter text used to compute robust anchors (1.12.0). */
        default CharSequence getCurrentChapterText() { return null; }
    }

    private NotesBookmarksDialog() {
    }

    public static void showMenu(Activity activity, Host host) {
        BookRecord book = host.getBook();
        if (book == null) return;
        BookDatabaseHelper db = BookDatabaseHelper.getInstance(activity);
        int noteCount = db.listNotes(book.id).size();
        int bmCount = db.listBookmarks(book.id).size();

        new AlertDialog.Builder(activity)
                .setTitle("笔记与段落书签")
                .setItems(new String[]{
                                "查看备注列表 (" + noteCount + ")",
                                "查看段落书签 (" + bmCount + ")",
                                "从本页段落列表添加备注/标记（备用）",
                                "导出笔记 (Markdown .md)",
                                "导出笔记 (纯文本 .txt)"
                        },
                        (d, which) -> {
                            if (which == 0) {
                                showListSheet(activity, host, 0);
                            } else if (which == 1) {
                                showListSheet(activity, host, 1);
                            } else if (which == 2) {
                                showParagraphFallbackDialog(activity, host);
                            } else if (which == 3) {
                                host.requestExportNotes(true);
                            } else if (which == 4) {
                                host.requestExportNotes(false);
                            }
                        })
                .show();
    }

    /** Primary entry called from long-press text selection ("写备注"). */
    public static void showAddNoteDialogForSelection(Activity activity, BookRecord book,
                                                     int chapterIndex, String chapterTitle,
                                                     int startOffset, int endOffset, String quoteText,
                                                     Runnable onChanged) {
        showAddNoteDialogForSelection(activity, book, chapterIndex, chapterTitle,
                startOffset, endOffset, quoteText, null, onChanged);
    }

    /** 1.12.0 anchor-aware note editor entry. */
    public static void showAddNoteDialogForSelection(Activity activity, BookRecord book,
                                                     int chapterIndex, String chapterTitle,
                                                     int startOffset, int endOffset, String quoteText,
                                                     CharSequence chapterText, Runnable onChanged) {
        if (book == null || quoteText == null || quoteText.trim().isEmpty()) return;
        openNoteEditor(activity, book, chapterIndex, chapterTitle, startOffset, endOffset,
                quoteText.trim(), null, chapterText, onChanged);
    }

    /** Called when user taps an existing highlighted note span in the reader. */
    public static void showViewEditDeleteNoteDialog(Activity activity, BookNoteRecord note, Runnable onChanged) {
        if (note == null) return;
        float dp = activity.getResources().getDisplayMetrics().density;
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());

        ScrollView scroll = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * dp);
        box.setPadding(pad, pad / 2, pad, pad / 2);

        TextView tvChapter = new TextView(activity);
        tvChapter.setText((note.chapterTitle.isEmpty() ? ("第 " + (note.chapterIndex + 1) + " 章") : note.chapterTitle)
                + " · " + sdf.format(new Date(note.updatedAt > 0 ? note.updatedAt : note.createdAt)));
        tvChapter.setTextColor(activity.getColor(R.color.archive_accent));
        tvChapter.setTextSize(12f);
        box.addView(tvChapter);

        TextView tvQuote = new TextView(activity);
        tvQuote.setText("「" + note.quoteText + "」");
        tvQuote.setTextSize(13f);
        tvQuote.setPadding(0, (int) (8 * dp), 0, (int) (8 * dp));
        box.addView(tvQuote);

        TextView tvNote = new TextView(activity);
        tvNote.setText(note.noteText.isEmpty() ? "（无批注文字）" : note.noteText);
        tvNote.setTextSize(14f);
        box.addView(tvNote);

        scroll.addView(box);

        new AlertDialog.Builder(activity)
                .setTitle("阅读备注")
                .setView(scroll)
                .setPositiveButton("编辑", (d, w) ->
                        openNoteEditor(activity, null, note.chapterIndex, note.chapterTitle,
                                note.startOffset, note.endOffset, note.quoteText, note, null, onChanged))
                .setNegativeButton("删除", (d, w) -> confirmDelete(activity, "确认删除这条备注？", () -> {
                    BookDatabaseHelper.getInstance(activity).deleteNote(note.id);
                    Toast.makeText(activity, "已删除备注", Toast.LENGTH_SHORT).show();
                    if (onChanged != null) onChanged.run();
                }))
                .setNeutralButton("关闭", null)
                .show();
    }

    /** Secondary fallback: choose a paragraph from current page to write note or mark bookmark. */
    public static void showParagraphFallbackDialog(Activity activity, Host host) {
        BookRecord book = host.getBook();
        if (book == null) return;
        String pageStr = host.getCurrentPageText() == null ? "" : host.getCurrentPageText().toString();
        if (pageStr.trim().isEmpty()) {
            Toast.makeText(activity, "当前页没有可操作文本", Toast.LENGTH_SHORT).show();
            return;
        }

        List<int[]> paraRanges = new ArrayList<>();
        List<String> paraLabels = new ArrayList<>();
        int idx = 0;
        int len = pageStr.length();
        while (idx < len) {
            int nl = pageStr.indexOf('\n', idx);
            int end = nl < 0 ? len : nl;
            String raw = pageStr.substring(idx, end).trim();
            if (!raw.isEmpty()) {
                int sRel = pageStr.indexOf(raw, idx);
                paraRanges.add(new int[]{host.getCurrentPageStart() + sRel, host.getCurrentPageStart() + sRel + raw.length()});
                paraLabels.add(raw.length() > 54 ? raw.substring(0, 54) + "…" : raw);
            }
            if (nl < 0) break;
            idx = nl + 1;
        }
        if (paraRanges.isEmpty()) {
            paraRanges.add(new int[]{host.getCurrentPageStart(), host.getCurrentPageEnd()});
            paraLabels.add(pageStr.trim());
        }

        new AlertDialog.Builder(activity)
                .setTitle("选择段落（提示：也可直接长按正文划词）")
                .setItems(paraLabels.toArray(new String[0]), (d, which) -> {
                    int[] range = paraRanges.get(which);
                    String fullQuote = pageStr.substring(
                            range[0] - host.getCurrentPageStart(),
                            range[1] - host.getCurrentPageStart());
                    new AlertDialog.Builder(activity)
                            .setTitle("段落操作")
                            .setItems(new String[]{"写备注", "标记段落（书签）"}, (d2, act) -> {
                                BookDatabaseHelper db = BookDatabaseHelper.getInstance(activity);
                                if (act == 0) {
                                    CharSequence chapterText = host.getCurrentChapterText();
                                    openNoteEditor(activity, book, host.getCurrentChapter(),
                                            host.getCurrentChapterTitle(), range[0], range[1],
                                            fullQuote, null, chapterText, host::onNotesChanged);
                                } else {
                                    BookBookmarkRecord existing = db.findBookmarkOverlapping(
                                            book.id, host.getCurrentChapter(), range[0], range[1]);
                                    if (existing != null) {
                                        db.deleteBookmark(existing.id);
                                        Toast.makeText(activity, "已取消段落书签", Toast.LENGTH_SHORT).show();
                                    } else {
                                        String snippet = fullQuote.length() > 64
                                                ? fullQuote.substring(0, 64).replace('\n', ' ') + "…"
                                                : fullQuote.replace('\n', ' ');
                                        CharSequence chText = host.getCurrentChapterText();
                                        String anchorHash = io.github.mcank845.reader.util.AnchorLocator
                                                .computeHash(chText, range[0], range[1], fullQuote);
                                        float anchorPercent = io.github.mcank845.reader.util.AnchorLocator
                                                .percentOf(chText, range[0]);
                                        db.insertBookmark(book.id, host.getCurrentChapter(),
                                                host.getCurrentChapterTitle(), range[0], range[1], snippet,
                                                anchorHash, anchorPercent);
                                        Toast.makeText(activity, "已标记段落书签", Toast.LENGTH_SHORT).show();
                                    }
                                    host.onNotesChanged();
                                }
                            })
                            .show();
                })
                .show();
    }

    private static void openNoteEditor(Activity activity, BookRecord book, int chapterIndex, String chapterTitle,
                                       int startOffset, int endOffset, String quoteText,
                                       BookNoteRecord editingNote, CharSequence chapterText, Runnable onChanged) {
        float dp = activity.getResources().getDisplayMetrics().density;
        ScrollView scroll = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * dp);
        box.setPadding(pad, pad / 2, pad, pad / 2);

        TextView tvQuote = new TextView(activity);
        tvQuote.setText("摘录：" + quoteText);
        tvQuote.setTextSize(12f);
        tvQuote.setMaxLines(4);
        tvQuote.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(tvQuote);

        EditText etNote = new EditText(activity);
        etNote.setHint("写下你的备注或批注...");
        etNote.setMinLines(3);
        if (editingNote != null) {
            etNote.setText(editingNote.noteText);
            etNote.setSelection(etNote.getText().length());
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (10 * dp);
        box.addView(etNote, lp);
        scroll.addView(box);

        AlertDialog dlg = new AlertDialog.Builder(activity)
                .setTitle(editingNote == null ? "写备注" : "编辑备注")
                .setView(scroll)
                .setPositiveButton("保存", (d, w) -> {
                    String note = etNote.getText().toString().trim();
                    BookDatabaseHelper db = BookDatabaseHelper.getInstance(activity);
                    if (editingNote != null) {
                        db.updateNote(editingNote.id, note);
                        Toast.makeText(activity, "备注已更新", Toast.LENGTH_SHORT).show();
                    } else if (book != null) {
                        String anchorHash = io.github.mcank845.reader.util.AnchorLocator
                                .computeHash(chapterText, startOffset, endOffset, quoteText);
                        float anchorPercent = io.github.mcank845.reader.util.AnchorLocator
                                .percentOf(chapterText, startOffset);
                        db.insertNote(book.id, chapterIndex, chapterTitle,
                                startOffset, endOffset, quoteText, note, anchorHash, anchorPercent);
                        Toast.makeText(activity, "已保存备注", Toast.LENGTH_SHORT).show();
                    }
                    if (onChanged != null) onChanged.run();
                })
                .setNegativeButton("取消", null)
                .create();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dlg.show();
    }

    public static void showListSheet(Activity activity, Host host) {
        showListSheet(activity, host, 0);
    }

    public static void showListSheet(Activity activity, Host host, int initialTab) {
        BookRecord book = host.getBook();
        if (book == null) return;
        BookDatabaseHelper db = BookDatabaseHelper.getInstance(activity);
        List<BookNoteRecord> notes = db.listNotes(book.id);
        List<BookBookmarkRecord> bookmarks = db.listBookmarks(book.id);

        BottomSheetDialog dialog = new BottomSheetDialog(activity);
        float dp = activity.getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(activity.getColor(R.color.archive_surface));
        int p = (int) (16 * dp);
        root.setPadding(p, p, p, p);

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        title.setText("本书笔记与书签");
        title.setTextColor(activity.getColor(R.color.archive_text_primary));
        title.setTextSize(16f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        MaterialButton btnExport = new MaterialButton(activity);
        btnExport.setText("导出/分享");
        btnExport.setTextColor(activity.getColor(R.color.archive_on_accent));
        btnExport.setBackgroundColor(activity.getColor(R.color.archive_accent));
        btnExport.setOnClickListener(v -> {
            dialog.dismiss();
            new AlertDialog.Builder(activity)
                    .setTitle("导出或分享笔记")
                    .setItems(new String[]{
                            "导出到文件 (Markdown .md)",
                            "导出到文件 (纯文本 .txt)",
                            "系统分享 (Markdown .md)",
                            "系统分享 (纯文本 .txt)"
                    }, (d, which) -> {
                        if (which == 0) host.requestExportNotes(true);
                        else if (which == 1) host.requestExportNotes(false);
                        else shareNotesFile(activity, book, which == 2);
                    })
                    .show();
        });
        header.addView(btnExport);
        root.addView(header);

        // 1.13.0 Search box + scope toggle + type filter pills
        LinearLayout searchRow = new LinearLayout(activity);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = (int) (10 * dp);

        EditText etFilter = new EditText(activity);
        etFilter.setHint("搜索章节 / 摘录 / 备注关键词");
        etFilter.setSingleLine(true);
        etFilter.setTextSize(13f);
        etFilter.setTextColor(activity.getColor(R.color.archive_text_primary));
        etFilter.setHintTextColor(activity.getColor(R.color.archive_text_muted));
        etFilter.setBackgroundResource(R.drawable.bg_archive_input);
        int ep = (int) (10 * dp);
        etFilter.setPadding(ep, (int) (7 * dp), ep, (int) (7 * dp));
        searchRow.addView(etFilter, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnScope = makeTabPill(activity, "仅本书", dp);
        LinearLayout.LayoutParams scopeLp = new LinearLayout.LayoutParams((int) (72 * dp), (int) (36 * dp));
        scopeLp.leftMargin = (int) (8 * dp);
        searchRow.addView(btnScope, scopeLp);
        root.addView(searchRow, srLp);

        // Two clean pill tabs: 备注列表 / 段落书签
        LinearLayout tabRow = new LinearLayout(activity);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tabRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabRowLp.topMargin = (int) (8 * dp);

        TextView tabNotes = makeTabPill(activity, "备注 (" + notes.size() + ")", dp);
        TextView tabBookmarks = makeTabPill(activity, "段落书签 (" + bookmarks.size() + ")", dp);
        LinearLayout.LayoutParams tabLp1 = new LinearLayout.LayoutParams(0, (int) (36 * dp), 1f);
        tabLp1.rightMargin = (int) (6 * dp);
        LinearLayout.LayoutParams tabLp2 = new LinearLayout.LayoutParams(0, (int) (36 * dp), 1f);
        tabLp2.leftMargin = (int) (6 * dp);
        tabRow.addView(tabNotes, tabLp1);
        tabRow.addView(tabBookmarks, tabLp2);
        root.addView(tabRow, tabRowLp);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (320 * dp));
        slp.topMargin = (int) (10 * dp);
        root.addView(scroll, slp);

        SimpleDateFormat sdf = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
        final int[] currentTab = {initialTab};
        final boolean[] allBooksScope = {false};

        Runnable renderList = new Runnable() {
            @Override
            public void run() {
                list.removeAllViews();
                boolean showingNotes = (currentTab[0] == 0);
                String kw = etFilter.getText() == null ? "" : etFilter.getText().toString().trim().toLowerCase(Locale.ROOT);
                btnScope.setText(allBooksScope[0] ? "全部书" : "仅本书");
                btnScope.setTextColor(activity.getColor(allBooksScope[0] ? R.color.archive_accent : R.color.archive_text_secondary));
                tabNotes.setTextColor(activity.getColor(showingNotes ? R.color.archive_accent : R.color.archive_text_secondary));
                tabBookmarks.setTextColor(activity.getColor(!showingNotes ? R.color.archive_accent : R.color.archive_text_secondary));

                List<BookNoteRecord> rawNotes = new ArrayList<>();
                List<BookBookmarkRecord> rawBms = new ArrayList<>();
                java.util.Map<Long, String> bookTitles = new java.util.HashMap<>();
                if (allBooksScope[0]) {
                    for (BookRecord b : db.listBooks()) {
                        bookTitles.put(b.id, b.title);
                        rawNotes.addAll(db.listNotes(b.id));
                        rawBms.addAll(db.listBookmarks(b.id));
                    }
                } else {
                    bookTitles.put(book.id, book.title);
                    rawNotes.addAll(db.listNotes(book.id));
                    rawBms.addAll(db.listBookmarks(book.id));
                }

                List<BookNoteRecord> curNotes = new ArrayList<>();
                for (BookNoteRecord n : rawNotes) {
                    if (kw.isEmpty() || containsIgnoreCase(n.chapterTitle, kw)
                            || containsIgnoreCase(n.quoteText, kw)
                            || containsIgnoreCase(n.noteText, kw)
                            || containsIgnoreCase(bookTitles.get(n.bookId), kw)) {
                        curNotes.add(n);
                    }
                }
                List<BookBookmarkRecord> curBms = new ArrayList<>();
                for (BookBookmarkRecord b : rawBms) {
                    if (kw.isEmpty() || containsIgnoreCase(b.chapterTitle, kw)
                            || containsIgnoreCase(b.snippet, kw)
                            || containsIgnoreCase(bookTitles.get(b.bookId), kw)) {
                        curBms.add(b);
                    }
                }
                tabNotes.setText("备注 (" + curNotes.size() + ")");
                tabBookmarks.setText("段落书签 (" + curBms.size() + ")");

                if (showingNotes) {
                    if (curNotes.isEmpty()) {
                        addEmptyHint(activity, list, kw.isEmpty()
                                ? "暂无备注，长按正文划词后点「写备注」即可添加"
                                : "没有匹配「" + kw + "」的备注", dp);
                    } else {
                        for (BookNoteRecord n : curNotes) {
                            LinearLayout card = makeCard(activity, list, dp);
                            TextView tvMeta = new TextView(activity);
                            String bPrefix = allBooksScope[0]
                                    ? ("《" + (bookTitles.get(n.bookId) == null ? "未知" : bookTitles.get(n.bookId)) + "》· ")
                                    : "";
                            tvMeta.setText(bPrefix
                                    + (n.chapterTitle.isEmpty() ? ("第 " + (n.chapterIndex + 1) + " 章") : n.chapterTitle)
                                    + " · " + sdf.format(new Date(n.createdAt)));
                            tvMeta.setTextColor(activity.getColor(R.color.archive_accent));
                            tvMeta.setTextSize(11f);
                            card.addView(tvMeta);

                            if (!n.quoteText.isEmpty()) {
                                TextView tvQ = new TextView(activity);
                                tvQ.setText("「" + n.quoteText + "」");
                                tvQ.setTextColor(activity.getColor(R.color.archive_text_secondary));
                                tvQ.setTextSize(12f);
                                tvQ.setMaxLines(2);
                                tvQ.setEllipsize(TextUtils.TruncateAt.END);
                                card.addView(tvQ);
                            }

                            if (!n.noteText.isEmpty()) {
                                TextView tvN = new TextView(activity);
                                tvN.setText(n.noteText);
                                tvN.setTextColor(activity.getColor(R.color.archive_text_primary));
                                tvN.setTextSize(13f);
                                card.addView(tvN);
                            }

                            LinearLayout ops = makeCardOpsRow(activity, dp);
                            if (n.bookId == book.id) {
                                TextView btnJump = makeOpBtn(activity, "跳转", R.color.archive_accent, dp);
                                btnJump.setOnClickListener(v -> {
                                    dialog.dismiss();
                                    host.jumpToPosition(n.chapterIndex, n.startOffset);
                                });
                                ops.addView(btnJump);
                            }
                            TextView btnEdit = makeOpBtn(activity, "编辑", R.color.archive_text_primary, dp);
                            btnEdit.setOnClickListener(v -> {
                                dialog.dismiss();
                                openNoteEditor(activity, n.bookId == book.id ? book : null, n.chapterIndex, n.chapterTitle,
                                        n.startOffset, n.endOffset, n.quoteText, n,
                                        n.bookId == book.id ? host.getCurrentChapterText() : null,
                                        host::onNotesChanged);
                            });
                            TextView btnDel = makeOpBtn(activity, "删除", R.color.archive_text_secondary, dp);
                            btnDel.setOnClickListener(v -> confirmDelete(activity, "确认删除这条备注？", () -> {
                                db.deleteNote(n.id);
                                host.onNotesChanged();
                                run();
                            }));
                            ops.addView(btnEdit);
                            ops.addView(btnDel);
                            card.addView(ops);

                            if (n.bookId == book.id) {
                                card.setOnClickListener(v -> {
                                    dialog.dismiss();
                                    host.jumpToPosition(n.chapterIndex, n.startOffset);
                                });
                            }
                        }
                    }
                } else {
                    if (curBms.isEmpty()) {
                        addEmptyHint(activity, list, kw.isEmpty()
                                ? "暂无段落书签，长按正文划词后点「标记段落」即可添加"
                                : "没有匹配「" + kw + "」的书签", dp);
                    } else {
                        for (BookBookmarkRecord b : curBms) {
                            LinearLayout card = makeCard(activity, list, dp);
                            TextView tvMeta = new TextView(activity);
                            String bPrefix = allBooksScope[0]
                                    ? ("《" + (bookTitles.get(b.bookId) == null ? "未知" : bookTitles.get(b.bookId)) + "》· ")
                                    : "";
                            tvMeta.setText(bPrefix
                                    + (b.chapterTitle.isEmpty() ? ("第 " + (b.chapterIndex + 1) + " 章") : b.chapterTitle)
                                    + " · " + sdf.format(new Date(b.createdAt)));
                            tvMeta.setTextColor(activity.getColor(R.color.archive_info));
                            tvMeta.setTextSize(11f);
                            card.addView(tvMeta);

                            TextView tvS = new TextView(activity);
                            tvS.setText(b.snippet.isEmpty() ? "（段落标记）" : b.snippet);
                            tvS.setTextColor(activity.getColor(R.color.archive_text_primary));
                            tvS.setTextSize(13f);
                            tvS.setMaxLines(2);
                            tvS.setEllipsize(TextUtils.TruncateAt.END);
                            card.addView(tvS);

                            LinearLayout ops = makeCardOpsRow(activity, dp);
                            if (b.bookId == book.id) {
                                TextView btnJump = makeOpBtn(activity, "传送到该段", R.color.archive_accent, dp);
                                btnJump.setOnClickListener(v -> {
                                    dialog.dismiss();
                                    host.jumpToPosition(b.chapterIndex, b.offset);
                                });
                                ops.addView(btnJump);
                            }
                            TextView btnDel = makeOpBtn(activity, "删除", R.color.archive_text_secondary, dp);
                            btnDel.setOnClickListener(v -> confirmDelete(activity, "确认删除这条段落书签？", () -> {
                                db.deleteBookmark(b.id);
                                host.onNotesChanged();
                                run();
                            }));
                            ops.addView(btnDel);
                            card.addView(ops);

                            if (b.bookId == book.id) {
                                card.setOnClickListener(v -> {
                                    dialog.dismiss();
                                    host.jumpToPosition(b.chapterIndex, b.offset);
                                });
                            }
                        }
                    }
                }
            }
        };

        etFilter.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) { renderList.run(); }
        });
        btnScope.setOnClickListener(v -> {
            allBooksScope[0] = !allBooksScope[0];
            renderList.run();
        });

        tabNotes.setOnClickListener(v -> {
            currentTab[0] = 0;
            renderList.run();
        });
        tabBookmarks.setOnClickListener(v -> {
            currentTab[0] = 1;
            renderList.run();
        });
        renderList.run();

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        dialog.setOnShowListener(d -> {
            FrameLayout bs = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bs != null) {
                BottomSheetBehavior<FrameLayout> beh = BottomSheetBehavior.from(bs);
                beh.setState(BottomSheetBehavior.STATE_EXPANDED);
                beh.setSkipCollapsed(true);
            }
            ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
                Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                root.setPadding(p, p, p, p + sys.bottom);
                return insets;
            });
            ViewCompat.requestApplyInsets(root);
        });
        dialog.show();
    }

    private static TextView makeTabPill(Activity activity, String text, float dp) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        tv.setTextSize(13f);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setBackgroundResource(R.drawable.bg_reader_btn_pill);
        return tv;
    }

    private static LinearLayout makeCard(Activity activity, LinearLayout list, float dp) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_archive_card);
        int cp = (int) (12 * dp);
        card.setPadding(cp, cp, cp, cp);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = (int) (8 * dp);
        list.addView(card, clp);
        return card;
    }

    private static LinearLayout makeCardOpsRow(Activity activity, float dp) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (6 * dp);
        row.setLayoutParams(lp);
        return row;
    }

    private static TextView makeOpBtn(Activity activity, String label, int colorRes, float dp) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextColor(activity.getColor(colorRes));
        tv.setTextSize(12f);
        tv.setPadding((int) (10 * dp), (int) (4 * dp), (int) (6 * dp), (int) (4 * dp));
        return tv;
    }

    private static void addEmptyHint(Activity activity, LinearLayout list, String msg, float dp) {
        TextView empty = new TextView(activity);
        empty.setText(msg);
        empty.setTextColor(activity.getColor(R.color.archive_text_muted));
        empty.setTextSize(13f);
        empty.setPadding(0, (int) (28 * dp), 0, (int) (28 * dp));
        empty.setGravity(Gravity.CENTER);
        list.addView(empty);
    }

    private static boolean containsIgnoreCase(String s, String lowerKw) {
        return s != null && s.toLowerCase(Locale.ROOT).contains(lowerKw);
    }

    private static void confirmDelete(Activity activity, String message, Runnable onConfirm) {
        new AlertDialog.Builder(activity)
                .setTitle("确认删除")
                .setMessage(message)
                .setPositiveButton("删除", (d, w) -> {
                    if (onConfirm != null) onConfirm.run();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static void shareNotesFile(Activity activity, BookRecord book, boolean markdown) {
        if (book == null) return;
        new Thread(() -> {
            try {
                BookDatabaseHelper db = BookDatabaseHelper.getInstance(activity);
                List<BookNoteRecord> notes = db.listNotes(book.id);
                List<BookBookmarkRecord> bms = db.listBookmarks(book.id);
                String content = markdown
                        ? io.github.mcank845.reader.util.NotesExportHelper.formatMarkdown(
                                activity.getApplicationContext(), book, notes, bms)
                        : io.github.mcank845.reader.util.NotesExportHelper.formatPlainText(
                                activity.getApplicationContext(), book, notes, bms);
                java.io.File dir = new java.io.File(activity.getCacheDir(), "exports");
                if (!dir.exists()) //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                String ext = markdown ? ".md" : ".txt";
                java.io.File out = new java.io.File(dir, "notes_" + book.id + ext);
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                    fos.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                        activity, activity.getPackageName() + ".fileprovider", out);
                android.content.Intent share = new android.content.Intent(android.content.Intent.ACTION_SEND);
                share.setType(markdown ? "text/markdown" : "text/plain");
                share.putExtra(android.content.Intent.EXTRA_STREAM, uri);
                share.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                activity.runOnUiThread(() -> activity.startActivity(
                        android.content.Intent.createChooser(share, "分享笔记与书签")));
            } catch (Throwable t) {
                activity.runOnUiThread(() ->
                        Toast.makeText(activity, "分享失败", Toast.LENGTH_SHORT).show());
            }
        }, "notes-share").start();
    }
}
