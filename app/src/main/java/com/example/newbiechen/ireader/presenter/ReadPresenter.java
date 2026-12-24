package com.example.newbiechen.ireader.presenter;


import com.example.newbiechen.ireader.presenter.contract.ReadContract;
import com.example.newbiechen.ireader.ui.base.RxPresenter;
import com.example.newbiechen.ireader.widget.page.TxtChapter;

import java.util.List;

/**
 * Created by newbiechen on 17-5-16.
 * 阶段 1：在线章节下载已移除。本地书籍的章节正文就在文件里，
 * loadChapter 只负责通知 UI「章节就绪」，不再走网络。
 */

public class ReadPresenter extends RxPresenter<ReadContract.View>
        implements ReadContract.Presenter {

    @Override
    public void loadCategory(String bookId) {
        // 本地书：章节由 LocalPageLoader 解析，无需网络
    }

    @Override
    public void loadChapter(String bookId, List<TxtChapter> bookChapters) {
        // 本地书：章节正文即文件内容，直接标记完成
        mView.finishChapter();
    }
}
