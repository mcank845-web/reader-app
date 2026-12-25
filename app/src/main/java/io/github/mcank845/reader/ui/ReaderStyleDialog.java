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

/**
 * Reader typography / theme / custom background dialog (1.9.0 dark archive style).
 *
 * <p>Custom background edits (pick image, reset to default, mask slider) are applied live through
 * {@link Host#onBackgroundLiveChanged()} so the reader refreshes immediately; typography and
 * theme choices still commit on 「应用」.</p>
 */
public final class ReaderStyleDialog {
    public interface Host {
        /** Ask the host activity to launch the SAF image picker (OpenDocument image/*). */
        void onPickBackgroundImageRequested();

        /** Background image or mask changed; refresh the reader view immediately. */
        void onBackgroundLiveChanged();
    }

    private final Context context;
    private final View view;
    private final TextView tvBgStatus;
    private final TextView tvBgDim;
    private final SeekBar sbBgDim;
    private AlertDialog dialog;

    private ReaderStyleDialog(Context context) {
        this.context = context;
        this.view = LayoutInflater.from(context).inflate(R.layout.dialog_reader_style, null);
        this.tvBgStatus = view.findViewById(R.id.tv_custom_bg_status);
        this.tvBgDim = view.findViewById(R.id.tv_style_bg_dim);
        this.sbBgDim = view.findViewById(R.id.sb_style_bg_dim);
    }

    public static ReaderStyleDialog show(Activity activity, Host host, Runnable onApplied) {
        ReaderStyleDialog d = new ReaderStyleDialog(activity);
        d.open(activity, host, onApplied);
        return d;
    }

    /** Refreshes the "current background" label (call after the SAF picker result is imported). */
    public void refreshBackgroundStatus() {
        boolean custom = AppPrefs.hasCustomReaderBackground(context);
        tvBgStatus.setText(custom ? "当前背景：自定义图片" : "当前背景：默认（跟随主题底色）");
        tvBgStatus.setTextColor(ContextCompat.getColor(context,
                custom ? R.color.archive_accent : R.color.archive_text_secondary));
    }

    private void open(Activity activity, Host host, Runnable onApplied) {
        TextView tvSize = view.findViewById(R.id.tv_style_size);
        SeekBar sbSize = view.findViewById(R.id.sb_style_size);
        TextView tvSpacing = view.findViewById(R.id.tv_style_spacing);
        SeekBar sbSpacing = view.findViewById(R.id.sb_style_spacing);
        RadioGroup rgFont = view.findViewById(R.id.rg_font);
        RadioGroup rgBg = view.findViewById(R.id.rg_bg);

        int size = Math.round(AppPrefs.getFontSizeSp(context));
        sbSize.setProgress(Math.max(0, Math.min(20, size - 12)));
        tvSize.setText("字号：" + size + " sp");
        sbSize.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tvSize.setText("字号：" + (12 + progress) + " sp");
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        float spacing = AppPrefs.getLineSpacing(context);
        sbSpacing.setProgress(Math.max(0, Math.min(13, Math.round((spacing - 1.1f) * 10f))));
        tvSpacing.setText(String.format(Locale.US, "行距：%.1fx", spacing));
        sbSpacing.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tvSpacing.setText(String.format(Locale.US, "行距：%.1fx", 1.1f + progress * 0.1f));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        String font = AppPrefs.getFontFamily(context);
        if ("serif".equals(font)) {
            ((RadioButton) view.findViewById(R.id.rb_font_serif)).setChecked(true);
        } else if ("mono".equals(font)) {
            ((RadioButton) view.findViewById(R.id.rb_font_mono)).setChecked(true);
        } else {
            ((RadioButton) view.findViewById(R.id.rb_font_sans)).setChecked(true);
        }

        String bg = AppPrefs.getReaderTheme(context);
        if (AppPrefs.READER_WHITE.equals(bg)) {
            ((RadioButton) view.findViewById(R.id.rb_bg_white)).setChecked(true);
        } else if (AppPrefs.READER_GREEN.equals(bg)) {
            ((RadioButton) view.findViewById(R.id.rb_bg_green)).setChecked(true);
        } else if (AppPrefs.READER_NIGHT.equals(bg)) {
            ((RadioButton) view.findViewById(R.id.rb_bg_night)).setChecked(true);
        } else {
            ((RadioButton) view.findViewById(R.id.rb_bg_paper)).setChecked(true);
        }

        // 1.9.3 Page-turn animation switch (default on)
        SwitchMaterial swPageAnimation = view.findViewById(R.id.sw_page_animation);
        swPageAnimation.setChecked(AppPrefs.isPageTurnAnimationEnabled(context));

        // 1.11.0 Volume-key page turn + keep screen on switches
        SwitchMaterial swVolumeKeys = view.findViewById(R.id.sw_volume_keys);
        swVolumeKeys.setChecked(AppPrefs.isVolumeKeyPageTurnEnabled(context));
        SwitchMaterial swKeepScreenOn = view.findViewById(R.id.sw_keep_screen_on);
        swKeepScreenOn.setChecked(AppPrefs.isKeepScreenOnEnabled(context));

        // --- 1.9.0 Custom background section ---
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

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        dialog = new MaterialAlertDialogBuilder(context, R.style.Theme_ReaderApp_Dialog)
                .setTitle("阅读排版")
                .setView(view)
                .setPositiveButton("应用", (d, w) -> {
                    AppPrefs.setFontSizeSp(context, 12 + sbSize.getProgress());
                    AppPrefs.setLineSpacing(context, 1.1f + sbSpacing.getProgress() * 0.1f);

                    int fid = rgFont.getCheckedRadioButtonId();
                    if (fid == R.id.rb_font_serif) {
                        AppPrefs.setFontFamily(context, "serif");
                    } else if (fid == R.id.rb_font_mono) {
                        AppPrefs.setFontFamily(context, "mono");
                    } else {
                        AppPrefs.setFontFamily(context, "sans");
                    }

                    int bid = rgBg.getCheckedRadioButtonId();
                    if (bid == R.id.rb_bg_white) {
                        AppPrefs.setReaderTheme(context, AppPrefs.READER_WHITE);
                    } else if (bid == R.id.rb_bg_green) {
                        AppPrefs.setReaderTheme(context, AppPrefs.READER_GREEN);
                    } else if (bid == R.id.rb_bg_night) {
                        AppPrefs.setReaderTheme(context, AppPrefs.READER_NIGHT);
                    } else {
                        AppPrefs.setReaderTheme(context, AppPrefs.READER_PAPER);
                    }
                    AppPrefs.setPageTurnAnimationEnabled(context, swPageAnimation.isChecked());
                    AppPrefs.setVolumeKeyPageTurnEnabled(context, swVolumeKeys.isChecked());
                    AppPrefs.setKeepScreenOnEnabled(context, swKeepScreenOn.isChecked());
                    if (onApplied != null) {
                        onApplied.run();
                    }
                })
                .setNegativeButton("取消", null)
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