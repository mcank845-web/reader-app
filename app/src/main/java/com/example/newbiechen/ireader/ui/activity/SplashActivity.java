package com.example.newbiechen.ireader.ui.activity;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import android.widget.TextView;

import com.example.newbiechen.ireader.R;

/**
 * 启动页（阶段 1：不再请求存储权限 —— 导入走 SAF，无需存储权限）。
 * 直接跳主页。
 */
public class SplashActivity extends AppCompatActivity {
    private static final int WAIT_TIME = 300;

    private TextView mTvSkip;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private Runnable mSkipRunnable;

    private boolean isSkip = false;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_splash);
        mTvSkip = findViewById(R.id.splash_tv_skip);
        mSkipRunnable = this::skipToMain;
        mTvSkip.postDelayed(mSkipRunnable, WAIT_TIME);
        mTvSkip.setOnClickListener(view -> skipToMain());
    }

    private synchronized void skipToMain() {
        if (!isSkip) {
            isSkip = true;
            mTvSkip.removeCallbacks(mSkipRunnable);
            startActivity(new android.content.Intent(this, MainActivity.class));
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        isSkip = true;
        if (mTvSkip != null) {
            mTvSkip.removeCallbacks(mSkipRunnable);
        }
    }
}
