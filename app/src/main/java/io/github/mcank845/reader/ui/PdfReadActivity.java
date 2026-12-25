package io.github.mcank845.reader.ui;

import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.ColorMatrixColorFilter;
import android.os.Bundle;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.pdfkit.PageSize;
import io.github.mcank845.pdfkit.PdfBook;
import io.github.mcank845.pdfkit.PdfKit;
import io.github.mcank845.pdfkit.PdfKitException;
import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.data.ReadingPositionStore;
import io.github.mcank845.reader.data.ReadingStatsTracker;
import io.github.mcank845.reader.util.BookImporter;
import io.github.mcank845.reader.util.BookRouter;
import io.github.mcank845.reader.util.PdfPageTransform;
import io.github.mcank845.reader.util.ReaderEdgeBrightnessGesture;
import io.github.mcank845.reader.util.ReaderUndoBar;
import io.github.mcank845.reader.util.ReadingHistoryStack;
import io.github.mcank845.reader.util.ReadingSpeedEstimator;
import io.github.mcank845.reader.util.SwipeTapHelper;
import io.github.mcank845.reader.util.SystemBarsHelper;

public class PdfReadActivity extends AppCompatActivity {
    private FrameLayout pdfCanvas;
    private ImageView ivPage;
    private ProgressBar progressBar;
    private TextView tvError;
    private TextView tvPageSize;
    private TextView tvPageIndicator;
    private TextView tvProgressStats;
    private MaterialToolbar toolbar;
    private LinearLayout bottomBar;

    // 1.11.0 reading experience state
    private final ReadingHistoryStack historyStack = new ReadingHistoryStack();
    private ReaderUndoBar undoBar;
    private ReaderEdgeBrightnessGesture edgeBrightnessGesture;
    private SeekBar progressSeekBar;
    private TextView tvSeekPreview;
    private boolean syncingSeekBar = false;
    private boolean trackingSeekBar = false;

    private BookDatabaseHelper db;
    private BookRecord bookRecord;
    // All PdfBook operations MUST execute on this single worker thread.
    private final ExecutorService pdfThread = Executors.newSingleThreadExecutor();
    private PdfBook pdfBook;
    private int pageCount = 0;
    private int currentPage = 0;
    private Bitmap currentBitmap;
    private boolean overlaysVisible = false;
    private int lastRenderedPage = -1;

    // 1.12.0 dark soft-invert + pinch zoom / pan / high-res re-render
    private ScaleGestureDetector scaleDetector;
    private float currentZoom = 1f;
    private float scaleStartZoom = 1f;
    private boolean scaling = false;
    private boolean pointerZoomMode = false;
    private float lastPanX, lastPanY;
    private float downX, downY;
    private boolean panMoved = false;
    private int touchSlop = 8;
    private int renderRequestId = 0;
    private static final int PDF_DARK_BG = 0xFF26231F;
    private static final int PDF_LIGHT_BG = 0xFFF2EDE3;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SystemBarsHelper.applyAppThemeSystemBars(this);
        setContentView(R.layout.activity_pdf_reader);

        db = BookDatabaseHelper.getInstance(this);
        long bookId = getIntent().getLongExtra(BookRouter.EXTRA_BOOK_ID, -1);
        bookRecord = db.getById(bookId);
        if (bookRecord == null) {
            Toast.makeText(this, "未找到书籍记录", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        pdfCanvas = findViewById(R.id.pdf_canvas);
        ivPage = findViewById(R.id.iv_pdf_page);
        progressBar = findViewById(R.id.progress_bar);
        tvError = findViewById(R.id.tv_pdf_error);
        tvPageSize = findViewById(R.id.tv_pdf_size);
        tvPageIndicator = findViewById(R.id.tv_pdf_page_indicator);
        tvProgressStats = findViewById(R.id.tv_pdf_progress_stats);
        toolbar = findViewById(R.id.reader_toolbar);
        bottomBar = findViewById(R.id.reader_bottom_bar);
        SystemBarsHelper.applyPdfReaderInsets(
                findViewById(R.id.pdf_root),
                findViewById(R.id.pdf_content_wrapper),
                toolbar,
                bottomBar,
                findViewById(R.id.pdf_page_bar));

        toolbar.setTitle(bookRecord.title);
        toolbar.setNavigationOnClickListener(v -> finish());
        applyPdfTheme();
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                scaling = true;
                panMoved = true;
                scaleStartZoom = currentZoom;
                if (undoBar != null) undoBar.hide();
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float target = PdfPageTransform.clampZoom(scaleStartZoom * detector.getScaleFactor());
                applyZoomVisual(target);
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                scaling = false;
                if (PdfPageTransform.shouldResetZoom(currentZoom)) {
                    resetZoomVisual();
                    rerenderAtCurrentZoom();
                } else {
                    rerenderAtCurrentZoom();
                }
            }
        });

        undoBar = new ReaderUndoBar(this);
        edgeBrightnessGesture = new ReaderEdgeBrightnessGesture(this, new ReaderEdgeBrightnessGesture.Host() {
            @Override public boolean canStartEdgeGesture() {
                return !overlaysVisible;
            }
            @Override public void onEdgeTap() { onTapPrevZone(); }
        });
        setupSeekControls();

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
        findViewById(R.id.btn_prev_page).setOnClickListener(v -> turnPrevPage());
        findViewById(R.id.btn_next_page).setOnClickListener(v -> turnNextPage());
        findViewById(R.id.btn_jump_page).setOnClickListener(v -> showJumpDialog());

        ReadingPositionStore.Position initialPos = ReadingPositionStore.resolveInitial(this, bookRecord);
        currentPage = initialPos.chapter;
        pdfCanvas.post(this::openPdf);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyPdfTheme();
        pdfCanvas.post(() -> {
            if (pdfBook != null && pageCount > 0) {
                resetZoomVisual();
                renderPage(currentPage);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyKeepScreenOn();
        applyPdfTheme();
        ReadingStatsTracker.getInstance().onReaderResumed(this, bookRecord != null ? bookRecord.id : -1L);
    }

    private boolean isPdfDarkTheme() {
        return SystemBarsHelper.isNightTheme(this)
                || AppPrefs.READER_NIGHT.equals(AppPrefs.getReaderTheme(this));
    }

    /** 1.12.0 dark theme: warm soft-inverted page (no pure black/white harshness). */
    private void applyPdfTheme() {
        boolean dark = isPdfDarkTheme();
        int bg = dark ? PDF_DARK_BG : PDF_LIGHT_BG;
        View root = findViewById(R.id.pdf_root);
        if (root != null) root.setBackgroundColor(bg);
        if (pdfCanvas != null) pdfCanvas.setBackgroundColor(bg);
        if (ivPage != null) {
            ivPage.setBackgroundColor(dark ? PDF_DARK_BG : 0xFFFFFFFF);
            if (dark) {
                ivPage.setColorFilter(new ColorMatrixColorFilter(PdfPageTransform.warmInvertMatrix()));
            } else {
                ivPage.clearColorFilter();
            }
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
                && AppPrefs.isVolumeKeyPageTurnEnabled(this)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                    turnPrevPage();
                } else {
                    turnNextPage();
                }
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (scaleDetector == null || ev == null) {
            return super.dispatchTouchEvent(ev);
        }
        final int action = ev.getActionMasked();
        // Let the scale detector observe the full gesture from its ACTION_DOWN.
        scaleDetector.onTouchEvent(ev);

        if (action == MotionEvent.ACTION_POINTER_DOWN && ev.getPointerCount() >= 2) {
            cancelActiveTouchTracking(ev);
            pointerZoomMode = true;
            return true;
        }
        if (ev.getPointerCount() >= 2 || scaleDetector.isInProgress() || scaling) {
            pointerZoomMode = true;
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                pointerZoomMode = false;
            }
            return true;
        }
        if (pointerZoomMode) {
            // Remaining finger after a pinch: consume until it lifts so no stray tap fires.
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                pointerZoomMode = false;
            }
            return true;
        }

        boolean zoomed = currentZoom > PdfPageTransform.RESET_ZOOM_THRESHOLD;
        if (zoomed && !overlaysVisible) {
            // Single-finger pan while zoomed in; tap toggles overlays.
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    lastPanX = ev.getRawX();
                    lastPanY = ev.getRawY();
                    downX = lastPanX;
                    downY = lastPanY;
                    panMoved = false;
                    if (undoBar != null) undoBar.hide();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = ev.getRawX() - lastPanX;
                    float dy = ev.getRawY() - lastPanY;
                    lastPanX = ev.getRawX();
                    lastPanY = ev.getRawY();
                    if (Math.abs(ev.getRawX() - downX) > touchSlop
                            || Math.abs(ev.getRawY() - downY) > touchSlop) {
                        panMoved = true;
                    }
                    if (panMoved) {
                        clampAndSetTranslation(ivPage.getTranslationX() + dx,
                                ivPage.getTranslationY() + dy);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (!panMoved) toggleOverlays();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    return true;
                default:
                    return true;
            }
        }

        if (edgeBrightnessGesture != null && ev.getPointerCount() == 1 && !zoomed
                && edgeBrightnessGesture.onTouchEvent(ev)) {
            return true;
        }
        return super.dispatchTouchEvent(ev);
    }

    private void cancelActiveTouchTracking(MotionEvent source) {
        try {
            MotionEvent cancel = MotionEvent.obtain(source);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            if (edgeBrightnessGesture != null) {
                edgeBrightnessGesture.onTouchEvent(cancel);
            }
            cancel.recycle();
            MotionEvent childCancel = MotionEvent.obtain(source);
            childCancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(childCancel);
            childCancel.recycle();
        } catch (Throwable ignored) {
        }
    }

    private void applyZoomVisual(float zoom) {
        currentZoom = PdfPageTransform.clampZoom(zoom);
        if (ivPage == null) return;
        ivPage.setScaleX(currentZoom);
        ivPage.setScaleY(currentZoom);
        clampAndSetTranslation(ivPage.getTranslationX(), ivPage.getTranslationY());
    }

    private void resetZoomVisual() {
        currentZoom = 1f;
        if (ivPage == null) return;
        ivPage.setScaleX(1f);
        ivPage.setScaleY(1f);
        ivPage.setTranslationX(0f);
        ivPage.setTranslationY(0f);
    }

    private void clampAndSetTranslation(float tx, float ty) {
        if (ivPage == null || pdfCanvas == null) return;
        float scaledW = ivPage.getWidth() * currentZoom;
        float scaledH = ivPage.getHeight() * currentZoom;
        float maxTx = Math.max(0f, (scaledW - pdfCanvas.getWidth()) / 2f);
        float maxTy = Math.max(0f, (scaledH - pdfCanvas.getHeight()) / 2f);
        ivPage.setTranslationX(Math.max(-maxTx, Math.min(maxTx, tx)));
        ivPage.setTranslationY(Math.max(-maxTy, Math.min(maxTy, ty)));
    }

    private void applyKeepScreenOn() {
        if (AppPrefs.isKeepScreenOnEnabled(this)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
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
        if (undoBar != null) undoBar.release();
        if (edgeBrightnessGesture != null) edgeBrightnessGesture.release();
        ivPage.animate().cancel();
        ivPage.setImageDrawable(null);
        if (currentBitmap != null && !currentBitmap.isRecycled()) {
            currentBitmap.recycle();
            currentBitmap = null;
        }
        final PdfBook toClose = pdfBook;
        pdfBook = null;
        pdfThread.execute(() -> {
            if (toClose != null) {
                toClose.close();
            }
        });
        pdfThread.shutdown();
    }

    private void openPdf() {
        progressBar.setVisibility(View.VISIBLE);
        tvError.setVisibility(View.GONE);
        pdfThread.execute(() -> {
            try {
                PdfBook opened = PdfKit.open(new File(bookRecord.filePath));
                int count = opened.getPageCount();
                int start = Math.max(0, Math.min(currentPage, Math.max(0, count - 1)));
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        try {
                            pdfThread.execute(opened::close);
                        } catch (Throwable ignored) {
                            new Thread(opened::close, "pdf-close").start();
                        }
                        return;
                    }
                    pdfBook = opened;
                    pageCount = count;
                    currentPage = start;
                    if (count == 0) {
                        progressBar.setVisibility(View.GONE);
                        showError("该 PDF 没有页面");
                        return;
                    }
                    renderPage(start);
                });
            } catch (PdfKitException e) {
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    showError(BookImporter.mapPdfError(e.code));
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    progressBar.setVisibility(View.GONE);
                    showError("打开 PDF 失败");
                });
            }
        });
    }

    private void renderPage(int pageIndex) {
        renderPage(pageIndex, false, null);
    }

    private void renderPage(int pageIndex, boolean countPageTurn) {
        renderPage(pageIndex, countPageTurn, null);
    }

    private void renderPage(int pageIndex, boolean countPageTurn, ReadingHistoryStack.Position undoTo) {
        if (pdfBook == null || pageCount == 0) return;
        resetZoomVisual();
        int w = Math.max(240, pdfCanvas.getWidth() - 16);
        int h = Math.max(320, pdfCanvas.getHeight() - 16);
        int[] target = PdfPageTransform.computeRenderTarget(w, h, 1f);
        int targetW = target[0];
        int targetH = target[1];
        final int requestId = ++renderRequestId;

        progressBar.setVisibility(View.VISIBLE);
        final PdfBook book = pdfBook;
        final int safeIdx = Math.max(0, Math.min(pageIndex, pageCount - 1));
        pdfThread.execute(() -> {
            try {
                PageSize size = book.getPageSize(safeIdx);
                Bitmap bmp = book.renderPage(safeIdx, targetW, targetH);
                runOnUiThread(() -> {
                    if (isFinishing() || requestId != renderRequestId) {
                        if (bmp != null && !bmp.isRecycled()) bmp.recycle();
                        return;
                    }
                    progressBar.setVisibility(View.GONE);
                    tvError.setVisibility(View.GONE);
                    Bitmap old = currentBitmap;
                    currentBitmap = bmp;
                    ivPage.animate().cancel();
                    ivPage.setTranslationX(0f);
                    ivPage.setTranslationY(0f);
                    ivPage.setScaleX(1f);
                    ivPage.setScaleY(1f);
                    ivPage.setAlpha(1f);
                    ivPage.setImageBitmap(bmp);
                    if (old != null && old != bmp && !old.isRecycled()) {
                        old.recycle();
                    }
                    // 1.9.3 Optional smooth page change for PDF bitmaps: slide + fade-in in turn direction.
                    int previousPage = lastRenderedPage;
                    boolean animate = previousPage >= 0 && safeIdx != previousPage
                            && AppPrefs.isPageTurnAnimationEnabled(this);
                    if (animate) {
                        float distance = ivPage.getWidth() > 0 ? ivPage.getWidth() * 0.22f : 96f;
                        ivPage.setTranslationX(safeIdx > previousPage ? distance : -distance);
                        ivPage.setAlpha(0f);
                        ivPage.animate()
                                .translationX(0f)
                                .alpha(1f)
                                .setDuration(220L)
                                .setInterpolator(new DecelerateInterpolator())
                                .start();
                    }
                    lastRenderedPage = safeIdx;
                    currentPage = safeIdx;
                    tvPageSize.setText(size.width + "×" + size.height + " pt");
                    tvPageIndicator.setText("第 " + (safeIdx + 1) + " / " + pageCount + " 页");
                    updateFooterStats(safeIdx);
                    syncSeekControlsIfReady();
                    saveProgress();
                    if (countPageTurn && bookRecord != null) {
                        // PDF pages are bitmaps, so only the page turn itself is counted (chars stay 0).
                        ReadingStatsTracker.getInstance().onPageTurn(bookRecord.id);
                    }
                    if (undoTo != null) {
                        showUndoBar(undoTo);
                    }
                });
            } catch (PdfKitException e) {
                runOnUiThread(() -> {
                    if (isFinishing() || requestId != renderRequestId) return;
                    progressBar.setVisibility(View.GONE);
                    showError(BookImporter.mapPdfError(e.code));
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (isFinishing() || requestId != renderRequestId) return;
                    progressBar.setVisibility(View.GONE);
                    showError("渲染 PDF 页面失败");
                });
            }
        });
    }

    /**
     * 1.12.0: after pinch-zoom ends, re-render the current page at the new zoom so it stays
     * sharp. Keeps the current zoom scale/pan and current bitmap visible until the new one arrives.
     */
    private void rerenderAtCurrentZoom() {
        if (pdfBook == null || pageCount == 0 || ivPage == null || pdfCanvas == null) return;
        int baseW = Math.max(240, pdfCanvas.getWidth() - 16);
        int baseH = Math.max(320, pdfCanvas.getHeight() - 16);
        int[] target = PdfPageTransform.computeRenderTarget(baseW, baseH, currentZoom);
        final int requestId = ++renderRequestId;
        final int safeIdx = Math.max(0, Math.min(currentPage, pageCount - 1));
        final PdfBook book = pdfBook;
        progressBar.setVisibility(View.VISIBLE);
        pdfThread.execute(() -> {
            try {
                Bitmap bmp = book.renderPage(safeIdx, target[0], target[1]);
                runOnUiThread(() -> {
                    if (isFinishing() || requestId != renderRequestId) {
                        if (bmp != null && !bmp.isRecycled()) bmp.recycle();
                        return;
                    }
                    progressBar.setVisibility(View.GONE);
                    tvError.setVisibility(View.GONE);
                    Bitmap old = currentBitmap;
                    currentBitmap = bmp;
                    ivPage.setImageBitmap(bmp);
                    if (old != null && old != bmp && !old.isRecycled()) {
                        old.recycle();
                    }
                    ivPage.setScaleX(currentZoom);
                    ivPage.setScaleY(currentZoom);
                    clampAndSetTranslation(ivPage.getTranslationX(), ivPage.getTranslationY());
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (isFinishing() || requestId != renderRequestId) return;
                    progressBar.setVisibility(View.GONE);
                });
            }
        });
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
        if (pageCount == 0) return;
        if (currentPage + 1 < pageCount) {
            renderPage(currentPage + 1, true);
        } else {
            Toast.makeText(this, "已经是最后一页", Toast.LENGTH_SHORT).show();
        }
    }

    private void turnPrevPage() {
        if (pageCount == 0) return;
        if (currentPage > 0) {
            renderPage(currentPage - 1, true);
        } else {
            Toast.makeText(this, "已经是第一页", Toast.LENGTH_SHORT).show();
        }
    }

    private void showJumpDialog() {
        if (pageCount == 0) return;
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("1 - " + pageCount);
        new AlertDialog.Builder(this)
                .setTitle("跳转到指定页")
                .setView(input)
                .setPositiveButton("跳转", (d, w) -> {
                    String s = input.getText().toString().trim();
                    if (s.isEmpty()) return;
                    try {
                        int p = Integer.parseInt(s) - 1;
                        if (p >= 0 && p < pageCount) {
                            if (overlaysVisible) toggleOverlays();
                            jumpToPageWithUndo(p);
                        } else {
                            Toast.makeText(this, "页码范围：1-" + pageCount, Toast.LENGTH_SHORT).show();
                        }
                    } catch (NumberFormatException ignored) {
                    }
                })
                .setNegativeButton("取消", null)
                .show();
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
    }

    // --- 1.11.0 accidental-touch rollback / seek bar / footer estimate ---

    private void jumpToPageWithUndo(int targetPage) {
        if (pageCount == 0) return;
        int target = Math.max(0, Math.min(targetPage, pageCount - 1));
        if (target == currentPage) return;
        ReadingHistoryStack.Position origin = new ReadingHistoryStack.Position(currentPage, 0);
        historyStack.push(origin.chapter, origin.offset);
        renderPage(target, true, origin);
    }

    private void showUndoBar(ReadingHistoryStack.Position origin) {
        if (undoBar == null) return;
        undoBar.show(() -> restorePosition(origin));
    }

    private void restorePosition(ReadingHistoryStack.Position pos) {
        if (pageCount == 0 || pos == null) return;
        int target = Math.max(0, Math.min(pos.chapter, pageCount - 1));
        if (target == currentPage) return;
        renderPage(target, true);
    }

    private void setupSeekControls() {
        progressSeekBar = findViewById(R.id.sb_reader_progress);
        tvSeekPreview = findViewById(R.id.tv_seek_preview);
        if (progressSeekBar == null) return;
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
    }

    private int seekValueForPage(int pageIndex) {
        if (pageCount <= 1) return 1000;
        int safe = Math.max(0, Math.min(pageIndex, pageCount - 1));
        return (int) Math.max(0L, Math.min(1000L, Math.round(safe * 1000.0 / (pageCount - 1))));
    }

    private int pageForSeekValue(int progress) {
        if (pageCount <= 1) return 0;
        int clamped = Math.max(0, Math.min(1000, progress));
        return (int) Math.max(0L, Math.min(pageCount - 1L,
                Math.round(clamped / 1000.0 * (pageCount - 1))));
    }

    private void syncSeekControlsIfReady() {
        if (progressSeekBar == null || trackingSeekBar) return;
        if (pageCount == 0) {
            updateSeekPreview(0);
            return;
        }
        int value = seekValueForPage(currentPage);
        syncingSeekBar = true;
        progressSeekBar.setProgress(value);
        syncingSeekBar = false;
        updateSeekPreview(value);
    }

    private void updateSeekPreview(int progress) {
        if (tvSeekPreview == null) return;
        if (pageCount == 0) {
            tvSeekPreview.setText("拖动选择页码");
            return;
        }
        int clamped = Math.max(0, Math.min(1000, progress));
        int page = pageForSeekValue(clamped);
        int pct = Math.max(0, Math.min(100, Math.round((page + 1) * 100f / pageCount)));
        tvSeekPreview.setText("第 " + (page + 1) + " / " + pageCount + " 页 · 已读 " + pct + "%");
    }

    private void commitSeek(int progress) {
        if (pageCount == 0) return;
        int target = pageForSeekValue(progress);
        if (overlaysVisible) toggleOverlays();
        jumpToPageWithUndo(target);
    }

    private void updateFooterStats(int pageIndex) {
        if (tvProgressStats == null || pageCount <= 0) return;
        int safePage = Math.max(0, Math.min(pageIndex, pageCount - 1));
        int pct = Math.max(0, Math.min(100, Math.round((safePage + 1) * 100f / pageCount)));
        boolean finished = safePage >= pageCount - 1;
        int remainingPages = finished ? 0 : Math.max(0, pageCount - 1 - safePage);
        float rate = ReadingSpeedEstimator.getPagesPerMinute(this);
        float remainingMinutes = remainingPages / Math.max(0.05f, rate);
        tvProgressStats.setText(ReadingSpeedEstimator.formatProgressLine(
                pct, remainingMinutes, true));
    }

    private void showError(String msg) {
        tvError.setText(msg);
        tvError.setVisibility(View.VISIBLE);
    }

    private void saveProgress() {
        if (bookRecord == null || pageCount == 0) return;
        int safePage = Math.max(0, Math.min(currentPage, pageCount - 1));
        String label = "第 " + (safePage + 1) + "/" + pageCount + " 页";
        float percent = (safePage + 1) * 100f / pageCount;
        ReadingPositionStore.save(this, bookRecord.id, safePage, 0, label,
                Math.max(0f, Math.min(100f, percent)));
    }
}
