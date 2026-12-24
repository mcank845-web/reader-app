package io.github.mcank845.reader.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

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
 * Dark archive bottom sheet for adding/managing notes & bookmarks and exporting MD/TXT.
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
    }

    private NotesBookmarksDialog() {
    }

    public static void showMenu(Activity activity, Host host) {
        BookRecord book = host.getBook();
        if (book == null) return;
        BookDatabaseHelper db = BookDatabaseHelper.getInstance(activity);
        BookBookmarkRecord existingBm = db.findBookmarkAt(
                book.id, host.getCurrentChapter(), host.getCurrentPageStart(), host.getCurrentPageEnd());
        String bmLabel = existingBm != null ? "取消当前页书签" : "添加当前页书签";

        new AlertDialog.Builder(activity)
                .setTitle("笔记与书签")
                .setItems(new String[]{"添加段落笔记/批注", bmLabel, "查看全部笔记与书签", "导出笔记 (Markdown .md)", "导出笔记 (纯文本 .txt)"},
                        (d, which) -> {
                            if (which == 0) {
                                showAddNoteDialog(activity, host);
                            } else if (which == 1) {
                                if (existingBm != null) {
                                    db.deleteBookmark(existingBm.id);
                                    Toast.makeText(activity, "已取消书签", Toast.LENGTH_SHORT).show();
                                } else {
                                    String pageTxt = host.getCurrentPageText() == null ? "" : host.getCurrentPageText().toString().trim();
                                    String snippet = pageTxt.length() > 48 ? pageTxt.substring(0, 48).replace('\n', ' ') + "…"
                                            : pageTxt.replace('\n', ' ');
                                    db.insertBookmark(book.id, host.getCurrentChapter(),
                                            host.getCurrentChapterTitle(), host.getCurrentPageStart(), snippet);
                                    Toast.makeText(activity, "已添加书签", Toast.LENGTH_SHORT).show();
                                }
                            } else if (which == 2) {
                                showListSheet(activity, host);
                            } else if (which == 3) {
                                host.requestExportNotes(true);
                            } else if (which == 4) {
                                host.requestExportNotes(false);
                            }
                        })
                .show();
    }

    public static void showAddNoteDialog(Activity activity, Host host) {
        BookRecord book = host.getBook();
        if (book == null) return;
        String pageStr = host.getCurrentPageText() == null ? "" : host.getCurrentPageText().toString();
        if (pageStr.trim().isEmpty()) {
            Toast.makeText(activity, "当前页没有可批注文本", Toast.LENGTH_SHORT).show();
            return;
        }

        // Split current page into selectable paragraphs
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
                paraLabels.add(raw.length() > 60 ? raw.substring(0, 60) + "…" : raw);
            }
            if (nl < 0) break;
            idx = nl + 1;
        }
        if (paraRanges.isEmpty()) {
            paraRanges.add(new int[]{host.getCurrentPageStart(), host.getCurrentPageEnd()});
            paraLabels.add(pageStr.trim());
        }

        if (paraRanges.size() == 1) {
            openNoteEditor(activity, host, paraRanges.get(0)[0], paraRanges.get(0)[1], paraLabels.get(0), null);
            return;
        }

        new AlertDialog.Builder(activity)
                .setTitle("选择要批注的段落")
                .setItems(paraLabels.toArray(new String[0]), (d, which) -> {
                    int[] range = paraRanges.get(which);
                    String fullQuote = pageStr.substring(
                            range[0] - host.getCurrentPageStart(),
                            range[1] - host.getCurrentPageStart());
                    openNoteEditor(activity, host, range[0], range[1], fullQuote, null);
                })
                .show();
    }

    private static void openNoteEditor(Activity activity, Host host, int startOffset, int endOffset,
                                       String quoteText, BookNoteRecord editingNote) {
        float dp = activity.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * dp);
        box.setPadding(pad, pad / 2, pad, pad / 2);

        TextView tvQuote = new TextView(activity);
        tvQuote.setText("摘录：" + quoteText);
        tvQuote.setTextSize(12f);
        tvQuote.setMaxLines(3);
        tvQuote.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(tvQuote);

        EditText etNote = new EditText(activity);
        etNote.setHint("写下你的批注或想法...");
        etNote.setMinLines(3);
        if (editingNote != null) {
            etNote.setText(editingNote.noteText);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (10 * dp);
        box.addView(etNote, lp);

        new AlertDialog.Builder(activity)
                .setTitle(editingNote == null ? "添加笔记" : "编辑笔记")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    String note = etNote.getText().toString().trim();
                    BookDatabaseHelper db = BookDatabaseHelper.getInstance(activity);
                    if (editingNote != null) {
                        db.updateNote(editingNote.id, note);
                        Toast.makeText(activity, "笔记已更新", Toast.LENGTH_SHORT).show();
                    } else {
                        db.insertNote(host.getBook().id, host.getCurrentChapter(),
                                host.getCurrentChapterTitle(), startOffset, endOffset, quoteText, note);
                        Toast.makeText(activity, "已添加笔记", Toast.LENGTH_SHORT).show();
                    }
                    host.onNotesChanged();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    public static void showListSheet(Activity activity, Host host) {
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
        title.setText("笔记 (" + notes.size() + ") · 书签 (" + bookmarks.size() + ")");
        title.setTextColor(activity.getColor(R.color.archive_text_primary));
        title.setTextSize(16f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        MaterialButton btnExport = new MaterialButton(activity);
        btnExport.setText("导出");
        btnExport.setTextColor(Color.WHITE);
        btnExport.setBackgroundColor(activity.getColor(R.color.archive_accent));
        btnExport.setOnClickListener(v -> {
            dialog.dismiss();
            new AlertDialog.Builder(activity)
                    .setTitle("选择导出格式")
                    .setItems(new String[]{"Markdown (.md)", "纯文本 (.txt)"}, (d, which) ->
                            host.requestExportNotes(which == 0))
                    .show();
        });
        header.addView(btnExport);
        root.addView(header);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (360 * dp));
        slp.topMargin = (int) (10 * dp);
        root.addView(scroll, slp);

        SimpleDateFormat sdf = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());

        if (notes.isEmpty() && bookmarks.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText("暂无笔记与书签");
            empty.setTextColor(activity.getColor(R.color.archive_text_muted));
            empty.setPadding(0, (int) (24 * dp), 0, (int) (24 * dp));
            empty.setGravity(Gravity.CENTER);
            list.addView(empty);
        } else {
            for (BookNoteRecord n : notes) {
                LinearLayout card = new LinearLayout(activity);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackgroundResource(R.drawable.bg_archive_card);
                int cp = (int) (12 * dp);
                card.setPadding(cp, cp, cp, cp);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.bottomMargin = (int) (8 * dp);

                TextView tvMeta = new TextView(activity);
                tvMeta.setText("[笔记] " + n.chapterTitle + " · " + sdf.format(new Date(n.createdAt)));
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

                card.setOnClickListener(v -> {
                    dialog.dismiss();
                    host.jumpToPosition(n.chapterIndex, n.startOffset);
                });
                card.setOnLongClickListener(v -> {
                    new AlertDialog.Builder(activity)
                            .setItems(new String[]{"编辑笔记", "删除笔记"}, (d, w) -> {
                                if (w == 0) {
                                    dialog.dismiss();
                                    openNoteEditor(activity, host, n.startOffset, n.endOffset, n.quoteText, n);
                                } else {
                                    db.deleteNote(n.id);
                                    host.onNotesChanged();
                                    dialog.dismiss();
                                    showListSheet(activity, host);
                                }
                            }).show();
                    return true;
                });
                list.addView(card, clp);
            }

            for (BookBookmarkRecord b : bookmarks) {
                LinearLayout card = new LinearLayout(activity);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackgroundResource(R.drawable.bg_archive_card);
                int cp = (int) (12 * dp);
                card.setPadding(cp, cp, cp, cp);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.bottomMargin = (int) (8 * dp);

                TextView tvMeta = new TextView(activity);
                tvMeta.setText("[书签] " + b.chapterTitle + " · " + sdf.format(new Date(b.createdAt)));
                tvMeta.setTextColor(0xFF4FC3F7);
                tvMeta.setTextSize(11f);
                card.addView(tvMeta);

                TextView tvS = new TextView(activity);
                tvS.setText(b.snippet);
                tvS.setTextColor(activity.getColor(R.color.archive_text_primary));
                tvS.setTextSize(13f);
                tvS.setMaxLines(2);
                tvS.setEllipsize(TextUtils.TruncateAt.END);
                card.addView(tvS);

                card.setOnClickListener(v -> {
                    dialog.dismiss();
                    host.jumpToPosition(b.chapterIndex, b.offset);
                });
                card.setOnLongClickListener(v -> {
                    db.deleteBookmark(b.id);
                    Toast.makeText(activity, "已删除书签", Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                    showListSheet(activity, host);
                    return true;
                });
                list.addView(card, clp);
            }
        }

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        dialog.show();
    }
}
