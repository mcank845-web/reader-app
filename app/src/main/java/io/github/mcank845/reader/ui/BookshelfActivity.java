package io.github.mcank845.reader.ui;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.data.CoverHistoryRecord;
import io.github.mcank845.reader.data.FolderRecord;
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
    private View selectionActionBar;
    private TextView btnActionFolder;
    private EditText etSearch;
    private View btnClearSearch;
    private String searchQuery = "";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private FolderRecord currentFolder = null; // null = root bookshelf
    private List<FolderRecord> cachedFolders = Collections.emptyList();
    private List<BookRecord> cachedBooks = Collections.emptyList();
    private Long pendingCoverBookId = null;
    private List<BookRecord> pendingExportBooks = Collections.emptyList();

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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Dark archive shell uses light status/nav icons on dark background.
        SystemBarsHelper.enableEdgeToEdge(this, true, true);
        setContentView(R.layout.activity_bookshelf);

        db = BookDatabaseHelper.getInstance(this);

        View root = findViewById(R.id.root);
        headerNormal = findViewById(R.id.header_normal);
        headerSelection = findViewById(R.id.header_selection);
        View bottomWrapper = findViewById(R.id.bottom_nav_wrapper);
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
                searchQuery = s == null ? "" : s.toString().trim();
                btnClearSearch.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                applyBookshelfFilter();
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
        super.onDestroy();
        executor.shutdownNow();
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
            executor.execute(() -> {
                db.moveBooksToFolder(ids, null);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, "已移出 " + ids.size() + " 本书", Toast.LENGTH_SHORT).show();
                    exitSelectionMode();
                    refreshBooks();
                });
            });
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
                .setMessage("确定删除选中的 " + selected.size() + " 本书籍？将同时清理私有副本与自定义封面。")
                .setPositiveButton("删除", (d, w) -> executor.execute(() -> {
                    for (BookRecord b : selected) {
                        BookImporter.deleteBookFiles(getApplicationContext(), b);
                        db.deleteBook(b.id);
                    }
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(this, "已删除 " + selected.size() + " 本书", Toast.LENGTH_SHORT).show();
                        exitSelectionMode();
                        refreshBooks();
                    });
                }))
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
        executor.execute(() -> {
            FolderRecord updatedFolder = folderId == null ? null : db.getFolderById(folderId);
            if (folderId != null && updatedFolder == null) {
                // Folder was deleted elsewhere; fall back to root.
                updatedFolder = null;
            }
            final FolderRecord activeFolder = updatedFolder;
            List<FolderRecord> folders = activeFolder == null ? db.listFolders() : Collections.emptyList();
            List<BookRecord> books = activeFolder == null
                    ? db.listRootBooks() : db.listBooksInFolder(activeFolder.id);
            int totalBooks = db.listBooks().size();
            runOnUiThread(() -> {
                if (isFinishing()) return;
                currentFolder = activeFolder;
                cachedFolders = folders;
                cachedBooks = books;

                if (activeFolder == null) {
                    btnFolderBack.setVisibility(View.GONE);
                    tvHeaderTitle.setText(R.string.title_bookshelf);
                    tvHeaderSubtitle.setText("LOCAL ARCHIVE · " + totalBooks + " 本");
                } else {
                    btnFolderBack.setVisibility(View.VISIBLE);
                    tvHeaderTitle.setText(activeFolder.name);
                    tvHeaderSubtitle.setText("FOLDER · " + books.size() + " 本");
                }

                applyBookshelfFilter();
            });
        });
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
        popup.getMenu().add(0, 3, 2, "删除文件夹");
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                openFolder(folder);
                return true;
            } else if (item.getItemId() == 2) {
                showRenameFolderDialog(folder);
                return true;
            } else if (item.getItemId() == 3) {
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
        popup.getMenu().add(0, 2, 1, R.string.menu_rename);
        popup.getMenu().add(0, 4, 2, "封面设置");
        if (currentFolder != null) {
            popup.getMenu().add(0, 5, 3, "移出文件夹");
        } else {
            popup.getMenu().add(0, 6, 3, "放入文件夹");
        }
        popup.getMenu().add(0, 7, 4, "多选");
        popup.getMenu().add(0, 3, 5, R.string.menu_delete);
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == 1) {
                BookRouter.open(this, book);
                return true;
            } else if (id == 2) {
                showRenameDialog(book);
                return true;
            } else if (id == 4) {
                openCoverSettings(book);
                return true;
            } else if (id == 5) {
                executor.execute(() -> {
                    db.moveBooksToFolder(Collections.singletonList(book.id), null);
                    runOnUiThread(() -> {
                        if (isFinishing()) return;
                        Toast.makeText(this, "已移回外层书架", Toast.LENGTH_SHORT).show();
                        refreshBooks();
                    });
                });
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
                .setMessage("确定删除「" + folder.name + "」？里面的书籍将放回外层书架，不会被删除。")
                .setPositiveButton("删除", (d, w) -> executor.execute(() -> {
                    db.deleteFolder(folder.id);
                    runOnUiThread(() -> {
                        if (isFinishing()) return;
                        Toast.makeText(this, "已删除文件夹，书籍已移回外层", Toast.LENGTH_SHORT).show();
                        refreshBooks();
                    });
                }))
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
                .setMessage("确定从书架移除《" + book.title + "》并删除私有缓存文件与自定义封面？")
                .setPositiveButton("删除", (d, w) -> executor.execute(() -> {
                    BookImporter.deleteBookFiles(getApplicationContext(), book);
                    db.deleteBook(book.id);
                    runOnUiThread(this::refreshBooks);
                }))
                .setNegativeButton("取消", null)
                .show();
    }
}
