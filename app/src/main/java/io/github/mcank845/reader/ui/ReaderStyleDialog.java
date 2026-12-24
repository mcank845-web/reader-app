package io.github.mcank845.reader.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import java.util.Locale;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;

public final class ReaderStyleDialog {
    private ReaderStyleDialog() {
    }

    public static void show(Context context, Runnable onApplied) {
        View view = LayoutInflater.from(context).inflate(R.layout.dialog_reader_style, null);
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

        new AlertDialog.Builder(context)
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
                    if (onApplied != null) {
                        onApplied.run();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
