package io.github.mcank845.reader.util;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;

import io.github.mcank845.reader.data.AppPrefs;

/**
 * Manages user-imported custom reader fonts (.ttf / .otf) stored inside app-private filesDir/fonts/.
 * No bundled fonts are shipped; invalid/corrupted font files are rejected and deleted immediately.
 */
public final class ReaderFontController {
    private static final String FONTS_DIR = "fonts";
    private static final long MAX_FONT_BYTES = 30L * 1024L * 1024L; // 30 MB cap

    private static volatile String cachedPath = "";
    private static volatile Typeface cachedTypeface = null;

    private ReaderFontController() {
    }

    public static final class ImportResult {
        public final boolean ok;
        public final String path;
        public final String displayName;
        public final String error;

        ImportResult(boolean ok, String path, String displayName, String error) {
            this.ok = ok;
            this.path = path;
            this.displayName = displayName;
            this.error = error;
        }
    }

    public static File fontsDir(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), FONTS_DIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static ImportResult importFontFromUri(Context ctx, Uri uri) {
        if (ctx == null || uri == null) {
            return new ImportResult(false, "", "", "未选择字体文件");
        }
        Context app = ctx.getApplicationContext();
        String name = queryDisplayName(app, uri);
        if (name == null || name.trim().isEmpty()) {
            name = "custom_font.ttf";
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".ttf") && !lower.endsWith(".otf")) {
            return new ImportResult(false, "", "", "仅支持 .ttf 或 .otf 字体文件");
        }
        String ext = lower.endsWith(".otf") ? ".otf" : ".ttf";
        File dir = fontsDir(app);
        File target = new File(dir, "custom_" + System.currentTimeMillis() + ext);
        long total = 0L;
        byte[] header = new byte[4];
        int headerRead = 0;

        try (InputStream is = app.getContentResolver().openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(target)) {
            if (is == null) {
                deleteQuietly(target);
                return new ImportResult(false, "", "", "无法读取所选文件");
            }
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = is.read(buf)) >= 0) {
                if (headerRead < 4) {
                    int copy = Math.min(4 - headerRead, n);
                    System.arraycopy(buf, 0, header, headerRead, copy);
                    headerRead += copy;
                }
                total += n;
                if (total > MAX_FONT_BYTES) {
                    deleteQuietly(target);
                    return new ImportResult(false, "", "", "字体文件过大（上限 30 MB）");
                }
                fos.write(buf, 0, n);
            }
        } catch (Throwable t) {
            deleteQuietly(target);
            return new ImportResult(false, "", "", "读取字体失败");
        }

        if (total < 12 || !isValidFontMagic(header, headerRead)) {
            deleteQuietly(target);
            return new ImportResult(false, "", "", "不是有效的 TTF/OTF 字体文件");
        }

        Typeface tf;
        try {
            tf = Typeface.createFromFile(target);
            if (tf == null) {
                throw new IllegalStateException("null typeface");
            }
        } catch (Throwable t) {
            deleteQuietly(target);
            return new ImportResult(false, "", "", "系统无法加载该字体");
        }

        String oldPath = AppPrefs.getCustomFontPath(app);
        AppPrefs.setCustomFont(app, target.getAbsolutePath(), name);
        AppPrefs.setFontFamily(app, "custom");
        synchronized (ReaderFontController.class) {
            cachedPath = target.getAbsolutePath();
            cachedTypeface = tf;
        }
        if (oldPath != null && !oldPath.isEmpty() && !oldPath.equals(target.getAbsolutePath())) {
            deleteInsideFontsDir(app, oldPath);
        }
        return new ImportResult(true, target.getAbsolutePath(), name, null);
    }

    public static void clearCustomFont(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        String oldPath = AppPrefs.getCustomFontPath(app);
        AppPrefs.setCustomFont(app, "", "");
        if ("custom".equals(AppPrefs.getFontFamily(app))) {
            AppPrefs.setFontFamily(app, "sans");
        }
        synchronized (ReaderFontController.class) {
            cachedPath = "";
            cachedTypeface = null;
        }
        if (oldPath != null && !oldPath.isEmpty()) {
            deleteInsideFontsDir(app, oldPath);
        }
    }

    public static Typeface loadCustomTypeface(Context ctx) {
        if (ctx == null) return null;
        String path = AppPrefs.getCustomFontPath(ctx);
        if (path == null || path.isEmpty()) return null;
        synchronized (ReaderFontController.class) {
            if (path.equals(cachedPath) && cachedTypeface != null) {
                return cachedTypeface;
            }
        }
        File f = new File(path);
        if (!f.isFile()) return null;
        try {
            Typeface tf = Typeface.createFromFile(f);
            if (tf != null) {
                synchronized (ReaderFontController.class) {
                    cachedPath = path;
                    cachedTypeface = tf;
                }
            }
            return tf;
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean isValidFontMagic(byte[] header, int len) {
        if (header == null || len < 4) return false;
        // TrueType: 00 01 00 00 or 'true' (74 72 75 65) or 'typ1' (74 79 70 31)
        if (header[0] == 0x00 && header[1] == 0x01 && header[2] == 0x00 && header[3] == 0x00) return true;
        if (header[0] == 't' && header[1] == 'r' && header[2] == 'u' && header[3] == 'e') return true;
        if (header[0] == 't' && header[1] == 'y' && header[2] == 'p' && header[3] == '1') return true;
        // OpenType CFF: 'OTTO'
        if (header[0] == 'O' && header[1] == 'T' && header[2] == 'T' && header[3] == 'O') return true;
        return false;
    }

    private static String queryDisplayName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                return c.getString(0);
            }
        } catch (Throwable ignored) {
        }
        String last = uri.getLastPathSegment();
        if (last != null) {
            int slash = Math.max(last.lastIndexOf('/'), last.lastIndexOf(':'));
            return slash >= 0 ? last.substring(slash + 1) : last;
        }
        return null;
    }

    private static void deleteInsideFontsDir(Context ctx, String path) {
        try {
            File dir = fontsDir(ctx).getCanonicalFile();
            File f = new File(path).getCanonicalFile();
            if (f.getPath().startsWith(dir.getPath() + File.separator)) {
                deleteQuietly(f);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void deleteQuietly(File f) {
        try {
            if (f != null && f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Throwable ignored) {
        }
    }
}
