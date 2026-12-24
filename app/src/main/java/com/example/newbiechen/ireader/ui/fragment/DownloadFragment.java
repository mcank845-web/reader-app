package com.example.newbiechen.ireader.ui.fragment;

import android.content.Intent;
import android.os.Bundle;

import androidx.fragment.app.Fragment;

import com.example.newbiechen.ireader.R;
import com.example.newbiechen.ireader.ui.activity.DownloadActivity;
import com.example.newbiechen.ireader.ui.base.BaseFragment;

/**
 * 下载页（阶段 1：先占位；阶段 4 接入 Tomato 下载器 WebView）
 */
public class DownloadFragment extends BaseFragment {
    @Override
    protected int getContentId() {
        return R.layout.fragment_download;
    }

    @Override
    protected void initWidget(Bundle savedInstanceState) {
        super.initWidget(savedInstanceState);
    }

    @Override
    protected void initClick() {
        super.initClick();
        android.widget.Button btn = getView().findViewById(R.id.fragment_download_btn_open);
        if (btn != null) {
            btn.setOnClickListener(v ->
                    startActivity(new Intent(getContext(), DownloadActivity.class)));
        }
    }
}
