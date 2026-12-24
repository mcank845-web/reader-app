package com.example.newbiechen.ireader.ui.activity;

import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.drawerlayout.widget.DrawerLayout;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.example.newbiechen.ireader.R;
import com.example.newbiechen.ireader.model.bean.CollBookBean;
import com.example.newbiechen.ireader.model.local.BookRepository;
import com.example.newbiechen.ireader.model.local.ReadSettingManager;
import com.example.newbiechen.ireader.utils.SharedPreUtils;
import io.github.mcank845.epubkit.BookInfo;
import io.github.mcank845.epubkit.ChapterRef;
import io.github.mcank845.epubkit.EpubBook;
import io.github.mcank845.epubkit.EpubKit;
import io.github.mcank845.epubkit.EpubKitException;
import static io.github.mcank845.epubkit.EpubKitException.Code.*;
import io.github.mcank845.epubkit.Page;
import io.github.mcank845.epubkit.PageParams;
import io.github.mcank845.epubkit.TocNode;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * EPUB 阅读页（阶段 3）：epubkit 引擎。
 * - 后台线程 open / getChapterText / paginate
 * - 目录抽屉（nav/ncx）、上一章/下一章、按页显示
 * - 进度记忆：chapterIndex + 字符偏移（SharedPre，按书 id）
 */
public class EpubReadActivity extends AppCompatActivity {
    private static final String TAG = "EpubReadActivity";

    private CollBookBean mCollBook;
    private File mEpubFile;

    private DrawerLayout mDrawer;
    private ListView mLvToc;
    private TextView mTvContent;
    private TextView mTvIndicator;
    private ProgressBar mPbLoading;

    private EpubBook mEpubBook;
    private int mChapterCount = 0;
    private final List<ChapterRef> mChapters = new ArrayList<>();
    private final List<TocEntry> mToc = new ArrayList<>();
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private int mCurChapter = 0;
    private List<Page> mPages = new ArrayList<>();
    private int mCurPage = 0;

    private static final class TocEntry {
        final String title;
        final int chapterIndex;
        TocEntry(String title, int chapterIndex) {
            this.title = title;
            this.chapterIndex = chapterIndex;
        }
    }

    public static void startActivity(android.content.Context ctx, CollBookBean bean) {
        ctx.startActivity(new android.content.Intent(ctx, EpubReadActivity.class)
                .putExtra(EpubReadActivity.class.getName(), bean));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_epub_read);

        mCollBook = getIntent().getParcelableExtra(EpubReadActivity.class.getName());
        if (mCollBook == null || mCollBook.getCover() == null) {
            Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        mEpubFile = new File(mCollBook.getCover());

        Toolbar toolbar = findViewById(R.id.toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            if (getSupportActionBar() != null) {
                getSupportActionBar().setTitle(mCollBook.getTitle());
                getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            }
        }
        toolbar.setNavigationOnClickListener(v -> mDrawer.openDrawer(Gravity.START));

        mDrawer = findViewById(R.id.epub_read_dl);
        mLvToc = findViewById(R.id.epub_drawer_lv_toc);
        mTvContent = findViewById(R.id.epub_read_tv_content);
        mTvIndicator = findViewById(R.id.epub_read_tv_indicator);
        mPbLoading = findViewById(R.id.activity_epub_read_pb_loading);

        findViewById(R.id.epub_read_btn_pre_page).setOnClickListener(v -> gotoPage(mCurPage - 1));
        findViewById(R.id.epub_read_btn_next_page).setOnClickListener(v -> gotoPage(mCurPage + 1));
        findViewById(R.id.epub_read_btn_pre_chapter).setOnClickListener(v -> gotoChapter(mCurChapter - 1));
        findViewById(R.id.epub_read_btn_next_chapter).setOnClickListener(v -> gotoChapter(mCurChapter + 1));

        applyNightMode();
        openEpub();
    }

    /** 打开 EPUB（后台线程）：解析结构 + 封面落盘 + 目录 */
    private void openEpub() {
        showLoading(true);
        mExecutor.execute(() -> {
            try {
                mEpubBook = EpubKit.open(mEpubFile);

                // 元数据：更新书架卡（书名 / 作者 / 封面）
                BookInfo info = mEpubBook.getInfo();
                if (info != null) {
                    if (info.getTitle() != null && !info.getTitle().isEmpty()) {
                        mCollBook.setTitle(info.getTitle());
                    }
                    if (info.getAuthor() != null && !info.getAuthor().isEmpty()) {
                        mCollBook.setAuthor(info.getAuthor());
                    }
                    File coverFile = saveCover(info.getCover());
                    if (coverFile != null) {
                        // 书文件路径（cover）保持不变；封面图存 coverImage（回炉单 P0-②）
                        mCollBook.setCoverImage(coverFile.getAbsolutePath());
                    }
                    BookRepository.getInstance().saveCollBook(mCollBook);
                }

                mChapterCount = mEpubBook.getChapterCount();
                for (int i = 0; i < mChapterCount; ++i) {
                    ChapterRef ref = mEpubBook.getChapter(i);
                    mChapters.add(ref == null ? new ChapterRef("", "") : ref);
                }
                flattenToc(mEpubBook.getToc());

                // 恢复进度
                int[] pos = loadProgress();
                mCurChapter = Math.max(0, Math.min(pos[0], mChapterCount - 1));
                mMainHandler.post(() -> {
                    mLvToc.setAdapter(new ArrayAdapter<>(this,
                            android.R.layout.simple_list_item_1,
                            tocTitles()));
                    mLvToc.setOnItemClickListener((parent, view, position, id) -> {
                        mDrawer.closeDrawers();
                        gotoChapter(mToc.get(position).chapterIndex);
                    });
                    loadChapter(mCurChapter, pos[1]);
                });
            } catch (EpubKitException e) {
                mMainHandler.post(() -> showError(e));
            } catch (RuntimeException e) {
                mMainHandler.post(() -> showError(new EpubKitException("CORRUPT", e.getMessage())));
            }
        });
    }

    private void flattenToc(List<TocNode> nodes) {
        if (nodes == null) return;
        for (TocNode node : nodes) {
            if (node.getChapterIndex() >= 0) {
                mToc.add(new TocEntry(node.getTitle(), node.getChapterIndex()));
            }
            flattenToc(node.getChildren());
        }
    }

    private List<String> tocTitles() {
        List<String> titles = new ArrayList<>(mToc.size());
        for (TocEntry e : mToc) titles.add(e.title);
        return titles;
    }

    /** 章节正文（后台）→ 分页 → 显示第 0 页 */
    private void loadChapter(final int chapterIndex, final int charOffset) {
        showLoading(true);
        mExecutor.execute(() -> {
            try {
                android.text.Spanned text = mEpubBook.getChapterText(chapterIndex);
                mCurText = text;
                PageParams params = buildPageParams();
                List<Page> pages = mEpubBook.paginate(text, params);
                mPages = pages;
                int page = 0;
                if (charOffset > 0) {
                    for (int i = 0; i < pages.size(); ++i) {
                        if (pages.get(i).getStart() <= charOffset) page = i;
                        else break;
                    }
                }
                mCurChapter = chapterIndex;
                mCurPage = page;
                mMainHandler.post(this::showCurrentPage);
            } catch (EpubKitException e) {
                mMainHandler.post(() -> showError(e));
            } catch (RuntimeException e) {
                mMainHandler.post(() -> showError(new EpubKitException("CORRUPT", e.getMessage())));
            }
        });
    }

    private PageParams buildPageParams() {
        int w = mTvContent.getWidth() > 0 ? mTvContent.getWidth() - 32 : 1080;
        int h = mTvContent.getHeight() > 0 ? mTvContent.getHeight() - 32 : 1400;
        return new PageParams.Builder()
                .widthPx(w)
                .heightPx(h)
                .fontSizePx(ReadSettingManager.getInstance().getTextSize())
                .lineSpacingMultiplier(1.3f)
                .build();
    }

    private void showCurrentPage() {
        if (mPages.isEmpty()) {
            mTvContent.setText("");
            mTvIndicator.setText("本章无内容");
            showLoading(false);
            return;
        }
        Page page = mPages.get(mCurPage);
        String content = page.extract(currentChapterText());
        mTvContent.setText(content);
        mTvContent.setTypeface(null, Typeface.NORMAL);
        ChapterRef ref = mCurChapter < mChapters.size() ? mChapters.get(mCurChapter) : null;
        String title = ref != null && ref.getTitle() != null ? ref.getTitle() : ("第 " + (mCurChapter + 1) + " 章");
        mTvIndicator.setText(String.format("%s · 第 %d / %d 页", title, mCurPage + 1, mPages.size()));
        showLoading(false);
        saveProgress();
    }

    /** extract 拿到的是纯文本；正文文本缓存于内存，供翻页复用 */
    private android.text.Spanned currentChapterText() {
        // paginate 与 extract 都在主线程外完成；这里缓存最后一次渲染文本
        return mCurText;
    }

    private android.text.Spanned mCurText;

    private void gotoPage(int page) {
        if (mPages.isEmpty()) return; // 空章不翻页（防越界）
        if (page < 0) {
            if (mCurChapter > 0) {
                gotoChapter(mCurChapter - 1, mPages.get(mPages.size() - 1).getEnd() - 1);
            }
            return;
        }
        if (page >= mPages.size()) {
            if (mCurChapter < mChapterCount - 1) {
                gotoChapter(mCurChapter + 1, 0);
            }
            return;
        }
        mCurPage = page;
        showCurrentPage();
    }

    private void gotoChapter(int chapter) {
        gotoChapter(chapter, 0);
    }

    private void gotoChapter(int chapter, int charOffset) {
        if (chapter < 0 || chapter >= mChapterCount) return;
        loadChapter(chapter, charOffset);
    }

    private File saveCover(byte[] cover) {
        if (cover == null || cover.length == 0) return null;
        try {
            File dir = mEpubFile.getParentFile();
            if (dir == null) return null;
            File file = new File(dir, "cover" + getCoverSuffix(cover));
            FileOutputStream out = new FileOutputStream(file);
            out.write(cover);
            out.close();
            return file;
        } catch (Exception e) {
            return null;
        }
    }

    private String getCoverSuffix(byte[] cover) {
        if (cover.length > 4 && cover[0] == (byte) 0x89 && cover[1] == 'P' && cover[2] == 'N' && cover[3] == 'G') {
            return ".png";
        }
        return ".jpg";
    }

    private void applyNightMode() {
        if (ReadSettingManager.getInstance().isNightMode()) {
            mTvContent.setBackgroundColor(0xFF000000);
            mTvContent.setTextColor(0xFFCCCCCC);
        } else {
            mTvContent.setBackgroundColor(0xFFFFFFFF);
            mTvContent.setTextColor(0xFF000000);
        }
    }

    private void showLoading(boolean loading) {
        if (mPbLoading != null) {
            mPbLoading.setVisibility(loading ? View.VISIBLE : View.GONE);
        }
    }

    private void showError(EpubKitException e) {
        showLoading(false);
        String msg;
        switch (e.getErrorCode()) {
            case NOT_EPUB: msg = "不是有效的 EPUB 文件"; break;
            case CORRUPT: msg = "EPUB 文件已损坏"; break;
            case ENCRYPTED: msg = "EPUB 已加密，暂不支持"; break;
            case IO: msg = "文件读取失败"; break;
            case UNSUPPORTED: msg = "不支持的 EPUB 版本"; break;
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
        mExecutor.execute(() -> {
            if (mEpubBook != null) {
                try { mEpubBook.close(); } catch (Exception ignored) {}
            }
        });
        mExecutor.shutdown();
    }

    private int[] loadProgress() {
        int chapter = SharedPreUtils.getInstance()
                .getInt("epub_chapter_" + mCollBook.get_id(), 0);
        int offset = SharedPreUtils.getInstance()
                .getInt("epub_offset_" + mCollBook.get_id(), 0);
        return new int[]{chapter, offset};
    }

    private void saveProgress() {
        int offset = mCurPage < mPages.size() ? mPages.get(mCurPage).getStart() : 0;
        SharedPreUtils.getInstance()
                .putInt("epub_chapter_" + mCollBook.get_id(), mCurChapter);
        SharedPreUtils.getInstance()
                .putInt("epub_offset_" + mCollBook.get_id(), offset);
        // 回写书架卡：当前章标题（书架「阅读进度」不再停留在「开始阅读」）
        ChapterRef ref = mCurChapter < mChapters.size() ? mChapters.get(mCurChapter) : null;
        if (ref != null && ref.getTitle() != null && !ref.getTitle().isEmpty()) {
            mCollBook.setLastChapter(ref.getTitle());
            BookRepository.getInstance().saveCollBook(mCollBook);
        }
    }
}
