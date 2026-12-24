package io.github.mcank845.reader.ui;

import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;

import io.github.mcank845.reader.BuildConfig;
import io.github.mcank845.reader.R;
import io.github.mcank845.reader.util.SystemBarsHelper;

public class AboutActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean isNight = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        SystemBarsHelper.enableEdgeToEdge(this, true, isNight);
        setContentView(R.layout.activity_about);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        View root = findViewById(R.id.root);
        View scroll = findViewById(R.id.scroll_view);
        SystemBarsHelper.applyStandardInsets(root, toolbar, scroll);

        TextView tvVersion = findViewById(R.id.tv_version);
        TextView tvPkg = findViewById(R.id.tv_package_info);

        tvVersion.setText("版本：" + BuildConfig.VERSION_NAME + "（versionCode " + BuildConfig.VERSION_CODE + "）");
        tvPkg.setText("包名：" + BuildConfig.APPLICATION_ID);
    }
}
