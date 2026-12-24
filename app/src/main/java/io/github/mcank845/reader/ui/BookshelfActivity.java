package io.github.mcank845.reader.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.util.BookImporter;
import io.github.mcank845.reader.util.BookRouter;
import io.github.mcank845.reader.util.SystemBarsHelper;
import io.github.mcank845.reader.util.TomatoAutoImporter;

public class BookshelfActivity extends AppCompatActivity implements BookshelfAdapter.Listener {
    private RecyclerView rvBooks;
    private LinearLayout emptyState;
    private BookshelfAdapter adapter;
    private BookDatabaseHelper db;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final ActivityResultLauncher<Intent> importLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
                    return;
                }
                List<Uri> uris = extractUris(result.getData());
                if (!uris.isEmpty()) {
                    importUris(uris);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean isNight = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        SystemBarsHelper.enableEdgeToEdge(this, true, isNight);
        setContentView(R.layout.activity_bookshelf);

        db = BookDatabaseHelper.getInstance(this);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.inflateMenu(R.menu.menu_bookshelf);
        toolbar.setOnMenuItemClickListener(this::onToolbarMenuClick);

        View root = findViewById(R.id.root);
        View bottomNav = findViewById(R.id.bottom_nav);
        SystemBarsHelper.applyStandardInsets(root, toolbar, bottomNav);

        rvBooks = findViewById(R.id.rv_books);
        emptyState = findViewById(R.id.empty_state);
        MaterialButton btnEmptyImport = findViewById(R.id.btn_empty_import);
        MaterialButton btnEmptyDownload = findViewById(R.id.btn_empty_download);
        TextView navDownload = findViewById(R.id.nav_download);

        adapter = new BookshelfAdapter(this);
        rvBooks.setLayoutManager(new LinearLayoutManager(this));
        rvBooks.setAdapter(adapter);

        btnEmptyImport.setOnClickListener(v -> launchFilePicker());
        btnEmptyDownload.setOnClickListener(v -> openDownload());
        navDownload.setOnClickListener(v -> openDownload());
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

    private boolean onToolbarMenuClick(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.menu_import) {
            launchFilePicker();
            return true;
        } else if (id == R.id.menu_download) {
            openDownload();
            return true;
        } else if (id == R.id.menu_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        } else if (id == R.id.menu_about) {
            startActivity(new Intent(this, AboutActivity.class));
            return true;
        }
        return false;
    }

    private void openDownload() {
        startActivity(new Intent(this, DownloadActivity.class));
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
                if (u != null) {
                    uris.add(u);
                }
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        return uris;
    }

    private void importUris(List<Uri> uris) {
        Toast.makeText(this, "正在导入 " + uris.size() + " 个文件…", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            int okCount = 0;
            int dupCount = 0;
            int failCount = 0;
            Map<String, Integer> failReasons = new LinkedHashMap<>();
            for (Uri uri : uris) {
                BookImporter.ImportResult res = BookImporter.importUri(getApplicationContext(), uri);
                if (res.ok) {
                    okCount++;
                } else if (res.duplicate) {
                    dupCount++;
                } else {
                    failCount++;
                    String reason = (res.error == null || res.error.trim().isEmpty())
                            ? "未知错误" : res.error.trim();
                    Integer prev = failReasons.get(reason);
                    failReasons.put(reason, prev == null ? 1 : prev + 1);
                }
            }
            final int fOk = okCount;
            final int fDup = dupCount;
            final int fFail = failCount;
            final String failSummary = formatImportFailureSummary(failReasons);
            runOnUiThread(() -> {
                if (!isFinishing()) {
                    refreshBooks();
                    StringBuilder msg = new StringBuilder();
                    if (fOk > 0) msg.append("导入成功 ").append(fOk).append(" 本");
                    if (fDup > 0) {
                        if (msg.length() > 0) msg.append("，");
                        msg.append("已存在 ").append(fDup).append(" 本");
                    }
                    if (fFail > 0) {
                        if (msg.length() > 0) msg.append("，");
                        msg.append("失败 ").append(fFail).append(" 本");
                        if (!failSummary.isEmpty()) {
                            msg.append("（").append(failSummary).append("）");
                        }
                    }
                    Toast.makeText(this, msg.length() > 0 ? msg.toString() : "未导入文件", Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    public static String formatImportFailureSummary(Map<String, Integer> failReasons) {
        if (failReasons == null || failReasons.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, Integer> entry : failReasons.entrySet()) {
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
        executor.execute(() -> {
            List<BookRecord> list = db.listBooks();
            runOnUiThread(() -> {
                if (isFinishing()) return;
                adapter.submitList(list);
                if (list.isEmpty()) {
                    emptyState.setVisibility(View.VISIBLE);
                    rvBooks.setVisibility(View.GONE);
                } else {
                    emptyState.setVisibility(View.GONE);
                    rvBooks.setVisibility(View.VISIBLE);
                }
            });
        });
    }

    @Override
    public void onBookClick(BookRecord book) {
        // Always route via BookRouter using format/extension (never assumes txt).
        BookRouter.open(this, book);
    }

    @Override
    public void onBookMoreClick(BookRecord book, View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, R.string.menu_open);
        popup.getMenu().add(0, 2, 1, R.string.menu_rename);
        popup.getMenu().add(0, 3, 2, R.string.menu_delete);
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                BookRouter.open(this, book);
                return true;
            } else if (item.getItemId() == 2) {
                showRenameDialog(book);
                return true;
            } else if (item.getItemId() == 3) {
                showDeleteDialog(book);
                return true;
            }
            return false;
        });
        popup.show();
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
            // Keeping the same name for the same book is allowed.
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
                            dialog.dismiss();
                            refreshBooks();
                        });
                    });
                });
            });
        }));
        dialog.show();
    }

    private void showDeleteDialog(BookRecord book) {
        new AlertDialog.Builder(this)
                .setTitle("删除书籍")
                .setMessage("确定从书架和私有缓存中删除《" + book.title + "》？")
                .setPositiveButton("删除", (d, w) -> executor.execute(() -> {
                    db.deleteBook(book.id);
                    BookImporter.deleteBookFiles(book);
                    runOnUiThread(this::refreshBooks);
                }))
                .setNegativeButton("取消", null)
                .show();
    }
}
