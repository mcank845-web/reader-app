package com.example.newbiechen.ireader.ui.activity;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.example.newbiechen.ireader.R;
import com.example.newbiechen.ireader.model.bean.CollBookBean;
import com.example.newbiechen.ireader.model.local.BookRepository;
import com.example.newbiechen.ireader.utils.SharedPreUtils;
import io.github.mcank845.pdfkit.PdfBook;
import io.github.mcank845.pdfkit.PdfKit;
import io.github.mcank845.pdfkit.PdfKitException;
import io.github.mcank845.pdfkit.PageSize;

import java.io.File;

/**
 * PDF 阅读页（阶段 2）：系统 PdfRenderer 封装（pdfkit 模块）。
 * - SAF 导入的 PDF 已复制到 App 私有目录（cover 字段 = 文件路径）
 * - 后台线程 open / renderPage，主线程显示
 * - 进度（页码）按书记忆，退出重进还在
 */
public class PdfReadActivity extends AppCompatActivity {
    private static final String TAG = "PdfReadActivity";

    private CollBookBean mCollBook;
    private File mPdfFile;

    private ImageView mIvPage;
    private ProgressBar mPbLoading;
    private TextView mTvIndicator;
    private Button mBtnPre;
    private Button mBtnNext;

    private PdfBook mPdfBook;
    private int mPageCount = 0;
    private int mCurPage = 0;
    private Bitmap mCurBitmap;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService mRenderExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private final Runnable mRenderTask = new Runnable() {
        @Override
        public void run() {
            renderCurrentPage();
        }
    };

    public static void startActivity(android.content.Context ctx, CollBookBean bean) {
        ctx.startActivity(new android.content.Intent(ctx, PdfReadActivity.class)
                .putExtra(PdfReadActivity.class.getName(), bean));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pdf_read);

        mCollBook = getIntent().getParcelableExtra(PdfReadActivity.class.getName());
        if (mCollBook == null || mCollBook.getCover() == null) {
            Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        mPdfFile = new File(mCollBook.getCover());

        Toolbar toolbar = findViewById(R.id.toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            if (getSupportActionBar() != null) {
                getSupportActionBar().setTitle(mCollBook.getTitle());
                getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            }
        }

        mIvPage = findViewById(R.id.pdf_read_iv_page);
        mPbLoading = findViewById(R.id.pdf_read_pb_loading);
        mTvIndicator = findViewById(R.id.pdf_read_tv_indicator);
        mBtnPre = findViewById(R.id.pdf_read_btn_pre);
        mBtnNext = findViewById(R.id.pdf_read_btn_next);

        mBtnPre.setOnClickListener(v -> gotoPage(mCurPage - 1));
        mBtnNext.setOnClickListener(v -> gotoPage(mCurPage + 1));

        openPdf();
    }

    /** 打开 PDF（后台线程） */
    private void openPdf() {
        showLoading(true);
        new Thread(() -> {
            try {
                mPdfBook = PdfKit.open(mPdfFile);
                mPageCount = mPdfBook.getPageCount();
                mCurPage = loadProgress();
                if (mCurPage >= mPageCount) mCurPage = 0;
                mMainHandler.post(this::renderCurrentPage);
            } catch (PdfKitException e) {
                mMainHandler.post(() -> showError(e));
            } catch (RuntimeException e) {
                mMainHandler.post(() -> showError(new PdfKitException("CORRUPT", e.getMessage())));
            }
        }, "pdf-open").start();
    }

    /** 后台渲染 + 主线程显示（renderPage 是重活，绝不能上主线程） */
    private void renderCurrentPage() {
        if (mPdfBook == null) return;
        final int targetWidth = mIvPage.getWidth() > 0 ? mIvPage.getWidth() : 1080;
        mRenderExecutor.execute(() -> {
            try {
                Bitmap bmp = mPdfBook.renderPage(mCurPage, targetWidth, 0);
                PageSize size = mPdfBook.getPageSize(mCurPage);
                mMainHandler.post(() -> {
                    Bitmap old = mCurBitmap;
                    mCurBitmap = bmp;
                    mIvPage.setImageBitmap(bmp);
                    if (old != null) old.recycle();
                    mTvIndicator.setText(String.format("%d / %d（%d×%d pt）",
                            mCurPage + 1, mPageCount, (int) size.getWidth(), (int) size.getHeight()));
                    mBtnPre.setEnabled(mCurPage > 0);
                    mBtnNext.setEnabled(mCurPage < mPageCount - 1);
                    showLoading(false);
                });
            } catch (PdfKitException e) {
                mMainHandler.post(() -> showError(e));
            }
        });
    }

    private void gotoPage(int page) {
        if (page < 0 || page >= mPageCount) return;
        mCurPage = page;
        saveProgress();
        mMainHandler.post(mRenderTask);
    }

    private void showLoading(boolean loading) {
        mPbLoading.setVisibility(loading ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    private void showError(PdfKitException e) {
        showLoading(false);
        String msg;
        switch (e.code) {
            case PdfKitException.NOT_PDF: msg = "不是有效的 PDF 文件"; break;
            case PdfKitException.CORRUPT: msg = "PDF 文件已损坏"; break;
            case PdfKitException.ENCRYPTED: msg = "PDF 已加密，暂不支持"; break;
            case PdfKitException.IO: msg = "文件读取失败"; break;
            case PdfKitException.BAD_INDEX: msg = "页码错误"; break;
            default: msg = "打开失败：" + e.getMessage(); break;
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        finish();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    @Override
    protected void onStop() {
        super.onStop();
        saveProgress();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (mCurBitmap != null) {
            mCurBitmap.recycle();
            mCurBitmap = null;
        }
        mRenderExecutor.execute(() -> {
            if (mPdfBook != null) {
                try { mPdfBook.close(); } catch (Exception ignored) {}
            }
        });
        mRenderExecutor.shutdown();
    }

    private int loadProgress() {
        return SharedPreUtils.getInstance()
                .getInt("pdf_page_" + mCollBook.get_id(), 0);
    }

    private void saveProgress() {
        SharedPreUtils.getInstance()
                .putInt("pdf_page_" + mCollBook.get_id(), mCurPage);
        // 回写书架卡：页码进度（书架「阅读进度」不再停留在「开始阅读」）
        if (mPageCount > 0) {
            mCollBook.setLastChapter("第 " + (mCurPage + 1) + " / " + mPageCount + " 页");
            BookRepository.getInstance().saveCollBook(mCollBook);
        }
    }
}
