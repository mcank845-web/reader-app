package io.github.mcank845.reader.ui;

import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;

import java.util.Locale;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.util.SystemBarsHelper;

public class SettingsActivity extends AppCompatActivity {
    private SwitchMaterial swVolumeKeys;
    private SwitchMaterial swKeepScreenOn;

    private final ActivityResultLauncher<String> backupExportLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/zip"), uri -> {
                if (uri == null) return;
                Toast.makeText(this, "正在打包备份…", Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    try {
                        io.github.mcank845.reader.util.BackupHelper.BackupSummary s =
                                io.github.mcank845.reader.util.BackupHelper.exportBackup(getApplicationContext(), uri);
                        runOnUiThread(() -> Toast.makeText(this,
                                "备份完成：" + s.bookCount + " 本书，" + s.folderCount + " 个文件夹，"
                                        + s.sessionCount + " 条阅读记录",
                                Toast.LENGTH_LONG).show());
                    } catch (Exception e) {
                        runOnUiThread(() -> Toast.makeText(this,
                                "备份失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()),
                                Toast.LENGTH_LONG).show());
                    }
                }).start();
            });

    private final ActivityResultLauncher<String[]> backupRestoreLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                new AlertDialog.Builder(this)
                        .setTitle("选择恢复模式")
                        .setMessage("合并导入会保留现有书籍并跳过重复项；覆盖恢复会清空现有书架后再恢复。")
                        .setPositiveButton("合并导入", (d, w) -> runRestore(uri, false))
                        .setNegativeButton("覆盖现有书架", (d, w) -> runRestore(uri, true))
                        .setNeutralButton("取消", null)
                        .show();
            });

    private void runRestore(Uri uri, boolean overwrite) {
        Toast.makeText(this, "正在恢复备份…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                io.github.mcank845.reader.util.BackupHelper.RestoreSummary s =
                        io.github.mcank845.reader.util.BackupHelper.restoreBackup(getApplicationContext(), uri, overwrite);
                runOnUiThread(() -> Toast.makeText(this,
                        "恢复完成：新增 " + s.restoredBooks + " 本，跳过重复 " + s.skippedDuplicates
                                + " 本，恢复 " + s.restoredSessions + " 条阅读记录",
                        Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "恢复失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()),
                        Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // System bar icon brightness follows the app light/dark theme.
        SystemBarsHelper.applyAppThemeSystemBars(this);
        setContentView(R.layout.activity_settings);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        View root = findViewById(R.id.root);
        View scroll = findViewById(R.id.scroll_view);
        SystemBarsHelper.applyStandardInsets(root, toolbar, scroll);

        // Reading statistics entry (1.8.0)
        findViewById(R.id.btn_open_stats).setOnClickListener(v ->
                startActivity(new Intent(this, ReadingStatsActivity.class)));

        // 1.11.0 Reading history timeline entry
        findViewById(R.id.btn_open_history).setOnClickListener(v ->
                startActivity(new Intent(this, ReadingHistoryActivity.class)));

        // 1.11.0 Reading operation switches
        swVolumeKeys = findViewById(R.id.sw_settings_volume_keys);
        swKeepScreenOn = findViewById(R.id.sw_settings_keep_screen_on);
        swVolumeKeys.setChecked(AppPrefs.isVolumeKeyPageTurnEnabled(this));
        swKeepScreenOn.setChecked(AppPrefs.isKeepScreenOnEnabled(this));
        swVolumeKeys.setOnCheckedChangeListener((buttonView, isChecked) ->
                AppPrefs.setVolumeKeyPageTurnEnabled(SettingsActivity.this, isChecked));
        swKeepScreenOn.setOnCheckedChangeListener((buttonView, isChecked) ->
                AppPrefs.setKeepScreenOnEnabled(SettingsActivity.this, isChecked));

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

        findViewById(R.id.btn_backup_export).setOnClickListener(v ->
                backupExportLauncher.launch(io.github.mcank845.reader.util.BackupHelper.defaultBackupFileName()));
        findViewById(R.id.btn_backup_restore).setOnClickListener(v ->
                backupRestoreLauncher.launch(new String[]{"application/zip", "application/octet-stream", "*/*"}));

        // TTS settings
        RadioGroup rgTtsEngine = findViewById(R.id.rg_tts_engine);
        RadioButton rbTtsSystem = findViewById(R.id.rb_tts_system);
        RadioButton rbTtsOpenai = findViewById(R.id.rb_tts_openai);
        View ttsOpenaiFields = findViewById(R.id.tts_openai_fields);
        EditText etTtsBaseUrl = findViewById(R.id.et_tts_base_url);
        EditText etTtsApiKey = findViewById(R.id.et_tts_api_key);
        EditText etTtsModel = findViewById(R.id.et_tts_model);
        EditText etTtsVoice = findViewById(R.id.et_tts_voice);
        TextView tvTtsSpeed = findViewById(R.id.tv_tts_speed_label);
        SeekBar sbTtsSpeed = findViewById(R.id.sb_tts_speed);
        MaterialButton btnSaveTts = findViewById(R.id.btn_save_tts);
        MaterialButton btnTestTts = findViewById(R.id.btn_test_tts);

        boolean systemEngineSelected = AppPrefs.TTS_ENGINE_SYSTEM.equals(AppPrefs.getTtsEngine(this));
        rbTtsSystem.setChecked(systemEngineSelected);
        rbTtsOpenai.setChecked(!systemEngineSelected);
        ttsOpenaiFields.setVisibility(systemEngineSelected ? View.GONE : View.VISIBLE);
        rgTtsEngine.setOnCheckedChangeListener((group, checkedId) -> {
            boolean useSystem = checkedId == R.id.rb_tts_system;
            AppPrefs.setTtsEngine(this, useSystem ? AppPrefs.TTS_ENGINE_SYSTEM : AppPrefs.TTS_ENGINE_OPENAI);
            ttsOpenaiFields.setVisibility(useSystem ? View.GONE : View.VISIBLE);
        });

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
            AppPrefs.setTtsEngine(this, rbTtsSystem.isChecked()
                    ? AppPrefs.TTS_ENGINE_SYSTEM : AppPrefs.TTS_ENGINE_OPENAI);
            AppPrefs.setTtsBaseUrl(this, etTtsBaseUrl.getText().toString());
            AppPrefs.setTtsApiKey(this, etTtsApiKey.getText().toString());
            AppPrefs.setTtsModel(this, etTtsModel.getText().toString());
            AppPrefs.setTtsVoice(this, etTtsVoice.getText().toString());
            Toast.makeText(this, "语音设置已保存", Toast.LENGTH_SHORT).show();
        });

        btnTestTts.setOnClickListener(v -> {
            if (rbTtsSystem.isChecked()) {
                testSystemTts(btnTestTts);
                return;
            }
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

    @Override
    protected void onResume() {
        super.onResume();
        if (swVolumeKeys != null) {
            swVolumeKeys.setChecked(AppPrefs.isVolumeKeyPageTurnEnabled(this));
        }
        if (swKeepScreenOn != null) {
            swKeepScreenOn.setChecked(AppPrefs.isKeepScreenOnEnabled(this));
        }
    }

    /** Quick offline check: initialize Android system TTS and verify language data exists. */
    private void testSystemTts(MaterialButton btnTestTts) {
        btnTestTts.setEnabled(false);
        btnTestTts.setText("检测中...");
        final io.github.mcank845.reader.util.tts.SystemEngine engine =
                new io.github.mcank845.reader.util.tts.SystemEngine();
        final boolean[] finished = {false};
        engine.init(getApplicationContext(), new io.github.mcank845.reader.util.tts.TtsEngine.Listener() {
            @Override
            public void onReady() {
                if (finished[0]) return;
                finished[0] = true;
                engine.release();
                btnTestTts.setEnabled(true);
                btnTestTts.setText("测试连接");
                Toast.makeText(SettingsActivity.this, "系统 TTS 可用", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onInitError(String message) {
                if (finished[0]) return;
                finished[0] = true;
                engine.release();
                btnTestTts.setEnabled(true);
                btnTestTts.setText("测试连接");
                Toast.makeText(SettingsActivity.this,
                        message == null ? "系统 TTS 不可用" : message, Toast.LENGTH_LONG).show();
            }

            @Override
            public void onLoading(boolean loading) {
            }

            @Override
            public void onStarted() {
            }

            @Override
            public void onCompleted() {
            }

            @Override
            public void onError(String message) {
            }
        });
        // Safety timeout so a missing/broken system TTS service cannot leave the button stuck.
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (finished[0]) return;
            finished[0] = true;
            engine.release();
            btnTestTts.setEnabled(true);
            btnTestTts.setText("测试连接");
            Toast.makeText(SettingsActivity.this, "系统 TTS 响应超时，请检查系统语音服务", Toast.LENGTH_LONG).show();
        }, 6000L);
    }
}
