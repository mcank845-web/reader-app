package io.github.mcank845.reader.ui;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.util.CoverManager;
import io.github.mcank845.reader.util.SystemBarsHelper;

/**
 * 1.10.0 in-app horizontal crop screen for personalized full-row shelf covers.
 * Ratio is supplied by BookshelfActivity based on the real widened shelf row width/height
 * (never 3:4). Output is saved into app-private files/personal_covers and returned by path,
 * completely separate from the book's 54x72 cover files/history.
 */
public class PersonalCoverCropActivity extends AppCompatActivity {
    public static final String EXTRA_SOURCE_URI = "source_uri";
    public static final String EXTRA_TARGET_KEY = "target_key";
    public static final String EXTRA_ASPECT_RATIO = "aspect_ratio";
    public static final String EXTRA_RESULT_PATH = "result_path";

    private static final int OUTPUT_WIDTH = 1400;

    private PersonalCoverCropView cropView;
    private View btnConfirm;
    private View btnCancel;
    private ExecutorService executor;
    private Bitmap loadingBitmap;
    private String targetKey;
    private float aspectRatio = 3.0f;
    private boolean exporting = false;

    public static Intent createIntent(Context ctx, Uri sourceUri, String targetKey, float aspectRatio) {
        Intent i = new Intent(ctx, PersonalCoverCropActivity.class);
        i.putExtra(EXTRA_SOURCE_URI, sourceUri.toString());
        i.putExtra(EXTRA_TARGET_KEY, targetKey);
        i.putExtra(EXTRA_ASPECT_RATIO, aspectRatio);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return i;
    }

    /**
     * Computes the locked crop ratio from the real widened shelf row geometry:
     * (current window width - RecyclerView 16dp side padding * 2) / 104dp row height.
     * Uses window metrics (not a hard-coded portrait size) so rotation and split-screen keep
     * the crop matched to the actual row; never 3:4.
     */
    public static float computeRowAspectRatio(Context ctx) {
        if (ctx == null) return 3.0f;
        try {
            float density = ctx.getResources().getDisplayMetrics().density;
            int windowWidth;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                windowWidth = wm != null
                        ? wm.getCurrentWindowMetrics().getBounds().width()
                        : ctx.getResources().getDisplayMetrics().widthPixels;
            } else {
                windowWidth = ctx.getResources().getDisplayMetrics().widthPixels;
            }
            int sidePad = Math.round(32f * density);
            int rowWidth = Math.max(1, windowWidth - sidePad);
            int rowHeight = Math.max(1, ctx.getResources().getDimensionPixelSize(R.dimen.bookshelf_row_height));
            float ratio = (float) rowWidth / (float) rowHeight;
            if (Float.isNaN(ratio) || Float.isInfinite(ratio) || ratio < 0.5f || ratio > 20f) {
                return 3.0f;
            }
            return ratio;
        } catch (Throwable ignored) {
            return 3.0f;
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (cropView == null) return;
        // Rotation/screen size changes while cropping: recompute the row ratio after the window
        // has been resized so the crop window still matches the real shelf row, not the old one.
        cropView.post(() -> {
            if (isFinishing() || isDestroyed() || cropView == null) return;
            float updated = computeRowAspectRatio(this);
            if (Math.abs(updated - aspectRatio) > 0.001f) {
                aspectRatio = updated;
                cropView.setAspectRatio(updated);
            }
        });
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SystemBarsHelper.applyAppThemeSystemBars(this);
        setContentView(R.layout.activity_personal_cover_crop);

        View root = findViewById(R.id.crop_root);
        View topBar = findViewById(R.id.crop_top_bar);
        View bottomBar = findViewById(R.id.crop_bottom_bar);
        SystemBarsHelper.applyStandardInsets(root, topBar, bottomBar);

        cropView = findViewById(R.id.crop_view);
        btnConfirm = findViewById(R.id.btn_crop_confirm);
        btnCancel = findViewById(R.id.btn_crop_cancel);
        btnCancel.setOnClickListener(v -> finish());
        btnConfirm.setEnabled(false);
        btnConfirm.setAlpha(0.5f);
        btnConfirm.setOnClickListener(v -> confirmCrop());

        targetKey = getIntent().getStringExtra(EXTRA_TARGET_KEY);
        aspectRatio = getIntent().getFloatExtra(EXTRA_ASPECT_RATIO, 3.0f);
        if (aspectRatio <= 0.3f || aspectRatio > 20f || Float.isNaN(aspectRatio)) {
            aspectRatio = 3.0f;
        }
        cropView.setAspectRatio(aspectRatio);

        String uriStr = getIntent().getStringExtra(EXTRA_SOURCE_URI);
        if (uriStr == null || uriStr.isEmpty() || targetKey == null || targetKey.isEmpty()) {
            Toast.makeText(this, "无法打开所选图片", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        final Uri uri = Uri.parse(uriStr);
        executor = Executors.newSingleThreadExecutor();
        executor.execute(() -> {
            Bitmap decoded = decodeBitmapSafely(getApplicationContext(), uri, 2048);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    if (decoded != null && !decoded.isRecycled()) decoded.recycle();
                    return;
                }
                if (decoded == null) {
                    Toast.makeText(this, "图片读取失败，请换一张图片", Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                loadingBitmap = decoded;
                cropView.setSourceBitmap(decoded);
                btnConfirm.setEnabled(true);
                btnConfirm.setAlpha(1f);
            });
        });
    }

    private void confirmCrop() {
        if (exporting) return;
        Bitmap source = cropView.getSourceBitmap();
        if (source == null || source.isRecycled()) return;
        exporting = true;
        btnConfirm.setEnabled(false);
        Bitmap cropped = cropView.exportCroppedBitmap(OUTPUT_WIDTH);
        if (cropped == null) {
            exporting = false;
            btnConfirm.setEnabled(true);
            Toast.makeText(this, "裁剪失败，请重试", Toast.LENGTH_SHORT).show();
            return;
        }
        String savedPath = CoverManager.savePersonalCover(this, targetKey, cropped);
        if (!cropped.isRecycled()) cropped.recycle();
        if (savedPath == null) {
            exporting = false;
            btnConfirm.setEnabled(true);
            Toast.makeText(this, "保存个性化封面失败", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent out = new Intent();
        out.putExtra(EXTRA_RESULT_PATH, savedPath);
        setResult(RESULT_OK, out);
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (cropView != null) {
            cropView.recycleSource();
        }
        loadingBitmap = null;
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    /** Decodes a content/file URI with sampling and EXIF orientation correction. */
    private static Bitmap decodeBitmapSafely(Context ctx, Uri uri, int maxDimension) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            int width = bounds.outWidth;
            int height = bounds.outHeight;
            if (width <= 0 || height <= 0) return null;
            int sample = 1;
            while (Math.max(width, height) / sample > maxDimension * 2 && sample < 16) {
                sample <<= 1;
            }
            // Keep enough resolution for a 1400px wide horizontal crop: cap source at ~2x output.
            while (Math.max(width, height) / sample > maxDimension) {
                sample <<= 1;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bmp;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return null;
            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try (InputStream exifIn = ctx.getContentResolver().openInputStream(uri)) {
                if (exifIn != null) {
                    ExifInterface exif = new ExifInterface(exifIn);
                    orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL);
                }
            } catch (Throwable ignored) {
            }
            return applyExifOrientation(bmp, orientation);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap applyExifOrientation(Bitmap bmp, int orientation) {
        try {
            Matrix m = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_ROTATE_90:
                    m.postRotate(90);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    m.postRotate(180);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    m.postRotate(270);
                    break;
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                    m.postScale(-1f, 1f);
                    break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                    m.postScale(1f, -1f);
                    break;
                case ExifInterface.ORIENTATION_TRANSPOSE:
                    m.postRotate(90);
                    m.postScale(-1f, 1f);
                    break;
                case ExifInterface.ORIENTATION_TRANSVERSE:
                    m.postRotate(270);
                    m.postScale(-1f, 1f);
                    break;
                default:
                    return bmp;
            }
            Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (rotated != bmp && !bmp.isRecycled()) {
                bmp.recycle();
            }
            return rotated;
        } catch (Throwable t) {
            return bmp;
        }
    }
}