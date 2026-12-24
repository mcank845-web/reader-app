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
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.reader.R;

/**
 * Dark archive in-book search bottom sheet for TXT and EPUB chapters.
 * Adjusts cleanly above the soft keyboard (IME insets) so search results remain scrollable & clickable.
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
        BottomSheetDialog dialog = new BottomSheetDialog(activity);
        float dp = activity.getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(activity.getColor(R.color.archive_surface));
        int p = (int) (16 * dp);
        root.setPadding(p, p, p, p);

        TextView title = new TextView(activity);
        title.setText("书内搜索");
        title.setTextColor(activity.getColor(R.color.archive_text_primary));
        title.setTextSize(17f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = (int) (10 * dp);
        root.addView(row, rowLp);

        EditText etQuery = new EditText(activity);
        etQuery.setHint("输入关键词（全书章节搜索）");
        etQuery.setHintTextColor(activity.getColor(R.color.archive_text_muted));
        etQuery.setTextColor(activity.getColor(R.color.archive_text_primary));
        etQuery.setBackgroundResource(R.drawable.bg_archive_input);
        etQuery.setSingleLine(true);
        etQuery.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        etQuery.setPadding((int) (12 * dp), (int) (8 * dp), (int) (12 * dp), (int) (8 * dp));
        etQuery.setTextSize(14f);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(0, (int) (42 * dp), 1f);
        row.addView(etQuery, etLp);

        MaterialButton btnSearch = new MaterialButton(activity);
        btnSearch.setText("搜索");
        btnSearch.setTextColor(Color.WHITE);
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
        root.addView(tvSummary, sumLp);

        ProgressBar progress = new ProgressBar(activity);
        progress.setVisibility(View.GONE);
        root.addView(progress);

        RecyclerView rv = new RecyclerView(activity);
        rv.setLayoutManager(new LinearLayoutManager(activity));
        int defaultListHeight = (int) (320 * dp);
        LinearLayout.LayoutParams rvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, defaultListHeight);
        rvLp.topMargin = (int) (8 * dp);
        root.addView(rv, rvLp);

        List<SearchHit> hits = new ArrayList<>();
        HitAdapter adapter = new HitAdapter(hits, activity, hit -> {
            String kw = etQuery.getText().toString().trim();
            dialog.dismiss();
            listener.onHitSelected(hit, kw);
        });
        rv.setAdapter(adapter);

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
                    rv.requestLayout();
                    tvSummary.setText(found.isEmpty()
                            ? "未找到「" + kw + "」"
                            : "共找到 " + found.size() + " 处匹配" + (found.size() >= 200 ? "（显示前 200 条）" : ""));
                });
            });
        });

        etQuery.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER
                    && event.getAction() == android.view.KeyEvent.ACTION_DOWN)) {
                btnSearch.performClick();
                return true;
            }
            return false;
        });

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        // Expand sheet fully & resize RecyclerView dynamically above soft keyboard (IME insets).
        dialog.setOnShowListener(d -> {
            FrameLayout bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet != null) {
                BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
            }
            int screenHeight = activity.getResources().getDisplayMetrics().heightPixels;
            ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
                Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
                Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                int bottomPad = Math.max(ime.bottom, sys.bottom);
                root.setPadding(p, p, p, p + bottomPad);
                int maxListH = (int) Math.max(140 * dp, screenHeight - bottomPad - (int) (210 * dp));
                int targetH = Math.min(defaultListHeight, maxListH);
                if (rvLp.height != targetH) {
                    rvLp.height = targetH;
                    rv.setLayoutParams(rvLp);
                }
                return insets;
            });
            ViewCompat.requestApplyInsets(root);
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

    private static final class HitAdapter extends RecyclerView.Adapter<HitAdapter.VH> {
        interface Click {
            void onClick(SearchHit hit);
        }

        private final List<SearchHit> items;
        private final Activity activity;
        private final Click click;

        HitAdapter(List<SearchHit> items, Activity activity, Click click) {
            this.items = items;
            this.activity = activity;
            this.click = click;
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            float dp = activity.getResources().getDisplayMetrics().density;
            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding((int) (10 * dp), (int) (10 * dp), (int) (10 * dp), (int) (10 * dp));
            box.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView tvTitle = new TextView(activity);
            tvTitle.setTextColor(activity.getColor(R.color.archive_accent));
            tvTitle.setTextSize(12f);
            tvTitle.setMaxLines(1);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(tvTitle);

            TextView tvSnippet = new TextView(activity);
            tvSnippet.setTextColor(activity.getColor(R.color.archive_text_primary));
            tvSnippet.setTextSize(13f);
            tvSnippet.setMaxLines(2);
            tvSnippet.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(tvSnippet);

            return new VH(box, tvTitle, tvSnippet);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            SearchHit item = items.get(position);
            h.tvTitle.setText(item.chapterTitle);
            h.tvSnippet.setText(item.snippet);
            h.itemView.setOnClickListener(v -> click.onClick(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final TextView tvTitle;
            final TextView tvSnippet;

            VH(View itemView, TextView tvTitle, TextView tvSnippet) {
                super(itemView);
                this.tvTitle = tvTitle;
                this.tvSnippet = tvSnippet;
            }
        }
    }
}
