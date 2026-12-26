package io.github.mcank845.reader.ui;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.concurrent.atomic.AtomicBoolean;

import io.github.mcank845.reader.R;

/**
 * 1.13.0 modal import progress dialog with stage indicator (扫描 / 去重 / 解析) and cancellation.
 * Follows both light and dark archive palettes automatically.
 */
public final class ImportProgressDialog {
    private final AlertDialog dialog;
    private final TextView tvStage;
    private final TextView tvDetail;
    private final ProgressBar progressBar;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    private ImportProgressDialog(Activity activity, String title) {
        float dp = activity.getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (20 * dp);
        root.setPadding(p, (int) (12 * dp), p, (int) (8 * dp));

        tvStage = new TextView(activity);
        tvStage.setText("正在准备…");
        tvStage.setTextSize(14f);
        tvStage.setTextColor(ContextCompat.getColor(activity, R.color.archive_text_primary));
        root.addView(tvStage);

        progressBar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setProgressTintList(ContextCompat.getColorStateList(activity, R.color.archive_accent));
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pbLp.topMargin = (int) (12 * dp);
        pbLp.bottomMargin = (int) (8 * dp);
        root.addView(progressBar, pbLp);

        tvDetail = new TextView(activity);
        tvDetail.setText("");
        tvDetail.setTextSize(12f);
        tvDetail.setTextColor(ContextCompat.getColor(activity, R.color.archive_text_secondary));
        root.addView(tvDetail);

        dialog = new MaterialAlertDialogBuilder(activity, R.style.Theme_ReaderApp_Dialog)
                .setTitle(title)
                .setView(root)
                .setCancelable(false)
                .setNegativeButton("取消", (d, w) -> {
                    cancelled.set(true);
                    tvStage.setText("正在取消…");
                })
                .create();
    }

    public static ImportProgressDialog show(Activity activity, String title) {
        ImportProgressDialog d = new ImportProgressDialog(activity, title);
        d.dialog.show();
        Window w = d.dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(R.drawable.bg_archive_dialog);
        }
        return d;
    }

    public AtomicBoolean getCancelFlag() {
        return cancelled;
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public void updateScanning(int dirsScanned, int filesFound) {
        progressBar.setIndeterminate(true);
        tvStage.setText("正在扫描目录…");
        tvDetail.setText("已扫描 " + dirsScanned + " 个目录 · 发现 " + filesFound + " 个候选文件");
    }

    public void updateImporting(String stageLabel, int current, int total, int ok, int dup, int fail) {
        if (total > 0) {
            progressBar.setIndeterminate(false);
            progressBar.setMax(total);
            progressBar.setProgress(Math.max(0, Math.min(total, current)));
        } else {
            progressBar.setIndeterminate(true);
        }
        tvStage.setText(stageLabel + "（" + current + " / " + total + "）");
        tvDetail.setText("新增 " + ok + " · 去重跳过 " + dup + " · 失败 " + fail);
    }

    public void dismiss() {
        try {
            if (dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Throwable ignored) {
        }
    }
}
