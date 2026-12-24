package com.example.newbiechen.ireader.presenter;

import com.example.newbiechen.ireader.model.bean.CollBookBean;
import com.example.newbiechen.ireader.model.local.BookRepository;
import com.example.newbiechen.ireader.presenter.contract.BookShelfContract;
import com.example.newbiechen.ireader.ui.base.RxPresenter;

import java.util.List;

/**
 * Created by newbiechen on 17-5-8.
 * 书架 presenter（阶段 1：在线推荐/更新已移除，只剩本地书架刷新）
 */

public class BookShelfPresenter extends RxPresenter<BookShelfContract.View>
        implements BookShelfContract.Presenter {
    private static final String TAG = "BookShelfPresenter";

    @Override
    public void refreshCollBooks() {
        List<CollBookBean> collBooks = BookRepository
                .getInstance().getCollBooks();
        mView.finishRefresh(collBooks);
    }
}
