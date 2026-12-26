package io.github.mcank845.reader.ui;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.appbar.MaterialToolbar;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.service.TomatoService;
import io.github.mcank845.reader.util.SystemBarsHelper;

/**
 * Hosts the Tomato local Web UI (http://127.0.0.1:18423/).
 * All TCP port probing executes strictly on a background thread (never main thread).
 */
public class DownloadActivity extends AppCompatActivity {
    private static final int REQ_NOTIF_PERM = 1001;
    private static final int MAX_PROBE_ATTEMPTS = 24;
    private static final long PROBE_INTERVAL_MS = 500;

    private TextView tvStatus;
    private WebView webView;
    private LinearLayout panelState;
    private ProgressBar progressLoading;
    private TextView tvStateMessage;
    private LinearLayout panelActions;

    private final ExecutorService probeExecutor = Executors.newSingleThreadExecutor();
    private final AtomicInteger probeGeneration = new AtomicInteger(0);
    private boolean pageLoaded = false;
    private boolean mainFrameError = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Dark archive style uses light status/navigation bar icons.
        SystemBarsHelper.applyAppThemeSystemBars(this);
        setContentView(R.layout.activity_download);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.inflateMenu(R.menu.menu_download);
        toolbar.setOnMenuItemClickListener(this::onMenuItemClick);
        SystemBarsHelper.applyStandardInsets(
                findViewById(R.id.root),
                toolbar,
                findViewById(R.id.content_host));

        tvStatus = findViewById(R.id.tv_status);
        webView = findViewById(R.id.web_view);
        panelState = findViewById(R.id.panel_state);
        progressLoading = findViewById(R.id.progress_loading);
        tvStateMessage = findViewById(R.id.tv_state_message);
        panelActions = findViewById(R.id.panel_actions);

        findViewById(R.id.btn_retry).setOnClickListener(v -> restartServiceAndProbe());
        findViewById(R.id.btn_open_settings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));

        configureWebView();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView.getVisibility() == View.VISIBLE && webView.canGoBack()) {
                    webView.goBack();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        requestNotifPermissionIfNeeded();
        ensureStartedAndProbe();
    }

    @Override
    protected void onDestroy() {
        probeGeneration.incrementAndGet();
        probeExecutor.shutdownNow();
        if (webView != null) {
            try {
                webView.stopLoading();
                webView.clearHistory();
                webView.loadUrl("about:blank");
                webView.setWebChromeClient(null);
                webView.setWebViewClient(null);
                if (webView.getParent() instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) webView.getParent()).removeView(webView);
                }
                webView.removeAllViews();
                webView.destroy();
            } catch (Throwable ignored) {
            }
            webView = null;
        }
        super.onDestroy();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView() {
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setCacheMode(WebSettings.LOAD_NO_CACHE);
        // 1.14.0 security hardening: block file/content access & mixed content.
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return true;
                String host = request.getUrl().getHost();
                int port = request.getUrl().getPort();
                if ("127.0.0.1".equals(host) && port == TomatoService.WEB_PORT) {
                    return false;
                }
                // Block unexpected external navigation inside downloader WebView.
                return true;
            }
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                mainFrameError = false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (mainFrameError) {
                    return;
                }
                pageLoaded = true;
                tvStatus.setText("已连接：" + TomatoService.WEB_URL);
                panelState.setVisibility(View.GONE);
                webView.setVisibility(View.VISIBLE);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request != null && request.isForMainFrame()) {
                    mainFrameError = true;
                    pageLoaded = false;
                    showFailureState("Web UI 加载失败：" + (error == null ? "无法连接" : error.getDescription()));
                }
            }
        });
    }

    private boolean onMenuItemClick(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.menu_refresh) {
            if (pageLoaded) {
                mainFrameError = false;
                webView.reload();
            } else {
                startProbe(-1);
            }
            return true;
        } else if (id == R.id.menu_restart) {
            restartServiceAndProbe();
            return true;
        } else if (id == R.id.menu_import_downloaded) {
            Intent intent = new Intent(this, BookshelfActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
            return true;
        } else if (id == R.id.menu_stop) {
            probeGeneration.incrementAndGet();
            pageLoaded = false;
            TomatoService.stop(this);
            showFailureState("Tomato 下载器已停止");
            return true;
        } else if (id == R.id.menu_tomato_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        }
        return false;
    }

    private void ensureStartedAndProbe() {
        showLoadingState("正在启动 Tomato 下载器…");
        TomatoService.start(this);
        startProbe(-1);
    }

    private void restartServiceAndProbe() {
        pageLoaded = false;
        mainFrameError = false;
        int prevGen = TomatoService.getStartGeneration();
        showLoadingState("正在重启 Tomato 下载器…");
        TomatoService.restart(this);
        startProbe(prevGen);
    }

    /**
     * TCP probe runs strictly on probeExecutor (background thread).
     * When waitAfterServiceGen >= 0, waits until TomatoService actually finishes
     * restarting the child process so we never probe the dying old instance.
     */
    private void startProbe(int waitAfterServiceGen) {
        final int gen = probeGeneration.incrementAndGet();
        probeExecutor.execute(() -> {
            if (waitAfterServiceGen >= 0) {
                for (int w = 0; w < 20; w++) {
                    if (gen != probeGeneration.get() || Thread.currentThread().isInterrupted()) {
                        return;
                    }
                    if (TomatoService.getStartGeneration() > waitAfterServiceGen) {
                        break;
                    }
                    String err = TomatoService.getLastError();
                    if (!TomatoService.isRunning() && err != null && !err.isEmpty() && w >= 4) {
                        runOnUiThread(() -> {
                            if (gen != probeGeneration.get() || isFinishing() || isDestroyed()) {
                                return;
                            }
                            showFailureState(err);
                        });
                        return;
                    }
                    try {
                        Thread.sleep(250);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
            for (int attempt = 0; attempt < MAX_PROBE_ATTEMPTS; attempt++) {
                if (gen != probeGeneration.get() || Thread.currentThread().isInterrupted()) {
                    return;
                }
                if (isPortOpen("127.0.0.1", TomatoService.WEB_PORT, 350)) {
                    runOnUiThread(() -> {
                        if (gen != probeGeneration.get() || isFinishing() || isDestroyed()) {
                            return;
                        }
                        mainFrameError = false;
                        tvStatus.setText("服务已就绪，正在加载 Web UI…");
                        webView.loadUrl(TomatoService.WEB_URL);
                    });
                    return;
                }
                String err = TomatoService.getLastError();
                if (!TomatoService.isRunning() && err != null && !err.isEmpty() && attempt >= 2) {
                    runOnUiThread(() -> {
                        if (gen != probeGeneration.get() || isFinishing() || isDestroyed()) {
                            return;
                        }
                        showFailureState(err);
                    });
                    return;
                }
                try {
                    Thread.sleep(PROBE_INTERVAL_MS);
                } catch (InterruptedException e) {
                    return;
                }
            }
            String err = TomatoService.getLastError();
            final String msg = (err != null && !err.isEmpty())
                    ? err
                    : "等待 127.0.0.1:" + TomatoService.WEB_PORT + " 响应超时";
            runOnUiThread(() -> {
                if (gen != probeGeneration.get() || isFinishing() || isDestroyed()) {
                    return;
                }
                showFailureState(msg);
            });
        });
    }

    private static boolean isPortOpen(String host, int port, int timeoutMs) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void showLoadingState(String msg) {
        tvStatus.setText(msg);
        webView.setVisibility(View.GONE);
        panelState.setVisibility(View.VISIBLE);
        progressLoading.setVisibility(View.VISIBLE);
        panelActions.setVisibility(View.GONE);
        tvStateMessage.setText(msg);
    }

    private void showFailureState(String msg) {
        tvStatus.setText("未连接");
        webView.setVisibility(View.GONE);
        panelState.setVisibility(View.VISIBLE);
        progressLoading.setVisibility(View.GONE);
        panelActions.setVisibility(View.VISIBLE);
        tvStateMessage.setText(msg);
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS},
                        REQ_NOTIF_PERM
                );
            }
        }
    }
}
