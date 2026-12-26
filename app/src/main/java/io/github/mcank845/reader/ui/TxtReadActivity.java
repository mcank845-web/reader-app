package io.github.mcank845.reader.ui;

import android.content.res.Configuration;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.data.ReadingPositionStore;
import io.github.mcank845.reader.data.ReadingStatsTracker;
import io.github.mcank845.reader.util.AnchorLocator;
import io.github.mcank845.reader.util.BookRouter;
import io.github.mcank845.reader.util.ReaderBackgroundController;
import io.github.mcank845.reader.util.ReaderEdgeBrightnessGesture;
import io.github.mcank845.reader.util.ReaderPageTransition;
import io.github.mcank845.reader.util.ReaderUndoBar;
import io.github.mcank845.reader.util.ReadingHistoryStack;
import io.github.mcank845.reader.util.ReadingSpeedEstimator;
import io.github.mcank845.reader.util.SwipeTapHelper;
import io.github.mcank845.reader.util.SystemBarsHelper;
import io.github.mcank845.reader.util.TextPaginator;
import io.github.mcank845.reader.util.TxtAnchorRemapper;
import io.github.mcank845.reader.util.TxtChapterRules;
import io.github.mcank845.reader.util.TxtEngine;

public class TxtReadActivity extends AppCompatActivity {
    private FrameLayout root;
    private TextView tvHeader;
    private TextView tvContent;
    private TextView tvFooterLeft;
    private TextView tvFooterRight;
    private ProgressBar progressBar;
    private MaterialToolbar toolbar;
    private LinearLayout bottomBar;

    private BookDatabaseHelper db;
    private BookRecord book;
    private TxtEngine.Index index;
    private String currentChapterText = "";
    private List<TextPaginator.PageSpan> pages = Collections.emptyList();
    private int currentChapter = 0;
    private int currentPage = 0;
    private int pendingOffset = 0;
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

    // 1.11.0 reading experience state
    private final ReadingHistoryStack historyStack = new ReadingHistoryStack();
    private ReaderUndoBar undoBar;
    private ReaderEdgeBrightnessGesture edgeBrightnessGesture;
    private SeekBar progressSeekBar;
    private TextView tvSeekPreview;
    private TextView btnSeekChapter;
    private TextView btnSeekBook;
    private boolean seekScopeBook = false;
    private boolean syncingSeekBar = false;
    private boolean trackingSeekBar = false;
    // 1.12.0 TXT re-split state
    private boolean resplitting = false;

    private final ActivityResultLauncher<String[]> bgPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) importCustomBackground(uri);
            });

    private final ActivityResultLauncher<String[]> fontPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                executor.execute(() -> {
                    io.github.mcank845.reader.util.ReaderFontController.ImportResult res =
                            io.github.mcank845.reader.util.ReaderFontController.importFontFromUri(
                                    getApplicationContext(), uri);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (res.ok) {
                            applyStyle();
                            repaginateCurrent(currentOffset());
                            if (styleDialog != null) styleDialog.refreshFontStatus();
                            Toast.makeText(this, "已导入字体：" + res.displayName, Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(this, res.error == null ? "字体导入失败" : res.error, Toast.LENGTH_LONG).show();
                        }
                    });
                });
            });

    private final androidx.activity.result.ActivityResultLauncher<String> notesExportLauncher =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/*"), uri -> {
                if (uri == null || book == null) return;
                final boolean md = pendingExportMarkdown;
                executor.execute(() -> {
                    try {
                        java.util.List<io.github.mcank845.reader.data.BookNoteRecord> notes = db.listNotes(book.id);
                        java.util.List<io.github.mcank845.reader.data.BookBookmarkRecord> bms = db.listBookmarks(book.id);
                        String content = md
                                ? io.github.mcank845.reader.util.NotesExportHelper.formatMarkdown(getApplicationContext(), book, notes, bms)
                                : io.github.mcank845.reader.util.NotesExportHelper.formatPlainText(getApplicationContext(), book, notes, bms);
                        io.github.mcank845.reader.util.NotesExportHelper.writeToUri(getApplicationContext(), uri, content);
                        runOnUiThread(() -> Toast.makeText(this, "笔记导出成功", Toast.LENGTH_SHORT).show());
                    } catch (Throwable t) {
                        runOnUiThread(() -> Toast.makeText(this, "导出失败", Toast.LENGTH_SHORT).show());
                    }
                });
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean isNightPaper = AppPrefs.READER_NIGHT.equals(AppPrefs.getReaderTheme(this));
        SystemBarsHelper.enableEdgeToEdge(this, isNightPaper, isNightPaper);
        setContentView(R.layout.activity_text_reader);

        db = BookDatabaseHelper.getInstance(this);
        long bookId = getIntent().getLongExtra(BookRouter.EXTRA_BOOK_ID, -1);
        book = db.getById(bookId);
        if (book == null) {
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

        toolbar.setTitle(book.title);
        toolbar.setNavigationOnClickListener(v -> finish());

        undoBar = new ReaderUndoBar(this);
        edgeBrightnessGesture = new ReaderEdgeBrightnessGesture(this, new ReaderEdgeBrightnessGesture.Host() {
            @Override public boolean canStartEdgeGesture() {
                return !overlaysVisible && tvContent != null && !tvContent.hasSelection();
            }
            @Override public void onEdgeTap() { onTapPrevZone(); }
        });
        setupSeekControls();

        ReaderTextSelectionHelper.attach(this, tvContent, new ReaderTextSelectionHelper.Callbacks() {
            @Override public BookRecord getBook() { return book; }
            @Override public int getCurrentChapter() { return currentChapter; }
            @Override public String getCurrentChapterTitle() {
                return (index != null && currentChapter >= 0 && currentChapter < index.chapters.size())
                        ? index.chapters.get(currentChapter).title : "";
            }
            @Override public int getCurrentPageStart() {
                return pages.isEmpty() ? 0 : pages.get(Math.max(0, Math.min(currentPage, pages.size() - 1))).start;
            }
            @Override public CharSequence getCurrentChapterText() { return currentChapterText; }
            @Override public void onReadAloudSelection(int absStart, int absEnd, String selected) {
                if (book == null) return;
                String chTitle = (index != null && currentChapter >= 0 && currentChapter < index.chapters.size())
                        ? index.chapters.get(currentChapter).title : "";
                ReaderTtsController.startFromSelection(TxtReadActivity.this, book.id, book.title,
                        currentChapter, chTitle, currentChapterText, absStart, absEnd);
            }
            @Override public void onTapPrev() { onTapPrevZone(); }
            @Override public void onTapCenter() { toggleOverlays(); }
            @Override public void onTapNext() { onTapNextZone(); }
            @Override public void onSwipeNextPage() { turnNextPage(); }
            @Override public void onSwipePrevPage() { turnPrevPage(); }
            @Override public void onNotesOrBookmarksChanged() { renderCurrentPage(); }
        });
        findViewById(R.id.btn_prev_chapter).setOnClickListener(v -> jumpChapterWithUndo(currentChapter - 1, 0));
        findViewById(R.id.btn_next_chapter).setOnClickListener(v -> jumpChapterWithUndo(currentChapter + 1, 0));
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

                    @Override
                    public void onPickCustomFontRequested() {
                        fontPickerLauncher.launch(new String[]{
                                "font/*", "application/x-font-ttf",
                                "application/x-font-opentype", "application/octet-stream"});
                    }

                    @Override
                    public void onStyleLiveChanged() {
                        applyStyle();
                        repaginateCurrent(currentOffset());
                    }
                }, () -> {
                    applyStyle();
                    repaginateCurrent(currentOffset());
                }));
        ttsController = new ReaderTtsController(this, new ReaderTtsController.Host() {
            @Override public long getTtsBookId() { return book != null ? book.id : -1L; }
            @Override public int getTtsCurrentChapter() { return currentChapter; }
            @Override public int getTtsPageCount() { return pages.size(); }
            @Override public int getTtsCurrentPage() { return currentPage; }
            @Override public int getTtsPageStart(int pageIndex) { return pages.get(pageIndex).start; }
            @Override public int getTtsPageEnd(int pageIndex) { return pages.get(pageIndex).end; }
            @Override public void jumpToTtsPage(int pageIndex) {
                currentPage = pageIndex;
                renderCurrentPage();
                saveProgress();
                trackPageTurn();
            }
            @Override public void renderPageForTts() { renderCurrentPage(); }
            @Override public void startTtsFromCurrentPage() {
                if (book == null || index == null || index.chapters.isEmpty()) return;
                String chTitle = index.chapters.get(currentChapter).title;
                ReaderTtsController.startFromChapter(TxtReadActivity.this, book.id, book.title,
                        currentChapter, chTitle, currentChapterText, currentOffset());
            }
            @Override public void requestNextChapterForTts(int nextChapterIndex) {
                if (index == null || nextChapterIndex >= index.chapters.size()) {
                    io.github.mcank845.reader.service.TtsPlaybackService.stop(TxtReadActivity.this);
                    return;
                }
                pendingTtsFeedChapter = nextChapterIndex;
                jumpChapter(nextChapterIndex, 0);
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
        findViewById(R.id.btn_txt_resplit).setOnClickListener(v -> {
            if (overlaysVisible) toggleOverlays();
            showResplitDialog();
        });
        ttsController.attach();

        ReadingPositionStore.Position initialPos = ReadingPositionStore.resolveInitial(this, book);
        currentChapter = initialPos.chapter;
        pendingOffset = initialPos.offset;

        applyStyle();
        tvContent.post(this::loadIndexAndOpen);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        final int savedOffset = currentOffset();
        tvContent.post(() -> {
            if (index != null) {
                repaginateCurrent(savedOffset);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyKeepScreenOn();
        ReadingStatsTracker.getInstance().onReaderResumed(this, book != null ? book.id : -1L);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            boolean pageTurnByVolume = AppPrefs.isVolumeKeyPageTurnEnabled(this)
                    && (ttsController == null || !ttsController.isTtsActive());
            if (pageTurnByVolume) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                        turnPrevPage();
                    } else {
                        turnNextPage();
                    }
                }
                return true; // consume both DOWN and UP so system volume UI stays quiet
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (edgeBrightnessGesture != null && edgeBrightnessGesture.onTouchEvent(ev)) {
            return true;
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveProgress();
        ReadingStatsTracker.getInstance().onReaderPaused(this, book != null ? book.id : -1L);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (pageTransition != null) pageTransition.cancel();
        if (backgroundController != null) backgroundController.release();
        if (ttsController != null) ttsController.detach();
        if (undoBar != null) undoBar.release();
        if (edgeBrightnessGesture != null) edgeBrightnessGesture.release();
        executor.shutdownNow();
    }

    private void applyKeepScreenOn() {
        if (AppPrefs.isKeepScreenOnEnabled(this)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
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
        int marginPx = Math.round(AppPrefs.getMarginHorizontalDp(this) * getResources().getDisplayMetrics().density);
        View wrapper = findViewById(R.id.reader_content_wrapper);
        if (wrapper != null) {
            wrapper.setPadding(marginPx, wrapper.getPaddingTop(), marginPx, wrapper.getPaddingBottom());
        }
        applyKeepScreenOn();
        if (backgroundController != null) backgroundController.refresh();
        updateSystemBarIcons();
    }

    private void updateSystemBarIcons() {
        boolean isNightPaper = AppPrefs.READER_NIGHT.equals(AppPrefs.getReaderTheme(this));
        // Floating dark overlay pills sit inside the insets, so status/nav icons always match the paper theme.
        SystemBarsHelper.setSystemBarAppearance(this, isNightPaper, isNightPaper);
    }

    private void reconcileTxtAnchors(int chapterIndex, CharSequence chapterText) {
        if (book != null) {
            ReaderTextSelectionHelper.reconcileChapterAnchors(db, book.id, chapterIndex, chapterText);
        }
    }

    // --- 1.12.0 TXT chapter rule presets / custom regex / re-split preview ---

    private void showResplitDialog() {
        if (book == null || index == null || resplitting) return;
        final float dp = getResources().getDisplayMetrics().density;
        final List<TxtChapterRules.Rule> presets = TxtChapterRules.presets();
        final int BASE_ID = 4001;
        final int CUSTOM_ID = 4100;

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * dp);
        box.setPadding(pad, (int) (8 * dp), pad, (int) (4 * dp));

        TextView tvCurrent = new TextView(this);
        tvCurrent.setText("当前规则：" + TxtChapterRules.labelForSpec(book.txtSplitRule)
                + "\n重新分章只调整章节划分，不改动原文件，并自动映射阅读进度与笔记/书签位置。");
        tvCurrent.setTextSize(12f);
        tvCurrent.setLineSpacing(0f, 1.2f);
        box.addView(tvCurrent);

        RadioGroup group = new RadioGroup(this);
        for (int i = 0; i < presets.size(); i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(BASE_ID + i);
            rb.setText(presets.get(i).label);
            rb.setTextSize(14f);
            group.addView(rb);
        }
        RadioButton customRb = new RadioButton(this);
        customRb.setId(CUSTOM_ID);
        customRb.setText("自定义正则表达式");
        customRb.setTextSize(14f);
        group.addView(customRb);
        box.addView(group);

        EditText etRegex = new EditText(this);
        etRegex.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etRegex.setSingleLine(true);
        etRegex.setTypeface(Typeface.MONOSPACE);
        etRegex.setTextSize(13f);
        etRegex.setHint("示例：^第[0-9]+[章节].*$");
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        etLp.topMargin = (int) (4 * dp);
        box.addView(etRegex, etLp);

        TextView tvPreview = new TextView(this);
        tvPreview.setTextSize(12f);
        tvPreview.setPadding(0, (int) (8 * dp), 0, 0);
        tvPreview.setText("选择分章规则后点击「预览匹配」查看将匹配到多少章。");
        box.addView(tvPreview);

        TxtChapterRules.Rule currentRule = TxtChapterRules.resolve(book.txtSplitRule);
        if ("custom".equals(currentRule.id)) {
            group.check(CUSTOM_ID);
            etRegex.setEnabled(true);
            etRegex.setText(currentRule.regex);
        } else {
            int checked = BASE_ID;
            for (int i = 0; i < presets.size(); i++) {
                if (presets.get(i).id.equals(currentRule.id)) {
                    checked = BASE_ID + i;
                    break;
                }
            }
            group.check(checked);
            etRegex.setEnabled(false);
            etRegex.setText(currentRule.regex);
        }
        scroll.addView(box);

        group.setOnCheckedChangeListener((g, checkedId) -> {
            if (checkedId == CUSTOM_ID) {
                etRegex.setEnabled(true);
                if (etRegex.getText() == null || etRegex.getText().length() == 0
                        || TxtChapterRules.resolve(TxtChapterRules.PREFIX_PRESET + currentRule.id).regex
                        .equals(etRegex.getText().toString())) {
                    etRegex.setText("");
                }
                etRegex.requestFocus();
                tvPreview.setText("输入 Java 正则表达式后点击「预览匹配」。");
            } else {
                int idx = checkedId - BASE_ID;
                if (idx >= 0 && idx < presets.size()) {
                    etRegex.setEnabled(false);
                    etRegex.setText(presets.get(idx).regex);
                    tvPreview.setText("点击「预览匹配」统计章节标题数。");
                }
            }
        });

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("重新分章")
                .setView(scroll)
                .setPositiveButton("重新分章", null)
                .setNeutralButton("预览匹配", null)
                .setNegativeButton("取消", null)
                .create();
        dlg.setOnShowListener(d -> {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String spec = buildResplitSpec(group, presets, BASE_ID, CUSTOM_ID, etRegex);
                if (spec == null) return;
                dlg.dismiss();
                applyResplit(spec);
            });
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                final String spec = buildResplitSpec(group, presets, BASE_ID, CUSTOM_ID, etRegex);
                if (spec == null) return;
                tvPreview.setText("正在统计匹配章节…");
                final File file = new File(book.filePath);
                executor.execute(() -> {
                    try {
                        int count = TxtEngine.previewMatchCount(file, spec);
                        runOnUiThread(() -> {
                            if (isFinishing() || !dlg.isShowing()) return;
                            if (count <= 0) {
                                tvPreview.setText("匹配到 0 章：未找到符合规则的标题行。继续分章时将按每 16000 字自动分段。");
                            } else {
                                tvPreview.setText("匹配到 " + count + " 章标题。点击「重新分章」应用。");
                            }
                        });
                    } catch (Throwable t) {
                        runOnUiThread(() -> {
                            if (isFinishing() || !dlg.isShowing()) return;
                            tvPreview.setText("统计失败：" + (t.getMessage() == null ? "读取文件失败" : t.getMessage()));
                        });
                    }
                });
            });
        });
        dlg.show();
    }

    private String buildResplitSpec(RadioGroup group, List<TxtChapterRules.Rule> presets,
                                    int baseId, int customId, EditText etRegex) {
        int checked = group.getCheckedRadioButtonId();
        if (checked == customId) {
            String raw = etRegex.getText() == null ? "" : etRegex.getText().toString().trim();
            String err = TxtChapterRules.validateCustomRegex(raw);
            if (err != null) {
                etRegex.setError(err);
                etRegex.requestFocus();
                return null;
            }
            etRegex.setError(null);
            return TxtChapterRules.encodeCustom(raw);
        }
        int idx = checked - baseId;
        if (idx < 0 || idx >= presets.size()) return TxtChapterRules.SPEC_DEFAULT;
        return TxtChapterRules.encodePreset(presets.get(idx));
    }

    private void applyResplit(String spec) {
        if (book == null || index == null || resplitting) return;
        final TxtEngine.Index oldIndex = index;
        final BookRecord oldBook = book;
        final File file = new File(oldBook.filePath);
        final long globalOffset = TxtAnchorRemapper.toGlobal(oldIndex, currentChapter, currentOffset());
        resplitting = true;
        progressBar.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                TxtEngine.Index newIndex = TxtEngine.indexFile(file, spec);
                if (newIndex.chapters.isEmpty()) throw new IllegalStateException("未生成任何章节");
                java.util.Map<Integer, String> chapterTextCache = new java.util.HashMap<>();
                // Remap existing notes to the new chapter layout while preserving absolute file offsets.
                for (io.github.mcank845.reader.data.BookNoteRecord n : db.listNotes(oldBook.id)) {
                    long gStart = TxtAnchorRemapper.toGlobal(oldIndex, n.chapterIndex, n.startOffset);
                    long gEnd = TxtAnchorRemapper.toGlobal(oldIndex, n.chapterIndex, n.endOffset);
                    TxtAnchorRemapper.Mapped mapped = TxtAnchorRemapper.remap(
                            n.chapterIndex, n.startOffset, oldIndex, newIndex);
                    String chText = loadChapterTextCached(newIndex, mapped.chapterIndex, chapterTextCache);
                    int chLen = chText.length();
                    int s = Math.max(0, Math.min(mapped.offset, chLen));
                    int e = (int) Math.max(s, Math.min(chLen, s + Math.max(1L, gEnd - gStart)));
                    if (e <= s && chLen > 0) e = Math.min(chLen, s + 1);
                    String title = newIndex.chapters.get(mapped.chapterIndex).title;
                    String hash = AnchorLocator.computeHash(chText, s, e, n.quoteText);
                    float pct = AnchorLocator.percentOf(chText, s);
                    db.updateNoteAnchor(n.id, mapped.chapterIndex, title, s, e, hash, pct);
                }
                // Remap existing bookmarks.
                for (io.github.mcank845.reader.data.BookBookmarkRecord b : db.listBookmarks(oldBook.id)) {
                    long gStart = TxtAnchorRemapper.toGlobal(oldIndex, b.chapterIndex, b.offset);
                    long gEnd = TxtAnchorRemapper.toGlobal(oldIndex, b.chapterIndex, b.endOffset);
                    TxtAnchorRemapper.Mapped mapped = TxtAnchorRemapper.remap(
                            b.chapterIndex, b.offset, oldIndex, newIndex);
                    String chText = loadChapterTextCached(newIndex, mapped.chapterIndex, chapterTextCache);
                    int chLen = chText.length();
                    int s = Math.max(0, Math.min(mapped.offset, chLen));
                    int e = (int) Math.max(s, Math.min(chLen, s + Math.max(1L, gEnd - gStart)));
                    if (e <= s && chLen > 0) e = Math.min(chLen, s + 1);
                    String title = newIndex.chapters.get(mapped.chapterIndex).title;
                    String hash = AnchorLocator.computeHash(chText, s, e, b.snippet);
                    float pct = AnchorLocator.percentOf(chText, s);
                    db.updateBookmarkAnchor(b.id, mapped.chapterIndex, title, s, e, b.snippet, hash, pct);
                }

                db.updateBookTxtSplitRule(oldBook.id, spec);
                int newCh = TxtAnchorRemapper.chapterIndexForGlobal(newIndex, globalOffset);
                TxtEngine.Chapter newChap = newIndex.chapters.get(newCh);
                long newRel = Math.max(0L, Math.min(globalOffset - newChap.startChar,
                        Math.max(0L, newChap.endChar - newChap.startChar)));
                int newOff = (int) Math.min(Integer.MAX_VALUE, newRel);
                String newText = loadChapterTextCached(newIndex, newCh, chapterTextCache);

                runOnUiThread(() -> {
                    resplitting = false;
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    index = newIndex;
                    BookRecord refreshed = db.getById(oldBook.id);
                    if (refreshed != null) book = refreshed;
                    currentChapter = newCh;
                    currentChapterText = newText;
                    pendingOffset = newOff;
                    searchHighlightKeyword = null;
                    historyStack.clear();
                    if (undoBar != null) undoBar.hide();
                    reconcileTxtAnchors(newCh, newText);
                    repaginateCurrent(newOff, false);
                    syncSeekControlsIfReady();
                    Toast.makeText(this, "已重新分章，共 " + newIndex.chapters.size() + " 章，阅读位置已保留",
                            Toast.LENGTH_LONG).show();
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    resplitting = false;
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    Toast.makeText(this, "重新分章失败：" + (t.getMessage() == null ? "未知错误" : t.getMessage()),
                            Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private static String loadChapterTextCached(TxtEngine.Index idx, int chapter,
                                                java.util.Map<Integer, String> cache) throws Exception {
        String cached = cache.get(chapter);
        if (cached != null) return cached;
        String text = TxtEngine.readChapter(idx, chapter);
        cache.put(chapter, text);
        return text;
    }

    private void loadIndexAndOpen() {
        progressBar.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                File txtFile = new File(book.filePath);
                String ruleSpec = book.txtSplitRule == null ? "" : book.txtSplitRule;
                TxtEngine.Index idx = io.github.mcank845.reader.util.TxtIndexCache.load(
                        getApplicationContext(), txtFile, ruleSpec);
                if (idx == null) {
                    idx = TxtEngine.indexFile(txtFile, ruleSpec);
                    io.github.mcank845.reader.util.TxtIndexCache.save(getApplicationContext(), idx, ruleSpec);
                }
                final TxtEngine.Index loadedIdx = idx;
                int targetChapter = Math.max(0, Math.min(currentChapter, Math.max(0, loadedIdx.chapters.size() - 1)));
                String text = TxtEngine.readChapter(loadedIdx, targetChapter);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    index = loadedIdx;
                    currentChapter = targetChapter;
                    currentChapterText = text;
                    reconcileTxtAnchors(targetChapter, text);
                    repaginateCurrent(pendingOffset);
                    syncSeekControlsIfReady();
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    Toast.makeText(this, "打开 TXT 失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
                    finish();
                });
            }
        });
    }

    private void jumpChapter(int chapterIdx, int offset) {
        jumpChapterInternal(chapterIdx, offset, null);
    }

    /** Explicit cross-chapter jump (buttons / TOC / search / notes / seek bar): pushes history + shows undo bar. */
    private void jumpChapterWithUndo(int chapterIdx, int offset) {
        if (index == null || index.chapters.isEmpty()) return;
        if (chapterIdx < 0) {
            Toast.makeText(this, "已经是第一章", Toast.LENGTH_SHORT).show();
            return;
        }
        if (chapterIdx >= index.chapters.size()) {
            Toast.makeText(this, "已经是最后一章", Toast.LENGTH_SHORT).show();
            return;
        }
        if (chapterIdx == currentChapter) {
            jumpWithinChapterWithUndo(offset);
            return;
        }
        ReadingHistoryStack.Position origin = new ReadingHistoryStack.Position(currentChapter, currentOffset());
        historyStack.push(origin.chapter, origin.offset);
        jumpChapterInternal(chapterIdx, offset, origin);
    }

    private void jumpChapterInternal(int chapterIdx, int offset, ReadingHistoryStack.Position undoTo) {
        if (index == null || index.chapters.isEmpty()) return;
        if (chapterIdx < 0) {
            Toast.makeText(this, "已经是第一章", Toast.LENGTH_SHORT).show();
            return;
        }
        if (chapterIdx >= index.chapters.size()) {
            Toast.makeText(this, "已经是最后一章", Toast.LENGTH_SHORT).show();
            return;
        }
        progressBar.setVisibility(View.VISIBLE);
        final boolean gotoEnd = (offset < 0);
        final boolean ttsAutoJump = pendingTtsFeedChapter == chapterIdx;
        executor.execute(() -> {
            try {
                String text = TxtEngine.readChapter(index, chapterIdx);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    currentChapter = chapterIdx;
                    currentChapterText = text;
                    reconcileTxtAnchors(chapterIdx, text);
                    repaginateCurrent(gotoEnd ? Integer.MAX_VALUE : offset, true);
                    saveProgress();
                    if (ttsAutoJump && pendingTtsFeedChapter == chapterIdx && book != null && index != null) {
                        pendingTtsFeedChapter = -1;
                        String chTitle = index.chapters.get(chapterIdx).title;
                        io.github.mcank845.reader.service.TtsPlaybackService.feedNextChapter(
                                book.id, chapterIdx, chTitle,
                                io.github.mcank845.reader.util.TtsSplitter.split(text));
                    }
                    if (undoTo != null && !ttsAutoJump) {
                        showUndoBar(undoTo);
                    }
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    Toast.makeText(this, "读取章节失败", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void jumpWithinChapterWithUndo(int targetOffset) {
        if (index == null || index.chapters.isEmpty() || pages.isEmpty()) return;
        int safeLen = currentChapterText.length();
        int target = Math.max(0, Math.min(targetOffset, safeLen));
        int targetPage = TextPaginator.findPageForOffset(pages, target);
        if (targetPage == currentPage) return;
        ReadingHistoryStack.Position origin = new ReadingHistoryStack.Position(currentChapter, currentOffset());
        historyStack.push(origin.chapter, origin.offset);
        if (overlaysVisible) toggleOverlays();
        repaginateCurrent(target, true);
        showUndoBar(origin);
    }

    private void showUndoBar(ReadingHistoryStack.Position origin) {
        if (undoBar == null) return;
        undoBar.show(() -> restorePosition(origin));
    }

    private void restorePosition(ReadingHistoryStack.Position pos) {
        if (index == null || index.chapters.isEmpty() || pos == null) return;
        int ch = Math.max(0, Math.min(pos.chapter, index.chapters.size() - 1));
        if (ch == currentChapter) {
            repaginateCurrent(pos.offset, true);
        } else {
            jumpChapterInternal(ch, pos.offset, null);
        }
    }

    private void repaginateCurrent(int targetOffset) {
        repaginateCurrent(targetOffset, false);
    }

    private void repaginateCurrent(int targetOffset, boolean countPageTurn) {
        int w = tvContent.getWidth();
        int h = tvContent.getHeight();
        if (w <= 0 || h <= 0) {
            tvContent.post(() -> repaginateCurrent(targetOffset, countPageTurn));
            return;
        }
        TextPaint paint = new TextPaint(tvContent.getPaint());
        float spacing = AppPrefs.getLineSpacing(this);
        final String textCopy = currentChapterText;
        final boolean hadRenderedPage = hasRenderedPage;
        executor.execute(() -> {
            List<TextPaginator.PageSpan> computed = TextPaginator.paginate(textCopy, w, h, paint, spacing);
            int targetPage = TextPaginator.findPageForOffset(computed, targetOffset);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                pages = computed;
                currentPage = targetPage;
                renderCurrentPage(countPageTurn);
                if (countPageTurn) {
                    trackPageTurn();
                }
                // Style/line-spacing/rotation/background/theme repagination: persist the exact
                // anchor offset so progress never drifts or gets lost.
                if (hadRenderedPage) {
                    int savedOff = targetOffset >= textCopy.length() ? textCopy.length() : Math.max(0, targetOffset);
                    saveProgressAt(savedOff);
                }
            });
        });
    }

    private void renderCurrentPage() {
        renderCurrentPage(true);
    }

    private void renderCurrentPage(boolean allowAnimation) {
        if (index == null || index.chapters.isEmpty() || pages.isEmpty()) {
            return;
        }
        currentPage = Math.max(0, Math.min(currentPage, pages.size() - 1));
        TextPaginator.PageSpan span = pages.get(currentPage);
        int s = Math.max(0, Math.min(span.start, currentChapterText.length()));
        int e = Math.max(s, Math.min(span.end, currentChapterText.length()));
        CharSequence pageText = currentChapterText.subSequence(s, e);
        if (book != null) {
            pageText = ReaderTextSelectionHelper.decoratePageText(
                    this, book.id, currentChapter, pageText, s, e);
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
        int paraPx = Math.round(AppPrefs.getParagraphSpacingDp(this) * getResources().getDisplayMetrics().density);
        final CharSequence displayText = paraPx > 0
                ? io.github.mcank845.reader.util.ReaderParagraphSpacing.apply(pageText, paraPx)
                : pageText;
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

        TxtEngine.Chapter ch = index.chapters.get(currentChapter);
        tvHeader.setText(ch.title);
        tvFooterRight.setText((currentPage + 1) + "/" + pages.size() + " · "
                + (currentChapter + 1) + "/" + index.chapters.size() + "章");
        updateFooterStats();
        syncSeekControlsIfReady();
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
            jumpChapter(currentChapter + 1, 0);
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
            jumpChapter(currentChapter - 1, -1);
        } else {
            Toast.makeText(this, "已经是第一页", Toast.LENGTH_SHORT).show();
        }
    }

    /** Records a real page turn (+ the characters on the page landed on) for reading stats. */
    private void trackPageTurn() {
        if (book == null) return;
        ReadingStatsTracker tracker = ReadingStatsTracker.getInstance();
        tracker.onPageTurn(book.id);
        if (!pages.isEmpty() && currentPage >= 0 && currentPage < pages.size()) {
            TextPaginator.PageSpan span = pages.get(currentPage);
            tracker.onCharsRead(book.id, Math.max(0, span.end - span.start));
        }
    }

    private void toggleOverlays() {
        overlaysVisible = !overlaysVisible;
        int vis = overlaysVisible ? View.VISIBLE : View.GONE;
        toolbar.setVisibility(vis);
        bottomBar.setVisibility(vis);
        if (overlaysVisible) {
            if (undoBar != null) undoBar.hide();
            syncSeekControlsIfReady();
        }
        updateSystemBarIcons();
    }

    private void showNotesMenu() {
        NotesBookmarksDialog.showMenu(this, new NotesBookmarksDialog.Host() {
            @Override public BookRecord getBook() { return book; }
            @Override public int getCurrentChapter() { return currentChapter; }
            @Override public String getCurrentChapterTitle() {
                return (index != null && currentChapter >= 0 && currentChapter < index.chapters.size())
                        ? index.chapters.get(currentChapter).title : "";
            }
            @Override public int getCurrentPageStart() {
                return pages.isEmpty() ? 0 : pages.get(Math.max(0, Math.min(currentPage, pages.size() - 1))).start;
            }
            @Override public int getCurrentPageEnd() {
                return pages.isEmpty() ? 0 : pages.get(Math.max(0, Math.min(currentPage, pages.size() - 1))).end;
            }
            @Override public CharSequence getCurrentPageText() { return tvContent.getText(); }
            @Override public void jumpToPosition(int chapterIndex, int offset) {
                if (chapterIndex == currentChapter) {
                    jumpWithinChapterWithUndo(offset);
                } else {
                    jumpChapterWithUndo(chapterIndex, offset);
                }
            }
            @Override public void onNotesChanged() { renderCurrentPage(); }
            @Override public void requestExportNotes(boolean markdown) {
                if (book == null) return;
                pendingExportMarkdown = markdown;
                notesExportLauncher.launch(book.title + "-笔记." + (markdown ? "md" : "txt"));
            }
        });
    }

    private void showInBookSearch() {
        if (index == null || index.chapters.isEmpty()) return;
        InBookSearchDialog.show(this, new InBookSearchDialog.SearchProvider() {
            @Override public int getChapterCount() { return index.chapters.size(); }
            @Override public String getChapterTitle(int ch) { return index.chapters.get(ch).title; }
            @Override public String getChapterPlainText(int ch) {
                try {
                    return TxtEngine.readChapter(index, ch);
                } catch (Throwable t) {
                    return "";
                }
            }
        }, (hit, kw) -> {
            searchHighlightKeyword = kw;
            searchHighlightChapter = hit.chapterIndex;
            searchHighlightOffset = hit.offsetInChapter;
            if (hit.chapterIndex == currentChapter) {
                jumpWithinChapterWithUndo(hit.offsetInChapter);
            } else {
                jumpChapterWithUndo(hit.chapterIndex, hit.offsetInChapter);
            }
        });
    }

    private void showTocDialog() {
        if (index == null || index.chapters.isEmpty()) {
            return;
        }
        java.util.List<TocBottomSheetDialog.Entry> entries = new java.util.ArrayList<>(index.chapters.size());
        for (int i = 0; i < index.chapters.size(); i++) {
            entries.add(new TocBottomSheetDialog.Entry(
                    i + 1,
                    index.chapters.get(i).title,
                    i,
                    null,
                    i == currentChapter));
        }
        // TXT has no nested volume tree -> pass null volumeTitle (no volume header).
        java.util.List<TocBottomSheetDialog.Section> sections =
                java.util.Collections.singletonList(new TocBottomSheetDialog.Section(null, entries, true));
        TocBottomSheetDialog.show(this, sections, entry -> {
            if (overlaysVisible) toggleOverlays();
            if (entry.chapterIndex == currentChapter) {
                jumpWithinChapterWithUndo(0);
            } else {
                jumpChapterWithUndo(entry.chapterIndex, 0);
            }
        });
    }

    // --- 1.11.0 progress seek bar / footer estimate ---

    private void setupSeekControls() {
        progressSeekBar = findViewById(R.id.sb_reader_progress);
        tvSeekPreview = findViewById(R.id.tv_seek_preview);
        btnSeekChapter = findViewById(R.id.btn_seek_chapter);
        btnSeekBook = findViewById(R.id.btn_seek_book);
        if (progressSeekBar == null) return;
        btnSeekChapter.setOnClickListener(v -> setSeekScope(false));
        btnSeekBook.setOnClickListener(v -> setSeekScope(true));
        progressSeekBar.setMax(1000);
        progressSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (syncingSeekBar) return;
                updateSeekPreview(progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                trackingSeekBar = true;
                updateSeekPreview(seekBar.getProgress());
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                trackingSeekBar = false;
                commitSeek(seekBar.getProgress());
            }
        });
        updateSeekScopeStyles();
    }

    private void setSeekScope(boolean bookScope) {
        if (seekScopeBook == bookScope) return;
        seekScopeBook = bookScope;
        updateSeekScopeStyles();
        syncSeekControlsIfReady();
    }

    private void updateSeekScopeStyles() {
        if (btnSeekChapter == null || btnSeekBook == null) return;
        int accent = getColor(R.color.archive_accent);
        int secondary = getColor(R.color.archive_text_secondary);
        btnSeekChapter.setTextColor(seekScopeBook ? secondary : accent);
        btnSeekChapter.setTypeface(null, seekScopeBook ? Typeface.NORMAL : Typeface.BOLD);
        btnSeekBook.setTextColor(seekScopeBook ? accent : secondary);
        btnSeekBook.setTypeface(null, seekScopeBook ? Typeface.BOLD : Typeface.NORMAL);
    }

    private void syncSeekControlsIfReady() {
        if (progressSeekBar == null || trackingSeekBar) return;
        if (index == null || index.chapters.isEmpty() || pages.isEmpty()) {
            updateSeekPreview(0);
            return;
        }
        int value = computeSeekValue();
        syncingSeekBar = true;
        progressSeekBar.setProgress(value);
        syncingSeekBar = false;
        updateSeekPreview(value);
    }

    private int computeSeekValue() {
        if (index == null || index.chapters.isEmpty()) return 0;
        if (seekScopeBook) {
            int ch = Math.max(0, Math.min(currentChapter, index.chapters.size() - 1));
            if (ch == index.chapters.size() - 1 && !pages.isEmpty() && currentPage >= pages.size() - 1) {
                return 1000;
            }
            long total = Math.max(1L, index.totalChars);
            long global = Math.max(0L, index.chapters.get(ch).startChar + currentOffset());
            return (int) Math.max(0L, Math.min(1000L, Math.round(global * 1000.0 / total)));
        }
        int len = currentChapterText.length();
        if (len <= 0) return 0;
        return (int) Math.max(0L, Math.min(1000L, Math.round(currentOffset() * 1000.0 / len)));
    }

    private void updateSeekPreview(int progress) {
        if (tvSeekPreview == null) return;
        tvSeekPreview.setText(buildSeekPreview(progress));
    }

    private String buildSeekPreview(int progress) {
        if (index == null || index.chapters.isEmpty()) return "拖动选择位置";
        int clamped = Math.max(0, Math.min(1000, progress));
        if (seekScopeBook) {
            long total = Math.max(1L, index.totalChars);
            long global = Math.round(total * (clamped / 1000f));
            int ch = findChapterForGlobal(global);
            String title = index.chapters.get(ch).title == null ? "" : index.chapters.get(ch).title;
            if (title.length() > 10) title = title.substring(0, 10) + "…";
            return "全书 " + Math.round(clamped / 10f) + "% · " + (ch + 1) + "/"
                    + index.chapters.size() + "章" + (title.isEmpty() ? "" : " · " + title);
        }
        int len = Math.max(0, currentChapterText.length());
        int pct = Math.round(clamped / 10f);
        if (pages.isEmpty()) return "本章 " + pct + "%";
        int targetOffset = Math.min(len, Math.round(len * clamped / 1000f));
        int pageIdx = Math.max(0, Math.min(pages.size() - 1,
                TextPaginator.findPageForOffset(pages, targetOffset)));
        return "本章 " + pct + "% · 第 " + (pageIdx + 1) + "/" + pages.size() + " 页";
    }

    private int findChapterForGlobal(long globalChar) {
        if (index == null || index.chapters.isEmpty()) return 0;
        int last = index.chapters.size() - 1;
        for (int i = 0; i <= last; i++) {
            TxtEngine.Chapter c = index.chapters.get(i);
            if (globalChar < c.endChar || i == last) return i;
        }
        return last;
    }

    private void commitSeek(int progress) {
        if (index == null || index.chapters.isEmpty() || pages.isEmpty()) return;
        int clamped = Math.max(0, Math.min(1000, progress));
        int targetCh = currentChapter;
        int targetOff;
        if (seekScopeBook) {
            long total = Math.max(1L, index.totalChars);
            long global = Math.round(total * (clamped / 1000f));
            targetCh = findChapterForGlobal(global);
            TxtEngine.Chapter c = index.chapters.get(targetCh);
            long span = Math.max(1L, c.endChar - c.startChar);
            double ratio = Math.max(0.0, Math.min(1.0, (global - c.startChar) / (double) span));
            if (targetCh == currentChapter) {
                int len = currentChapterText.length();
                targetOff = clamped >= 1000 ? len : (int) Math.round(len * ratio);
            } else {
                targetOff = (int) Math.round(span * ratio);
            }
        } else {
            int len = currentChapterText.length();
            targetOff = (int) Math.round(len * clamped / 1000f);
        }
        if (overlaysVisible) toggleOverlays();
        if (targetCh == currentChapter) {
            jumpWithinChapterWithUndo(targetOff);
        } else {
            jumpChapterWithUndo(targetCh, targetOff);
        }
    }

    private void updateFooterStats() {
        if (index == null || index.chapters.isEmpty() || tvFooterLeft == null) return;
        int ch = Math.max(0, Math.min(currentChapter, index.chapters.size() - 1));
        long chapterStart = 0L;
        long chapterLen = Math.max(1L, currentChapterText.length());
        try {
            TxtEngine.Chapter chapter = index.chapters.get(ch);
            chapterStart = Math.max(0L, chapter.startChar);
            chapterLen = Math.max(1L, chapter.endChar - chapter.startChar);
        } catch (Throwable ignored) {
        }
        int off = currentOffset();
        float pct = computePercent(ch, off, chapterStart, chapterLen);
        boolean finished = ch >= index.chapters.size() - 1 && !pages.isEmpty()
                && currentPage >= pages.size() - 1;
        int shownPct = finished ? 100 : Math.min(99, Math.round(pct));
        long readPos = chapterStart + Math.max(0L, Math.min(off, chapterLen));
        long remainingChars = finished ? 0L : Math.max(0L, index.totalChars - readPos);
        boolean hasData = index.totalChars > 0L;
        float rate = ReadingSpeedEstimator.getCharsPerMinute(this);
        float remainingMinutes = remainingChars / Math.max(1f, rate);
        tvFooterLeft.setText(ReadingSpeedEstimator.formatProgressLine(
                shownPct, remainingMinutes, hasData));
    }

    private int currentOffset() {
        if (pages.isEmpty() || currentPage < 0 || currentPage >= pages.size()) {
            return pendingOffset;
        }
        return pages.get(currentPage).start;
    }

    private void saveProgress() {
        if (book == null || index == null || index.chapters.isEmpty()) {
            return;
        }
        int pctOffset = currentOffset();
        long chapterStart = 0L;
        long chapterLen = Math.max(1, currentChapterText.length());
        int ch = Math.max(0, Math.min(currentChapter, index.chapters.size() - 1));
        try {
            TxtEngine.Chapter chapter = index.chapters.get(ch);
            chapterStart = Math.max(0L, chapter.startChar);
            chapterLen = Math.max(1L, chapter.endChar - chapter.startChar);
        } catch (Throwable ignored) {
        }
        float percent = computePercent(ch, pctOffset, chapterStart, chapterLen);
        saveProgressInternal(ch, pctOffset, percent);
    }

    /** Saves an explicit chapter offset (used after repagination to preserve the exact anchor). */
    private void saveProgressAt(int offset) {
        if (book == null || index == null || index.chapters.isEmpty()) return;
        int ch = Math.max(0, Math.min(currentChapter, index.chapters.size() - 1));
        int safeOff = Math.max(0, Math.min(offset, Math.max(0, currentChapterText.length())));
        long chapterStart = 0L;
        long chapterLen = Math.max(1L, currentChapterText.length());
        try {
            TxtEngine.Chapter chapter = index.chapters.get(ch);
            chapterStart = Math.max(0L, chapter.startChar);
            chapterLen = Math.max(1L, chapter.endChar - chapter.startChar);
        } catch (Throwable ignored) {
        }
        saveProgressInternal(ch, safeOff, computePercent(ch, safeOff, chapterStart, chapterLen));
    }

    private float computePercent(int chapterIndex, int offsetInChapter, long chapterStart, long chapterLen) {
        if (index == null || index.chapters.isEmpty()) return 0f;
        long total = Math.max(1L, index.totalChars);
        long inChapter = Math.max(0L, Math.min(offsetInChapter, chapterLen));
        float pct = (chapterStart + inChapter) * 100f / total;
        if (chapterIndex >= index.chapters.size() - 1 && !pages.isEmpty()
                && currentPage >= pages.size() - 1) {
            pct = 100f;
        }
        return Math.max(0f, Math.min(100f, pct));
    }

    private void saveProgressInternal(int ch, int off, float percent) {
        final String label = index.chapters.get(Math.max(0, Math.min(ch, index.chapters.size() - 1))).title;
        final long id = book.id;
        // SQLite + synchronous SharedPreferences journal: onPause/page-turn/chapter-change safe.
        ReadingPositionStore.save(this, id, ch, off, label, percent);
    }
}
