package io.github.mcank845.reader.ui;

import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.text.Spanned;
import android.util.TypedValue;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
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
import io.github.mcank845.reader.data.ReadingPositionStore;
import io.github.mcank845.reader.data.ReadingStatsTracker;
import io.github.mcank845.reader.util.BookImporter;
import io.github.mcank845.reader.util.BookRouter;
import io.github.mcank845.reader.util.EpubChapterRenderer;
import io.github.mcank845.reader.util.ReaderBackgroundController;
import io.github.mcank845.reader.util.ReaderPageTransition;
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
    private ReaderTtsController ttsController;
    private int pendingTtsFeedChapter = -1;
    private String searchHighlightKeyword = null;
    private int searchHighlightChapter = -1;
    private int searchHighlightOffset = -1;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private boolean pendingExportMarkdown = true;
    private ReaderBackgroundController backgroundController;
    private ReaderStyleDialog styleDialog;
    private ReaderPageTransition pageTransition;
    private int lastRenderedChapter = -1;
    private int lastRenderedStart = -1;
    private boolean hasRenderedPage = false;

    private final ActivityResultLauncher<String[]> bgPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) importCustomBackground(uri);
            });

    private final androidx.activity.result.ActivityResultLauncher<String> notesExportLauncher =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/*"), uri -> {
                if (uri == null || bookRecord == null) return;
                final boolean md = pendingExportMarkdown;
                executor.execute(() -> {
                    try {
                        java.util.List<io.github.mcank845.reader.data.BookNoteRecord> notes = db.listNotes(bookRecord.id);
                        java.util.List<io.github.mcank845.reader.data.BookBookmarkRecord> bms = db.listBookmarks(bookRecord.id);
                        String content = md
                                ? io.github.mcank845.reader.util.NotesExportHelper.formatMarkdown(bookRecord, notes, bms)
                                : io.github.mcank845.reader.util.NotesExportHelper.formatPlainText(bookRecord, notes, bms);
                        io.github.mcank845.reader.util.NotesExportHelper.writeToUri(getApplicationContext(), uri, content);
                        runOnUiThread(() -> Toast.makeText(this, "笔记导出成功", Toast.LENGTH_SHORT).show());
                    } catch (Throwable t) {
                        runOnUiThread(() -> Toast.makeText(this, "导出失败", Toast.LENGTH_SHORT).show());
                    }
                });
            });

    private EpubChapterRenderer.RenderedChapter rendered;
    private List<Page> pages = Collections.emptyList();
    private List<TocNode> rawToc = Collections.emptyList();
    private java.util.Map<String, String> spanVolumeTitles = Collections.emptyMap();
    private List<FlatTocItem> flatToc = Collections.emptyList();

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
        pageTransition = new ReaderPageTransition(tvContent, findViewById(R.id.tv_page_ghost));
        tvFooterLeft = findViewById(R.id.tv_page_footer_left);
        tvFooterRight = findViewById(R.id.tv_page_footer_right);
        progressBar = findViewById(R.id.progress_bar);
        toolbar = findViewById(R.id.reader_toolbar);
        bottomBar = findViewById(R.id.reader_bottom_bar);
        backgroundController = new ReaderBackgroundController(
                this,
                (ImageView) findViewById(R.id.iv_reader_bg),
                findViewById(R.id.view_reader_bg_mask));
        SystemBarsHelper.applyReaderInsets(
                root, findViewById(R.id.reader_content_wrapper), toolbar, bottomBar);

        toolbar.setTitle(bookRecord.title);
        toolbar.setNavigationOnClickListener(v -> finish());

        ReaderTextSelectionHelper.attach(this, tvContent, new ReaderTextSelectionHelper.Callbacks() {
            @Override public BookRecord getBook() { return bookRecord; }
            @Override public int getCurrentChapter() { return currentChapter; }
            @Override public String getCurrentChapterTitle() {
                return tvHeader.getText() == null ? "" : tvHeader.getText().toString();
            }
            @Override public int getCurrentPageStart() {
                return pages.isEmpty() ? 0 : pages.get(Math.max(0, Math.min(currentPage, pages.size() - 1))).getStart();
            }
            @Override public CharSequence getCurrentChapterText() {
                return rendered != null ? rendered.text : "";
            }
            @Override public void onReadAloudSelection(int absStart, int absEnd, String selected) {
                if (bookRecord == null || rendered == null) return;
                String chTitle = tvHeader.getText() == null ? "" : tvHeader.getText().toString();
                ReaderTtsController.startFromSelection(EpubReadActivity.this, bookRecord.id, bookRecord.title,
                        currentChapter, chTitle, rendered.text, absStart, absEnd);
            }
            @Override public void onTapPrev() { onTapPrevZone(); }
            @Override public void onTapCenter() { toggleOverlays(); }
            @Override public void onTapNext() { onTapNextZone(); }
            @Override public void onSwipeNextPage() { turnNextPage(); }
            @Override public void onSwipePrevPage() { turnPrevPage(); }
            @Override public void onNotesOrBookmarksChanged() { renderCurrentPage(); }
        });
        findViewById(R.id.btn_prev_chapter).setOnClickListener(v -> loadChapter(currentChapter - 1, 0, null));
        findViewById(R.id.btn_next_chapter).setOnClickListener(v -> loadChapter(currentChapter + 1, 0, null));
        findViewById(R.id.btn_prev_page).setOnClickListener(v -> turnPrevPage());
        findViewById(R.id.btn_next_page).setOnClickListener(v -> turnNextPage());
        findViewById(R.id.btn_toc).setOnClickListener(v -> showTocDialog());
        findViewById(R.id.btn_style).setOnClickListener(v ->
                styleDialog = ReaderStyleDialog.show(this, new ReaderStyleDialog.Host() {
                    @Override
                    public void onPickBackgroundImageRequested() {
                        bgPickerLauncher.launch(new String[]{"image/*"});
                    }

                    @Override
                    public void onBackgroundLiveChanged() {
                        if (backgroundController != null) backgroundController.refresh();
                    }
                }, () -> {
                    applyStyle();
                    if (rendered != null) {
                        paginateRendered(currentOffset(), null);
                    }
                }));
        ttsController = new ReaderTtsController(this, new ReaderTtsController.Host() {
            @Override public long getTtsBookId() { return bookRecord != null ? bookRecord.id : -1L; }
            @Override public int getTtsCurrentChapter() { return currentChapter; }
            @Override public int getTtsPageCount() { return pages.size(); }
            @Override public int getTtsCurrentPage() { return currentPage; }
            @Override public int getTtsPageStart(int pageIndex) { return pages.get(pageIndex).getStart(); }
            @Override public int getTtsPageEnd(int pageIndex) { return pages.get(pageIndex).getEnd(); }
            @Override public void jumpToTtsPage(int pageIndex) {
                currentPage = pageIndex;
                renderCurrentPage();
                saveProgress();
                trackPageTurn();
            }
            @Override public void renderPageForTts() { renderCurrentPage(); }
            @Override public void startTtsFromCurrentPage() {
                if (bookRecord == null || rendered == null) return;
                String chTitle = tvHeader.getText() == null ? "" : tvHeader.getText().toString();
                ReaderTtsController.startFromChapter(EpubReadActivity.this, bookRecord.id, bookRecord.title,
                        currentChapter, chTitle, rendered.text, currentOffset());
            }
            @Override public void requestNextChapterForTts(int nextChapterIndex) {
                if (nextChapterIndex >= chapterCount) {
                    io.github.mcank845.reader.service.TtsPlaybackService.stop(EpubReadActivity.this);
                    return;
                }
                pendingTtsFeedChapter = nextChapterIndex;
                loadChapter(nextChapterIndex, 0, null);
            }
        });
        findViewById(R.id.btn_tts).setOnClickListener(v -> {
            if (overlaysVisible) toggleOverlays();
            ttsController.triggerStart();
        });
        findViewById(R.id.btn_reader_search).setOnClickListener(v -> {
            if (overlaysVisible) toggleOverlays();
            showInBookSearch();
        });
        findViewById(R.id.btn_reader_notes).setOnClickListener(v -> {
            if (overlaysVisible) toggleOverlays();
            showNotesMenu();
        });
        ttsController.attach();

        ReadingPositionStore.Position initialPos = ReadingPositionStore.resolveInitial(this, bookRecord);
        currentChapter = initialPos.chapter;
        pendingOffset = initialPos.offset;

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
                loadChapter(currentChapter, savedOffset, null, false);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        ReadingStatsTracker.getInstance().onReaderResumed(this, bookRecord != null ? bookRecord.id : -1L);
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveProgress();
        ReadingStatsTracker.getInstance().onReaderPaused(this, bookRecord != null ? bookRecord.id : -1L);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (pageTransition != null) pageTransition.cancel();
        if (backgroundController != null) backgroundController.release();
        if (ttsController != null) ttsController.detach();
        final EpubBook toClose = epubBook;
        epubBook = null;
        if (toClose != null) {
            executor.execute(toClose::close);
        }
        executor.shutdown();
    }

    private void importCustomBackground(Uri uri) {
        Toast.makeText(this, "正在处理背景图片…", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                ReaderBackgroundController.importFromUri(getApplicationContext(), uri);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    applyStyle();
                    if (styleDialog != null) styleDialog.refreshBackgroundStatus();
                    Toast.makeText(this, "已设置自定义背景", Toast.LENGTH_SHORT).show();
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    String msg = t.getMessage() == null ? "未知错误" : t.getMessage();
                    Toast.makeText(this, "设置背景失败：" + msg, Toast.LENGTH_LONG).show();
                    if (styleDialog != null) styleDialog.refreshBackgroundStatus();
                });
            }
        });
    }

    private void applyStyle() {
        if (pageTransition != null) pageTransition.cancel();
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
        if (backgroundController != null) backgroundController.refresh();
        updateSystemBarIcons();
    }

    private void updateSystemBarIcons() {
        boolean isNightPaper = AppPrefs.READER_NIGHT.equals(AppPrefs.getReaderTheme(this));
        // Floating dark overlay pills sit inside the insets, so status/nav icons always match the paper theme.
        SystemBarsHelper.setSystemBarAppearance(this, isNightPaper, isNightPaper);
    }

    private void openEpub() {
        progressBar.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                File epubFile = new File(bookRecord.filePath);
                EpubBook opened = EpubKit.open(epubFile);
                int count = opened.getChapterCount();
                List<TocNode> tocTree = opened.getToc();
                java.util.Map<String, String> spanVols =
                        io.github.mcank845.reader.util.EpubTocVolumeHelper.readEpub3SpanVolumeTitles(epubFile);
                List<FlatTocItem> tocItems = new ArrayList<>();
                flattenToc(tocTree, 0, tocItems);
                if (tocItems.isEmpty()) {
                    for (int i = 0; i < count; i++) {
                        ChapterRef ch = opened.getChapter(i);
                        tocItems.add(new FlatTocItem(ch.getTitle(), i, null));
                    }
                }
                int startCh = Math.max(0, Math.min(currentChapter, Math.max(0, count - 1)));
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        try {
                            executor.execute(opened::close);
                        } catch (Throwable ignored) {
                            new Thread(opened::close, "epub-close").start();
                        }
                        return;
                    }
                    epubBook = opened;
                    chapterCount = count;
                    rawToc = tocTree == null ? Collections.emptyList() : tocTree;
                    spanVolumeTitles = spanVols;
                    flatToc = tocItems;
                    tvFooterLeft.setText("EPUB");
                    if (count == 0) {
                        progressBar.setVisibility(View.GONE);
                        Toast.makeText(this, "该 EPUB 没有可读章节", Toast.LENGTH_LONG).show();
                        return;
                    }
                    loadChapter(startCh, pendingOffset, pendingAnchor, false);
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
        loadChapter(chapterIndex, targetOffset, targetAnchor, true);
    }

    private void loadChapter(int chapterIndex, int targetOffset, String targetAnchor, boolean countPageTurn) {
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
            tvContent.post(() -> loadChapter(chapterIndex, targetOffset, targetAnchor, countPageTurn));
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
                    renderCurrentPage(countPageTurn);
                    saveProgressAtOffset(resolvedOffset);
                    if (countPageTurn) {
                        trackPageTurn();
                    }
                    if (pendingTtsFeedChapter == chapterIndex && bookRecord != null) {
                        pendingTtsFeedChapter = -1;
                        io.github.mcank845.reader.service.TtsPlaybackService.feedNextChapter(
                                bookRecord.id, chapterIndex, ref.getTitle(),
                                io.github.mcank845.reader.util.TtsSplitter.split(rc.text));
                    }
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
        paginateRendered(targetOffset, targetAnchor, false);
    }

    private void paginateRendered(int targetOffset, String targetAnchor, boolean countPageTurn) {
        if (epubBook == null || rendered == null) return;
        int w = tvContent.getWidth();
        int h = tvContent.getHeight();
        if (w <= 0 || h <= 0) {
            tvContent.post(() -> paginateRendered(targetOffset, targetAnchor, countPageTurn));
            return;
        }
        final EpubBook book = epubBook;
        final Spanned text = rendered.text;
        final float fontPx = tvContent.getTextSize();
        final float lineSpacing = AppPrefs.getLineSpacing(this);
        final android.graphics.Typeface tf = AppPrefs.resolveTypeface(this);
        final boolean hadRenderedPage = hasRenderedPage;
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
                int resolvedRaw = (targetAnchor != null && !targetAnchor.isEmpty())
                        ? rendered.findAnchorOffset(targetAnchor) : targetOffset;
                final int resolved = Math.max(0, Math.min(resolvedRaw, text.length()));
                int targetPage = findPageForOffset(computedPages, resolved);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    int oldPage = currentPage;
                    pages = computedPages;
                    currentPage = targetPage;
                    renderCurrentPage(countPageTurn);
                    if (countPageTurn && targetPage != oldPage) {
                        trackPageTurn();
                    }
                    // Style/line-spacing/background/theme repagination: keep exact anchor.
                    if (hadRenderedPage) {
                        saveProgressAtOffset(resolved);
                    }
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(this, "重新分页失败", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void renderCurrentPage() {
        renderCurrentPage(true);
    }

    private void renderCurrentPage(boolean allowAnimation) {
        if (rendered == null || pages.isEmpty()) return;
        currentPage = Math.max(0, Math.min(currentPage, pages.size() - 1));
        Page page = pages.get(currentPage);
        int s = Math.max(0, Math.min(page.getStart(), rendered.text.length()));
        int e = Math.max(s, Math.min(page.getEnd(), rendered.text.length()));
        CharSequence pageText = rendered.text.subSequence(s, e);
        if (bookRecord != null) {
            pageText = ReaderTextSelectionHelper.decoratePageText(
                    this, bookRecord.id, currentChapter, pageText, s, e);
        }
        if (searchHighlightKeyword != null && searchHighlightChapter == currentChapter
                && searchHighlightOffset >= s && searchHighlightOffset < e) {
            int rel = searchHighlightOffset - s;
            int endRel = Math.min(pageText.length(), rel + searchHighlightKeyword.length());
            android.text.SpannableStringBuilder ss = new android.text.SpannableStringBuilder(pageText);
            ss.setSpan(new android.text.style.BackgroundColorSpan(0x88FFB74D), rel, endRel,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            pageText = ss;
        }
        if (ttsController != null) {
            pageText = ttsController.applyHighlight(pageText, s, e);
        }

        boolean animate = allowAnimation
                && AppPrefs.isPageTurnAnimationEnabled(this)
                && hasRenderedPage;
        int direction = ReaderPageTransition.DIRECTION_NEXT;
        if (animate) {
            if (currentChapter == lastRenderedChapter) {
                if (s == lastRenderedStart) {
                    animate = false;
                } else {
                    direction = s > lastRenderedStart
                            ? ReaderPageTransition.DIRECTION_NEXT
                            : ReaderPageTransition.DIRECTION_PREV;
                }
            } else {
                direction = currentChapter > lastRenderedChapter
                        ? ReaderPageTransition.DIRECTION_NEXT
                        : ReaderPageTransition.DIRECTION_PREV;
            }
        }
        final CharSequence displayText = pageText;
        Runnable commit = () -> {
            tvContent.setText(displayText, TextView.BufferType.SPANNABLE);
            tvContent.scrollTo(0, 0);
        };
        if (animate && pageTransition != null) {
            pageTransition.animate(direction, commit);
        } else {
            if (pageTransition != null) pageTransition.cancel();
            commit.run();
        }
        lastRenderedChapter = currentChapter;
        lastRenderedStart = s;
        hasRenderedPage = true;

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
            trackPageTurn();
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
            trackPageTurn();
        } else if (currentChapter > 0) {
            loadChapter(currentChapter - 1, -1, null);
        } else {
            Toast.makeText(this, "已经是第一页", Toast.LENGTH_SHORT).show();
        }
    }

    /** Records a real page turn (+ the characters on the page landed on) for reading stats. */
    private void trackPageTurn() {
        if (bookRecord == null) return;
        ReadingStatsTracker tracker = ReadingStatsTracker.getInstance();
        tracker.onPageTurn(bookRecord.id);
        if (!pages.isEmpty() && currentPage >= 0 && currentPage < pages.size()) {
            Page p = pages.get(currentPage);
            tracker.onCharsRead(bookRecord.id, Math.max(0, p.getEnd() - p.getStart()));
        }
    }

    private void toggleOverlays() {
        overlaysVisible = !overlaysVisible;
        int vis = overlaysVisible ? View.VISIBLE : View.GONE;
        toolbar.setVisibility(vis);
        bottomBar.setVisibility(vis);
        updateSystemBarIcons();
    }

    private void showNotesMenu() {
        NotesBookmarksDialog.showMenu(this, new NotesBookmarksDialog.Host() {
            @Override public BookRecord getBook() { return bookRecord; }
            @Override public int getCurrentChapter() { return currentChapter; }
            @Override public String getCurrentChapterTitle() {
                return tvHeader.getText() == null ? "" : tvHeader.getText().toString();
            }
            @Override public int getCurrentPageStart() {
                return pages.isEmpty() ? 0 : pages.get(Math.max(0, Math.min(currentPage, pages.size() - 1))).getStart();
            }
            @Override public int getCurrentPageEnd() {
                return pages.isEmpty() ? 0 : pages.get(Math.max(0, Math.min(currentPage, pages.size() - 1))).getEnd();
            }
            @Override public CharSequence getCurrentPageText() { return tvContent.getText(); }
            @Override public void jumpToPosition(int chapterIndex, int offset) {
                if (chapterIndex == currentChapter && rendered != null) {
                    currentPage = findPageForOffset(pages, offset);
                    renderCurrentPage();
                    saveProgress();
                } else {
                    loadChapter(chapterIndex, offset, null);
                }
            }
            @Override public void onNotesChanged() { renderCurrentPage(); }
            @Override public void requestExportNotes(boolean markdown) {
                if (bookRecord == null) return;
                pendingExportMarkdown = markdown;
                notesExportLauncher.launch(bookRecord.title + "-笔记." + (markdown ? "md" : "txt"));
            }
        });
    }

    private void showInBookSearch() {
        if (epubBook == null || chapterCount <= 0) return;
        final int w = Math.max(200, tvContent.getWidth());
        final int h = Math.max(200, tvContent.getHeight());
        InBookSearchDialog.show(this, new InBookSearchDialog.SearchProvider() {
            @Override public int getChapterCount() { return chapterCount; }
            @Override public String getChapterTitle(int ch) {
                try {
                    String t = epubBook.getChapter(ch).getTitle();
                    return (t == null || t.isEmpty()) ? ("第 " + (ch + 1) + " 章") : t;
                } catch (Throwable t) {
                    return "第 " + (ch + 1) + " 章";
                }
            }
            @Override public String getChapterPlainText(int ch) {
                try {
                    return EpubChapterRenderer.render(epubBook, ch, getResources(), w, h).text.toString();
                } catch (Throwable t) {
                    return "";
                }
            }
        }, (hit, kw) -> {
            searchHighlightKeyword = kw;
            searchHighlightChapter = hit.chapterIndex;
            searchHighlightOffset = hit.offsetInChapter;
            if (hit.chapterIndex == currentChapter && rendered != null) {
                currentPage = findPageForOffset(pages, hit.offsetInChapter);
                renderCurrentPage();
                saveProgress();
            } else {
                loadChapter(hit.chapterIndex, hit.offsetInChapter, null);
            }
        });
    }

    private void showTocDialog() {
        List<TocBottomSheetDialog.Section> sections = buildTocSections();
        if (sections.isEmpty()) {
            Toast.makeText(this, "本书无目录", Toast.LENGTH_SHORT).show();
            return;
        }
        TocBottomSheetDialog.show(this, sections, entry -> {
            if (overlaysVisible) toggleOverlays();
            if (entry.chapterIndex < 0 || entry.chapterIndex >= chapterCount) {
                Toast.makeText(this, "该目录项无对应正文", Toast.LENGTH_SHORT).show();
                return;
            }
            if (entry.chapterIndex == currentChapter && rendered != null) {
                paginateRendered(0, entry.anchor, true);
            } else {
                loadChapter(entry.chapterIndex, 0, entry.anchor);
            }
        });
    }

    private List<TocBottomSheetDialog.Section> buildTocSections() {
        List<TocBottomSheetDialog.Section> sections = new ArrayList<>();
        boolean hasNestedVolumes = false;
        for (TocNode node : rawToc) {
            if (node.getChildren() != null && !node.getChildren().isEmpty()) {
                hasNestedVolumes = true;
                break;
            }
        }
        int seq = 1;
        if (hasNestedVolumes) {
            List<TocBottomSheetDialog.Entry> loose = new ArrayList<>();
            for (TocNode node : rawToc) {
                List<TocNode> children = node.getChildren();
                if (children != null && !children.isEmpty()) {
                    if (!loose.isEmpty()) {
                        sections.add(new TocBottomSheetDialog.Section(null, loose, true));
                        loose = new ArrayList<>();
                    }
                    List<TocBottomSheetDialog.Entry> volEntries = new ArrayList<>();
                    boolean containsCurrent = false;
                    // Flatten deeper descendants inside this collapsible volume.
                    seq = collectTocEntries(children, volEntries, seq);
                    for (TocBottomSheetDialog.Entry e : volEntries) {
                        if (e.isCurrent) {
                            containsCurrent = true;
                            break;
                        }
                    }
                    String volTitle = node.getTitle() == null ? "卷" : node.getTitle().trim();
                    if (!volEntries.isEmpty() && volTitle.equals(volEntries.get(0).title)) {
                        String fixed = spanVolumeTitles.get(volTitle);
                        if (fixed != null && !fixed.isEmpty()) {
                            volTitle = fixed;
                        }
                    }
                    sections.add(new TocBottomSheetDialog.Section(volTitle, volEntries, containsCurrent || sections.isEmpty()));
                } else {
                    String title = node.getTitle() == null ? "" : node.getTitle().trim();
                    loose.add(new TocBottomSheetDialog.Entry(
                            seq++, title, node.getChapterIndex(), node.getAnchor(),
                            node.getChapterIndex() == currentChapter));
                }
            }
            if (!loose.isEmpty()) {
                sections.add(new TocBottomSheetDialog.Section(null, loose, true));
            }
        } else if (!flatToc.isEmpty()) {
            List<TocBottomSheetDialog.Entry> entries = new ArrayList<>(flatToc.size());
            boolean markedCurrent = false;
            for (FlatTocItem item : flatToc) {
                boolean isCur = !markedCurrent && item.chapterIndex == currentChapter;
                if (isCur) markedCurrent = true;
                entries.add(new TocBottomSheetDialog.Entry(
                        seq++, item.displayTitle, item.chapterIndex, item.anchor, isCur));
            }
            sections.add(new TocBottomSheetDialog.Section(null, entries, true));
        }
        return sections;
    }

    private int collectTocEntries(List<TocNode> nodes, List<TocBottomSheetDialog.Entry> out, int seq) {
        if (nodes == null) return seq;
        for (TocNode n : nodes) {
            String title = n.getTitle() == null ? "" : n.getTitle().trim();
            if (n.getChapterIndex() >= 0 || (n.getChildren() == null || n.getChildren().isEmpty())) {
                out.add(new TocBottomSheetDialog.Entry(
                        seq++, title, n.getChapterIndex(), n.getAnchor(),
                        n.getChapterIndex() == currentChapter));
            }
            if (n.getChildren() != null && !n.getChildren().isEmpty()) {
                seq = collectTocEntries(n.getChildren(), out, seq);
            }
        }
        return seq;
    }

    private int currentOffset() {
        if (pages.isEmpty() || currentPage < 0 || currentPage >= pages.size()) {
            return pendingOffset;
        }
        return pages.get(currentPage).getStart();
    }

    private void saveProgress() {
        if (bookRecord == null || chapterCount == 0) return;
        saveProgressAtOffset(currentOffset());
    }

    /** Persists an explicit chapter offset (exact anchor after repagination / chapter load). */
    private void saveProgressAtOffset(int offset) {
        if (bookRecord == null || chapterCount == 0) return;
        String label = tvHeader.getText() == null ? "" : tvHeader.getText().toString();
        if (label.isEmpty()) {
            label = "第 " + (currentChapter + 1) + "/" + chapterCount + " 章";
        }
        int textLen = rendered != null ? rendered.text.length() : 0;
        int safeOff = Math.max(0, Math.min(offset, Math.max(0, textLen)));
        float pct = 0f;
        if (chapterCount > 0) {
            float perChapter = 100f / chapterCount;
            float within = textLen > 0 ? (safeOff / (float) textLen) : 0f;
            pct = currentChapter * perChapter + Math.max(0f, Math.min(1f, within)) * perChapter;
        }
        if (currentChapter >= chapterCount - 1 && !pages.isEmpty()
                && currentPage >= pages.size() - 1) {
            pct = 100f;
        }
        ReadingPositionStore.save(this, bookRecord.id, currentChapter, safeOff, label,
                Math.max(0f, Math.min(100f, pct)));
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
