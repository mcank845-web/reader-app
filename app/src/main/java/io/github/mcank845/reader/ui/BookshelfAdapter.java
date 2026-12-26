package io.github.mcank845.reader.ui;

import android.content.res.ColorStateList;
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
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;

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
    private final LruCache<String, Bitmap> personalCoverCache = new LruCache<>(12);
    private boolean selectionMode = false;

    public BookshelfAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    @Override
    public long getItemId(int position) {
        if (position < folders.size()) {
            return -(folders.get(position).id + 1L);
        }
        return books.get(position - folders.size()).id;
    }

    public void submitData(List<FolderRecord> folderList, List<BookRecord> bookList) {
        final List<FolderRecord> oldFolders = new ArrayList<>(folders);
        final List<BookRecord> oldBooks = new ArrayList<>(books);
        final List<FolderRecord> newFolders = new ArrayList<>();
        if (folderList != null && !selectionMode) {
            newFolders.addAll(folderList);
        }
        final List<BookRecord> newBooks = new ArrayList<>();
        if (bookList != null) {
            newBooks.addAll(bookList);
        }
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return oldFolders.size() + oldBooks.size();
            }

            @Override
            public int getNewListSize() {
                return newFolders.size() + newBooks.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPos, int newPos) {
                boolean oldIsFolder = oldPos < oldFolders.size();
                boolean newIsFolder = newPos < newFolders.size();
                if (oldIsFolder != newIsFolder) return false;
                if (oldIsFolder) {
                    return oldFolders.get(oldPos).id == newFolders.get(newPos).id;
                }
                return oldBooks.get(oldPos - oldFolders.size()).id
                        == newBooks.get(newPos - newFolders.size()).id;
            }

            @Override
            public boolean areContentsTheSame(int oldPos, int newPos) {
                if (oldPos < oldFolders.size()) {
                    FolderRecord a = oldFolders.get(oldPos);
                    FolderRecord b = newFolders.get(newPos);
                    return a.bookCount == b.bookCount
                            && eq(a.name, b.name)
                            && eq(a.personalCoverPath, b.personalCoverPath);
                }
                BookRecord a = oldBooks.get(oldPos - oldFolders.size());
                BookRecord b = newBooks.get(newPos - newFolders.size());
                return eq(a.title, b.title)
                        && eq(a.author, b.author)
                        && eq(a.progressLabel, b.progressLabel)
                        && eq(a.coverPath, b.coverPath)
                        && eq(a.personalCoverPath, b.personalCoverPath)
                        && eq(a.readingStatus, b.readingStatus)
                        && a.lastReadAt == b.lastReadAt;
            }
        });
        folders.clear();
        folders.addAll(newFolders);
        books.clear();
        books.addAll(newBooks);
        // Drop selections that are no longer visible.
        Set<Long> visibleIds = new HashSet<>();
        for (BookRecord b : books) {
            visibleIds.add(b.id);
        }
        selectedBookIds.retainAll(visibleIds);
        diff.dispatchUpdatesTo(this);
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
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

    /** Drops cached personalized row background bitmap after replace/clear. */
    public void invalidatePersonalCover(String path) {
        if (path != null) {
            personalCoverCache.remove(path);
        } else {
            personalCoverCache.evictAll();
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
            boolean hasPersonal = bindPersonalRow(folder.personalCoverPath,
                    fvh.ivPersonalBg, fvh.viewScrim);
            int normalNameColor = ContextCompat.getColor(fvh.itemView.getContext(), R.color.archive_text_primary);
            int normalMetaColor = ContextCompat.getColor(fvh.itemView.getContext(), R.color.archive_accent);
            int overlayPrimary = ContextCompat.getColor(fvh.itemView.getContext(), R.color.archive_personal_text_primary);
            int overlaySecondary = ContextCompat.getColor(fvh.itemView.getContext(), R.color.archive_personal_text_secondary);
            fvh.tvName.setTextColor(hasPersonal ? overlayPrimary : normalNameColor);
            fvh.tvMeta.setTextColor(hasPersonal ? overlaySecondary : normalMetaColor);
            styleMoreButton(fvh.btnMore, hasPersonal);
            boolean isLast = position == getItemCount() - 1;
            fvh.divider.setVisibility(isLast ? View.INVISIBLE : View.VISIBLE);
            fvh.rowCard.setOnClickListener(v -> listener.onFolderClick(folder));
            fvh.rowCard.setOnLongClickListener(v -> {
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

        boolean hasPersonal = bindPersonalRow(book.personalCoverPath,
                bvh.ivPersonalBg, bvh.viewScrim);
        int normalTitleColor = ContextCompat.getColor(bvh.itemView.getContext(), R.color.archive_text_primary);
        int normalSubColor = ContextCompat.getColor(bvh.itemView.getContext(), R.color.archive_text_secondary);
        int overlayPrimary = ContextCompat.getColor(bvh.itemView.getContext(), R.color.archive_personal_text_primary);
        int overlaySecondary = ContextCompat.getColor(bvh.itemView.getContext(), R.color.archive_personal_text_secondary);
        bvh.tvTitle.setTextColor(hasPersonal ? overlayPrimary : normalTitleColor);
        bvh.tvSubtitle.setTextColor(hasPersonal ? overlaySecondary : normalSubColor);
        styleMoreButton(bvh.btnMore, hasPersonal);
        bvh.ivSelect.setImageTintList(hasPersonal
                ? ColorStateList.valueOf(overlayPrimary) : null);
        boolean isLast = position == getItemCount() - 1;
        bvh.divider.setVisibility(isLast ? View.INVISIBLE : View.VISIBLE);

        if (selectionMode) {
            bvh.btnMore.setVisibility(View.GONE);
            bvh.ivSelect.setVisibility(View.VISIBLE);
            boolean selected = selectedBookIds.contains(book.id);
            bvh.ivSelect.setImageResource(selected ? R.drawable.ic_check_circle : R.drawable.ic_circle_outline);
            bvh.rowCard.setOnClickListener(v -> toggleSelectBook(book.id));
            bvh.rowCard.setOnLongClickListener(null);
        } else {
            bvh.btnMore.setVisibility(View.VISIBLE);
            bvh.ivSelect.setVisibility(View.GONE);
            bvh.rowCard.setOnClickListener(v -> listener.onBookClick(book));
            bvh.rowCard.setOnLongClickListener(v -> {
                listener.onBookMoreClick(book, bvh.btnMore);
                return true;
            });
            bvh.btnMore.setOnClickListener(v -> listener.onBookMoreClick(book, v));
        }
    }

    private boolean bindPersonalRow(String path, ImageView bgView, View scrimView) {
        Bitmap bmp = loadPersonalCover(path);
        if (bmp == null) {
            bgView.setVisibility(View.GONE);
            bgView.setImageDrawable(null);
            scrimView.setVisibility(View.GONE);
            return false;
        }
        bgView.setImageBitmap(bmp);
        bgView.setVisibility(View.VISIBLE);
        scrimView.setVisibility(View.VISIBLE);
        return true;
    }

    private void styleMoreButton(ImageButton btn, boolean hasPersonal) {
        if (hasPersonal) {
            btn.setBackgroundResource(R.drawable.bg_circle_overlay_btn);
            btn.setImageTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(btn.getContext(), R.color.archive_personal_icon)));
        } else {
            btn.setBackgroundResource(R.drawable.bg_circle_btn);
            btn.setImageTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(btn.getContext(), R.color.archive_icon_more)));
        }
    }

    private Bitmap loadPersonalCover(String path) {
        if (path == null || path.isEmpty()) return null;
        Bitmap cached = personalCoverCache.get(path);
        if (cached != null && !cached.isRecycled()) return cached;
        File f = new File(path);
        if (!f.exists() || !f.isFile()) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            if (w <= 0 || h <= 0) return null;
            int sample = 1;
            while (w > 1400 || h > 640) {
                w >>>= 1;
                h >>>= 1;
                sample <<= 1;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(path, opts);
            if (bmp != null) personalCoverCache.put(path, bmp);
            return bmp;
        } catch (Throwable ignored) {
            return null;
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
        final MaterialCardView rowCard;
        final ImageView ivPersonalBg;
        final View viewScrim;
        final View divider;
        final TextView tvName;
        final TextView tvMeta;
        final ImageButton btnMore;

        FolderVH(@NonNull View itemView) {
            super(itemView);
            rowCard = itemView.findViewById(R.id.row_card);
            ivPersonalBg = itemView.findViewById(R.id.iv_folder_personal_bg);
            viewScrim = itemView.findViewById(R.id.view_folder_personal_scrim);
            divider = itemView.findViewById(R.id.view_row_divider);
            tvName = itemView.findViewById(R.id.tv_folder_name);
            tvMeta = itemView.findViewById(R.id.tv_folder_meta);
            btnMore = itemView.findViewById(R.id.btn_folder_more);
        }
    }

    static final class BookVH extends RecyclerView.ViewHolder {
        final MaterialCardView rowCard;
        final ImageView ivPersonalBg;
        final View viewScrim;
        final View divider;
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
            rowCard = itemView.findViewById(R.id.row_card);
            ivPersonalBg = itemView.findViewById(R.id.iv_personal_bg);
            viewScrim = itemView.findViewById(R.id.view_personal_scrim);
            divider = itemView.findViewById(R.id.view_row_divider);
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
