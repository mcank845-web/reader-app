package io.github.mcank845.reader.util;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.reader.data.AppPrefs;

/**
 * 1.9.0 Custom reader background.
 *
 * <p>Storage: copies a user-picked SAF image into {@code filesDir/reader_bg/} after power-of-two
 * downsampling (longest side <= 2048px) and JPEG compression, so full-screen bitmaps never OOM.
 * No bundled wallpaper resources are shipped: the image always comes from the user's own file.</p>
 *
 * <p>Rendering: binds an {@link ImageView} (centerCrop) and a mask {@link View} that sit under
 * the reader text. The mask uses the active reader theme's background colour, so night mode gets
 * a dark scrim over the photo while paper/white/green get a matching light paper veil — keeping
 * the theme's text colour readable on both bright and dark images at 0%..85% mask strength.</p>
 */
public final class ReaderBackgroundController {
    public static final String BG_DIR_NAME = "reader_bg";
    private static final int MAX_SAVED_SIDE = 2048;
    private static final int JPEG_QUALITY = 88;

    private final Context appContext;
    private final ImageView imageView;
    private final View maskView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService decodeExecutor = Executors.newSingleThreadExecutor();

    private String loadedPath = null;
    private String loadingPath = null;
    private int loadToken = 0;
    private boolean released = false;

    public ReaderBackgroundController(Context context, ImageView imageView, View maskView) {
        this.appContext = context.getApplicationContext();
        this.imageView = imageView;
        this.maskView = maskView;
    }

    /**
     * Applies the saved custom background image + mask for the current theme.
     * When the image path is unchanged only the mask colour/alpha is refreshed (cheap, live slider safe).
     */
    public void refresh() {
        if (released || imageView == null || maskView == null) return;
        String path = AppPrefs.getReaderBackgroundPath(appContext);
        boolean hasImage = !path.isEmpty() && new File(path).isFile();
        if (!hasImage) {
            loadToken++;
            loadedPath = null;
            loadingPath = null;
            imageView.setImageDrawable(null);
            imageView.setVisibility(View.GONE);
            maskView.setVisibility(View.GONE);
            return;
        }
        applyMask();
        imageView.setVisibility(View.VISIBLE);
        maskView.setVisibility(View.VISIBLE);
        if (path.equals(loadedPath) && imageView.getDrawable() != null) {
            return;
        }
        if (path.equals(loadingPath)) {
            return;
        }
        loadingPath = path;
        final int token = ++loadToken;
        final String targetPath = path;
        decodeExecutor.execute(() -> {
            Bitmap bmp = decodeBackgroundFile(targetPath);
            mainHandler.post(() -> {
                if (released || token != loadToken) {
                    if (bmp != null) bmp.recycle();
                    return;
                }
                loadingPath = null;
                if (bmp != null) {
                    loadedPath = targetPath;
                    imageView.setImageBitmap(bmp);
                    imageView.setVisibility(View.VISIBLE);
                    maskView.setVisibility(View.VISIBLE);
                } else {
                    // Unreadable / corrupt file: silently fall back to the solid theme background.
                    loadedPath = null;
                    imageView.setImageDrawable(null);
                    imageView.setVisibility(View.GONE);
                    maskView.setVisibility(View.GONE);
                }
            });
        });
    }

    /** Re-applies only the mask colour/alpha (used while dragging the mask slider). */
    public void refreshMask() {
        if (released) return;
        String path = AppPrefs.getReaderBackgroundPath(appContext);
        if (path.isEmpty() || !new File(path).isFile()) return;
        applyMask();
    }

    private void applyMask() {
        int baseColor = AppPrefs.resolveReaderBg(appContext);
        int alpha = Math.round(AppPrefs.getReaderBackgroundDim(appContext) * 255f);
        maskView.setBackgroundColor((baseColor & 0x00FFFFFF) | (alpha << 24));
    }

    /** Stops pending decodes and drops the bitmap reference when the activity is destroyed. */
    public void release() {
        released = true;
        loadToken++;
        loadingPath = null;
        loadedPath = null;
        decodeExecutor.shutdownNow();
        if (imageView != null) {
            imageView.setImageDrawable(null);
        }
    }

    private static Bitmap decodeBackgroundFile(String path) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
            if (maxSide <= 0) return null;
            int sample = 1;
            while (maxSide / sample > MAX_SAVED_SIDE) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFile(path, opts);
        } catch (OutOfMemoryError oom) {
            try {
                BitmapFactory.Options fallback = new BitmapFactory.Options();
                fallback.inPreferredConfig = Bitmap.Config.RGB_565;
                return BitmapFactory.decodeFile(path, fallback);
            } catch (Throwable t) {
                return null;
            }
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Storage helpers
    // ---------------------------------------------------------------------------------------------

    public static File getBgDir(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), BG_DIR_NAME);
    }

    /** True when {@code path} resolves inside filesDir/reader_bg (backup safety guard). */
    public static boolean isInBgDir(Context context, String path) {
        if (path == null || path.isEmpty()) return false;
        try {
            String dirCanonical = getBgDir(context).getCanonicalPath() + File.separator;
            return new File(path).getCanonicalPath().startsWith(dirCanonical);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Imports a user-picked image URI (SAF OpenDocument / GetContent image/*):
     * bounds decode -> power-of-two downsample -> JPEG (quality 88) into filesDir/reader_bg/.
     *
     * @return absolute path of the saved background file
     */
    public static String importFromUri(Context context, Uri uri) throws IOException {
        if (uri == null) throw new IOException("未选择图片");
        Context app = context.getApplicationContext();
        ContentResolver resolver = app.getContentResolver();

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream is = resolver.openInputStream(uri)) {
            if (is == null) throw new IOException("无法读取所选图片");
            BitmapFactory.decodeStream(is, null, bounds);
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            throw new IOException("无法读取所选图片");
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("不支持的图片格式");
        }

        int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
        int sample = 1;
        while (maxSide / sample > MAX_SAVED_SIDE) {
            sample *= 2;
        }

        Bitmap decoded = decodeSampled(resolver, uri, sample);
        if (decoded == null) {
            throw new IOException("图片解码失败");
        }

        Bitmap toSave = decoded;
        try {
            if (decoded.hasAlpha()) {
                // Flatten transparent PNG/WebP onto the current theme colour before JPEG encoding.
                Bitmap opaque = null;
                try {
                    opaque = Bitmap.createBitmap(decoded.getWidth(), decoded.getHeight(), Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(opaque);
                    canvas.drawColor(AppPrefs.resolveReaderBg(app));
                    canvas.drawBitmap(decoded, 0f, 0f, null);
                } catch (Throwable t) {
                    if (opaque != null) {
                        opaque.recycle();
                        opaque = null;
                    }
                }
                if (opaque != null) {
                    toSave = opaque;
                    decoded.recycle();
                }
            }

            File dir = getBgDir(app);
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("无法创建背景目录");
            }
            String name = "reader_bg_" + System.currentTimeMillis() + ".jpg";
            File tmp = new File(dir, name + ".tmp");
            File dest = new File(dir, name);
            boolean compressed = false;
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                compressed = toSave.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos);
            } catch (Throwable ignored) {
                compressed = false;
            }
            if (!compressed || !tmp.isFile() || tmp.length() <= 0L) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                throw new IOException("图片保存失败");
            }
            if (dest.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dest.delete();
            }
            if (!tmp.renameTo(dest)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                throw new IOException("图片保存失败");
            }
            AppPrefs.setReaderBackgroundPath(app, dest.getAbsolutePath());
            deleteBgFiles(app, dest.getAbsolutePath());
            return dest.getAbsolutePath();
        } finally {
            if (!toSave.isRecycled()) toSave.recycle();
        }
    }

    private static Bitmap decodeSampled(ContentResolver resolver, Uri uri, int sample) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = Math.max(1, sample);
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try (InputStream is = resolver.openInputStream(uri)) {
            if (is == null) return null;
            return BitmapFactory.decodeStream(is, null, opts);
        } catch (OutOfMemoryError oom) {
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            try (InputStream is = resolver.openInputStream(uri)) {
                if (is == null) return null;
                return BitmapFactory.decodeStream(is, null, opts);
            } catch (Throwable t) {
                return null;
            }
        } catch (Throwable t) {
            return null;
        }
    }

    /** Clears the saved background path preference and deletes the old custom background files. */
    public static void clearCustomBackground(Context context) {
        Context app = context.getApplicationContext();
        String oldPath = AppPrefs.getReaderBackgroundPath(app);
        AppPrefs.setReaderBackgroundPath(app, "");
        deleteBgFiles(app, null);
        if (!oldPath.isEmpty() && isInBgDir(app, oldPath)) {
            File old = new File(oldPath);
            if (old.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                old.delete();
            }
        }
    }

    /** Deletes every file under filesDir/reader_bg except {@code keepPath} (may be null). */
    public static void deleteBgFiles(Context context, String keepPath) {
        File dir = getBgDir(context);
        File[] files = dir.listFiles();
        if (files == null) return;
        String keepAbs = keepPath == null ? "" : new File(keepPath).getAbsolutePath();
        for (File f : files) {
            if (f.isFile() && !f.getAbsolutePath().equals(keepAbs)) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }
}