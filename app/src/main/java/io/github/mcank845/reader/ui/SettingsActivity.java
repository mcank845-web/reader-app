package io.github.mcank845.reader.ui;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;

import java.util.Locale;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.util.SystemBarsHelper;

public class SettingsActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Dark archive style uses light status/navigation bar icons.
        SystemBarsHelper.enableEdgeToEdge(this, true, true);
        setContentView(R.layout.activity_settings);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        View root = findViewById(R.id.root);
        View scroll = findViewById(R.id.scroll_view);
        SystemBarsHelper.applyStandardInsets(root, toolbar, scroll);

        // App theme
        RadioGroup rgTheme = findViewById(R.id.rg_theme);
        RadioButton rbSystem = findViewById(R.id.rb_theme_system);
        RadioButton rbLight = findViewById(R.id.rb_theme_light);
        RadioButton rbDark = findViewById(R.id.rb_theme_dark);

        String themeMode = AppPrefs.getThemeMode(this);
        if (AppPrefs.THEME_LIGHT.equals(themeMode)) {
            rbLight.setChecked(true);
        } else if (AppPrefs.THEME_DARK.equals(themeMode)) {
            rbDark.setChecked(true);
        } else {
            rbSystem.setChecked(true);
        }
        rgTheme.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.rb_theme_light) {
                AppPrefs.setThemeMode(this, AppPrefs.THEME_LIGHT);
            } else if (checkedId == R.id.rb_theme_dark) {
                AppPrefs.setThemeMode(this, AppPrefs.THEME_DARK);
            } else {
                AppPrefs.setThemeMode(this, AppPrefs.THEME_SYSTEM);
            }
        });

        // Default font size (12..32 sp)
        TextView tvFontSize = findViewById(R.id.tv_font_size_label);
        SeekBar sbFontSize = findViewById(R.id.sb_font_size);
        int currentSize = Math.round(AppPrefs.getFontSizeSp(this));
        sbFontSize.setProgress(Math.max(0, Math.min(20, currentSize - 12)));
        tvFontSize.setText("默认字号：" + currentSize + " sp");
        sbFontSize.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int sp = 12 + progress;
                tvFontSize.setText("默认字号：" + sp + " sp");
                if (fromUser) {
                    AppPrefs.setFontSizeSp(SettingsActivity.this, sp);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        // Default line spacing (1.1..2.4x)
        TextView tvLineSpacing = findViewById(R.id.tv_line_spacing_label);
        SeekBar sbLineSpacing = findViewById(R.id.sb_line_spacing);
        float currentSpacing = AppPrefs.getLineSpacing(this);
        sbLineSpacing.setProgress(Math.max(0, Math.min(13, Math.round((currentSpacing - 1.1f) * 10f))));
        tvLineSpacing.setText(String.format(Locale.US, "默认行距：%.1fx", currentSpacing));
        sbLineSpacing.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float mult = 1.1f + progress * 0.1f;
                tvLineSpacing.setText(String.format(Locale.US, "默认行距：%.1fx", mult));
                if (fromUser) {
                    AppPrefs.setLineSpacing(SettingsActivity.this, mult);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        // Tomato settings
        EditText etPassword = findViewById(R.id.et_tomato_password);
        EditText etDataDir = findViewById(R.id.et_tomato_data_dir);
        MaterialButton btnSaveTomato = findViewById(R.id.btn_save_tomato);

        etPassword.setText(AppPrefs.getTomatoPassword(this));
        etDataDir.setText(AppPrefs.getTomatoDataDir(this));

        btnSaveTomato.setOnClickListener(v -> {
            String pwd = etPassword.getText().toString().trim();
            String dir = etDataDir.getText().toString().trim();
            if (dir.isEmpty()) {
                dir = AppPrefs.getDefaultTomatoDataDir(this);
                etDataDir.setText(dir);
            }
            AppPrefs.setTomatoPassword(this, pwd);
            AppPrefs.setTomatoDataDir(this, dir);
            Toast.makeText(this, "已保存；重启下载器后生效", Toast.LENGTH_SHORT).show();
        });

        // About
        MaterialButton btnAbout = findViewById(R.id.btn_open_about);
        btnAbout.setOnClickListener(v -> startActivity(new Intent(this, AboutActivity.class)));

        // TTS settings
        EditText etTtsBaseUrl = findViewById(R.id.et_tts_base_url);
        EditText etTtsApiKey = findViewById(R.id.et_tts_api_key);
        EditText etTtsModel = findViewById(R.id.et_tts_model);
        EditText etTtsVoice = findViewById(R.id.et_tts_voice);
        TextView tvTtsSpeed = findViewById(R.id.tv_tts_speed_label);
        SeekBar sbTtsSpeed = findViewById(R.id.sb_tts_speed);
        MaterialButton btnSaveTts = findViewById(R.id.btn_save_tts);
        MaterialButton btnTestTts = findViewById(R.id.btn_test_tts);

        etTtsBaseUrl.setText(AppPrefs.getTtsBaseUrl(this));
        etTtsApiKey.setText(AppPrefs.getTtsApiKey(this));
        etTtsModel.setText(AppPrefs.getTtsModel(this));
        etTtsVoice.setText(AppPrefs.getTtsVoice(this));
        float currentTtsSpeed = AppPrefs.getTtsSpeed(this);
        sbTtsSpeed.setProgress(Math.max(0, Math.min(15, Math.round((currentTtsSpeed - 0.5f) * 10f))));
        tvTtsSpeed.setText(String.format(Locale.US, "默认语速：%.1fx", currentTtsSpeed));
        sbTtsSpeed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float sp = 0.5f + progress * 0.1f;
                tvTtsSpeed.setText(String.format(Locale.US, "默认语速：%.1fx", sp));
                if (fromUser) {
                    AppPrefs.setTtsSpeed(SettingsActivity.this, sp);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        btnSaveTts.setOnClickListener(v -> {
            AppPrefs.setTtsBaseUrl(this, etTtsBaseUrl.getText().toString());
            AppPrefs.setTtsApiKey(this, etTtsApiKey.getText().toString());
            AppPrefs.setTtsModel(this, etTtsModel.getText().toString());
            AppPrefs.setTtsVoice(this, etTtsVoice.getText().toString());
            Toast.makeText(this, "语音设置已保存", Toast.LENGTH_SHORT).show();
        });

        btnTestTts.setOnClickListener(v -> {
            String baseUrl = etTtsBaseUrl.getText().toString().trim();
            String apiKey = etTtsApiKey.getText().toString().trim();
            String model = etTtsModel.getText().toString().trim();
            String voice = etTtsVoice.getText().toString().trim();
            float speed = 0.5f + sbTtsSpeed.getProgress() * 0.1f;
            if (baseUrl.isEmpty()) {
                Toast.makeText(this, "请先填写 Base URL", Toast.LENGTH_SHORT).show();
                return;
            }
            btnTestTts.setEnabled(false);
            btnTestTts.setText("测试中...");
            new Thread(() -> {
                try {
                    byte[] audio = io.github.mcank845.reader.util.TtsHttpClient.synthesize(
                            baseUrl, apiKey, model, voice, speed, "测试");
                    runOnUiThread(() -> {
                        btnTestTts.setEnabled(true);
                        btnTestTts.setText("测试连接");
                        Toast.makeText(this, "连接成功，返回音频 " + Math.max(1, audio.length / 1024) + " KB", Toast.LENGTH_SHORT).show();
                    });
                } catch (Exception e) {
                    String msg = e.getMessage() == null ? "连接失败" : e.getMessage();
                    runOnUiThread(() -> {
                        btnTestTts.setEnabled(true);
                        btnTestTts.setText("测试连接");
                        Toast.makeText(this, "连接失败：" + msg, Toast.LENGTH_LONG).show();
                    });
                }
            }).start();
        });
    }
}
