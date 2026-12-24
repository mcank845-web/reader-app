package io.github.mcank845.reader.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import io.github.mcank845.reader.data.AppPrefs;

/**
 * Automatically imports completed TXT / EPUB / PDF downloads from Tomato's data directory
 * (and optional save_path declared in config.yml) into the bookshelf without touching
 * the Tomato binary.
 *
 * Logs only counts and formats — never book titles or file content.
 */
public final class TomatoAutoImporter {
    private static final String TAG = "TomatoAutoImporter";
    private static final String PREF_NAME = "tomato_auto_import";
    private static final String KEY_SEEN = "seen_signatures";
    private static final long MIN_STABLE_AGE_MS = 1500L;
    private static final int MAX_DEPTH = 4;
    private static final Object SCAN_LOCK = new Object();

    private TomatoAutoImporter() {
    }

    /**
     * Scans Tomato output directories and imports any new, stable book files.
     * Call from a background thread only.
     *
     * @return number of newly added books
     */
    public static int scanAndImport(Context context) {
        if (context == null) {
            return 0;
        }
        final Context appCtx = context.getApplicationContext();
        synchronized (SCAN_LOCK) {
            Set<File> roots = collectScanRoots(appCtx);
            if (roots.isEmpty()) {
                return 0;
            }

            SharedPreferences sp = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            Set<String> seen = new HashSet<>(sp.getStringSet(KEY_SEEN, new HashSet<>()));
            boolean seenChanged = false;
            int importedCount = 0;
            long now = System.currentTimeMillis();

            for (File root : roots) {
                int[] res = scanDir(appCtx, root, 0, seen, now);
                importedCount += res[0];
                if (res[1] > 0) {
                    seenChanged = true;
                }
            }

            if (seenChanged) {
                // Keep signature cache bounded.
                if (seen.size() > 2000) {
                    Set<String> trimmed = new HashSet<>();
                    int n = 0;
                    for (String s : seen) {
                        if (n++ >= 1000) break;
                        trimmed.add(s);
                    }
                    seen = trimmed;
                }
                sp.edit().putStringSet(KEY_SEEN, seen).apply();
            }

            if (importedCount > 0) {
                Log.i(TAG, "auto-imported count=" + importedCount);
            }
            return importedCount;
        }
    }

    private static int[] scanDir(Context ctx, File dir, int depth, Set<String> seen, long now) {
        int imported = 0;
        int changed = 0;
        if (dir == null || !dir.exists() || !dir.isDirectory() || depth > MAX_DEPTH) {
            return new int[]{0, 0};
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return new int[]{0, 0};
        }
        for (File f : children) {
            String name = f.getName();
            if (name.startsWith(".")) {
                continue;
            }
            if (f.isDirectory()) {
                if ("logs".equalsIgnoreCase(name) || "cache".equalsIgnoreCase(name) || "tmp".equalsIgnoreCase(name)) {
                    continue;
                }
                int[] sub = scanDir(ctx, f, depth + 1, seen, now);
                imported += sub[0];
                changed += sub[1];
                continue;
            }
            if (!isSupportedBookFile(name)) {
                continue;
            }
            long size = f.length();
            if (size <= 0) {
                continue;
            }
            long mtime = f.lastModified();
            if (now - mtime < MIN_STABLE_AGE_MS) {
                // Likely still being written by Tomato; pick up on next scan.
                continue;
            }
            String sig = f.getAbsolutePath() + "|" + size + "|" + mtime;
            if (seen.contains(sig)) {
                continue;
            }
            BookImporter.ImportResult res = importTomatoFile(ctx, f, name);
            if (res.ok) {
                imported++;
            } else if (!res.duplicate) {
                Log.w(TAG, "auto-import skipped invalid/encrypted file");
            }
            seen.add(sig);
            changed++;
        }
        return new int[]{imported, changed};
    }

    private static BookImporter.ImportResult importTomatoFile(Context ctx, File sourceFile, String displayName) {
        String lower = displayName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".epub")) {
            File cleaned = new File(ctx.getCacheDir(), "tomato_clean_" + System.nanoTime() + ".epub");
            try {
                int removed = TomatoTocCleaner.stripInlineTocFromEpub(sourceFile, cleaned);
                if (removed > 0) {
                    Log.i(TAG, "stripped inline toc spine items=" + removed);
                    return BookImporter.importFile(ctx, cleaned, displayName);
                }
            } catch (Throwable t) {
                Log.w(TAG, "inline toc cleanup skipped: " + t.getClass().getSimpleName());
            } finally {
                if (cleaned.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    cleaned.delete();
                }
            }
        }
        return BookImporter.importFile(ctx, sourceFile, displayName);
    }

    private static Set<File> collectScanRoots(Context ctx) {
        Set<File> roots = new LinkedHashSet<>();
        File configured = new File(AppPrefs.getTomatoDataDir(ctx));
        if (configured.exists() && configured.isDirectory()) {
            roots.add(configured);
        }
        File def = new File(AppPrefs.getDefaultTomatoDataDir(ctx));
        if (def.exists() && def.isDirectory()) {
            roots.add(def);
        }
        // Check optional save_path in config.yml for each data dir.
        Set<File> extra = new LinkedHashSet<>();
        for (File dir : roots) {
            String savePath = readSavePathFromConfig(new File(dir, "config.yml"));
            if (savePath != null && !savePath.isEmpty()) {
                File sf = new File(savePath);
                if (!sf.isAbsolute()) {
                    sf = new File(dir, savePath);
                }
                if (sf.exists() && sf.isDirectory()) {
                    extra.add(sf);
                }
            }
        }
        roots.addAll(extra);
        return roots;
    }

    private static String readSavePathFromConfig(File configFile) {
        if (!configFile.exists() || !configFile.isFile()) {
            return null;
        }
        try (BufferedReader br = new BufferedReader(new FileReader(configFile))) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.startsWith("save_path:")) {
                    String val = trimmed.substring("save_path:".length()).trim();
                    if ((val.startsWith("'") && val.endsWith("'"))
                            || (val.startsWith("\"") && val.endsWith("\""))) {
                        if (val.length() >= 2) {
                            val = val.substring(1, val.length() - 1).trim();
                        }
                    }
                    if ("null".equalsIgnoreCase(val) || val.isEmpty()) {
                        return null;
                    }
                    return val;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static boolean isSupportedBookFile(String fileName) {
        if (fileName == null) {
            return false;
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        return lower.endsWith(".txt") || lower.endsWith(".epub") || lower.endsWith(".pdf");
    }
}
