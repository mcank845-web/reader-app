package com.example.newbiechen.ireader.ui.activity;

import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;
import android.widget.TextView;

import com.example.newbiechen.ireader.R;

/**
 * 关于页：版本号（读 BuildConfig）+ 开源许可
 */
public class AboutActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);

        android.content.pm.PackageInfo info;
        try {
            info = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            info = null;
        }
        TextView tvVersion = findViewById(R.id.about_tv_version);
        String ver = info != null ? info.versionName : "1.0.0";
        tvVersion.setText("阅读器 v" + ver);

        TextView tvLicense = findViewById(R.id.about_tv_license);
        tvLicense.setText(getString(R.string.about_license_text));
    }
}
