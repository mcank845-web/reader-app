package io.github.mcank845.reader.ui;

import android.app.Activity;
import android.content.Context;
import android.util.DisplayMetrics;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;

import java.util.Locale;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.util.ReaderBackgroundController;
import io.github.mcank845.reader.util.ReaderFontController;

/**
 * 1.13.0 Quick-settings typography, theme, margins, paragraph spacing, custom font, and background
 * sheet with real-time live preview. Cancel cleanly restores the previous typography snapshot.
 */
public final class ReaderStyleDialog {
    public interface Host {
        void onPickBackgroundImageRequested();

        void onBackgroundLiveChanged();

        /** Optional: ask host activity to open SAF picker for a .ttf / .otf font. */
        default void onPickCustomFontRequested() {
        }

        /** Optional: called immediately when any live-preview typography option changes. */
        default void onStyleLiveChanged() {
        }
    }

    private final Context context;
    private final View view;
    private final TextView tvBgStatus;
    private final TextView tvFontStatus;
    private final TextView tvBgDim;
    private final SeekBar sbBgDim;
    private final RadioButton rbFontCustom;
    private AlertDialog dialog;

    private ReaderStyleDialog(Context context) {
        this.context = context;
        this.view = LayoutInflater.from(context).inflate(R.layout.dialog_reader_style, null);
        this.tvBgStatus = view.findViewById(R.id.tv_custom_bg_status);
        this.tvFontStatus = view.findViewById(R.id.tv_custom_font_status);
        this.tvBgDim = view.findViewById(R.id.tv_style_bg_dim);
        this.sbBgDim = view.findViewById(R.id.sb_style_bg_dim);
        this.rbFontCustom = view.findViewById(R.id.rb_font_custom);
    }

    public static ReaderStyleDialog show(Activity activity, Host host, Runnable onApplied) {
        ReaderStyleDialog d = new ReaderStyleDialog(activity);
        d.open(activity, host, onApplied);
        return d;
    }

    public void refreshBackgroundStatus() {
        boolean custom = AppPrefs.hasCustomReaderBackground(context);
        tvBgStatus.setText(custom ? "当前背景：自定义图片" : "当前背景：默认（跟随主题底色）");
        tvBgStatus.setTextColor(ContextCompat.getColor(context,
                custom ? R.color.archive_accent : R.color.archive_text_secondary));
    }

    public void refreshFontStatus() {
        boolean hasFont = AppPrefs.hasCustomFont(context);
        String name = AppPrefs.getCustomFontName(context);
        if (hasFont) {
            tvFontStatus.setText("已导入字体：" + (name.isEmpty() ? "自定义字体" : name));
            tvFontStatus.setTextColor(ContextCompat.getColor(context, R.color.archive_accent));
            if (rbFontCustom != null) rbFontCustom.setEnabled(true);
            if ("custom".equals(AppPrefs.getFontFamily(context)) && rbFontCustom != null) {
                rbFontCustom.setChecked(true);
            }
        } else {
            tvFontStatus.setText("未导入自定义字体（不内置字体包）");
            tvFontStatus.setTextColor(ContextCompat.getColor(context, R.color.archive_text_muted));
            if (rbFontCustom != null) rbFontCustom.setEnabled(false);
        }
    }

    private void open(Activity activity, Host host, Runnable onApplied) {
        // Snapshot for clean rollback if user taps 取消
        final float origSize = AppPrefs.getFontSizeSp(context);
        final float origSpacing = AppPrefs.getLineSpacing(context);
        final int origMargin = AppPrefs.getMarginHorizontalDp(context);
        final int origPara = AppPrefs.getParagraphSpacingDp(context);
        final String origFont = AppPrefs.getFontFamily(context);
        final String origTheme = AppPrefs.getReaderTheme(context);
        final boolean origAnim = AppPrefs.isPageTurnAnimationEnabled(context);
        final boolean origVol = AppPrefs.isVolumeKeyPageTurnEnabled(context);
        final boolean origKeep = AppPrefs.isKeepScreenOnEnabled(context);

        final Runnable liveNotify = () -> {
            if (host != null) {
                host.onStyleLiveChanged();
            } else if (onApplied != null) {
                onApplied.run();
            }
        };

        TextView tvSize = view.findViewById(R.id.tv_style_size);
        SeekBar sbSize = view.findViewById(R.id.sb_style_size);
        TextView tvSpacing = view.findViewById(R.id.tv_style_spacing);
        SeekBar sbSpacing = view.findViewById(R.id.sb_style_spacing);
        TextView tvMargin = view.findViewById(R.id.tv_style_margin);
        SeekBar sbMargin = view.findViewById(R.id.sb_style_margin);
        TextView tvPara = view.findViewById(R.id.tv_style_para_spacing);
        SeekBar sbPara = view.findViewById(R.id.sb_style_para_spacing);
        RadioGroup rgFont = view.findViewById(R.id.rg_font);
        RadioGroup rgBg = view.findViewById(R.id.rg_bg);

        int size = Math.round(origSize);
        sbSize.setProgress(Math.max(0, Math.min(20, size - 12)));
        tvSize.setText("字号：" + size + " sp");
        sbSize.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = 12 + progress;
                tvSize.setText("字号：" + v + " sp");
                if (fromUser) {
                    AppPrefs.setFontSizeSp(context, v);
                    liveNotify.run();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        sbSpacing.setProgress(Math.max(0, Math.min(13, Math.round((origSpacing - 1.1f) * 10f))));
        tvSpacing.setText(String.format(Locale.US, "行距：%.1fx", origSpacing));
        sbSpacing.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float v = 1.1f + progress * 0.1f;
                tvSpacing.setText(String.format(Locale.US, "行距：%.1fx", v));
                if (fromUser) {
                    AppPrefs.setLineSpacing(context, v);
                    liveNotify.run();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        sbMargin.setProgress(Math.max(0, Math.min(40, origMargin - 8)));
        tvMargin.setText("页边距：" + origMargin + " dp");
        sbMargin.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = 8 + progress;
                tvMargin.setText("页边距：" + v + " dp");
                if (fromUser) {
                    AppPrefs.setMarginHorizontalDp(context, v);
                    liveNotify.run();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        sbPara.setProgress(Math.max(0, Math.min(24, origPara)));
        tvPara.setText("段间距：" + origPara + " dp");
        sbPara.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tvPara.setText("段间距：" + progress + " dp");
                if (fromUser) {
                    AppPrefs.setParagraphSpacingDp(context, progress);
                    liveNotify.run();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        refreshFontStatus();
        if ("custom".equals(origFont) && AppPrefs.hasCustomFont(context)) {
            rbFontCustom.setChecked(true);
        } else if ("serif".equals(origFont)) {
            ((RadioButton) view.findViewById(R.id.rb_font_serif)).setChecked(true);
        } else if ("mono".equals(origFont)) {
            ((RadioButton) view.findViewById(R.id.rb_font_mono)).setChecked(true);
        } else {
            ((RadioButton) view.findViewById(R.id.rb_font_sans)).setChecked(true);
        }
        rgFont.setOnCheckedChangeListener((g, id) -> {
            if (id == R.id.rb_font_serif) {
                AppPrefs.setFontFamily(context, "serif");
            } else if (id == R.id.rb_font_mono) {
                AppPrefs.setFontFamily(context, "mono");
            } else if (id == R.id.rb_font_custom && AppPrefs.hasCustomFont(context)) {
                AppPrefs.setFontFamily(context, "custom");
            } else {
                AppPrefs.setFontFamily(context, "sans");
            }
            liveNotify.run();
        });

        view.findViewById(R.id.btn_pick_font).setOnClickListener(v -> {
            if (host != null) host.onPickCustomFontRequested();
        });
        view.findViewById(R.id.btn_reset_font).setOnClickListener(v -> {
            ReaderFontController.clearCustomFont(context);
            ((RadioButton) view.findViewById(R.id.rb_font_sans)).setChecked(true);
            refreshFontStatus();
            liveNotify.run();
            Toast.makeText(context, "已恢复默认字体", Toast.LENGTH_SHORT).show();
        });

        if (AppPrefs.READER_WHITE.equals(origTheme)) {
            ((RadioButton) view.findViewById(R.id.rb_bg_white)).setChecked(true);
        } else if (AppPrefs.READER_GREEN.equals(origTheme)) {
            ((RadioButton) view.findViewById(R.id.rb_bg_green)).setChecked(true);
        } else if (AppPrefs.READER_NIGHT.equals(origTheme)) {
            ((RadioButton) view.findViewById(R.id.rb_bg_night)).setChecked(true);
        } else {
            ((RadioButton) view.findViewById(R.id.rb_bg_paper)).setChecked(true);
        }
        rgBg.setOnCheckedChangeListener((g, id) -> {
            if (id == R.id.rb_bg_white) {
                AppPrefs.setReaderTheme(context, AppPrefs.READER_WHITE);
            } else if (id == R.id.rb_bg_green) {
                AppPrefs.setReaderTheme(context, AppPrefs.READER_GREEN);
            } else if (id == R.id.rb_bg_night) {
                AppPrefs.setReaderTheme(context, AppPrefs.READER_NIGHT);
            } else {
                AppPrefs.setReaderTheme(context, AppPrefs.READER_PAPER);
            }
            liveNotify.run();
        });

        SwitchMaterial swPageAnimation = view.findViewById(R.id.sw_page_animation);
        swPageAnimation.setChecked(origAnim);
        swPageAnimation.setOnCheckedChangeListener((b, checked) -> AppPrefs.setPageTurnAnimationEnabled(context, checked));

        SwitchMaterial swVolumeKeys = view.findViewById(R.id.sw_volume_keys);
        swVolumeKeys.setChecked(origVol);
        swVolumeKeys.setOnCheckedChangeListener((b, checked) -> AppPrefs.setVolumeKeyPageTurnEnabled(context, checked));

        SwitchMaterial swKeepScreenOn = view.findViewById(R.id.sw_keep_screen_on);
        swKeepScreenOn.setChecked(origKeep);
        swKeepScreenOn.setOnCheckedChangeListener((b, checked) -> {
            AppPrefs.setKeepScreenOnEnabled(context, checked);
            liveNotify.run();
        });

        refreshBackgroundStatus();
        view.findViewById(R.id.btn_pick_bg_image).setOnClickListener(v -> {
            if (host != null) host.onPickBackgroundImageRequested();
        });
        view.findViewById(R.id.btn_reset_bg_image).setOnClickListener(v -> {
            ReaderBackgroundController.clearCustomBackground(context);
            refreshBackgroundStatus();
            if (host != null) host.onBackgroundLiveChanged();
            Toast.makeText(context, "已恢复默认背景", Toast.LENGTH_SHORT).show();
        });

        int maxDimPercent = Math.round(AppPrefs.READER_BG_DIM_MAX * 100f);
        int dimPercent = Math.max(0, Math.min(maxDimPercent,
                Math.round(AppPrefs.getReaderBackgroundDim(context) * 100f)));
        sbBgDim.setMax(maxDimPercent);
        sbBgDim.setProgress(dimPercent);
        tvBgDim.setText("背景遮罩：" + dimPercent + "%");
        sbBgDim.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tvBgDim.setText("背景遮罩：" + progress + "%");
                if (fromUser) {
                    AppPrefs.setReaderBackgroundDim(context, progress / 100f);
                    if (host != null) host.onBackgroundLiveChanged();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        dialog = new MaterialAlertDialogBuilder(context, R.style.Theme_ReaderApp_Dialog)
                .setTitle("阅读快速设置")
                .setView(view)
                .setPositiveButton("应用", (d, w) -> {
                    if (onApplied != null) {
                        onApplied.run();
                    }
                })
                .setNegativeButton("取消", (d, w) -> {
                    AppPrefs.setFontSizeSp(context, origSize);
                    AppPrefs.setLineSpacing(context, origSpacing);
                    AppPrefs.setMarginHorizontalDp(context, origMargin);
                    AppPrefs.setParagraphSpacingDp(context, origPara);
                    AppPrefs.setFontFamily(context, origFont);
                    AppPrefs.setReaderTheme(context, origTheme);
                    AppPrefs.setPageTurnAnimationEnabled(context, origAnim);
                    AppPrefs.setVolumeKeyPageTurnEnabled(context, origVol);
                    AppPrefs.setKeepScreenOnEnabled(context, origKeep);
                    if (onApplied != null) onApplied.run();
                })
                .create();
        dialog.show();

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(R.drawable.bg_archive_dialog);
            DisplayMetrics dm = activity.getResources().getDisplayMetrics();
            window.setLayout(Math.round(dm.widthPixels * 0.92f), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        int accent = ContextCompat.getColor(context, R.color.archive_accent);
        int secondary = ContextCompat.getColor(context, R.color.archive_text_secondary);
        Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) positive.setTextColor(accent);
        Button negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (negative != null) negative.setTextColor(secondary);
    }
}
