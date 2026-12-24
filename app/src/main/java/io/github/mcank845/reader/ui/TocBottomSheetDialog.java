package io.github.mcank845.reader.ui;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import io.github.mcank845.reader.R;

/**
 * Floating half-screen dark rounded TOC bottom sheet (lightnovel-style):
 * - Collapsible volume headers (hidden when book has no volumes)
 * - Numbered chapter rows with current-chapter highlight (left accent bar + tint + bold)
 * - Optional inline title search & ascending/descending toggle
 * - Close button
 *
 * Shared by both TXT and EPUB readers.
 */
public final class TocBottomSheetDialog {
    public static final class Entry {
        public final int displayNumber; // 1-based global sequence
        public final String title;
        public final int chapterIndex;
        public final String anchor;
        public final boolean isCurrent;

        public Entry(int displayNumber, String title, int chapterIndex, String anchor, boolean isCurrent) {
            this.displayNumber = displayNumber;
            this.title = title == null ? "" : title;
            this.chapterIndex = chapterIndex;
            this.anchor = anchor;
            this.isCurrent = isCurrent;
        }
    }

    public static final class Section {
        public final String volumeTitle; // null => flat chapters (no volume header)
        public final List<Entry> entries;
        public boolean expanded;

        public Section(String volumeTitle, List<Entry> entries, boolean expanded) {
            this.volumeTitle = (volumeTitle == null || volumeTitle.trim().isEmpty()) ? null : volumeTitle.trim();
            this.entries = entries == null ? new ArrayList<>() : new ArrayList<>(entries);
            this.expanded = expanded;
        }
    }

    public interface OnChapterSelectedListener {
        void onChapterSelected(Entry entry);
    }

    private TocBottomSheetDialog() {
    }

    public static Dialog show(Activity activity, List<Section> sections, OnChapterSelectedListener listener) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View root = LayoutInflater.from(activity).inflate(R.layout.dialog_toc_sheet, null);
        dialog.setContentView(root);

        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int screenH = activity.getResources().getDisplayMetrics().heightPixels;
            int margin = Math.round(10 * activity.getResources().getDisplayMetrics().density);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = Math.round(screenH * 0.68f);
            lp.gravity = Gravity.BOTTOM;
            win.setAttributes(lp);
            win.getDecorView().setPadding(margin, 0, margin, margin);
        }

        EditText etSearch = root.findViewById(R.id.et_toc_search);
        TextView btnOrder = root.findViewById(R.id.btn_toc_order);
        RecyclerView rvToc = root.findViewById(R.id.rv_toc);

        LinearLayoutManager lm = new LinearLayoutManager(activity);
        rvToc.setLayoutManager(lm);

        TocAdapter adapter = new TocAdapter(sections, entry -> {
            dialog.dismiss();
            listener.onChapterSelected(entry);
        });
        rvToc.setAdapter(adapter);

        // Auto-expand the volume containing the current chapter & scroll to it.
        int currentPos = adapter.findCurrentPosition();
        if (currentPos >= 0) {
            lm.scrollToPositionWithOffset(currentPos, Math.round(80 * activity.getResources().getDisplayMetrics().density));
        }

        root.findViewById(R.id.btn_toc_close).setOnClickListener(v -> dialog.dismiss());
        root.findViewById(R.id.btn_toc_search).setOnClickListener(v -> {
            if (etSearch.getVisibility() == View.VISIBLE) {
                etSearch.setText("");
                etSearch.setVisibility(View.GONE);
            } else {
                etSearch.setVisibility(View.VISIBLE);
                etSearch.requestFocus();
            }
        });
        btnOrder.setOnClickListener(v -> {
            boolean desc = adapter.toggleDescending();
            btnOrder.setText(desc ? "倒序" : "正序");
        });
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.setQuery(s == null ? "" : s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        dialog.show();
        return dialog;
    }

    private static final class Row {
        final boolean isVolume;
        final Section section;
        final Entry entry;

        Row(Section section) {
            this.isVolume = true;
            this.section = section;
            this.entry = null;
        }

        Row(Entry entry) {
            this.isVolume = false;
            this.section = null;
            this.entry = entry;
        }
    }

    private static final class TocAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private static final int TYPE_VOLUME = 0;
        private static final int TYPE_CHAPTER = 1;

        interface OnPick {
            void onPick(Entry entry);
        }

        private final List<Section> sections;
        private final List<Row> rows = new ArrayList<>();
        private final OnPick onPick;
        private boolean descending = false;
        private String query = "";

        TocAdapter(List<Section> sections, OnPick onPick) {
            this.sections = sections == null ? Collections.emptyList() : sections;
            this.onPick = onPick;
            rebuild();
        }

        boolean toggleDescending() {
            descending = !descending;
            rebuild();
            return descending;
        }

        void setQuery(String q) {
            query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
            rebuild();
        }

        int findCurrentPosition() {
            for (int i = 0; i < rows.size(); i++) {
                Row r = rows.get(i);
                if (!r.isVolume && r.entry != null && r.entry.isCurrent) {
                    return i;
                }
            }
            return -1;
        }

        private void rebuild() {
            rows.clear();
            List<Section> orderedSections = new ArrayList<>(sections);
            if (descending) {
                Collections.reverse(orderedSections);
            }
            boolean searching = !query.isEmpty();
            for (Section s : orderedSections) {
                List<Entry> matched = new ArrayList<>();
                for (Entry e : s.entries) {
                    if (!searching || e.title.toLowerCase(Locale.ROOT).contains(query)) {
                        matched.add(e);
                    }
                }
                if (matched.isEmpty()) {
                    continue;
                }
                if (descending) {
                    Collections.reverse(matched);
                }
                if (s.volumeTitle != null) {
                    rows.add(new Row(s));
                    if (searching || s.expanded) {
                        for (Entry e : matched) {
                            rows.add(new Row(e));
                        }
                    }
                } else {
                    for (Entry e : matched) {
                        rows.add(new Row(e));
                    }
                }
            }
            notifyDataSetChanged();
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).isVolume ? TYPE_VOLUME : TYPE_CHAPTER;
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inf = LayoutInflater.from(parent.getContext());
            if (viewType == TYPE_VOLUME) {
                return new VolumeVH(inf.inflate(R.layout.item_toc_volume, parent, false));
            }
            return new ChapterVH(inf.inflate(R.layout.item_toc_chapter, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Row r = rows.get(position);
            if (holder instanceof VolumeVH) {
                VolumeVH vvh = (VolumeVH) holder;
                Section s = r.section;
                vvh.tvTitle.setText(s.volumeTitle);
                vvh.tvCount.setText(s.entries.size() + " 章");
                vvh.ivChevron.setImageResource(s.expanded ? R.drawable.ic_chevron_down : R.drawable.ic_chevron_right);
                vvh.itemView.setOnClickListener(v -> {
                    if (!query.isEmpty()) {
                        return;
                    }
                    s.expanded = !s.expanded;
                    rebuild();
                });
                return;
            }

            ChapterVH cvh = (ChapterVH) holder;
            Entry e = r.entry;
            cvh.tvIndex.setText(String.valueOf(e.displayNumber));
            cvh.tvTitle.setText(e.title);

            if (e.isCurrent) {
                cvh.row.setBackgroundColor(ContextCompat.getColor(cvh.itemView.getContext(), R.color.archive_accent_bg));
                cvh.activeBar.setVisibility(View.VISIBLE);
                cvh.tvIndex.setTextColor(ContextCompat.getColor(cvh.itemView.getContext(), R.color.archive_accent));
                cvh.tvTitle.setTextColor(ContextCompat.getColor(cvh.itemView.getContext(), R.color.archive_accent));
                cvh.tvTitle.setTypeface(null, Typeface.BOLD);
            } else {
                cvh.row.setBackgroundColor(Color.TRANSPARENT);
                cvh.activeBar.setVisibility(View.INVISIBLE);
                cvh.tvIndex.setTextColor(ContextCompat.getColor(cvh.itemView.getContext(), R.color.archive_text_muted));
                cvh.tvTitle.setTextColor(ContextCompat.getColor(cvh.itemView.getContext(), R.color.archive_text_primary));
                cvh.tvTitle.setTypeface(null, Typeface.NORMAL);
            }
            cvh.itemView.setOnClickListener(v -> onPick.onPick(e));
        }

        static final class VolumeVH extends RecyclerView.ViewHolder {
            final TextView tvTitle;
            final TextView tvCount;
            final ImageView ivChevron;

            VolumeVH(@NonNull View itemView) {
                super(itemView);
                tvTitle = itemView.findViewById(R.id.tv_volume_title);
                tvCount = itemView.findViewById(R.id.tv_volume_count);
                ivChevron = itemView.findViewById(R.id.iv_volume_chevron);
            }
        }

        static final class ChapterVH extends RecyclerView.ViewHolder {
            final View row;
            final View activeBar;
            final TextView tvIndex;
            final TextView tvTitle;

            ChapterVH(@NonNull View itemView) {
                super(itemView);
                row = itemView.findViewById(R.id.toc_chapter_row);
                activeBar = itemView.findViewById(R.id.toc_active_bar);
                tvIndex = itemView.findViewById(R.id.tv_chapter_index);
                tvTitle = itemView.findViewById(R.id.tv_chapter_title);
            }
        }
    }
}
