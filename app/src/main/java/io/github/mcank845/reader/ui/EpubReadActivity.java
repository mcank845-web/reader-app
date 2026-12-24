package io.github.mcank845.reader.ui;

import android.content.res.Configuration;
import android.os.Bundle;
import android.text.Spanned;
import android.util.TypedValue;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.epubkit.ChapterRef;
import io.github.mcank845.epubkit.EpubBook;
import io.github.mcank845.epubkit.EpubKit;
import io.github.mcank845.epubkit.EpubKitException;
import io.github.mcank845.epubkit.Page;
import io.github.mcank845.epubkit.PageParams;
import io.github.mcank845.epubkit.TocNode;
import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.util.BookImporter;
import io.github.mcank845.reader.util.BookRouter;
import io.github.mcank845.reader.util.EpubChapterRenderer;
import io.github.mcank845.reader.util.SwipeTapHelper;
import io.github.mcank845.reader.util.SystemBarsHelper;

public class EpubReadActivity extends AppCompatActivity {
    private static final class FlatTocItem {
        final String displayTitle;
        final int chapterIndex;
        final String anchor;

        FlatTocItem(String displayTitle, int chapterIndex, String anchor) {
            this.displayTitle = displayTitle;
            this.chapterIndex = chapterIndex;
            this.anchor = anchor;
        }
    }

    private FrameLayout root;
    private TextView tvHeader;
    private TextView tvContent;
    private TextView tvFooterLeft;
    private TextView tvFooterRight;
    private ProgressBar progressBar;
    private MaterialToolbar toolbar;
    private LinearLayout bottomBar;

    private BookDatabaseHelper db;
    private BookRecord bookRecord;
    private EpubBook epubBook;
    private int chapterCount = 0;
    private int currentChapter = 0;
    private int currentPage = 0;
    private int pendingOffset = 0;
    private String pendingAnchor = null;
    private boolean overlaysVisible = false;

    private EpubChapterRenderer.RenderedChapter rendered;
    private List<Page> pages = Collections.emptyList();
    private List<FlatTocItem> flatToc = Collections.emptyList();

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean isNightPaper = AppPrefs.READER_NIGHT.equals(AppPrefs.getReaderTheme(this));
        SystemBarsHelper.enableEdgeToEdge(this, isNightPaper, isNightPaper);
        setContentView(R.layout.activity_text_reader);

        db = BookDatabaseHelper.getInstance(this);
        long bookId = getIntent().getLongExtra(BookRouter.EXTRA_BOOK_ID, -1);
        bookRecord = db.getById(bookId);
        if (bookRecord == null) {
            Toast.makeText(this, "未找到书籍记录", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        root = findViewById(R.id.reader_root);
        tvHeader = findViewById(R.id.tv_chapter_header);
        tvContent = findViewById(R.id.tv_page_content);
        tvFooterLeft = findViewById(R.id.tv_page_footer_left);
        tvFooterRight = findViewById(R.id.tv_page_footer_right);
        progressBar = findViewById(R.id.progress_bar);
        toolbar = findViewById(R.id.reader_toolbar);
        bottomBar = findViewById(R.id.reader_bottom_bar);
        SystemBarsHelper.applyReaderInsets(
                root, findViewById(R.id.reader_content_wrapper), toolbar, bottomBar);

        toolbar.setTitle(bookRecord.title);
        toolbar.setNavigationOnClickListener(v -> finish());

        SwipeTapHelper.attachAll(
                findViewById(R.id.tap_prev),
                findViewById(R.id.tap_center),
                findViewById(R.id.tap_next),
                new SwipeTapHelper.Callbacks() {
                    @Override
                    public void onTapPrev() {
                        onTapPrevZone();
                    }

                    @Override
                    public void onTapCenter() {
                        toggleOverlays();
                    }

                    @Override
                    public void onTapNext() {
                        onTapNextZone();
                    }

                    @Override
                    public void onSwipeNextPage() {
                        turnNextPage();
                    }

                    @Override
                    public void onSwipePrevPage() {
                        turnPrevPage();
                    }
                });
        findViewById(R.id.btn_prev_chapter).setOnClickListener(v -> loadChapter(currentChapter - 1, 0, null));
        findViewById(R.id.btn_next_chapter).setOnClickListener(v -> loadChapter(currentChapter + 1, 0, null));
        findViewById(R.id.btn_prev_page).setOnClickListener(v -> turnPrevPage());
        findViewById(R.id.btn_next_page).setOnClickListener(v -> turnNextPage());
        findViewById(R.id.btn_toc).setOnClickListener(v -> showTocDialog());
        findViewById(R.id.btn_style).setOnClickListener(v -> ReaderStyleDialog.show(this, () -> {
            applyStyle();
            if (rendered != null) {
                paginateRendered(currentOffset(), null);
            }
        }));

        currentChapter = bookRecord.progressChapter;
        pendingOffset = bookRecord.progressOffset;

        applyStyle();
        tvContent.post(this::openEpub);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        final int savedOffset = currentOffset();
        tvContent.post(() -> {
            if (epubBook != null) {
                // Re-render so inline images rescale to the new content width.
                loadChapter(currentChapter, savedOffset, null);
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveProgress();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        final EpubBook toClose = epubBook;
        epubBook = null;
        if (toClose != null) {
            executor.execute(toClose::close);
        }
        executor.shutdown();
    }

    private void applyStyle() {
        int bg = AppPrefs.resolveReaderBg(this);
        int fg = AppPrefs.resolveReaderFg(this);
        float sizeSp = AppPrefs.getFontSizeSp(this);
        float spacing = AppPrefs.getLineSpacing(this);

        root.setBackgroundColor(bg);
        tvHeader.setTextColor(fg);
        tvContent.setTextColor(fg);
        tvFooterLeft.setTextColor(fg);
        tvFooterRight.setTextColor(fg);
        tvContent.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tvContent.setLineSpacing(0f, spacing);
        tvContent.setTypeface(AppPrefs.resolveTypeface(this));
        updateSystemBarIcons();
    }

    private void updateSystemBarIcons() {
        boolean isNightPaper = AppPrefs.READER_NIGHT.equals(AppPrefs.getReaderTheme(this));
        SystemBarsHelper.setSystemBarAppearance(this, overlaysVisible || isNightPaper, overlaysVisible || isNightPaper);
    }

    private void openEpub() {
        progressBar.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                EpubBook opened = EpubKit.open(new File(bookRecord.filePath));
                int count = opened.getChapterCount();
                List<FlatTocItem> tocItems = new ArrayList<>();
                flattenToc(opened.getToc(), 0, tocItems);
                if (tocItems.isEmpty()) {
                    for (int i = 0; i < count; i++) {
                        ChapterRef ch = opened.getChapter(i);
                        tocItems.add(new FlatTocItem(ch.getTitle(), i, null));
                    }
                }
                int startCh = Math.max(0, Math.min(currentChapter, Math.max(0, count - 1)));
                runOnUiThread(() -> {
                    if (isFinishing()) {
                        executor.execute(opened::close);
                        return;
                    }
                    epubBook = opened;
                    chapterCount = count;
                    flatToc = tocItems;
                    tvFooterLeft.setText("EPUB");
                    if (count == 0) {
                        progressBar.setVisibility(View.GONE);
                        Toast.makeText(this, "该 EPUB 没有可读章节", Toast.LENGTH_LONG).show();
                        return;
                    }
                    loadChapter(startCh, pendingOffset, pendingAnchor);
                });
            } catch (EpubKitException e) {
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    Toast.makeText(this, BookImporter.mapEpubError(e.code), Toast.LENGTH_LONG).show();
                    finish();
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    Toast.makeText(this, "打开 EPUB 失败", Toast.LENGTH_LONG).show();
                    finish();
                });
            }
        });
    }

    private void loadChapter(int chapterIndex, int targetOffset, String targetAnchor) {
        if (epubBook == null || chapterCount == 0) return;
        if (chapterIndex < 0) {
            Toast.makeText(this, "已经是第一章", Toast.LENGTH_SHORT).show();
            return;
        }
        if (chapterIndex >= chapterCount) {
            Toast.makeText(this, "已经是最后一章", Toast.LENGTH_SHORT).show();
            return;
        }
        int w = tvContent.getWidth();
        int h = tvContent.getHeight();
        if (w <= 0 || h <= 0) {
            tvContent.post(() -> loadChapter(chapterIndex, targetOffset, targetAnchor));
            return;
        }

        progressBar.setVisibility(View.VISIBLE);
        final EpubBook book = epubBook;
        final float fontPx = tvContent.getTextSize();
        final float lineSpacing = AppPrefs.getLineSpacing(this);
        final android.graphics.Typeface tf = AppPrefs.resolveTypeface(this);
        final boolean gotoEnd = (targetOffset < 0);

        executor.execute(() -> {
            try {
                // Uses app-layer renderer built on epubkit getChapterHtml/getResource
                // to fix BitmapDrawable(Resources, Bitmap) and content-width image scaling.
                EpubChapterRenderer.RenderedChapter rc =
                        EpubChapterRenderer.render(book, chapterIndex, getResources(), w, h);

                PageParams params = new PageParams.Builder()
                        .widthPx(w)
                        .heightPx(h)
                        .fontSizePx(fontPx)
                        .lineSpacingMultiplier(lineSpacing)
                        .typeface(tf)
                        .build();
                List<Page> computedPages = book.paginate(rc.text, params);
                ChapterRef ref = book.getChapter(chapterIndex);

                int resolvedOffset;
                if (gotoEnd) {
                    resolvedOffset = Math.max(0, rc.text.length() - 1);
                } else if (targetAnchor != null && !targetAnchor.isEmpty()) {
                    resolvedOffset = rc.findAnchorOffset(targetAnchor);
                } else {
                    resolvedOffset = Math.max(0, targetOffset);
                }
                int targetPage = findPageForOffset(computedPages, resolvedOffset);

                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    currentChapter = chapterIndex;
                    rendered = rc;
                    pages = computedPages;
                    currentPage = targetPage;
                    tvHeader.setText(ref.getTitle());
                    renderCurrentPage();
                    saveProgress();
                });
            } catch (EpubKitException e) {
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    Toast.makeText(this, BookImporter.mapEpubError(e.code), Toast.LENGTH_LONG).show();
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    Toast.makeText(this, "章节加载失败", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void paginateRendered(int targetOffset, String targetAnchor) {
        if (epubBook == null || rendered == null) return;
        int w = tvContent.getWidth();
        int h = tvContent.getHeight();
        if (w <= 0 || h <= 0) {
            tvContent.post(() -> paginateRendered(targetOffset, targetAnchor));
            return;
        }
        final EpubBook book = epubBook;
        final Spanned text = rendered.text;
        final float fontPx = tvContent.getTextSize();
        final float lineSpacing = AppPrefs.getLineSpacing(this);
        final android.graphics.Typeface tf = AppPrefs.resolveTypeface(this);
        executor.execute(() -> {
            try {
                PageParams params = new PageParams.Builder()
                        .widthPx(w)
                        .heightPx(h)
                        .fontSizePx(fontPx)
                        .lineSpacingMultiplier(lineSpacing)
                        .typeface(tf)
                        .build();
                List<Page> computedPages = book.paginate(text, params);
                int resolved = (targetAnchor != null && !targetAnchor.isEmpty())
                        ? rendered.findAnchorOffset(targetAnchor) : targetOffset;
                int targetPage = findPageForOffset(computedPages, resolved);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    pages = computedPages;
                    currentPage = targetPage;
                    renderCurrentPage();
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(this, "重新分页失败", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void renderCurrentPage() {
        if (rendered == null || pages.isEmpty()) return;
        currentPage = Math.max(0, Math.min(currentPage, pages.size() - 1));
        Page page = pages.get(currentPage);
        int s = Math.max(0, Math.min(page.getStart(), rendered.text.length()));
        int e = Math.max(s, Math.min(page.getEnd(), rendered.text.length()));
        tvContent.setText(rendered.text.subSequence(s, e));
        tvFooterRight.setText((currentPage + 1) + "/" + pages.size() + " · "
                + (currentChapter + 1) + "/" + chapterCount + "章");
    }

    private void onTapNextZone() {
        if (overlaysVisible) {
            toggleOverlays();
            return;
        }
        turnNextPage();
    }

    private void onTapPrevZone() {
        if (overlaysVisible) {
            toggleOverlays();
            return;
        }
        turnPrevPage();
    }

    private void turnNextPage() {
        if (pages.isEmpty()) return;
        if (currentPage + 1 < pages.size()) {
            currentPage++;
            renderCurrentPage();
            saveProgress();
        } else {
            loadChapter(currentChapter + 1, 0, null);
        }
    }

    private void turnPrevPage() {
        if (pages.isEmpty()) return;
        if (currentPage > 0) {
            currentPage--;
            renderCurrentPage();
            saveProgress();
        } else if (currentChapter > 0) {
            loadChapter(currentChapter - 1, -1, null);
        } else {
            Toast.makeText(this, "已经是第一页", Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleOverlays() {
        overlaysVisible = !overlaysVisible;
        int vis = overlaysVisible ? View.VISIBLE : View.GONE;
        toolbar.setVisibility(vis);
        bottomBar.setVisibility(vis);
        updateSystemBarIcons();
    }

    private void showTocDialog() {
        if (flatToc.isEmpty()) {
            Toast.makeText(this, "本书无目录", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[flatToc.size()];
        int checked = -1;
        for (int i = 0; i < flatToc.size(); i++) {
            FlatTocItem item = flatToc.get(i);
            labels[i] = item.displayTitle;
            if (checked < 0 && item.chapterIndex == currentChapter) {
                checked = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("目录")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    d.dismiss();
                    if (overlaysVisible) toggleOverlays();
                    FlatTocItem item = flatToc.get(which);
                    if (item.chapterIndex < 0 || item.chapterIndex >= chapterCount) {
                        Toast.makeText(this, "该目录项无对应正文", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (item.chapterIndex == currentChapter && rendered != null) {
                        paginateRendered(0, item.anchor);
                    } else {
                        loadChapter(item.chapterIndex, 0, item.anchor);
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private int currentOffset() {
        if (pages.isEmpty() || currentPage < 0 || currentPage >= pages.size()) {
            return pendingOffset;
        }
        return pages.get(currentPage).getStart();
    }

    private void saveProgress() {
        if (bookRecord == null || chapterCount == 0) return;
        String label = tvHeader.getText() == null ? "" : tvHeader.getText().toString();
        if (label.isEmpty()) {
            label = "第 " + (currentChapter + 1) + "/" + chapterCount + " 章";
        }
        db.updateProgress(bookRecord.id, currentChapter, currentOffset(), label);
    }

    private static void flattenToc(List<TocNode> nodes, int depth, List<FlatTocItem> out) {
        if (nodes == null) return;
        StringBuilder indent = new StringBuilder();
        for (int i = 0; i < depth; i++) {
            indent.append("    ");
        }
        for (TocNode node : nodes) {
            String title = node.getTitle() == null ? "" : node.getTitle().trim();
            if (depth > 0) {
                title = indent + "└ " + title;
            }
            out.add(new FlatTocItem(title, node.getChapterIndex(), node.getAnchor()));
            if (node.getChildren() != null && !node.getChildren().isEmpty()) {
                flattenToc(node.getChildren(), depth + 1, out);
            }
        }
    }

    private static int findPageForOffset(List<Page> pageList, int offset) {
        if (pageList == null || pageList.isEmpty()) return 0;
        for (int i = 0; i < pageList.size(); i++) {
            Page p = pageList.get(i);
            if (offset >= p.getStart() && offset < p.getEnd()) {
                return i;
            }
        }
        return offset <= 0 ? 0 : pageList.size() - 1;
    }
}
