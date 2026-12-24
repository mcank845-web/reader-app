package io.github.mcank845.reader.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Log;

import java.io.File;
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
