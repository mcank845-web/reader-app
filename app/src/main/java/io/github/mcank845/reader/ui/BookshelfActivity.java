package io.github.mcank845.reader.ui;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.snackbar.Snackbar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.data.CoverHistoryRecord;
import io.github.mcank845.reader.data.FolderRecord;
import io.github.mcank845.reader.data.ReadingPositionStore;
import io.github.mcank845.reader.util.BookImporter;
import io.github.mcank845.reader.util.BookRouter;
import io.github.mcank845.reader.util.CoverManager;
import io.github.mcank845.reader.util.ExportHelper;
import io.github.mcank845.reader.util.SystemBarsHelper;
import io.github.mcank845.reader.util.TomatoAutoImporter;

public class BookshelfActivity extends AppCompatActivity implements BookshelfAdapter.Listener {
    private BookDatabaseHelper db;
    private BookshelfAdapter adapter;
    private RecyclerView rvBooks;
    private View emptyState;
    private View emptyActions;
    private TextView tvEmptyTitle;
    private TextView tvEmptyDesc;

    private View headerNormal;
    private View headerSelection;
    private ImageButton btnFolderBack;
    private TextView tvHeaderTitle;
    private TextView tvHeaderSubtitle;
    private TextView tvSelectionCount;
    private TextView btnSelectAll;

    private View bottomNav;
    private View bottomNavWrapper;
    private View selectionActionBar;
    private TextView btnActionFolder;
    private TextView btnSortMode;
    private TextView btnFilterMode;
    private EditText etSearch;
    private View btnClearSearch;
    private String searchQuery = "";
    private String currentSortMode = BookDatabaseHelper.SORT_RECENT;
    private String currentFilterMode = BookDatabaseHelper.FILTER_ALL;
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingSearchRunnable;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private FolderRecord currentFolder = null; // null = root bookshelf
    private List<FolderRecord> cachedFolders = Collections.emptyList();
    private List<BookRecord> cachedBooks = Collections.emptyList();
    private Long pendingCoverBookId = null;
    private String pendingPersonalCoverKey = null;
    private List<BookRecord> pendingExportBooks = Collections.emptyList();

    /** 1.10.0 Undo state: soft-deleted/moved records stay reversible for ~5 seconds. */
    private static final class PendingUndo {
        Snackbar snackbar;
        Runnable undo;
        Runnable commit;
        Runnable timeout;
        boolean resolved;
    }

    private PendingUndo pendingUndo = null;

    private final ActivityResultLauncher<Intent> importLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != RESULT_OK || result.getData() == null) {
                    return;
                }
                List<Uri> uris = extractUris(result.getData());
                if (uris.isEmpty()) {
                    return;
                }
                importUris(uris);
            });

    private final ActivityResultLauncher<Uri> importTreeLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), treeUri -> {
                if (treeUri == null) return;
                Toast.makeText(this, "正在扫描文件夹…", Toast.LENGTH_SHORT).show();
                executor.execute(() -> {
                    List<Uri> uris = io.github.mcank845.reader.util.TreeImportHelper.collectBookUris(
                            getApplicationContext(), treeUri);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (uris.isEmpty()) {
                            Toast.makeText(this, "未在该目录找到 TXT / EPUB / PDF 文件", Toast.LENGTH_SHORT).show();
                        } else {
                            importUris(uris);
                        }
                    });
                });
            });

    private final ActivityResultLauncher<Uri> exportTreeLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), treeUri -> {
                if (treeUri == null || pendingExportBooks.isEmpty()) {
                    return;
                }
                final List<BookRecord> toExport = new ArrayList<>(pendingExportBooks);
                pendingExportBooks = Collections.emptyList();
                Toast.makeText(this, "正在导出 " + toExport.size() + " 本书…", Toast.LENGTH_SHORT).show();
                executor.execute(() -> {
                    ExportHelper.ExportSummary summary =
                            ExportHelper.exportBooksToTree(getApplicationContext(), treeUri, toExport);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        String msg;
                        if (summary.failCount == 0) {
                            msg = "导出成功 " + summary.successCount + " 本";
                        } else if (summary.successCount == 0) {
                            msg = "导出失败 " + summary.failCount + " 本";
                        } else {
                            msg = "导出成功 " + summary.successCount + " 本，失败 " + summary.failCount + " 本";
                        }
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                        exitSelectionMode();
                    });
                });
            });

    private final ActivityResultLauncher<Intent> coverPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                Long bookId = pendingCoverBookId;
                pendingCoverBookId = null;
                if (result.getResultCode() != RESULT_OK || result.getData() == null || bookId == null) {
                    return;
                }
                Uri imageUri = result.getData().getData();
                if (imageUri == null) {
                    return;
                }
                executor.execute(() -> {
                    String savedPath = CoverManager.saveCustomCover(getApplicationContext(), bookId, imageUri);
                    if (savedPath == null) {
                        runOnUiThread(() -> Toast.makeText(this, "设置封面失败", Toast.LENGTH_SHORT).show());
                        return;
                    }
                    BookRecord current = db.getById(bookId);
                    int nextNum = db.listCoverHistory(bookId).size() + 1;
                    db.addCoverHistory(bookId, savedPath, "自定义 " + nextNum);
                    db.updateCoverPath(bookId, savedPath);
                    String oldPath = current == null ? null : current.coverPath;
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        adapter.invalidateCover(oldPath);
                        adapter.invalidateCover(savedPath);
                        refreshBooks();
                        Toast.makeText(this, "封面已更新", Toast.LENGTH_SHORT).show();
                    });
                });
            });

    /** 1.10.0 personalized shelf cover: pick local image then crop in-app at the real row ratio. */
    private final ActivityResultLauncher<Intent> personalCoverCropLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                String key = pendingPersonalCoverKey;
                pendingPersonalCoverKey = null;
                if (result.getResultCode() != RESULT_OK || result.getData() == null || key == null) {
                    return;
                }
                String newPath = result.getData().getStringExtra(PersonalCoverCropActivity.EXTRA_RESULT_PATH);
                if (newPath == null || newPath.isEmpty()) {
                    return;
                }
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
                            this, imageUri, key, computeShelfRowAspectRatio()));
                } catch (Throwable t) {
                    pendingPersonalCoverKey = null;
                    Toast.makeText(this, "无法打开裁剪页面", Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Dark archive shell uses light status/nav icons on dark background.
        SystemBarsHelper.applyAppThemeSystemBars(this);
        setContentView(R.layout.activity_bookshelf);

        db = BookDatabaseHelper.getInstance(this);

        View root = findViewById(R.id.root);
        headerNormal = findViewById(R.id.header_normal);
        headerSelection = findViewById(R.id.header_selection);
        View bottomWrapper = findViewById(R.id.bottom_nav_wrapper);
        bottomNavWrapper = bottomWrapper;
        SystemBarsHelper.applyStandardInsets(root, headerNormal, bottomWrapper);
        // Mirror top inset onto headerSelection so multi-select bar never hits status bar.
        root.post(() -> {
            if (headerNormal.getPaddingTop() > 0) {
                headerSelection.setPadding(
                        headerSelection.getPaddingLeft(),
                        headerNormal.getPaddingTop(),
                        headerSelection.getPaddingRight(),
                        headerSelection.getPaddingBottom());
            }
        });

        btnFolderBack = findViewById(R.id.btn_folder_back);
        tvHeaderTitle = findViewById(R.id.tv_header_title);
        tvHeaderSubtitle = findViewById(R.id.tv_header_subtitle);
        tvSelectionCount = findViewById(R.id.tv_selection_count);
        btnSelectAll = findViewById(R.id.btn_select_all);

        bottomNav = findViewById(R.id.bottom_nav);
        selectionActionBar = findViewById(R.id.selection_action_bar);
        btnActionFolder = findViewById(R.id.btn_action_folder);
        btnSortMode = findViewById(R.id.btn_sort_mode);
        btnFilterMode = findViewById(R.id.btn_filter_mode);
        currentSortMode = AppPrefs.getSortMode(this);
        currentFilterMode = AppPrefs.getFilterMode(this);
        updateSortFilterLabels();
        btnSortMode.setOnClickListener(v -> showSortDialog());
        btnFilterMode.setOnClickListener(v -> showFilterDialog());

        rvBooks = findViewById(R.id.rv_books);
        emptyState = findViewById(R.id.empty_state);
        emptyActions = findViewById(R.id.empty_actions);
        tvEmptyTitle = findViewById(R.id.tv_empty_title);
        tvEmptyDesc = findViewById(R.id.tv_empty_desc);
        MaterialButton btnEmptyImport = findViewById(R.id.btn_empty_import);
        MaterialButton btnEmptyDownload = findViewById(R.id.btn_empty_download);

        adapter = new BookshelfAdapter(this);
        rvBooks.setLayoutManager(new LinearLayoutManager(this));
        rvBooks.setAdapter(adapter);

        // Top-right 3 buttons: 设置 / 导入 / 导出
        findViewById(R.id.btn_settings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.btn_import).setOnClickListener(v -> showImportOptionsDialog());
        findViewById(R.id.btn_export).setOnClickListener(v -> enterSelectionMode());
        btnFolderBack.setOnClickListener(v -> closeFolder());

        etSearch = findViewById(R.id.et_bookshelf_search);
        btnClearSearch = findViewById(R.id.btn_clear_search);
        etSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                final String raw = s == null ? "" : s.toString().trim();
                btnClearSearch.setVisibility(raw.isEmpty() ? View.GONE : View.VISIBLE);
                // 1.10.0 debounce search input so typing does not trigger filter on every keystroke.
                if (pendingSearchRunnable != null) {
                    searchHandler.removeCallbacks(pendingSearchRunnable);
                }
                pendingSearchRunnable = () -> {
                    pendingSearchRunnable = null;
                    if (searchQuery.equals(raw)) return;
                    searchQuery = raw;
                    applyBookshelfFilter();
                };
                if (raw.isEmpty()) {
                    searchHandler.post(pendingSearchRunnable);
                } else {
                    searchHandler.postDelayed(pendingSearchRunnable, 280L);
                }
            }
        });
        btnClearSearch.setOnClickListener(v -> etSearch.setText(""));

        // Selection bar buttons
        btnSelectAll.setOnClickListener(v -> adapter.selectAllOrClear());
        findViewById(R.id.btn_cancel_selection).setOnClickListener(v -> exitSelectionMode());
        btnActionFolder.setOnClickListener(v -> handleSelectionFolderAction());
        findViewById(R.id.btn_action_export).setOnClickListener(v -> handleSelectionExportAction());
        findViewById(R.id.btn_action_delete).setOnClickListener(v -> handleSelectionDeleteAction());

        // Bottom pill nav: ONLY 书架 / 下载
        findViewById(R.id.nav_bookshelf).setOnClickListener(v -> {});
        findViewById(R.id.nav_download).setOnClickListener(v -> openDownload());
        btnEmptyImport.setOnClickListener(v -> launchFilePicker());
        btnEmptyDownload.setOnClickListener(v -> openDownload());

        // Clean up any soft-deleted leftovers from a previous process that ended during an undo window.
        cleanupStaleSoftDeleted();
    }

    @Override
    public void onBackPressed() {
        if (adapter.isSelectionMode()) {
            exitSelectionMode();
            return;
        }
        if (currentFolder != null) {
            closeFolder();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshBooks();
        // Auto-import any newly downloaded books from Tomato data directory.
        executor.execute(() -> {
            int added = TomatoAutoImporter.scanAndImport(getApplicationContext());
            if (added > 0) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    refreshBooks();
                    Toast.makeText(this, "已自动导入 " + added + " 本新下载的书籍", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        if (pendingSearchRunnable != null) {
            searchHandler.removeCallbacks(pendingSearchRunnable);
            pendingSearchRunnable = null;
        }
        // Leaving the shelf commits any still-open undo action.
        finalizePendingUndo();
        super.onDestroy();
        executor.shutdown();
    }

    private void openDownload() {
        startActivity(new Intent(this, DownloadActivity.class));
    }

    private void enterSelectionMode() {
        if (cachedBooks.isEmpty()) {
            Toast.makeText(this, "当前没有可选择的书籍", Toast.LENGTH_SHORT).show();
            return;
        }
        headerSelection.setPadding(
                headerSelection.getPaddingLeft(),
                headerNormal.getPaddingTop(),
                headerSelection.getPaddingRight(),
                headerSelection.getPaddingBottom());
        headerNormal.setVisibility(View.GONE);
        headerSelection.setVisibility(View.VISIBLE);
        bottomNav.setVisibility(View.GONE);
        selectionActionBar.setVisibility(View.VISIBLE);
        btnActionFolder.setText(currentFolder != null ? "移出文件夹" : "放入文件夹");
        adapter.setSelectionMode(true, cachedFolders);
    }

    private void exitSelectionMode() {
        if (!adapter.isSelectionMode()) {
            return;
        }
        headerSelection.setVisibility(View.GONE);
        headerNormal.setVisibility(View.VISIBLE);
        selectionActionBar.setVisibility(View.GONE);
        bottomNav.setVisibility(View.VISIBLE);
        adapter.setSelectionMode(false, currentFolder == null ? cachedFolders : null);
    }

    @Override
    public void onSelectionChanged(int selectedCount) {
        tvSelectionCount.setText("已选 " + selectedCount + " 本");
        btnSelectAll.setText(adapter.hasAllSelected() ? "取消全选" : "全选");
    }

    private void handleSelectionExportAction() {
        List<BookRecord> selected = adapter.getSelectedBooks();
        if (selected.isEmpty()) {
            Toast.makeText(this, "请先选择要导出的书籍", Toast.LENGTH_SHORT).show();
            return;
        }
        pendingExportBooks = selected;
        try {
            exportTreeLauncher.launch(null);
        } catch (Throwable t) {
            pendingExportBooks = Collections.emptyList();
            Toast.makeText(this, "无法打开目录选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void handleSelectionFolderAction() {
        List<Long> ids = adapter.getSelectedBookIds();
        if (ids.isEmpty()) {
            Toast.makeText(this, "请先选择书籍", Toast.LENGTH_SHORT).show();
            return;
        }
        if (currentFolder != null) {
            final long sourceFolderId = currentFolder.id;
            final List<BookRecord> selected = adapter.getSelectedBooks();
            exitSelectionMode();
            moveBooksOutWithUndo(selected, sourceFolderId, false);
        } else {
            showMoveToFolderDialog(ids);
        }
    }

    private void openFolder(FolderRecord folder) {
        currentFolder = folder;
        refreshBooks();
    }

    private void closeFolder() {
        currentFolder = null;
        refreshBooks();
    }

    private void showImportOptionsDialog() {
        new AlertDialog.Builder(this)
                .setTitle("导入书籍")
                .setItems(new String[]{"选择书籍文件", "从文件夹批量导入"}, (d, which) -> {
                    if (which == 0) {
                        launchFilePicker();
                    } else {
                        try {
                            importTreeLauncher.launch(null);
                        } catch (Throwable t) {
                            Toast.makeText(this, "无法打开目录选择器", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .show();
    }

    private void handleSelectionDeleteAction() {
        List<BookRecord> selected = adapter.getSelectedBooks();
        if (selected.isEmpty()) {
            Toast.makeText(this, "请先选择要删除的书籍", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("批量删除")
                .setMessage("确定删除选中的 " + selected.size() + " 本书籍？短暂时间内可撤销，确认后将清理私有副本与自定义封面。")
                .setPositiveButton("删除", (d, w) -> deleteBooksWithUndo(selected, true))
                .setNegativeButton("取消", null)
                .show();
    }

    private void launchFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "text/plain",
                "application/epub+zip",
                "application/pdf",
                "application/octet-stream"
        });
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            importLauncher.launch(intent);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private List<Uri> extractUris(Intent data) {
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        return uris;
    }

    private void importUris(List<Uri> uris) {
        Toast.makeText(this, "正在导入 " + uris.size() + " 个文件…", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            int ok = 0;
            int dup = 0;
            int fail = 0;
            Map<String, Integer> failReasons = new LinkedHashMap<>();
            for (Uri uri : uris) {
                BookImporter.ImportResult res = BookImporter.importUri(getApplicationContext(), uri);
                if (res.ok) {
                    ok++;
                } else if (res.duplicate) {
                    dup++;
                } else {
                    fail++;
                    String reason = (res.error == null || res.error.trim().isEmpty())
                            ? "导入失败" : res.error.trim();
                    Integer prev = failReasons.get(reason);
                    failReasons.put(reason, prev == null ? 1 : prev + 1);
                }
            }
            final int okC = ok, dupC = dup, failC = fail;
            final String failSummary = formatImportFailureSummary(failReasons);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                refreshBooks();
                StringBuilder msg = new StringBuilder();
                if (okC > 0) msg.append("导入成功 ").append(okC).append(" 本");
                if (dupC > 0) {
                    if (msg.length() > 0) msg.append("，");
                    msg.append("已存在 ").append(dupC).append(" 本");
                }
                if (failC > 0) {
                    if (msg.length() > 0) msg.append("，");
                    msg.append("失败 ").append(failC).append(" 本");
                    if (!failSummary.isEmpty()) {
                        msg.append("（").append(failSummary).append("）");
                    }
                }
                Toast.makeText(this, msg.length() == 0 ? "未导入文件" : msg.toString(), Toast.LENGTH_LONG).show();
            });
        });
    }

    public static String formatImportFailureSummary(Map<String, Integer> reasons) {
        if (reasons == null || reasons.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, Integer> entry : reasons.entrySet()) {
            if (shown >= 3) {
                sb.append(" 等");
                break;
            }
            if (shown > 0) {
                sb.append("、");
            }
            sb.append(entry.getKey());
            if (entry.getValue() != null && entry.getValue() > 1) {
                sb.append(" ×").append(entry.getValue());
            }
            shown++;
        }
        return sb.toString();
    }

    private void refreshBooks() {
        final Long folderId = currentFolder == null ? null : currentFolder.id;
        final String sortMode = AppPrefs.getSortMode(this);
        final String filterMode = AppPrefs.getFilterMode(this);
        executor.execute(() -> {
            FolderRecord updatedFolder = folderId == null ? null : db.getFolderById(folderId);
            if (folderId != null && updatedFolder == null) {
                // Folder was deleted elsewhere; fall back to root.
                updatedFolder = null;
            }
            final FolderRecord activeFolder = updatedFolder;
            // Folder rows have no reading status; hide them while a status filter is active.
            List<FolderRecord> folders = activeFolder == null
                    && BookDatabaseHelper.FILTER_ALL.equals(filterMode)
                    ? db.listFolders() : Collections.emptyList();
            List<BookRecord> books = activeFolder == null
                    ? db.listRootBooks(sortMode, filterMode)
                    : db.listBooksInFolder(activeFolder.id, sortMode, filterMode);
            int totalBooks = db.countActiveBooks();
            int folderTotal = activeFolder == null ? 0
                    : db.listBooksInFolder(activeFolder.id, BookDatabaseHelper.SORT_RECENT,
                            BookDatabaseHelper.FILTER_ALL).size();
            runOnUiThread(() -> {
                if (isFinishing()) return;
                currentFolder = activeFolder;
                cachedFolders = folders;
                cachedBooks = books;
                currentSortMode = sortMode;
                currentFilterMode = filterMode;
                updateSortFilterLabels();

                if (activeFolder == null) {
                    btnFolderBack.setVisibility(View.GONE);
                    tvHeaderTitle.setText(R.string.title_bookshelf);
                    tvHeaderSubtitle.setText("LOCAL ARCHIVE · " + totalBooks + " 本");
                } else {
                    btnFolderBack.setVisibility(View.VISIBLE);
                    tvHeaderTitle.setText(activeFolder.name);
                    tvHeaderSubtitle.setText("FOLDER · " + folderTotal + " 本");
                }

                applyBookshelfFilter();
            });
        });
    }

    private void showSortDialog() {
        final String[] modes = {
                BookDatabaseHelper.SORT_RECENT,
                BookDatabaseHelper.SORT_ADDED,
                BookDatabaseHelper.SORT_TITLE,
                BookDatabaseHelper.SORT_AUTHOR,
                BookDatabaseHelper.SORT_PROGRESS
        };
        final String[] labels = {"最近阅读", "导入时间", "书名", "作者", "阅读进度"};
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i].equals(currentSortMode)) {
                checked = i;
                break;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("排序方式")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    d.dismiss();
                    applySortMode(modes[which]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showFilterDialog() {
        final String[] modes = {
                BookDatabaseHelper.FILTER_ALL,
                BookDatabaseHelper.FILTER_UNREAD,
                BookDatabaseHelper.FILTER_READING,
                BookDatabaseHelper.FILTER_FINISHED
        };
        final String[] labels = {"全部", "未读", "在读", "已读"};
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i].equals(currentFilterMode)) {
                checked = i;
                break;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("筛选阅读状态")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    d.dismiss();
                    applyFilterMode(modes[which]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applySortMode(String mode) {
        currentSortMode = BookDatabaseHelper.normalizeSortMode(mode);
        AppPrefs.setSortMode(this, currentSortMode);
        updateSortFilterLabels();
        refreshBooks();
    }

    private void applyFilterMode(String mode) {
        currentFilterMode = BookDatabaseHelper.normalizeFilterMode(mode);
        AppPrefs.setFilterMode(this, currentFilterMode);
        updateSortFilterLabels();
        refreshBooks();
    }

    private static String sortModeLabel(String mode) {
        if (BookDatabaseHelper.SORT_ADDED.equals(mode)) return "导入时间";
        if (BookDatabaseHelper.SORT_TITLE.equals(mode)) return "书名";
        if (BookDatabaseHelper.SORT_AUTHOR.equals(mode)) return "作者";
        if (BookDatabaseHelper.SORT_PROGRESS.equals(mode)) return "阅读进度";
        return "最近阅读";
    }

    private static String filterModeLabel(String mode) {
        if (BookDatabaseHelper.FILTER_UNREAD.equals(mode)) return "未读";
        if (BookDatabaseHelper.FILTER_READING.equals(mode)) return "在读";
        if (BookDatabaseHelper.FILTER_FINISHED.equals(mode)) return "已读";
        return "全部";
    }

    private void updateSortFilterLabels() {
        if (btnSortMode != null) {
            btnSortMode.setText("排序：" + sortModeLabel(currentSortMode) + " ▾");
        }
        if (btnFilterMode != null) {
            btnFilterMode.setText("筛选：" + filterModeLabel(currentFilterMode) + " ▾");
        }
    }

    private void applyBookshelfFilter() {
        FolderRecord activeFolder = currentFolder;
        List<FolderRecord> folders = cachedFolders;
        List<BookRecord> books = cachedBooks;
        String q = searchQuery == null ? "" : searchQuery.trim().toLowerCase(java.util.Locale.ROOT);
        if (!q.isEmpty()) {
            List<FolderRecord> filteredFolders = new ArrayList<>();
            for (FolderRecord f : folders) {
                if (f.name != null && f.name.toLowerCase(java.util.Locale.ROOT).contains(q)) {
                    filteredFolders.add(f);
                }
            }
            List<BookRecord> filteredBooks = new ArrayList<>();
            for (BookRecord b : books) {
                String title = b.title == null ? "" : b.title.toLowerCase(java.util.Locale.ROOT);
                String author = b.author == null ? "" : b.author.toLowerCase(java.util.Locale.ROOT);
                String file = b.filePath == null ? "" : new java.io.File(b.filePath).getName().toLowerCase(java.util.Locale.ROOT);
                if (title.contains(q) || author.contains(q) || file.contains(q)) {
                    filteredBooks.add(b);
                }
            }
            folders = filteredFolders;
            books = filteredBooks;
        }
        adapter.submitData(folders, books);
        boolean isEmpty = folders.isEmpty() && books.isEmpty();
        if (isEmpty) {
            emptyState.setVisibility(View.VISIBLE);
            rvBooks.setVisibility(View.GONE);
            if (!q.isEmpty()) {
                tvEmptyTitle.setText("未找到匹配书籍");
                tvEmptyDesc.setText("尝试更换关键词或清除搜索条件");
                emptyActions.setVisibility(View.GONE);
            } else if (!BookDatabaseHelper.FILTER_ALL.equals(currentFilterMode)) {
                tvEmptyTitle.setText("没有符合筛选的书籍");
                tvEmptyDesc.setText("当前筛选：" + filterModeLabel(currentFilterMode) + "，可切换为「全部」查看所有书籍");
                emptyActions.setVisibility(View.GONE);
            } else if (activeFolder == null) {
                tvEmptyTitle.setText(R.string.empty_bookshelf_title);
                tvEmptyDesc.setText(R.string.empty_bookshelf_desc);
                emptyActions.setVisibility(View.VISIBLE);
            } else {
                tvEmptyTitle.setText("文件夹是空的");
                tvEmptyDesc.setText("可在外层书架多选书籍放入此文件夹");
                emptyActions.setVisibility(View.GONE);
            }
        } else {
            emptyState.setVisibility(View.GONE);
            rvBooks.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onBookClick(BookRecord book) {
        BookRouter.open(this, book);
    }

    @Override
    public void onFolderClick(FolderRecord folder) {
        openFolder(folder);
    }

    @Override
    public void onFolderMoreClick(FolderRecord folder, View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, "打开");
        popup.getMenu().add(0, 2, 1, "重命名");
        popup.getMenu().add(0, 4, 2, "个性化封面");
        popup.getMenu().add(0, 3, 3, "删除文件夹");
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == 1) {
                openFolder(folder);
                return true;
            } else if (id == 2) {
                showRenameFolderDialog(folder);
                return true;
            } else if (id == 4) {
                showFolderPersonalCoverDialog(folder);
                return true;
            } else if (id == 3) {
                showDeleteFolderDialog(folder);
                return true;
            }
            return false;
        });
        popup.show();
    }

    @Override
    public void onBookMoreClick(BookRecord book, View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, R.string.menu_open);
        popup.getMenu().add(0, 8, 1, "书籍详情");
        popup.getMenu().add(0, 2, 2, R.string.menu_rename);
        popup.getMenu().add(0, 4, 3, "封面设置");
        if (currentFolder != null) {
            popup.getMenu().add(0, 5, 4, "移出文件夹");
        } else {
            popup.getMenu().add(0, 6, 4, "放入文件夹");
        }
        popup.getMenu().add(0, 7, 5, "多选");
        popup.getMenu().add(0, 3, 6, R.string.menu_delete);
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == 1) {
                BookRouter.open(this, book);
                return true;
            } else if (id == 8) {
                BookDetailActivity.start(this, book.id);
                return true;
            } else if (id == 2) {
                showRenameDialog(book);
                return true;
            } else if (id == 4) {
                openCoverSettings(book);
                return true;
            } else if (id == 5) {
                final long sourceFolderId = currentFolder == null ? -1L : currentFolder.id;
                moveBooksOutWithUndo(Collections.singletonList(book), sourceFolderId, false);
                return true;
            } else if (id == 6) {
                showMoveToFolderDialog(Collections.singletonList(book.id));
                return true;
            } else if (id == 7) {
                enterSelectionMode();
                adapter.toggleSelectBook(book.id);
                return true;
            } else if (id == 3) {
                showDeleteDialog(book);
                return true;
            }
            return false;
        });
        popup.show();
    }

    private void openCoverSettings(BookRecord book) {
        executor.execute(() -> {
            BookRecord latest = db.getById(book.id);
            if (latest == null) return;
            List<CoverHistoryRecord> history = db.listCoverHistory(book.id);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                CoverSettingsDialog.show(this, latest, history, new CoverSettingsDialog.Listener() {
                    @Override
                    public void onPickNewCover(BookRecord target) {
                        pendingCoverBookId = target.id;
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("image/*");
                        try {
                            coverPickerLauncher.launch(intent);
                        } catch (Throwable t) {
                            pendingCoverBookId = null;
                            Toast.makeText(BookshelfActivity.this, "无法打开图片选择器", Toast.LENGTH_SHORT).show();
                        }
                    }

                    @Override
                    public void onSelectCover(BookRecord target, String coverPath) {
                        String oldPath = target.coverPath;
                        executor.execute(() -> {
                            db.updateCoverPath(target.id, coverPath);
                            runOnUiThread(() -> {
                                if (isFinishing() || isDestroyed()) return;
                                adapter.invalidateCover(oldPath);
                                adapter.invalidateCover(coverPath);
                                refreshBooks();
                                Toast.makeText(BookshelfActivity.this, "已切换封面", Toast.LENGTH_SHORT).show();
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

    private void showMoveToFolderDialog(List<Long> bookIds) {
        executor.execute(() -> {
            List<FolderRecord> folders = db.listFolders();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                String[] options = new String[folders.size() + 1];
                options[0] = "＋ 新建文件夹…";
                for (int i = 0; i < folders.size(); i++) {
                    FolderRecord f = folders.get(i);
                    options[i + 1] = f.name + "（" + f.bookCount + " 本）";
                }
                new AlertDialog.Builder(this)
                        .setTitle("放入文件夹（" + bookIds.size() + " 本）")
                        .setItems(options, (d, which) -> {
                            if (which == 0) {
                                showCreateFolderDialog(bookIds);
                            } else {
                                FolderRecord target = folders.get(which - 1);
                                executor.execute(() -> {
                                    db.moveBooksToFolder(bookIds, target.id);
                                    runOnUiThread(() -> {
                                        if (isFinishing()) return;
                                        Toast.makeText(this, "已放入「" + target.name + "」", Toast.LENGTH_SHORT).show();
                                        exitSelectionMode();
                                        refreshBooks();
                                    });
                                });
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            });
        });
    }

    private void showCreateFolderDialog(List<Long> bookIdsToMove) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("输入文件夹名称");
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad / 2, pad, pad / 2);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("新建文件夹")
                .setView(input)
                .setPositiveButton("创建并放入", null)
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                input.setError("文件夹名不能为空");
                return;
            }
            executor.execute(() -> {
                boolean conflict = db.existsFolderByNameExcludingId(name, -1);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    if (conflict) {
                        input.setError("已有同名文件夹");
                        return;
                    }
                    executor.execute(() -> {
                        long folderId = db.createFolder(name);
                        if (folderId > 0 && bookIdsToMove != null && !bookIdsToMove.isEmpty()) {
                            db.moveBooksToFolder(bookIdsToMove, folderId);
                        }
                        runOnUiThread(() -> {
                            if (isFinishing()) return;
                            dialog.dismiss();
                            exitSelectionMode();
                            refreshBooks();
                            Toast.makeText(this, "已创建「" + name + "」", Toast.LENGTH_SHORT).show();
                        });
                    });
                });
            });
        }));
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
    }

    private void showRenameFolderDialog(FolderRecord folder) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(folder.name);
        input.setSelection(folder.name.length());
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad / 2, pad, pad / 2);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("重命名文件夹")
                .setView(input)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                input.setError("文件夹名不能为空");
                return;
            }
            if (name.equals(folder.name.trim())) {
                dialog.dismiss();
                return;
            }
            executor.execute(() -> {
                boolean conflict = db.existsFolderByNameExcludingId(name, folder.id);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    if (conflict) {
                        input.setError("已有同名文件夹");
                        return;
                    }
                    executor.execute(() -> {
                        db.renameFolder(folder.id, name);
                        runOnUiThread(() -> {
                            if (isFinishing()) return;
                            dialog.dismiss();
                            refreshBooks();
                        });
                    });
                });
            });
        }));
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
    }

    private void showDeleteFolderDialog(FolderRecord folder) {
        new AlertDialog.Builder(this)
                .setTitle("删除文件夹")
                .setMessage("确定删除「" + folder.name + "」？里面的书籍将放回外层书架，不会被删除。删除后短暂时间内可撤销。")
                .setPositiveButton("删除", (d, w) -> deleteFolderWithUndo(folder))
                .setNegativeButton("取消", null)
                .show();
    }

    private void showRenameDialog(BookRecord book) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(book.title);
        input.setSelection(book.title.length());
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad / 2, pad, pad / 2);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("修改书名")
                .setView(input)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                input.setError("书名不能为空");
                return;
            }
            if (name.equals(book.title.trim())) {
                dialog.dismiss();
                return;
            }
            executor.execute(() -> {
                boolean conflict = db.existsByTitleExcludingId(name, book.id);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    if (conflict) {
                        input.setError("已有同名书籍");
                        Toast.makeText(this, "已有同名书籍", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    executor.execute(() -> {
                        db.renameBook(book.id, name);
                        runOnUiThread(() -> {
                            if (isFinishing()) return;
                            dialog.dismiss();
                            refreshBooks();
                        });
                    });
                });
            });
        }));
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
    }

    private void showDeleteDialog(BookRecord book) {
        new AlertDialog.Builder(this)
                .setTitle("删除书籍")
                .setMessage("确定从书架移除《" + book.title + "》？短暂时间内可撤销，确认后将删除私有缓存文件与自定义封面。")
                .setPositiveButton("删除", (d, w) ->
                        deleteBooksWithUndo(Collections.singletonList(book), false))
                .setNegativeButton("取消", null)
                .show();
    }

    // ---- 1.10.0 undoable operations (soft delete + Snackbar) ----

    private void deleteBooksWithUndo(List<BookRecord> targets, boolean fromSelection) {
        if (targets == null || targets.isEmpty()) return;
        final List<BookRecord> snapshot = new ArrayList<>(targets);
        final List<Long> ids = new ArrayList<>();
        for (BookRecord b : snapshot) ids.add(b.id);
        final int count = snapshot.size();
        executor.execute(() -> {
            db.softDeleteBooks(ids);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    commitDeletedBooks(snapshot);
                    return;
                }
                if (fromSelection) exitSelectionMode();
                refreshBooks();
                String msg = count == 1
                        ? "已删除《" + snapshot.get(0).title + "》"
                        : "已删除 " + count + " 本书";
                showUndoSnackbar(msg,
                        () -> executor.execute(() -> {
                            db.restoreSoftDeletedBooks(ids);
                            runOnUiThread(() -> {
                                if (!isFinishing() && !isDestroyed()) {
                                    refreshBooks();
                                    Toast.makeText(this, "已恢复 " + count + " 本书", Toast.LENGTH_SHORT).show();
                                }
                            });
                        }),
                        () -> commitDeletedBooks(snapshot));
            });
        });
    }

    private void commitDeletedBooks(List<BookRecord> books) {
        if (books == null || books.isEmpty()) return;
        if (executor.isShutdown()) return; // next app start cleanup finalizes leftover soft-deleted rows
        executor.execute(() -> {
            Context app = getApplicationContext();
            for (BookRecord b : books) {
                BookImporter.deleteBookFiles(app, b);
                db.finalizeDeletedBook(b.id);
                ReadingPositionStore.clearBook(app, b.id);
            }
        });
    }

    private void deleteFolderWithUndo(FolderRecord folder) {
        if (folder == null) return;
        final long folderId = folder.id;
        executor.execute(() -> {
            FolderRecord latest = db.getFolderById(folderId);
            if (latest == null) return;
            final String personalCoverToDelete = latest.personalCoverPath;
            final String folderName = latest.name;
            final List<Long> bookIds = db.listBookIdsInFolder(folderId);
            db.softDeleteFolder(folderId);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    commitDeletedFolder(folderId, personalCoverToDelete);
                    return;
                }
                refreshBooks();
                showUndoSnackbar("已删除文件夹「" + folderName + "」",
                        () -> executor.execute(() -> {
                            db.restoreSoftDeletedFolder(folderId, bookIds);
                            runOnUiThread(() -> {
                                if (!isFinishing() && !isDestroyed()) {
                                    refreshBooks();
                                    Toast.makeText(this, "已恢复文件夹「" + folderName + "」", Toast.LENGTH_SHORT).show();
                                }
                            });
                        }),
                        () -> commitDeletedFolder(folderId, personalCoverToDelete));
            });
        });
    }

    private void commitDeletedFolder(long folderId, String personalCoverPath) {
        if (executor.isShutdown()) return; // next app start cleanup finalizes leftover soft-deleted rows
        executor.execute(() -> {
            Context app = getApplicationContext();
            if (personalCoverPath != null && !personalCoverPath.isEmpty()) {
                CoverManager.deletePersonalCoverFile(app, personalCoverPath);
            }
            db.finalizeDeletedFolder(folderId);
        });
    }

    private void moveBooksOutWithUndo(List<BookRecord> targets, long sourceFolderId, boolean fromSelection) {
        if (targets == null || targets.isEmpty()) return;
        final List<Long> ids = new ArrayList<>();
        for (BookRecord b : targets) ids.add(b.id);
        final int count = ids.size();
        executor.execute(() -> {
            db.moveBooksToFolder(ids, null);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (fromSelection) exitSelectionMode();
                refreshBooks();
                String msg = count == 1
                        ? "已将《" + targets.get(0).title + "》移回外层书架"
                        : "已移出 " + count + " 本书";
                showUndoSnackbar(msg,
                        () -> executor.execute(() -> {
                            if (sourceFolderId > 0 && db.getFolderById(sourceFolderId) != null) {
                                db.moveBooksToFolder(ids, sourceFolderId);
                            }
                            runOnUiThread(() -> {
                                if (!isFinishing() && !isDestroyed()) {
                                    refreshBooks();
                                    Toast.makeText(this, "已恢复移出", Toast.LENGTH_SHORT).show();
                                }
                            });
                        }),
                        null);
            });
        });
    }

    /** Commits any previous pending soft-delete/move before a new undo snackbar replaces it. */
    private void finalizePendingUndo() {
        PendingUndo p = pendingUndo;
        if (p == null) return;
        pendingUndo = null;
        if (p.resolved) return;
        p.resolved = true;
        if (p.timeout != null) {
            uiHandler.removeCallbacks(p.timeout);
        }
        if (p.snackbar != null) {
            try { p.snackbar.dismiss(); } catch (Throwable ignored) {}
        }
        if (p.commit != null) p.commit.run();
    }

    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private void showUndoSnackbar(String message, Runnable undoAction, Runnable commitAction) {
        finalizePendingUndo();
        final PendingUndo p = new PendingUndo();
        p.undo = undoAction;
        p.commit = commitAction;
        pendingUndo = p;
        View anchor = bottomNavWrapper != null ? bottomNavWrapper : findViewById(R.id.root);
        Snackbar sb = Snackbar.make(findViewById(R.id.root), message, Snackbar.LENGTH_INDEFINITE)
                .setAnchorView(anchor)
                .setAction("撤销", v -> {
                    if (p.resolved) return;
                    p.resolved = true;
                    if (p.timeout != null) uiHandler.removeCallbacks(p.timeout);
                    if (pendingUndo == p) pendingUndo = null;
                    try { p.snackbar.dismiss(); } catch (Throwable ignored) {}
                    if (p.undo != null) p.undo.run();
                });
        sb.addCallback(new Snackbar.Callback() {
            @Override
            public void onDismissed(Snackbar transientBottomBar, int event) {
                if (p.resolved) return;
                p.resolved = true;
                if (p.timeout != null) uiHandler.removeCallbacks(p.timeout);
                if (pendingUndo == p) pendingUndo = null;
                if (p.commit != null) p.commit.run();
            }
        });
        p.snackbar = sb;
        p.timeout = () -> {
            if (p.resolved) return;
            p.resolved = true;
            if (pendingUndo == p) pendingUndo = null;
            try { p.snackbar.dismiss(); } catch (Throwable ignored) {}
            if (p.commit != null) p.commit.run();
        };
        sb.show();
        uiHandler.postDelayed(p.timeout, 5000L);
    }

    private void cleanupStaleSoftDeleted() {
        executor.execute(() -> {
            Context app = getApplicationContext();
            for (BookRecord b : db.listSoftDeletedBooks()) {
                BookImporter.deleteBookFiles(app, b);
                db.finalizeDeletedBook(b.id);
                ReadingPositionStore.clearBook(app, b.id);
            }
            for (FolderRecord f : db.listSoftDeletedFolders()) {
                if (f.personalCoverPath != null && !f.personalCoverPath.isEmpty()) {
                    CoverManager.deletePersonalCoverFile(app, f.personalCoverPath);
                }
                db.finalizeDeletedFolder(f.id);
            }
        });
    }

    // ---- 1.10.0 personalized full-row cover flow ----

    /**
     * Ratio of the actual widened shelf row (window content width minus RecyclerView 16dp+16dp
     * horizontal padding, divided by the 104dp row height), never 3:4. Shared with the crop
     * screen so rotating while cropping keeps the same locked ratio.
     */
    private float computeShelfRowAspectRatio() {
        return PersonalCoverCropActivity.computeRowAspectRatio(this);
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

    private void showFolderPersonalCoverDialog(FolderRecord folder) {
        if (folder == null) return;
        final String key = "folder_" + folder.id;
        new AlertDialog.Builder(this)
                .setTitle("个性化封面 · " + folder.name)
                .setItems(new String[]{"更换（选择图片并裁剪）", "清除", "恢复默认"}, (d, which) -> {
                    if (which == 0) {
                        pickPersonalCoverImage(key);
                    } else if (which == 1) {
                        clearPersonalCover(key, false);
                    } else if (which == 2) {
                        clearPersonalCover(key, true);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyPersonalCoverResult(String key, String newPath) {
        final long id;
        final boolean isFolder;
        if (key.startsWith("book_")) {
            isFolder = false;
            id = parseKeyId(key);
        } else if (key.startsWith("folder_")) {
            isFolder = true;
            id = parseKeyId(key);
        } else {
            CoverManager.deletePersonalCoverFile(getApplicationContext(), newPath);
            return;
        }
        if (id <= 0) {
            CoverManager.deletePersonalCoverFile(getApplicationContext(), newPath);
            return;
        }
        executor.execute(() -> {
            String oldPath = null;
            boolean ok = false;
            if (isFolder) {
                FolderRecord f = db.getFolderById(id);
                if (f != null) {
                    oldPath = f.personalCoverPath;
                    db.updateFolderPersonalCover(id, newPath);
                    ok = true;
                }
            } else {
                BookRecord b = db.getById(id);
                if (b != null && b.deletedAt == 0) {
                    oldPath = b.personalCoverPath;
                    db.updatePersonalCover(id, newPath);
                    ok = true;
                }
            }
            final boolean success = ok;
            final String previous = oldPath;
            if (ok && previous != null && !previous.equals(newPath)) {
                CoverManager.deletePersonalCoverFile(getApplicationContext(), previous);
            }
            if (!ok) {
                CoverManager.deletePersonalCoverFile(getApplicationContext(), newPath);
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!success) {
                    Toast.makeText(this, "目标已不存在，无法应用个性化封面", Toast.LENGTH_SHORT).show();
                    return;
                }
                adapter.invalidatePersonalCover(previous);
                adapter.invalidatePersonalCover(newPath);
                refreshBooks();
                Toast.makeText(this, "个性化封面已更新", Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void clearPersonalCover(String key, boolean restoreDefault) {
        final long id;
        final boolean isFolder;
        if (key.startsWith("book_")) {
            isFolder = false;
            id = parseKeyId(key);
        } else if (key.startsWith("folder_")) {
            isFolder = true;
            id = parseKeyId(key);
        } else {
            return;
        }
        if (id <= 0) return;
        executor.execute(() -> {
            String oldPath = null;
            if (isFolder) {
                FolderRecord f = db.getFolderById(id);
                if (f != null) {
                    oldPath = f.personalCoverPath;
                    db.updateFolderPersonalCover(id, null);
                }
            } else {
                BookRecord b = db.getById(id);
                if (b != null && b.deletedAt == 0) {
                    oldPath = b.personalCoverPath;
                    db.updatePersonalCover(id, null);
                }
            }
            if (restoreDefault) {
                CoverManager.deleteAllPersonalCoversForKey(getApplicationContext(), key);
            } else if (oldPath != null && !oldPath.isEmpty()) {
                CoverManager.deletePersonalCoverFile(getApplicationContext(), oldPath);
            }
            final String previous = oldPath;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                adapter.invalidatePersonalCover(previous);
                refreshBooks();
                Toast.makeText(this,
                        restoreDefault ? "已恢复默认行样式" : "已清除个性化封面",
                        Toast.LENGTH_SHORT).show();
            });
        });
    }

    private static long parseKeyId(String key) {
        try {
            int idx = key.indexOf('_');
            if (idx < 0 || idx == key.length() - 1) return -1L;
            return Long.parseLong(key.substring(idx + 1));
        } catch (Throwable t) {
            return -1L;
        }
    }
}
