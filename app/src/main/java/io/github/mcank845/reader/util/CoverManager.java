package io.github.mcank845.reader.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.UUID;

/**
 * Manages per-book custom covers stored independently in app-private files/custom_covers/<bookId>/.
 * Never modifies the book file itself; cleaned up when a book is deleted.
 */
public final class CoverManager {
    private static final String TAG = "CoverManager";
    private static final int MAX_WIDTH = 900;
    private static final int MAX_HEIGHT = 1280;

    private CoverManager() {
    }

    public static File getBookCoverDir(Context context, long bookId) {
        return new File(new File(context.getFilesDir(), "custom_covers"), String.valueOf(bookId));
    }

    /**
     * Copies and downscales a picked image URI into the book's private custom_covers directory.
     *
     * @return absolute path to saved JPEG cover, or null on failure
     */
    public static String saveCustomCover(Context context, long bookId, Uri imageUri) {
        if (context == null || imageUri == null) {
            return null;
        }
        File dir = getBookCoverDir(context, bookId);
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        try {
            // Decode bounds first to prevent OOM on large camera photos.
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = context.getContentResolver().openInputStream(imageUri)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }
            int sample = 1;
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            while (w > MAX_WIDTH * 2 || h > MAX_HEIGHT * 2) {
                w >>>= 1;
                h >>>= 1;
                sample <<= 1;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap decoded;
            try (InputStream in = context.getContentResolver().openInputStream(imageUri)) {
                if (in == null) return null;
                decoded = BitmapFactory.decodeStream(in, null, opts);
            }
            if (decoded == null) {
                return null;
            }
            Bitmap toSave = decoded;
            if (decoded.getWidth() > MAX_WIDTH || decoded.getHeight() > MAX_HEIGHT) {
                float scale = Math.min(
                        MAX_WIDTH / (float) decoded.getWidth(),
                        MAX_HEIGHT / (float) decoded.getHeight());
                int tw = Math.max(1, Math.round(decoded.getWidth() * scale));
                int th = Math.max(1, Math.round(decoded.getHeight() * scale));
                toSave = Bitmap.createScaledBitmap(decoded, tw, th, true);
                if (toSave != decoded) {
                    decoded.recycle();
                }
            }
            String fileName = System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 8) + ".jpg";
            File outFile = new File(dir, fileName);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                toSave.compress(Bitmap.CompressFormat.JPEG, 88, fos);
                fos.flush();
            } finally {
                if (!toSave.isRecycled()) {
                    toSave.recycle();
                }
            }
            Log.i(TAG, "saved custom cover bytes=" + outFile.length());
            return outFile.getAbsolutePath();
        } catch (Throwable t) {
            Log.w(TAG, "saveCustomCover failed: " + t.getClass().getSimpleName());
            return null;
        }
    }

    public static void deleteAllForBook(Context context, long bookId) {
        deleteDir(getBookCoverDir(context, bookId));
    }

    // ---- 1.10.0 Personalized full-row shelf covers (strictly independent from 54x72 book covers) ----

    private static final String PERSONAL_COVERS_DIR = "personal_covers";

    public static File getPersonalCoverRoot(Context context) {
        return new File(context.getFilesDir(), PERSONAL_COVERS_DIR);
    }

    /** Saves an already-cropped horizontal bitmap into app-private files/personal_covers/. */
    public static String savePersonalCover(Context context, String key, Bitmap cropped) {
        if (context == null || cropped == null || cropped.isRecycled()) return null;
        File root = getPersonalCoverRoot(context);
        if (!root.exists() && !root.mkdirs()) return null;
        Bitmap toSave = cropped;
        try {
            if (cropped.getWidth() > 1600) {
                int tw = 1600;
                int th = Math.max(1, Math.round(cropped.getHeight() * (1600f / cropped.getWidth())));
                toSave = Bitmap.createScaledBitmap(cropped, tw, th, true);
            }
            String safeKey = sanitizeKey(key);
            String fileName = safeKey + "_" + System.currentTimeMillis() + "_"
                    + UUID.randomUUID().toString().substring(0, 8) + ".jpg";
            File outFile = new File(root, fileName);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                toSave.compress(Bitmap.CompressFormat.JPEG, 92, fos);
                fos.flush();
            }
            Log.i(TAG, "saved personal cover bytes=" + outFile.length());
            return outFile.getAbsolutePath();
        } catch (Throwable t) {
            Log.w(TAG, "savePersonalCover failed: " + t.getClass().getSimpleName());
            return null;
        } finally {
            if (toSave != null && toSave != cropped && !toSave.isRecycled()) {
                toSave.recycle();
            }
        }
    }

    /** Copies a restored personal cover file into app-private storage; returns its absolute path. */
    public static String copyIntoPersonalCoverDir(Context context, File src, String safePrefix) throws java.io.IOException {
        if (context == null || src == null || !src.isFile()) return null;
        File root = getPersonalCoverRoot(context);
        if (!root.exists() && !root.mkdirs()) return null;
        String fileName = sanitizeKey(safePrefix) + "_" + System.currentTimeMillis() + "_"
                + UUID.randomUUID().toString().substring(0, 8) + ".jpg";
        File dst = new File(root, fileName);
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                fos.write(buf, 0, n);
            }
            fos.flush();
        }
        return dst.getAbsolutePath();
    }

    /** Deletes a single personalized cover file only if it lives inside files/personal_covers/. */
    public static void deletePersonalCoverFile(Context context, String path) {
        if (context == null || path == null || path.trim().isEmpty()) return;
        try {
            File root = getPersonalCoverRoot(context);
            File f = new File(path.trim());
            String rootCanon = root.getCanonicalPath();
            String fileCanon = f.getCanonicalPath();
            if (fileCanon.startsWith(rootCanon + File.separator) && f.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    /** Deletes every personalized cover file belonging to a target key (book_<id> / folder_<id>). */
    public static void deleteAllPersonalCoversForKey(Context context, String key) {
        if (context == null || key == null || key.trim().isEmpty()) return;
        try {
            File root = getPersonalCoverRoot(context);
            if (!root.isDirectory()) return;
            String rootCanon = root.getCanonicalPath();
            String prefix = sanitizeKey(key) + "_";
            File[] children = root.listFiles();
            if (children == null) return;
            for (File c : children) {
                if (c == null || !c.isFile() || !c.getName().startsWith(prefix)) continue;
                String canon = c.getCanonicalPath();
                if (canon.startsWith(rootCanon + File.separator)) {
                    //noinspection ResultOfMethodCallIgnored
                    c.delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static String sanitizeKey(String key) {
        if (key == null || key.trim().isEmpty()) return "item";
        return key.trim().replaceAll("[^A-Za-z0-9_\\-]", "_");
    }

    private static void deleteDir(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File c : children) {
                if (c.isDirectory()) {
                    deleteDir(c);
                } else {
                    //noinspection ResultOfMethodCallIgnored
                    c.delete();
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }
}
