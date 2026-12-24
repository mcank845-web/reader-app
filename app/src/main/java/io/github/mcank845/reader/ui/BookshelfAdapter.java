package io.github.mcank845.reader.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.data.FolderRecord;

public final class BookshelfAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    private static final int TYPE_FOLDER = 0;
    private static final int TYPE_BOOK = 1;

    public interface Listener {
        void onBookClick(BookRecord book);
        void onBookMoreClick(BookRecord book, View anchor);
        void onFolderClick(FolderRecord folder);
        void onFolderMoreClick(FolderRecord folder, View anchor);
        void onSelectionChanged(int selectedCount);
    }

    private final List<FolderRecord> folders = new ArrayList<>();
    private final List<BookRecord> books = new ArrayList<>();
    private final Set<Long> selectedBookIds = new HashSet<>();
    private final Listener listener;
    private final LruCache<String, Bitmap> coverCache = new LruCache<>(32);
    private boolean selectionMode = false;

    public BookshelfAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submitData(List<FolderRecord> folderList, List<BookRecord> bookList) {
        folders.clear();
        if (folderList != null && !selectionMode) {
            folders.addAll(folderList);
        }
        books.clear();
        if (bookList != null) {
            books.addAll(bookList);
        }
        // Drop selections that are no longer visible.
        Set<Long> visibleIds = new HashSet<>();
        for (BookRecord b : books) {
            visibleIds.add(b.id);
        }
        selectedBookIds.retainAll(visibleIds);
        notifyDataSetChanged();
    }

    public void setSelectionMode(boolean enabled, List<FolderRecord> currentFolders) {
        if (this.selectionMode == enabled) {
            return;
        }
        this.selectionMode = enabled;
        selectedBookIds.clear();
        folders.clear();
        if (!enabled && currentFolders != null) {
            folders.addAll(currentFolders);
        }
        notifyDataSetChanged();
        listener.onSelectionChanged(0);
    }

    public boolean isSelectionMode() {
        return selectionMode;
    }

    public void toggleSelectBook(long bookId) {
        if (selectedBookIds.contains(bookId)) {
            selectedBookIds.remove(bookId);
        } else {
            selectedBookIds.add(bookId);
        }
        notifyDataSetChanged();
        listener.onSelectionChanged(selectedBookIds.size());
    }

    public void selectAllOrClear() {
        if (selectedBookIds.size() == books.size() && !books.isEmpty()) {
            selectedBookIds.clear();
        } else {
            selectedBookIds.clear();
            for (BookRecord b : books) {
                selectedBookIds.add(b.id);
            }
        }
        notifyDataSetChanged();
        listener.onSelectionChanged(selectedBookIds.size());
    }

    public List<BookRecord> getSelectedBooks() {
        List<BookRecord> out = new ArrayList<>();
        for (BookRecord b : books) {
            if (selectedBookIds.contains(b.id)) {
                out.add(b);
            }
        }
        return out;
    }

    public List<Long> getSelectedBookIds() {
        return new ArrayList<>(selectedBookIds);
    }

    public boolean hasAllSelected() {
        return !books.isEmpty() && selectedBookIds.size() == books.size();
    }

    public void invalidateCover(String path) {
        if (path != null) {
            coverCache.remove(path);
        }
    }

    @Override
    public int getItemViewType(int position) {
        return position < folders.size() ? TYPE_FOLDER : TYPE_BOOK;
    }

    @Override
    public int getItemCount() {
        return folders.size() + books.size();
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inf = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_FOLDER) {
            return new FolderVH(inf.inflate(R.layout.item_folder, parent, false));
        }
        return new BookVH(inf.inflate(R.layout.item_book, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof FolderVH) {
            FolderRecord folder = folders.get(position);
            FolderVH fvh = (FolderVH) holder;
            fvh.tvName.setText(folder.name);
            fvh.tvMeta.setText("文件夹 · " + folder.bookCount + " 本");
            fvh.itemView.setOnClickListener(v -> listener.onFolderClick(folder));
            fvh.itemView.setOnLongClickListener(v -> {
                listener.onFolderMoreClick(folder, fvh.btnMore);
                return true;
            });
            fvh.btnMore.setOnClickListener(v -> listener.onFolderMoreClick(folder, v));
            return;
        }

        BookRecord book = books.get(position - folders.size());
        BookVH bvh = (BookVH) holder;
        bvh.tvTitle.setText(book.title);

        String fmtLabel = book.format.toUpperCase(Locale.ROOT);
        String progress = book.progressLabel.isEmpty() ? "未读" : book.progressLabel;
        if (!book.author.isEmpty()) {
            bvh.tvSubtitle.setText(book.author + " · " + fmtLabel + " · " + progress);
        } else {
            bvh.tvSubtitle.setText(fmtLabel + " · " + progress);
        }

        Bitmap cover = loadCover(book.coverPath);
        if (cover != null) {
            bvh.ivCover.setVisibility(View.VISIBLE);
            bvh.ivCover.setImageBitmap(cover);
            bvh.coverPlaceholder.setVisibility(View.GONE);
        } else {
            bvh.ivCover.setImageDrawable(null);
            bvh.ivCover.setVisibility(View.GONE);
            bvh.coverPlaceholder.setVisibility(View.VISIBLE);
            bvh.tvCoverTitle.setText(book.title);
            bvh.tvFormatBadge.setText(fmtLabel);
        }

        if (selectionMode) {
            bvh.btnMore.setVisibility(View.GONE);
            bvh.ivSelect.setVisibility(View.VISIBLE);
            boolean selected = selectedBookIds.contains(book.id);
            bvh.ivSelect.setImageResource(selected ? R.drawable.ic_check_circle : R.drawable.ic_circle_outline);
            bvh.itemView.setOnClickListener(v -> toggleSelectBook(book.id));
            bvh.itemView.setOnLongClickListener(null);
        } else {
            bvh.btnMore.setVisibility(View.VISIBLE);
            bvh.ivSelect.setVisibility(View.GONE);
            bvh.itemView.setOnClickListener(v -> listener.onBookClick(book));
            bvh.itemView.setOnLongClickListener(v -> {
                listener.onBookMoreClick(book, bvh.btnMore);
                return true;
            });
            bvh.btnMore.setOnClickListener(v -> listener.onBookMoreClick(book, v));
        }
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

    static final class FolderVH extends RecyclerView.ViewHolder {
        final TextView tvName;
        final TextView tvMeta;
        final ImageButton btnMore;

        FolderVH(@NonNull View itemView) {
            super(itemView);
            tvName = itemView.findViewById(R.id.tv_folder_name);
            tvMeta = itemView.findViewById(R.id.tv_folder_meta);
            btnMore = itemView.findViewById(R.id.btn_folder_more);
        }
    }

    static final class BookVH extends RecyclerView.ViewHolder {
        final ImageView ivCover;
        final View coverPlaceholder;
        final TextView tvCoverTitle;
        final TextView tvFormatBadge;
        final TextView tvTitle;
        final TextView tvSubtitle;
        final ImageButton btnMore;
        final ImageView ivSelect;

        BookVH(@NonNull View itemView) {
            super(itemView);
            ivCover = itemView.findViewById(R.id.iv_cover);
            coverPlaceholder = itemView.findViewById(R.id.cover_placeholder);
            tvCoverTitle = itemView.findViewById(R.id.tv_cover_title);
            tvFormatBadge = itemView.findViewById(R.id.tv_format_badge);
            tvTitle = itemView.findViewById(R.id.tv_title);
            tvSubtitle = itemView.findViewById(R.id.tv_subtitle);
            btnMore = itemView.findViewById(R.id.btn_more);
            ivSelect = itemView.findViewById(R.id.iv_select);
        }
    }
}
