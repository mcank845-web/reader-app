package io.github.mcank845.reader.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;

import java.io.File;

import io.github.mcank845.reader.R;

public final class AppPrefs {
    private static final String PREF_NAME = "reader_prefs";

    public static final String KEY_THEME_MODE = "theme_mode"; // system | light | dark
    public static final String KEY_SORT_MODE = "sort_mode";   // recent | added | title | author | progress
    public static final String KEY_FILTER_MODE = "filter_mode"; // all | unread | reading | finished
    public static final String KEY_FONT_SIZE_SP = "font_size_sp";
    public static final String KEY_LINE_SPACING = "line_spacing";
    public static final String KEY_MARGIN_HORIZONTAL_DP = "margin_horizontal_dp";
    public static final String KEY_PARAGRAPH_SPACING_DP = "paragraph_spacing_dp";
    public static final String KEY_FONT_FAMILY = "font_family"; // sans | serif | mono | custom
    public static final String KEY_CUSTOM_FONT_PATH = "custom_font_path";
    public static final String KEY_CUSTOM_FONT_NAME = "custom_font_name";
    public static final String KEY_READER_THEME = "reader_theme"; // paper | white | green | night
    public static final String KEY_READER_BG_PATH = "reader_bg_path";
    public static final String KEY_READER_BG_DIM = "reader_bg_dim";
    public static final String KEY_PAGE_TURN_ANIMATION = "page_turn_animation"; // boolean, default true
    public static final String KEY_VOLUME_KEY_PAGE_TURN = "volume_key_page_turn"; // boolean, default true
    public static final String KEY_KEEP_SCREEN_ON = "keep_screen_on"; // boolean, default false
    public static final String KEY_TOMATO_PASSWORD = "tomato_password";
    public static final String KEY_TOMATO_DATA_DIR = "tomato_data_dir";
    public static final String KEY_TTS_BASE_URL = "tts_base_url";
    public static final String KEY_TTS_API_KEY = "tts_api_key";
    public static final String KEY_TTS_MODEL = "tts_model";
    public static final String KEY_TTS_VOICE = "tts_voice";
    public static final String KEY_TTS_SPEED = "tts_speed";
    public static final String KEY_TTS_ENGINE = "tts_engine"; // openai | system

    public static final String TTS_ENGINE_OPENAI = "openai";
    public static final String TTS_ENGINE_SYSTEM = "system";

    public static final String THEME_SYSTEM = "system";
    public static final String THEME_LIGHT = "light";
    public static final String THEME_DARK = "dark";

    public static final String READER_PAPER = "paper";
    public static final String READER_WHITE = "white";
    public static final String READER_GREEN = "green";
    public static final String READER_NIGHT = "night";

    /** Custom reader background mask darkness range (0%..85%). */
    public static final float READER_BG_DIM_MIN = 0f;
    public static final float READER_BG_DIM_MAX = 0.85f;
    public static final float READER_BG_DIM_DEFAULT = 0.35f;

    private AppPrefs() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static String getThemeMode(Context ctx) {
        return prefs(ctx).getString(KEY_THEME_MODE, THEME_SYSTEM);
    }

    public static void setThemeMode(Context ctx, String mode) {
        prefs(ctx).edit().putString(KEY_THEME_MODE, mode).apply();
        applyNightMode(ctx);
    }

    public static void applyNightMode(Context ctx) {
        String mode = getThemeMode(ctx);
        if (THEME_LIGHT.equals(mode)) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        } else if (THEME_DARK.equals(mode)) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        } else {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        }
    }

    public static String getSortMode(Context ctx) {
        String mode = prefs(ctx).getString(KEY_SORT_MODE, BookDatabaseHelper.SORT_RECENT);
        return BookDatabaseHelper.normalizeSortMode(mode);
    }

    public static void setSortMode(Context ctx, String mode) {
        prefs(ctx).edit().putString(KEY_SORT_MODE, BookDatabaseHelper.normalizeSortMode(mode)).apply();
    }

    public static String getFilterMode(Context ctx) {
        String mode = prefs(ctx).getString(KEY_FILTER_MODE, BookDatabaseHelper.FILTER_ALL);
        return BookDatabaseHelper.normalizeFilterMode(mode);
    }

    public static void setFilterMode(Context ctx, String mode) {
        prefs(ctx).edit().putString(KEY_FILTER_MODE, BookDatabaseHelper.normalizeFilterMode(mode)).apply();
    }

    public static float getFontSizeSp(Context ctx) {
        return prefs(ctx).getFloat(KEY_FONT_SIZE_SP, 18f);
    }

    public static void setFontSizeSp(Context ctx, float sp) {
        float clamped = Math.max(12f, Math.min(32f, sp));
        prefs(ctx).edit().putFloat(KEY_FONT_SIZE_SP, clamped).apply();
    }

    public static float getLineSpacing(Context ctx) {
        return prefs(ctx).getFloat(KEY_LINE_SPACING, 1.5f);
    }

    public static void setLineSpacing(Context ctx, float mult) {
        float clamped = Math.max(1.1f, Math.min(2.4f, mult));
        prefs(ctx).edit().putFloat(KEY_LINE_SPACING, clamped).apply();
    }

    public static int getMarginHorizontalDp(Context ctx) {
        return Math.max(8, Math.min(48, prefs(ctx).getInt(KEY_MARGIN_HORIZONTAL_DP, 18)));
    }

    public static void setMarginHorizontalDp(Context ctx, int dp) {
        int clamped = Math.max(8, Math.min(48, dp));
        prefs(ctx).edit().putInt(KEY_MARGIN_HORIZONTAL_DP, clamped).apply();
    }

    public static int getParagraphSpacingDp(Context ctx) {
        return Math.max(0, Math.min(24, prefs(ctx).getInt(KEY_PARAGRAPH_SPACING_DP, 0)));
    }

    public static void setParagraphSpacingDp(Context ctx, int dp) {
        int clamped = Math.max(0, Math.min(24, dp));
        prefs(ctx).edit().putInt(KEY_PARAGRAPH_SPACING_DP, clamped).apply();
    }

    public static String getCustomFontPath(Context ctx) {
        String p = prefs(ctx).getString(KEY_CUSTOM_FONT_PATH, "");
        return p == null ? "" : p.trim();
    }

    public static String getCustomFontName(Context ctx) {
        String n = prefs(ctx).getString(KEY_CUSTOM_FONT_NAME, "");
        return n == null ? "" : n.trim();
    }

    public static void setCustomFont(Context ctx, String path, String displayName) {
        prefs(ctx).edit()
                .putString(KEY_CUSTOM_FONT_PATH, path == null ? "" : path.trim())
                .putString(KEY_CUSTOM_FONT_NAME, displayName == null ? "" : displayName.trim())
                .apply();
    }

    public static boolean hasCustomFont(Context ctx) {
        String p = getCustomFontPath(ctx);
        return !p.isEmpty() && new File(p).isFile();
    }

    public static String getFontFamily(Context ctx) {
        return prefs(ctx).getString(KEY_FONT_FAMILY, "sans");
    }

    public static void setFontFamily(Context ctx, String family) {
        prefs(ctx).edit().putString(KEY_FONT_FAMILY, family).apply();
    }

    public static Typeface resolveTypeface(Context ctx) {
        String family = getFontFamily(ctx);
        if ("custom".equals(family)) {
            Typeface custom = io.github.mcank845.reader.util.ReaderFontController.loadCustomTypeface(ctx);
            if (custom != null) return custom;
        }
        if ("serif".equals(family)) {
            return Typeface.SERIF;
        }
        if ("mono".equals(family)) {
            return Typeface.MONOSPACE;
        }
        return Typeface.SANS_SERIF;
    }

    public static String getReaderTheme(Context ctx) {
        return prefs(ctx).getString(KEY_READER_THEME, READER_PAPER);
    }

    public static void setReaderTheme(Context ctx, String theme) {
        prefs(ctx).edit().putString(KEY_READER_THEME, theme).apply();
    }

    public static int resolveReaderBg(Context ctx) {
        String theme = getReaderTheme(ctx);
        if (READER_WHITE.equals(theme)) {
            return ContextCompat.getColor(ctx, R.color.reader_bg_white);
        }
        if (READER_GREEN.equals(theme)) {
            return ContextCompat.getColor(ctx, R.color.reader_bg_green);
        }
        if (READER_NIGHT.equals(theme)) {
            return ContextCompat.getColor(ctx, R.color.reader_bg_night);
        }
        return ContextCompat.getColor(ctx, R.color.reader_bg_paper);
    }

    public static int resolveReaderFg(Context ctx) {
        String theme = getReaderTheme(ctx);
        if (READER_WHITE.equals(theme)) {
            return ContextCompat.getColor(ctx, R.color.reader_fg_white);
        }
        if (READER_GREEN.equals(theme)) {
            return ContextCompat.getColor(ctx, R.color.reader_fg_green);
        }
        if (READER_NIGHT.equals(theme)) {
            return ContextCompat.getColor(ctx, R.color.reader_fg_night);
        }
        return ContextCompat.getColor(ctx, R.color.reader_fg_paper);
    }

    /** Absolute path of the user-imported reader background inside filesDir/reader_bg, or "". */
    public static String getReaderBackgroundPath(Context ctx) {
        String path = prefs(ctx).getString(KEY_READER_BG_PATH, "");
        return path == null ? "" : path.trim();
    }

    public static void setReaderBackgroundPath(Context ctx, String path) {
        prefs(ctx).edit().putString(KEY_READER_BG_PATH, path == null ? "" : path.trim()).apply();
    }

    /** Mask darkness over the custom background, clamped to 0..0.85 (0%..85%). */
    public static float getReaderBackgroundDim(Context ctx) {
        float v = prefs(ctx).getFloat(KEY_READER_BG_DIM, READER_BG_DIM_DEFAULT);
        if (Float.isNaN(v)) return READER_BG_DIM_DEFAULT;
        return Math.max(READER_BG_DIM_MIN, Math.min(READER_BG_DIM_MAX, v));
    }

    public static void setReaderBackgroundDim(Context ctx, float dim) {
        float clamped = Math.max(READER_BG_DIM_MIN, Math.min(READER_BG_DIM_MAX, dim));
        prefs(ctx).edit().putFloat(KEY_READER_BG_DIM, clamped).apply();
    }

    public static boolean hasCustomReaderBackground(Context ctx) {
        String path = getReaderBackgroundPath(ctx);
        return !path.isEmpty() && new File(path).isFile();
    }

    /** Page-turn transition animation switch; enabled by default. */
    public static boolean isPageTurnAnimationEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_PAGE_TURN_ANIMATION, true);
    }

    public static void setPageTurnAnimationEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_PAGE_TURN_ANIMATION, enabled).apply();
    }

    /** 1.11.0 Volume UP/DOWN page turn switch (default on; bypassed while TTS is playing). */
    public static boolean isVolumeKeyPageTurnEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_VOLUME_KEY_PAGE_TURN, true);
    }

    public static void setVolumeKeyPageTurnEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_VOLUME_KEY_PAGE_TURN, enabled).apply();
    }

    /** 1.11.0 Keep the reader page awake via FLAG_KEEP_SCREEN_ON (default off). */
    public static boolean isKeepScreenOnEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_KEEP_SCREEN_ON, false);
    }

    public static void setKeepScreenOnEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_KEEP_SCREEN_ON, enabled).apply();
    }

    public static String getTomatoPassword(Context ctx) {
        return prefs(ctx).getString(KEY_TOMATO_PASSWORD, "");
    }

    public static void setTomatoPassword(Context ctx, String password) {
        prefs(ctx).edit().putString(KEY_TOMATO_PASSWORD, password == null ? "" : password.trim()).apply();
    }

    public static String getDefaultTomatoDataDir(Context ctx) {
        return new File(ctx.getFilesDir(), "tomato").getAbsolutePath();
    }

    public static String getTomatoDataDir(Context ctx) {
        String saved = prefs(ctx).getString(KEY_TOMATO_DATA_DIR, "");
        if (saved == null || saved.trim().isEmpty()) {
            return getDefaultTomatoDataDir(ctx);
        }
        return saved.trim();
    }

    public static void setTomatoDataDir(Context ctx, String dir) {
        prefs(ctx).edit().putString(KEY_TOMATO_DATA_DIR, dir == null ? "" : dir.trim()).apply();
    }

    public static String getTtsBaseUrl(Context ctx) {
        return prefs(ctx).getString(KEY_TTS_BASE_URL, "");
    }

    public static void setTtsBaseUrl(Context ctx, String url) {
        prefs(ctx).edit().putString(KEY_TTS_BASE_URL, url == null ? "" : url.trim()).apply();
    }

    public static String getTtsApiKey(Context ctx) {
        String raw = prefs(ctx).getString(KEY_TTS_API_KEY, "");
        if (raw == null || raw.isEmpty()) return "";
        String dec = io.github.mcank845.reader.util.KeystoreSecretBox.decrypt(raw);
        // Transparent one-way upgrade from legacy plaintext preference
        if (!dec.isEmpty() && !io.github.mcank845.reader.util.KeystoreSecretBox.isEncrypted(raw)) {
            setTtsApiKey(ctx, dec);
        }
        return dec;
    }

    public static void setTtsApiKey(Context ctx, String apiKey) {
        String clean = apiKey == null ? "" : apiKey.trim();
        String stored = clean.isEmpty() ? "" : io.github.mcank845.reader.util.KeystoreSecretBox.encrypt(clean);
        prefs(ctx).edit().putString(KEY_TTS_API_KEY, stored).apply();
    }

    public static String getTtsModel(Context ctx) {
        String m = prefs(ctx).getString(KEY_TTS_MODEL, "tts-1");
        return (m == null || m.trim().isEmpty()) ? "tts-1" : m.trim();
    }

    public static void setTtsModel(Context ctx, String model) {
        prefs(ctx).edit().putString(KEY_TTS_MODEL, model == null ? "tts-1" : model.trim()).apply();
    }

    public static String getTtsVoice(Context ctx) {
        String v = prefs(ctx).getString(KEY_TTS_VOICE, "alloy");
        return (v == null || v.trim().isEmpty()) ? "alloy" : v.trim();
    }

    public static void setTtsVoice(Context ctx, String voice) {
        prefs(ctx).edit().putString(KEY_TTS_VOICE, voice == null ? "alloy" : voice.trim()).apply();
    }

    public static float getTtsSpeed(Context ctx) {
        return prefs(ctx).getFloat(KEY_TTS_SPEED, 1.0f);
    }

    public static void setTtsSpeed(Context ctx, float speed) {
        float clamped = Math.max(0.5f, Math.min(2.0f, speed));
        prefs(ctx).edit().putFloat(KEY_TTS_SPEED, clamped).apply();
    }

    /** TTS engine selection: OpenAI-compatible endpoint or offline Android system TTS. */
    public static String getTtsEngine(Context ctx) {
        String e = prefs(ctx).getString(KEY_TTS_ENGINE, TTS_ENGINE_OPENAI);
        return TTS_ENGINE_SYSTEM.equals(e) ? TTS_ENGINE_SYSTEM : TTS_ENGINE_OPENAI;
    }

    public static void setTtsEngine(Context ctx, String engine) {
        prefs(ctx).edit().putString(KEY_TTS_ENGINE,
                TTS_ENGINE_SYSTEM.equals(engine) ? TTS_ENGINE_SYSTEM : TTS_ENGINE_OPENAI).apply();
    }
}
