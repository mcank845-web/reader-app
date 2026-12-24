package com.example.newbiechen.ireader.ui.activity;

import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.example.newbiechen.ireader.R;
import com.example.newbiechen.ireader.service.TomatoService;
import com.example.newbiechen.ireader.utils.SharedPreUtils;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 下载器页（阶段 4）：Tomato 下载器 WebView。
 * - 端口探测（Socket）**全部在后台线程**——主线程网络会抛 NetworkOnMainThreadException（回炉单 P0-①）
 * - 等端口真通再 loadUrl；失败显示原因，不骗人
 */
public class DownloadActivity extends AppCompatActivity {
    private WebView mWebView;
    private ProgressBar mPbLoading;
    private TextView mTvStatus;
    private Button mBtnSettings;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mNetExecutor = Executors.newSingleThreadExecutor();

    private boolean mTomatoRunning = false;
    private boolean mLoadUrlCalled = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_download);

        mWebView = findViewById(R.id.activity_download_webview);
        mPbLoading = findViewById(R.id.activity_download_pb_loading);
        mTvStatus = findViewById(R.id.activity_download_tv_status);
        mBtnSettings = findViewById(R.id.activity_download_btn_settings);

        configureWebView();

        mBtnSettings.setOnClickListener(v -> showSettingsDialog());
        findViewById(R.id.activity_download_btn_restart)
                .setOnClickListener(v -> restartTomato());

        if (TomatoService.isRunning()) {
            // attachRunning 也走后台探测（端口探测 = 网络）
            probePortThenLoad(true);
        } else {
            startTomatoAndWait();
        }
    }

    private void configureWebView() {
        WebSettings settings = mWebView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        mWebView.setBackgroundColor(Color.WHITE);
        mWebView.setWebViewClient(new WebViewClient());
    }

    /** 启动服务 → 后台轮询端口 → 主线程回调 loadWebView / 报错 */
    private void startTomatoAndWait() {
        mTomatoRunning = false;
        mLoadUrlCalled = false;
        mPbLoading.setVisibility(View.VISIBLE);
        setStatus("正在启动下载器…");
        TomatoService.start(this);
        probePortThenLoad(false);
    }

    /** 后台线程探测端口（绝不在主线程做网络）；通了回主线程 loadWebView */
    private void probePortThenLoad(boolean attachMode) {
        mNetExecutor.execute(() -> {
            String error = null;
            boolean portOpen = false;
            for (int attempt = 0; attempt <= 12; ++attempt) {
                if (isPortOpen()) {
                    portOpen = true;
                    break;
                }
                if (!attachMode && !TomatoService.isRunning() && attempt > 0) {
                    error = TomatoService.getLastError();
                    if (error == null || error.isEmpty()) {
                        error = "服务器未启动";
                    }
                    break;
                }
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            final boolean ok = portOpen;
            final String failReason = error;
            mHandler.post(() -> {
                if (ok) {
                    loadWebView();
                } else if (failReason != null) {
                    mPbLoading.setVisibility(View.GONE);
                    setStatus("下载器启动失败：" + failReason);
                    Toast.makeText(this, "下载器启动失败：" + failReason,
                            Toast.LENGTH_LONG).show();
                } else {
                    mPbLoading.setVisibility(View.GONE);
                    setStatus("下载器未响应，请点「重启」");
                }
            });
        });
    }

    /** TCP 连 127.0.0.1:18423（**仅后台线程调用**），连上 = Web UI 端口真的在听 */
    private boolean isPortOpen() {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress("127.0.0.1", TomatoService.WEB_PORT), 400);
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void loadWebView() {
        if (mLoadUrlCalled) return;
        mLoadUrlCalled = true;
        mWebView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                mPbLoading.setVisibility(View.GONE);
                mTomatoRunning = true;
                setStatus("下载器运行中");
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                       android.webkit.WebResourceError error) {
                super.onReceivedError(view, request, error);
                mPbLoading.setVisibility(View.GONE);
                mTomatoRunning = false;
                // 状态别骗人：加载失败就是未响应，不写「运行中」
                setStatus("下载器未响应，请点「重启」");
            }
        });
        mWebView.loadUrl(TomatoService.URL);
    }

    private void restartTomato() {
        TomatoService.stop(this);
        mTomatoRunning = false;
        mLoadUrlCalled = false;
        mPbLoading.setVisibility(View.VISIBLE);
        setStatus("正在重启下载器…");
        mWebView.stopLoading();
        mHandler.postDelayed(this::startTomatoAndWait, 600);
    }

    private void showSettingsDialog() {
        View view = getLayoutInflater().inflate(R.layout.dialog_tomato_setting, null);
        EditText etPassword = view.findViewById(R.id.tomato_setting_et_password);
        TextView tvPort = view.findViewById(R.id.tomato_setting_tv_port);
        TextView tvDataDir = view.findViewById(R.id.tomato_setting_tv_data_dir);

        tvPort.setText(String.valueOf(TomatoService.WEB_PORT));
        tvDataDir.setText(new java.io.File(getFilesDir(), "tomato").getAbsolutePath());
        etPassword.setText(SharedPreUtils.getInstance().getString("tomato_password"));

        new AlertDialog.Builder(this)
                .setTitle("下载器设置")
                .setView(view)
                .setPositiveButton("保存并重启", (d, w) -> {
                    String pwd = etPassword.getText().toString().trim();
                    SharedPreUtils.getInstance().putString("tomato_password", pwd);
                    restartTomato();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void setStatus(String text) {
        mTvStatus.setText(text);
    }

    @Override
    public void onBackPressed() {
        if (mWebView.canGoBack()) {
            mWebView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mTomatoRunning && !TomatoService.isRunning()) {
            // 强制停止后回来：重新拉起（同样走后台探测）
            setStatus("正在重新启动下载器…");
            startTomatoAndWait();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mNetExecutor.shutdownNow();
    }
}
