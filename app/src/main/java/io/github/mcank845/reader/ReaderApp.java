package io.github.mcank845.reader;

import android.app.Application;

import io.github.mcank845.reader.data.AppPrefs;

public class ReaderApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        AppPrefs.applyNightMode(this);
    }
}
