package io.github.mcank845.reader.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.BookRecord;

public final class BookshelfAdapter extends RecyclerView.Adapter<BookshelfAdapter.VH> {
    public interface Listener {
        void onBookClick(BookRecord book);
        void onBookMoreClick(BookRecord book, View anchor);
    }

    private final List<BookRecord> items = new ArrayList<>();
    private final Listener listener;
    private final LruCache<String, Bitmap> coverCache = new LruCache<>(24);

    public BookshelfAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submitList(List<BookRecord> books) {
        items.clear();
        if (books != null) {
            items.addAll(books);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_book, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        BookRecord book = items.get(position);
        holder.tvTitle.setText(book.title);

        String fmtLabel = book.format.toUpperCase(Locale.ROOT);
        if (!book.author.isEmpty()) {
            holder.tvAuthor.setText(book.author + " · " + fmtLabel);
        } else {
            holder.tvAuthor.setText(fmtLabel);
        }

        if (!book.progressLabel.isEmpty()) {
            holder.tvProgress.setText(book.progressLabel);
        } else {
            holder.tvProgress.setText("未读");
        }

        Bitmap cover = loadCover(book.coverPath);
        if (cover != null) {
            holder.ivCover.setVisibility(View.VISIBLE);
            holder.ivCover.setImageBitmap(cover);
            holder.tvFormatBadge.setVisibility(View.GONE);
        } else {
            holder.ivCover.setImageDrawable(null);
            holder.ivCover.setVisibility(View.GONE);
            holder.tvFormatBadge.setVisibility(View.VISIBLE);
            holder.tvFormatBadge.setText(fmtLabel);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(12f);
            bg.setColor(badgeColor(holder.itemView, book.format));
            holder.tvFormatBadge.setBackground(bg);
        }

        holder.itemView.setOnClickListener(v -> listener.onBookClick(book));
        holder.itemView.setOnLongClickListener(v -> {
            listener.onBookMoreClick(book, holder.btnMore);
            return true;
        });
        holder.btnMore.setOnClickListener(v -> listener.onBookMoreClick(book, v));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private Bitmap loadCover(String coverPath) {
        if (coverPath == null || coverPath.isEmpty()) {
            return null;
        }
        Bitmap cached = coverCache.get(coverPath);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        File f = new File(coverPath);
        if (!f.exists() || !f.isFile()) {
            return null;
        }
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(coverPath, bounds);
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            if (w <= 0 || h <= 0) {
                return null;
            }
            int sample = 1;
            while (w > 240 || h > 320) {
                w >>>= 1;
                h >>>= 1;
                sample <<= 1;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(coverPath, opts);
            if (bmp != null) {
                coverCache.put(coverPath, bmp);
            }
            return bmp;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int badgeColor(View v, String format) {
        if ("epub".equalsIgnoreCase(format)) {
            return ContextCompat.getColor(v.getContext(), R.color.badge_epub);
        }
        if ("pdf".equalsIgnoreCase(format)) {
            return ContextCompat.getColor(v.getContext(), R.color.badge_pdf);
        }
        return ContextCompat.getColor(v.getContext(), R.color.badge_txt);
    }

    static final class VH extends RecyclerView.ViewHolder {
        final ImageView ivCover;
        final TextView tvFormatBadge;
        final TextView tvTitle;
        final TextView tvAuthor;
        final TextView tvProgress;
        final ImageButton btnMore;

        VH(@NonNull View itemView) {
            super(itemView);
            ivCover = itemView.findViewById(R.id.iv_cover);
            tvFormatBadge = itemView.findViewById(R.id.tv_format_badge);
            tvTitle = itemView.findViewById(R.id.tv_title);
            tvAuthor = itemView.findViewById(R.id.tv_author);
            tvProgress = itemView.findViewById(R.id.tv_progress);
            btnMore = itemView.findViewById(R.id.btn_more);
        }
    }
}
