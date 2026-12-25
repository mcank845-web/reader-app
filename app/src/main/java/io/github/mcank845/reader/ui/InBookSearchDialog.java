package io.github.mcank845.reader.ui;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.reader.R;

/**
 * Dark archive in-book search sheet for TXT and EPUB chapters.
 * Uses a dedicated resizeable Dialog window (decorFitsSystemWindows=true + SOFT_INPUT_ADJUST_RESIZE)
 * with a weight=1 ListView so results always render, scroll, and click cleanly above the soft keyboard.
 */
public final class InBookSearchDialog {
    public static final class SearchHit {
        public final int chapterIndex;
        public final String chapterTitle;
        public final int offsetInChapter;
        public final String snippet;

        public SearchHit(int chapterIndex, String chapterTitle, int offsetInChapter, String snippet) {
            this.chapterIndex = chapterIndex;
            this.chapterTitle = chapterTitle;
            this.offsetInChapter = offsetInChapter;
            this.snippet = snippet;
        }
    }

    public interface SearchProvider {
        int getChapterCount();
        String getChapterTitle(int chapterIndex);
        String getChapterPlainText(int chapterIndex);
    }

    public interface OnHitSelectedListener {
        void onHitSelected(SearchHit hit, String keyword);
    }

    private InBookSearchDialog() {
    }

    public static void show(Activity activity, SearchProvider provider, OnHitSelectedListener listener) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar);
        Window w = dialog.getWindow();
        if (w != null) {
            WindowCompat.setDecorFitsSystemWindows(w, true);
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.55f);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        float dp = activity.getResources().getDisplayMetrics().density;
        int p = (int) (16 * dp);

        FrameLayout outer = new FrameLayout(activity);
        outer.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        outer.setOnClickListener(v -> dialog.dismiss());

        LinearLayout sheet = new LinearLayout(activity);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClickable(true);
        sheet.setPadding(p, p, p, (int) (10 * dp));

        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(activity.getColor(R.color.archive_surface));
        float r = 18 * dp;
        sheetBg.setCornerRadii(new float[]{r, r, r, r, 0f, 0f, 0f, 0f});
        sheet.setBackground(sheetBg);

        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        sheetLp.topMargin = (int) (40 * dp);
        sheetLp.gravity = Gravity.BOTTOM;
        outer.addView(sheet, sheetLp);

        // Header row: title + close button
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(activity);
        title.setText("书内搜索");
        title.setTextColor(activity.getColor(R.color.archive_text_primary));
        title.setTextSize(17f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnClose = new TextView(activity);
        btnClose.setText("关闭");
        btnClose.setTextColor(activity.getColor(R.color.archive_text_secondary));
        btnClose.setTextSize(13f);
        btnClose.setPadding((int) (10 * dp), (int) (4 * dp), (int) (4 * dp), (int) (4 * dp));
        btnClose.setOnClickListener(v -> dialog.dismiss());
        header.addView(btnClose);
        sheet.addView(header);

        // Search input row
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = (int) (10 * dp);
        sheet.addView(row, rowLp);

        EditText etQuery = new EditText(activity);
        etQuery.setHint("输入关键词（全书章节搜索）");
        etQuery.setHintTextColor(activity.getColor(R.color.archive_text_muted));
        etQuery.setTextColor(activity.getColor(R.color.archive_text_primary));
        etQuery.setBackgroundResource(R.drawable.bg_archive_input);
        etQuery.setSingleLine(true);
        etQuery.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        etQuery.setPadding((int) (12 * dp), (int) (8 * dp), (int) (12 * dp), (int) (8 * dp));
        etQuery.setTextSize(14f);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(0, (int) (42 * dp), 1f);
        row.addView(etQuery, etLp);

        MaterialButton btnSearch = new MaterialButton(activity);
        btnSearch.setText("搜索");
        btnSearch.setTextColor(activity.getColor(R.color.archive_on_accent));
        btnSearch.setBackgroundColor(activity.getColor(R.color.archive_accent));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, (int) (42 * dp));
        btnLp.leftMargin = (int) (8 * dp);
        row.addView(btnSearch, btnLp);

        TextView tvSummary = new TextView(activity);
        tvSummary.setTextColor(activity.getColor(R.color.archive_text_secondary));
        tvSummary.setTextSize(12f);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = (int) (8 * dp);
        sheet.addView(tvSummary, sumLp);

        ProgressBar progress = new ProgressBar(activity);
        progress.setVisibility(View.GONE);
        sheet.addView(progress);

        ListView lv = new ListView(activity);
        lv.setDivider(new ColorDrawable(activity.getColor(R.color.archive_divider)));
        lv.setDividerHeight(Math.max(1, (int) (0.5f * dp)));
        lv.setVerticalScrollBarEnabled(true);
        LinearLayout.LayoutParams lvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lvLp.topMargin = (int) (6 * dp);
        sheet.addView(lv, lvLp);

        List<SearchHit> hits = new ArrayList<>();
        HitAdapter adapter = new HitAdapter(hits, activity);
        lv.setAdapter(adapter);
        lv.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= hits.size()) return;
            SearchHit hit = hits.get(position);
            String kw = etQuery.getText().toString().trim();
            dialog.dismiss();
            listener.onHitSelected(hit, kw);
        });

        ExecutorService exec = Executors.newSingleThreadExecutor();
        dialog.setOnDismissListener(d -> exec.shutdownNow());

        btnSearch.setOnClickListener(v -> {
            String kw = etQuery.getText().toString().trim();
            if (kw.isEmpty()) {
                Toast.makeText(activity, "请输入搜索关键词", Toast.LENGTH_SHORT).show();
                return;
            }
            progress.setVisibility(View.VISIBLE);
            tvSummary.setText("正在搜索全书...");
            hits.clear();
            adapter.notifyDataSetChanged();

            exec.execute(() -> {
                List<SearchHit> found = performSearch(provider, kw, 200);
                activity.runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    progress.setVisibility(View.GONE);
                    hits.clear();
                    hits.addAll(found);
                    adapter.notifyDataSetChanged();
                    lv.setSelectionAfterHeaderView();
                    tvSummary.setText(found.isEmpty()
                            ? "未找到「" + kw + "」"
                            : "共找到 " + found.size() + " 处匹配" + (found.size() >= 200 ? "（显示前 200 条）" : ""));
                });
            });
        });

        etQuery.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                btnSearch.performClick();
                return true;
            }
            return false;
        });

        dialog.setContentView(outer);
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        ViewCompat.setOnApplyWindowInsetsListener(outer, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(sys.left, sys.top, sys.right, Math.max(sys.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });
        dialog.show();
    }

    public static List<SearchHit> performSearch(SearchProvider provider, String keyword, int maxHits) {
        List<SearchHit> out = new ArrayList<>();
        if (provider == null || keyword == null || keyword.isEmpty()) return out;
        String lowerKw = keyword.toLowerCase(Locale.ROOT);
        int count = provider.getChapterCount();
        for (int ch = 0; ch < count; ch++) {
            String text = provider.getChapterPlainText(ch);
            if (text == null || text.isEmpty()) continue;
            String lowerText = text.toLowerCase(Locale.ROOT);
            String title = provider.getChapterTitle(ch);
            int idx = 0;
            while ((idx = lowerText.indexOf(lowerKw, idx)) >= 0) {
                int s = Math.max(0, idx - 18);
                int e = Math.min(text.length(), idx + keyword.length() + 28);
                String snippet = text.substring(s, e).replace('\n', ' ').trim();
                if (s > 0) snippet = "…" + snippet;
                if (e < text.length()) snippet = snippet + "…";
                out.add(new SearchHit(ch, title, idx, snippet));
                if (out.size() >= maxHits) return out;
                idx += Math.max(1, keyword.length());
            }
        }
        return out;
    }

    private static final class HitAdapter extends BaseAdapter {
        private final List<SearchHit> items;
        private final Activity activity;

        HitAdapter(List<SearchHit> items, Activity activity) {
            this.items = items;
            this.activity = activity;
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public SearchHit getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout box;
            TextView tvTitle;
            TextView tvSnippet;
            if (convertView instanceof LinearLayout) {
                box = (LinearLayout) convertView;
                tvTitle = (TextView) box.getChildAt(0);
                tvSnippet = (TextView) box.getChildAt(1);
            } else {
                float dp = activity.getResources().getDisplayMetrics().density;
                box = new LinearLayout(activity);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding((int) (10 * dp), (int) (10 * dp), (int) (10 * dp), (int) (10 * dp));

                tvTitle = new TextView(activity);
                tvTitle.setTextColor(activity.getColor(R.color.archive_accent));
                tvTitle.setTextSize(12f);
                tvTitle.setMaxLines(1);
                tvTitle.setEllipsize(TextUtils.TruncateAt.END);
                box.addView(tvTitle);

                tvSnippet = new TextView(activity);
                tvSnippet.setTextColor(activity.getColor(R.color.archive_text_primary));
                tvSnippet.setTextSize(13f);
                tvSnippet.setMaxLines(2);
                tvSnippet.setEllipsize(TextUtils.TruncateAt.END);
                box.addView(tvSnippet);
            }
            SearchHit item = items.get(position);
            tvTitle.setText(item.chapterTitle);
            tvSnippet.setText(item.snippet);
            return box;
        }
    }
}
