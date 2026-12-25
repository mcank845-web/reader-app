package io.github.mcank845.reader.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.epubkit.EpubBook;
import io.github.mcank845.epubkit.EpubKit;
import io.github.mcank845.pdfkit.PdfBook;
import io.github.mcank845.pdfkit.PdfKit;
import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.BookBookmarkRecord;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookNoteRecord;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.data.CoverHistoryRecord;
import io.github.mcank845.reader.data.ReadingPositionStore;
import io.github.mcank845.reader.util.BookImporter;
import io.github.mcank845.reader.util.BookRouter;
import io.github.mcank845.reader.util.CoverManager;
import io.github.mcank845.reader.util.ExportHelper;
import io.github.mcank845.reader.util.NotesExportHelper;
import io.github.mcank845.reader.util.SystemBarsHelper;
import io.github.mcank845.reader.util.TxtEngine;

/**
 * 1.11.0 Book detail page: cover, title, author, format, chapter/word stats, reading progress,
 * reading status, timestamps and action entry points (read / export notes with context /
 * export original file / change cover & personalized background / delete).
 */
public class BookDetailActivity extends AppCompatActivity {
    private static final class BookStats {
        final String chapters;
        final String words;

        BookStats(String chapters, String words) {
            this.chapters = chapters;
            this.words = words;
        }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private BookDatabaseHelper db;
    private long bookId = -1L;
    private BookRecord book;

    private ImageView ivCover;
    private TextView tvTitle;
    private TextView tvAuthor;
    private TextView tvFormat;
    private TextView tvStatus;
    private TextView tvProgress;
    private TextView tvFormatValue;
    private TextView tvChapters;
    private TextView tvWords;
    private TextView tvProgressValue;
    private TextView tvStatusValue;
    private TextView tvLastRead;
    private TextView tvSize;
    private TextView tvAdded;
    private MaterialButton btnRead;

    private boolean pendingExportMarkdown = true;
    private String pendingPersonalCoverKey;

    // Background-only stats cache (single-thread executor)
    private long cachedStatsBookId = -1L;
    private String cachedStatsPath = "";
    private BookStats cachedStats;

    private final ActivityResultLauncher<String> notesExportLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("text/*"), uri -> {
                if (uri == null) return;
                final boolean md = pendingExportMarkdown;
                final long id = bookId;
                executor.execute(() -> {
                    try {
                        BookRecord target = db.getById(id);
                        if (target == null) throw new IllegalStateException("书籍不存在");
                        List<BookNoteRecord> notes = db.listNotes(target.id);
                        List<BookBookmarkRecord> bms = db.listBookmarks(target.id);
                        String content = md
                                ? NotesExportHelper.formatMarkdown(getApplicationContext(), target, notes, bms)
                                : NotesExportHelper.formatPlainText(getApplicationContext(), target, notes, bms);
                        NotesExportHelper.writeToUri(getApplicationContext(), uri, content);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(this, "笔记导出成功", Toast.LENGTH_SHORT).show();
                        });
                    } catch (Throwable t) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(this, "导出失败", Toast.LENGTH_SHORT).show();
                        });
                    }
                });
            });

    private final ActivityResultLauncher<Uri> originalExportLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), treeUri -> {
                if (treeUri == null) return;
                final long id = bookId;
                executor.execute(() -> {
                    try {
                        BookRecord target = db.getById(id);
                        if (target == null) throw new IllegalStateException("书籍不存在");
                        ExportHelper.ExportSummary summary = ExportHelper.exportBooksToTree(
                                getApplicationContext(), treeUri, java.util.Collections.singletonList(target));
                        String msg;
                        if (summary.failCount == 0) {
                            msg = "原书导出成功";
                        } else if (summary.successCount == 0) {
                            msg = "原书导出失败";
                        } else {
                            msg = "原书导出成功 " + summary.successCount + " 个，失败 " + summary.failCount + " 个";
                        }
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                        });
                    } catch (Throwable t) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(this, "原书导出失败", Toast.LENGTH_SHORT).show();
                        });
                    }
                });
            });

    private final ActivityResultLauncher<Intent> coverPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
                Uri imageUri = result.getData().getData();
                if (imageUri == null) return;
                final long id = bookId;
                executor.execute(() -> {
                    String savedPath = CoverManager.saveCustomCover(getApplicationContext(), id, imageUri);
                    if (savedPath == null) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(this, "设置封面失败", Toast.LENGTH_SHORT).show();
                        });
                        return;
                    }
                    BookRecord current = db.getById(id);
                    if (current == null) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(this, "书籍已不存在", Toast.LENGTH_SHORT).show();
                        });
                        return;
                    }
                    int nextNum = db.listCoverHistory(id).size() + 1;
                    db.addCoverHistory(id, savedPath, "自定义 " + nextNum);
                    db.updateCoverPath(id, savedPath);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(this, "封面已更新", Toast.LENGTH_SHORT).show();
                        refreshDetail();
                    });
                });
            });

    private final ActivityResultLauncher<Intent> personalCoverCropLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                String key = pendingPersonalCoverKey;
                pendingPersonalCoverKey = null;
                if (result.getResultCode() != RESULT_OK || result.getData() == null || key == null) return;
                String newPath = result.getData().getStringExtra(PersonalCoverCropActivity.EXTRA_RESULT_PATH);
                if (newPath == null || newPath.isEmpty()) return;
                applyPersonalCoverResult(key, newPath);
            });

    private final ActivityResultLauncher<Intent> personalCoverPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                String key = pendingPersonalCoverKey;
                if (result.getResultCode() != RESULT_OK || result.getData() == null || key == null) {
                    pendingPersonalCoverKey = null;
                    return;
                }
                Uri imageUri = result.getData().getData();
                if (imageUri == null) {
                    pendingPersonalCoverKey = null;
                    return;
                }
                try {
                    personalCoverCropLauncher.launch(PersonalCoverCropActivity.createIntent(
                            this, imageUri, key, PersonalCoverCropActivity.computeRowAspectRatio(this)));
                } catch (Throwable t) {
                    pendingPersonalCoverKey = null;
                    Toast.makeText(this, "无法打开裁剪页面", Toast.LENGTH_SHORT).show();
                }
            });

    public static void start(Context context, long bookId) {
        Intent intent = new Intent(context, BookDetailActivity.class);
        intent.putExtra(BookRouter.EXTRA_BOOK_ID, bookId);
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SystemBarsHelper.applyAppThemeSystemBars(this);
        setContentView(R.layout.activity_book_detail);
        db = BookDatabaseHelper.getInstance(getApplicationContext());
        bookId = getIntent().getLongExtra(BookRouter.EXTRA_BOOK_ID, -1L);

        View root = findViewById(R.id.root);
        View toolbar = findViewById(R.id.toolbar);
        ScrollView scrollView = findViewById(R.id.scroll_view);
        SystemBarsHelper.applyStandardInsets(root, toolbar, scrollView);
        if (toolbar instanceof MaterialToolbar) {
            ((MaterialToolbar) toolbar).setNavigationOnClickListener(v -> finish());
        }

        ivCover = findViewById(R.id.iv_detail_cover);
        tvTitle = findViewById(R.id.tv_detail_title);
        tvAuthor = findViewById(R.id.tv_detail_author);
        tvFormat = findViewById(R.id.tv_detail_format);
        tvStatus = findViewById(R.id.tv_detail_status);
        tvProgress = findViewById(R.id.tv_detail_progress);
        tvFormatValue = findViewById(R.id.tv_detail_format_value);
        tvChapters = findViewById(R.id.tv_detail_chapters);
        tvWords = findViewById(R.id.tv_detail_words);
        tvProgressValue = findViewById(R.id.tv_detail_progress_value);
        tvStatusValue = findViewById(R.id.tv_detail_status_value);
        tvLastRead = findViewById(R.id.tv_detail_last_read);
        tvSize = findViewById(R.id.tv_detail_size);
        tvAdded = findViewById(R.id.tv_detail_added);
        btnRead = findViewById(R.id.btn_detail_read);

        btnRead.setOnClickListener(v -> {
            if (book != null) BookRouter.open(this, book);
        });
        findViewById(R.id.btn_detail_export).setOnClickListener(v -> showExportDialog());
        findViewById(R.id.btn_detail_cover).setOnClickListener(v -> openCoverSettings());
        findViewById(R.id.btn_detail_delete).setOnClickListener(v -> confirmDelete());

        if (bookId <= 0) {
            Toast.makeText(this, "未找到书籍记录", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        refreshDetail();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (bookId > 0 && book != null) refreshDetail();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private void refreshDetail() {
        final long id = bookId;
        executor.execute(() -> {
            BookRecord latest;
            try {
                latest = db.getById(id);
            } catch (Throwable t) {
                latest = null;
            }
            if (latest == null) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, "书籍已不存在", Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    finish();
                });
                return;
            }
            final BookRecord record = latest;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                book = record;
                bindBook(record);
            });
            final BookStats stats = loadStatsCached(record);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (book != null && book.id == record.id) {
                    tvChapters.setText(stats.chapters);
                    tvWords.setText(stats.words);
                }
            });
        });
    }

    private void bindBook(BookRecord b) {
        tvTitle.setText(b.title);
        tvAuthor.setText(b.author == null || b.author.trim().isEmpty() ? "未知作者" : b.author);
        String fmt = BookRouter.normalizeFormat(b.format, b.filePath);
        String fmtLabel = fmt.isEmpty() ? "?" : fmt.toUpperCase(Locale.ROOT);
        tvFormat.setText(fmtLabel);
        if ("txt".equals(fmt)) {
            tvFormatValue.setText("TXT 纯文本");
        } else if ("epub".equals(fmt)) {
            tvFormatValue.setText("EPUB 电子书");
        } else if ("pdf".equals(fmt)) {
            tvFormatValue.setText("PDF 文档");
        } else {
            tvFormatValue.setText("未知格式");
        }

        String statusText;
        int statusColor;
        if (BookDatabaseHelper.STATUS_FINISHED.equals(b.readingStatus)) {
            statusText = "已读";
            statusColor = getColor(R.color.archive_accent);
        } else if (BookDatabaseHelper.STATUS_READING.equals(b.readingStatus)) {
            statusText = "在读";
            statusColor = getColor(R.color.archive_info);
        } else {
            statusText = "未读";
            statusColor = getColor(R.color.archive_text_secondary);
        }
        tvStatus.setText(statusText);
        tvStatus.setTextColor(statusColor);
        tvStatusValue.setText(statusText);

        int pct = Math.max(0, Math.min(100, Math.round(b.progressPercent)));
        boolean started = b.lastReadAt > 0L || pct > 0
                || !BookDatabaseHelper.STATUS_UNREAD.equals(b.readingStatus);
        String label = b.progressLabel == null ? "" : b.progressLabel.trim();
        if (!started) {
            tvProgress.setText("尚未开始阅读");
            tvProgressValue.setText("尚未开始");
        } else {
            String pctText = (BookDatabaseHelper.STATUS_FINISHED.equals(b.readingStatus)
                    || (pct >= 100 && label.contains("已读完"))) ? "已读 100%" : ("已读 " + pct + "%");
            tvProgress.setText(pctText + (label.isEmpty() ? "" : " · " + label));
            tvProgressValue.setText(pctText + (label.isEmpty() ? "" : " · " + label));
        }

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        tvLastRead.setText(b.lastReadAt > 0L ? sdf.format(new Date(b.lastReadAt)) : "尚未阅读");
        tvAdded.setText(b.addedAt > 0L ? sdf.format(new Date(b.addedAt)) : "—");
        tvSize.setText(formatFileSize(b.fileSize));

        if (BookDatabaseHelper.STATUS_FINISHED.equals(b.readingStatus)) {
            btnRead.setText("重新阅读");
        } else if (started) {
            btnRead.setText("继续阅读");
        } else {
            btnRead.setText("开始阅读");
        }
        bindCover(b.coverPath);
    }

    private void bindCover(String path) {
        Bitmap bmp = decodeCover(path);
        if (bmp != null) {
            ivCover.setPadding(0, 0, 0, 0);
            ivCover.setBackgroundColor(getColor(R.color.archive_surface_elevated));
            ivCover.setImageTintList(null);
            ivCover.setImageBitmap(bmp);
        } else {
            float d = getResources().getDisplayMetrics().density;
            int pad = Math.round(14f * d);
            ivCover.setImageBitmap(null);
            ivCover.setBackgroundResource(R.drawable.bg_cover_placeholder);
            ivCover.setPadding(pad, pad, pad, pad);
            ivCover.setImageResource(R.drawable.ic_book_placeholder);
            ivCover.setImageTintList(ColorStateList.valueOf(getColor(R.color.archive_text_muted)));
        }
    }

    private Bitmap decodeCover(String path) {
        if (path == null || path.isEmpty()) return null;
        File f = new File(path);
        if (!f.isFile()) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            while (w / sample > 240 || h / sample > 340) {
                sample <<= 1;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = Math.max(1, sample);
            return BitmapFactory.decodeFile(path, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private BookStats loadStatsCached(BookRecord b) {
        String path = b.filePath == null ? "" : b.filePath;
        if (cachedStats != null && cachedStatsBookId == b.id && cachedStatsPath.equals(path)) {
            return cachedStats;
        }
        BookStats stats = computeStats(b, path);
        cachedStatsBookId = b.id;
        cachedStatsPath = path;
        cachedStats = stats;
        return stats;
    }

    private BookStats computeStats(BookRecord b, String path) {
        String fmt = BookRouter.normalizeFormat(b.format, path);
        try {
            if ("txt".equals(fmt)) {
                if (path.isEmpty() || !new File(path).isFile()) return new BookStats("—", "—");
                TxtEngine.Index idx = TxtEngine.indexFile(new File(path));
                int chapters = idx.chapters == null ? 0 : idx.chapters.size();
                return new BookStats(String.format(Locale.getDefault(), "%,d 章", chapters),
                        idx.totalChars > 0
                                ? "约 " + String.format(Locale.getDefault(), "%,d", idx.totalChars) + " 字"
                                : "—");
            } else if ("epub".equals(fmt)) {
                if (path.isEmpty() || !new File(path).isFile()) return new BookStats("—", "—");
                EpubBook eb = null;
                try {
                    eb = EpubKit.open(new File(path));
                    int chapters = eb.getChapterCount();
                    long totalChars = 0L;
                    for (int i = 0; i < chapters; i++) {
                        try {
                            CharSequence text = eb.getChapterText(i);
                            if (text != null) totalChars += text.length();
                        } catch (Throwable ignored) {
                        }
                    }
                    return new BookStats(String.format(Locale.getDefault(), "%,d 章", chapters),
                            totalChars > 0
                                    ? "约 " + String.format(Locale.getDefault(), "%,d", totalChars) + " 字"
                                    : "—");
                } finally {
                    if (eb != null) {
                        try {
                            eb.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            } else if ("pdf".equals(fmt)) {
                if (path.isEmpty() || !new File(path).isFile()) return new BookStats("—", "—");
                PdfBook pb = null;
                try {
                    pb = PdfKit.open(new File(path));
                    int pages = pb.getPageCount();
                    return new BookStats("—（PDF 共 " + pages + " 页）", "—（按页阅读）");
                } finally {
                    if (pb != null) {
                        try {
                            pb.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return new BookStats("—", "—");
    }

    private void showExportDialog() {
        if (book == null) return;
        final String[] items = {
                "导出笔记与书签（Markdown）",
                "导出笔记与书签（纯文本）",
                "导出原书文件"
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle("导出")
                .setItems(items, (d, which) -> {
                    if (which == 0 || which == 1) {
                        pendingExportMarkdown = (which == 0);
                        String safe = ExportHelper.sanitizeFileName(book.title);
                        if (safe.isEmpty()) safe = "book";
                        notesExportLauncher.launch(safe + "-笔记." + (pendingExportMarkdown ? "md" : "txt"));
                    } else {
                        try {
                            originalExportLauncher.launch(null);
                        } catch (Throwable t) {
                            Toast.makeText(this, "无法打开目录选择器", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void openCoverSettings() {
        if (book == null) return;
        final long id = bookId;
        executor.execute(() -> {
            BookRecord latest = db.getById(id);
            if (latest == null) return;
            List<CoverHistoryRecord> history = db.listCoverHistory(id);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                CoverSettingsDialog.show(this, latest, history, new CoverSettingsDialog.Listener() {
                    @Override
                    public void onPickNewCover(BookRecord target) {
                        launchCoverPicker();
                    }

                    @Override
                    public void onSelectCover(BookRecord target, String coverPath) {
                        final long targetId = target.id;
                        executor.execute(() -> {
                            db.updateCoverPath(targetId, coverPath);
                            runOnUiThread(() -> {
                                if (isFinishing() || isDestroyed()) return;
                                Toast.makeText(BookDetailActivity.this, "已切换封面", Toast.LENGTH_SHORT).show();
                                refreshDetail();
                            });
                        });
                    }

                    @Override
                    public void onChangePersonalCover(BookRecord target) {
                        pickPersonalCoverImage("book_" + target.id);
                    }

                    @Override
                    public void onClearPersonalCover(BookRecord target) {
                        clearPersonalCover("book_" + target.id, false);
                    }

                    @Override
                    public void onRestoreDefaultPersonalCover(BookRecord target) {
                        clearPersonalCover("book_" + target.id, true);
                    }
                });
            });
        });
    }

    private void launchCoverPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            coverPickerLauncher.launch(intent);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开图片选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void pickPersonalCoverImage(String key) {
        if (key == null || key.isEmpty()) return;
        pendingPersonalCoverKey = key;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            personalCoverPickerLauncher.launch(intent);
        } catch (Throwable t) {
            pendingPersonalCoverKey = null;
            Toast.makeText(this, "无法打开图片选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void applyPersonalCoverResult(String key, String newPath) {
        final long id = bookId;
        if (!("book_" + id).equals(key)) {
            CoverManager.deletePersonalCoverFile(getApplicationContext(), newPath);
            return;
        }
        executor.execute(() -> {
            String oldPath = null;
            boolean ok = false;
            BookRecord b = db.getById(id);
            if (b != null && b.deletedAt == 0) {
                oldPath = b.personalCoverPath;
                db.updatePersonalCover(id, newPath);
                ok = true;
            }
            if (ok && oldPath != null && !oldPath.equals(newPath)) {
                CoverManager.deletePersonalCoverFile(getApplicationContext(), oldPath);
            }
            if (!ok) {
                CoverManager.deletePersonalCoverFile(getApplicationContext(), newPath);
            }
            final boolean success = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, success ? "个性化封面已更新" : "无法应用个性化封面", Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void clearPersonalCover(String key, boolean restoreDefault) {
        final long id = bookId;
        if (!("book_" + id).equals(key)) return;
        executor.execute(() -> {
            String oldPath = null;
            BookRecord b = db.getById(id);
            if (b != null && b.deletedAt == 0) {
                oldPath = b.personalCoverPath;
                db.updatePersonalCover(id, null);
            }
            if (restoreDefault) {
                CoverManager.deleteAllPersonalCoversForKey(getApplicationContext(), key);
            } else if (oldPath != null && !oldPath.isEmpty()) {
                CoverManager.deletePersonalCoverFile(getApplicationContext(), oldPath);
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this,
                        restoreDefault ? "已恢复默认行样式" : "已清除个性化封面",
                        Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void confirmDelete() {
        if (book == null) return;
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("删除书籍")
                .setMessage("确定删除《" + book.title + "》？本地书库记录与导入缓存文件会被移除，原文件若在其他目录不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> performDelete())
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(getColor(R.color.archive_danger));
    }

    private void performDelete() {
        final BookRecord target = book;
        if (target == null) return;
        final long id = target.id;
        executor.execute(() -> {
            try {
                BookImporter.deleteBookFiles(getApplicationContext(), target);
            } catch (Throwable ignored) {
            }
            try {
                db.finalizeDeletedBook(id);
            } catch (Throwable ignored) {
            }
            ReadingPositionStore.clearBook(getApplicationContext(), id);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show();
                setResult(RESULT_OK);
                finish();
            });
        });
    }

    private static String formatFileSize(long bytes) {
        if (bytes <= 0L) return "未知";
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.getDefault(), "%.1f KB", kb);
        double mb = kb / 1024.0;
        return String.format(Locale.getDefault(), "%.2f MB", mb);
    }
}