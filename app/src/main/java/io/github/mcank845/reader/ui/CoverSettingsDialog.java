package io.github.mcank845.reader.ui;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.data.CoverHistoryRecord;

/**
 * Floating dark rounded dialog for managing a book's active cover and switching
 * between historical custom covers, embedded original cover, and default placeholder.
 */
final class CoverSettingsDialog {
    interface Listener {
        void onPickNewCover(BookRecord book);
        void onSelectCover(BookRecord book, String coverPath);
        /** 1.10.0 personalized full-row shelf background: pick + crop a local image. */
        void onChangePersonalCover(BookRecord book);
        /** Removes the personalized background only; book cover untouched. */
        void onClearPersonalCover(BookRecord book);
        /** Resets the row to default appearance; book cover untouched. */
        void onRestoreDefaultPersonalCover(BookRecord book);
    }

    private static final class Option {
        final String path; // nullable for default placeholder
        final String label;

        Option(String path, String label) {
            this.path = path;
            this.label = label;
        }
    }

    private CoverSettingsDialog() {
    }

    static Dialog show(Activity activity, BookRecord book, List<CoverHistoryRecord> history, Listener listener) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View root = LayoutInflater.from(activity).inflate(R.layout.dialog_cover_settings, null);
        dialog.setContentView(root);

        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.BOTTOM;
            lp.verticalMargin = 0.02f;
            win.setAttributes(lp);
            int pad = Math.round(12 * activity.getResources().getDisplayMetrics().density);
            win.getDecorView().setPadding(pad, 0, pad, pad);
        }

        ImageView ivCurrent = root.findViewById(R.id.iv_current_cover);
        TextView tvCurrentPh = root.findViewById(R.id.tv_current_placeholder);
        TextView tvBookTitle = root.findViewById(R.id.tv_cover_book_title);
        RecyclerView rvHistory = root.findViewById(R.id.rv_cover_history);

        tvBookTitle.setText(book.title);
        bindPreview(ivCurrent, tvCurrentPh, book.coverPath);

        List<Option> options = new ArrayList<>();
        // Custom cover history (newest first)
        SimpleDateFormat fmt = new SimpleDateFormat("MM/dd HH:mm", Locale.getDefault());
        int idx = 1;
        if (history != null) {
            for (CoverHistoryRecord rec : history) {
                File f = new File(rec.coverPath);
                if (!f.exists()) continue;
                String lbl = rec.label.isEmpty()
                        ? (rec.createdAt > 0 ? fmt.format(new Date(rec.createdAt)) : ("封面 " + idx))
                        : rec.label;
                options.add(new Option(rec.coverPath, lbl));
                idx++;
            }
        }
        // Embedded original EPUB cover (if any)
        if (book.originalCoverPath != null && !book.originalCoverPath.isEmpty()
                && new File(book.originalCoverPath).exists()) {
            options.add(new Option(book.originalCoverPath, "自带封面"));
        }
        // Default typographic placeholder always available
        options.add(new Option(null, "默认占位"));

        HistoryAdapter adapter = new HistoryAdapter(options, book.coverPath, path -> {
            listener.onSelectCover(book, path);
            dialog.dismiss();
        });
        rvHistory.setLayoutManager(new LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false));
        rvHistory.setAdapter(adapter);

        root.findViewById(R.id.btn_cover_close).setOnClickListener(v -> dialog.dismiss());
        root.findViewById(R.id.btn_add_cover).setOnClickListener(v -> {
            dialog.dismiss();
            listener.onPickNewCover(book);
        });

        // 1.10.0 personalized full-row background section (independent from the 54x72 cover)
        ImageView ivPersonalPreview = root.findViewById(R.id.iv_personal_cover_preview);
        TextView tvPersonalPlaceholder = root.findViewById(R.id.tv_personal_cover_placeholder);
        bindPreview(ivPersonalPreview, tvPersonalPlaceholder, book.personalCoverPath);
        root.findViewById(R.id.btn_personal_change).setOnClickListener(v -> {
            dialog.dismiss();
            listener.onChangePersonalCover(book);
        });
        root.findViewById(R.id.btn_personal_clear).setOnClickListener(v -> {
            dialog.dismiss();
            listener.onClearPersonalCover(book);
        });
        root.findViewById(R.id.btn_personal_default).setOnClickListener(v -> {
            dialog.dismiss();
            listener.onRestoreDefaultPersonalCover(book);
        });

        dialog.show();
        return dialog;
    }

    private static void bindPreview(ImageView iv, TextView ph, String path) {
        Bitmap bmp = decodeThumb(path);
        if (bmp != null) {
            iv.setVisibility(View.VISIBLE);
            iv.setImageBitmap(bmp);
            ph.setVisibility(View.GONE);
        } else {
            iv.setImageDrawable(null);
            iv.setVisibility(View.GONE);
            ph.setVisibility(View.VISIBLE);
        }
    }

    private static Bitmap decodeThumb(String path) {
        if (path == null || path.isEmpty()) return null;
        File f = new File(path);
        if (!f.isFile()) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int sample = 1;
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            while (w > 280 || h > 360) {
                w >>>= 1;
                h >>>= 1;
                sample <<= 1;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final class HistoryAdapter extends RecyclerView.Adapter<HistoryAdapter.VH> {
        interface OnPick {
            void onPick(String path);
        }

        private final List<Option> options;
        private final String activePath;
        private final OnPick onPick;

        HistoryAdapter(List<Option> options, String activePath, OnPick onPick) {
            this.options = options;
            this.activePath = activePath;
            this.onPick = onPick;
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_cover_history, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            Option opt = options.get(position);
            bindPreview(holder.iv, holder.ph, opt.path);
            holder.label.setText(opt.label);
            boolean active = (opt.path == null && (activePath == null || activePath.isEmpty()))
                    || (opt.path != null && opt.path.equals(activePath));
            int strokeColor = ContextCompat.getColor(
                    holder.itemView.getContext(),
                    active ? R.color.archive_accent : R.color.archive_stroke);
            holder.card.setStrokeColor(strokeColor);
            holder.card.setStrokeWidth(Math.round((active ? 2.5f : 1f)
                    * holder.itemView.getResources().getDisplayMetrics().density));
            holder.label.setTextColor(ContextCompat.getColor(
                    holder.itemView.getContext(),
                    active ? R.color.archive_accent : R.color.archive_text_secondary));
            holder.itemView.setOnClickListener(v -> onPick.onPick(opt.path));
        }

        @Override
        public int getItemCount() {
            return options.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final ImageView iv;
            final TextView ph;
            final TextView label;

            VH(@NonNull View itemView) {
                super(itemView);
                card = itemView.findViewById(R.id.card_cover_item);
                iv = itemView.findViewById(R.id.iv_history_cover);
                ph = itemView.findViewById(R.id.tv_history_placeholder);
                label = itemView.findViewById(R.id.tv_history_label);
            }
        }
    }
}
