package io.github.mcank845.reader.util;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import io.github.mcank845.reader.BuildConfig;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.data.CoverHistoryRecord;
import io.github.mcank845.reader.data.FolderRecord;
import io.github.mcank845.reader.data.ReadingSessionRecord;

/**
 * Versioned ZIP backup and restore for bookshelf, folders, reading progress, covers,
 * notes, bookmarks, reading_sessions (schema v2) and reader preferences.
 */
public final class BackupHelper {
    public static final int SCHEMA_VERSION = 2;
    private static final String MANIFEST_ENTRY = "backup_manifest.json";

    public static final class BackupSummary {
        public final int bookCount;
        public final int folderCount;
        public final int sessionCount;

        public BackupSummary(int bookCount, int folderCount, int sessionCount) {
            this.bookCount = bookCount;
            this.folderCount = folderCount;
            this.sessionCount = sessionCount;
        }
    }

    public static final class RestoreSummary {
        public final int restoredBooks;
        public final int skippedDuplicates;
        public final int restoredFolders;
        public final int restoredSessions;

        public RestoreSummary(int restoredBooks, int skippedDuplicates, int restoredFolders, int restoredSessions) {
            this.restoredBooks = restoredBooks;
            this.skippedDuplicates = skippedDuplicates;
            this.restoredFolders = restoredFolders;
            this.restoredSessions = restoredSessions;
        }
    }

    private BackupHelper() {
    }

    public static String defaultBackupFileName() {
        String ts = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
        return "阅读器备份-" + ts + ".zip";
    }

    public static BackupSummary exportBackup(Context ctx, Uri targetUri) throws Exception {
        BookDatabaseHelper db = BookDatabaseHelper.getInstance(ctx);
        List<FolderRecord> folders = db.listFolders();
        List<BookRecord> books = db.listBooks();

        JSONObject root = new JSONObject();
        root.put("schemaVersion", SCHEMA_VERSION);
        root.put("appVersion", BuildConfig.VERSION_NAME);
        root.put("createdAt", System.currentTimeMillis());

        JSONObject prefsJson = new JSONObject();
        prefsJson.put("themeMode", AppPrefs.getThemeMode(ctx));
        prefsJson.put("sortMode", AppPrefs.getSortMode(ctx));
        prefsJson.put("fontSizeSp", AppPrefs.getFontSizeSp(ctx));
        prefsJson.put("lineSpacing", AppPrefs.getLineSpacing(ctx));
        prefsJson.put("fontFamily", AppPrefs.getFontFamily(ctx));
        prefsJson.put("readerTheme", AppPrefs.getReaderTheme(ctx));
        prefsJson.put("readerBgDim", AppPrefs.getReaderBackgroundDim(ctx));
        prefsJson.put("pageTurnAnimation", AppPrefs.isPageTurnAnimationEnabled(ctx));
        prefsJson.put("ttsBaseUrl", AppPrefs.getTtsBaseUrl(ctx));
        prefsJson.put("ttsModel", AppPrefs.getTtsModel(ctx));
        prefsJson.put("ttsVoice", AppPrefs.getTtsVoice(ctx));
        prefsJson.put("ttsSpeed", AppPrefs.getTtsSpeed(ctx));
        root.put("prefs", prefsJson);

        JSONArray foldersArr = new JSONArray();
        for (FolderRecord f : folders) {
            JSONObject fj = new JSONObject();
            fj.put("id", f.id);
            fj.put("name", f.name);
            fj.put("createdAt", f.createdAt);
            foldersArr.put(fj);
        }
        root.put("folders", foldersArr);

        try (OutputStream os = ctx.getContentResolver().openOutputStream(targetUri);
             ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(os))) {
            if (os == null) throw new IOException("无法写入目标备份文件");

            JSONArray booksArr = new JSONArray();
            for (BookRecord b : books) {
                JSONObject bj = new JSONObject();
                bj.put("id", b.id);
                bj.put("title", b.title);
                bj.put("author", b.author);
                bj.put("format", b.format);
                bj.put("sourceUri", b.sourceUri);
                bj.put("sha256", b.sha256);
                bj.put("fileSize", b.fileSize);
                bj.put("progressChapter", b.progressChapter);
                bj.put("progressOffset", b.progressOffset);
                bj.put("progressLabel", b.progressLabel);
                bj.put("lastReadAt", b.lastReadAt);
                bj.put("addedAt", b.addedAt);
                bj.put("folderId", b.folderId == null ? JSONObject.NULL : b.folderId);

                if (b.filePath != null && new File(b.filePath).isFile()) {
                    File f = new File(b.filePath);
                    String zipBookEntry = "books/" + b.id + "_" + f.getName();
                    writeFileEntry(zos, zipBookEntry, f);
                    bj.put("zipBookEntry", zipBookEntry);
                }

                if (b.coverPath != null && new File(b.coverPath).isFile()) {
                    File cf = new File(b.coverPath);
                    String zipCoverEntry = "covers/" + b.id + "_active_" + cf.getName();
                    writeFileEntry(zos, zipCoverEntry, cf);
                    bj.put("zipCoverEntry", zipCoverEntry);
                }

                if (b.originalCoverPath != null && new File(b.originalCoverPath).isFile()) {
                    File ocf = new File(b.originalCoverPath);
                    String zipOrigEntry = "covers/" + b.id + "_orig_" + ocf.getName();
                    writeFileEntry(zos, zipOrigEntry, ocf);
                    bj.put("zipOriginalCoverEntry", zipOrigEntry);
                }

                List<CoverHistoryRecord> history = db.listCoverHistory(b.id);
                JSONArray histArr = new JSONArray();
                for (int hi = 0; hi < history.size(); hi++) {
                    CoverHistoryRecord hr = history.get(hi);
                    if (hr.coverPath != null && new File(hr.coverPath).isFile()) {
                        File hf = new File(hr.coverPath);
                        String entry = "covers/" + b.id + "_hist_" + hi + "_" + hf.getName();
                        writeFileEntry(zos, entry, hf);
                        JSONObject hj = new JSONObject();
                        hj.put("entry", entry);
                        hj.put("label", hr.label);
                        histArr.put(hj);
                    }
                }
                bj.put("coverHistory", histArr);

                List<io.github.mcank845.reader.data.BookNoteRecord> notes = db.listNotes(b.id);
                JSONArray notesArr = new JSONArray();
                for (io.github.mcank845.reader.data.BookNoteRecord n : notes) {
                    JSONObject nj = new JSONObject();
                    nj.put("chapterIndex", n.chapterIndex);
                    nj.put("chapterTitle", n.chapterTitle);
                    nj.put("startOffset", n.startOffset);
                    nj.put("endOffset", n.endOffset);
                    nj.put("quoteText", n.quoteText);
                    nj.put("noteText", n.noteText);
                    notesArr.put(nj);
                }
                bj.put("notes", notesArr);

                List<io.github.mcank845.reader.data.BookBookmarkRecord> bookmarks = db.listBookmarks(b.id);
                JSONArray bmArr = new JSONArray();
                for (io.github.mcank845.reader.data.BookBookmarkRecord bm : bookmarks) {
                    JSONObject bmj = new JSONObject();
                    bmj.put("chapterIndex", bm.chapterIndex);
                    bmj.put("chapterTitle", bm.chapterTitle);
                    bmj.put("offset", bm.offset);
                    bmj.put("endOffset", bm.endOffset);
                    bmj.put("snippet", bm.snippet);
                    bmArr.put(bmj);
                }
                bj.put("bookmarks", bmArr);

                booksArr.put(bj);
            }
            root.put("books", booksArr);

            // Real reading sessions (DB v4 / backup schema v2). Orphan sessions whose book is no
            // longer in the library are exported too and keep their old book id.
            List<ReadingSessionRecord> sessions = db.listReadingSessions();
            JSONArray sessionsArr = new JSONArray();
            for (ReadingSessionRecord s : sessions) {
                JSONObject sj = new JSONObject();
                sj.put("bookId", s.bookId);
                sj.put("startAt", s.startAt);
                sj.put("endAt", s.endAt);
                sj.put("durationMs", s.durationMs);
                sj.put("pagesRead", s.pagesRead);
                sj.put("charsRead", s.charsRead);
                sj.put("hourOfDay", s.hourOfDay);
                sj.put("dateKey", s.dateKey);
                sessionsArr.put(sj);
            }
            root.put("readingSessions", sessionsArr);

            // 1.9.0 custom reader background: export only the user-imported file stored in
            // filesDir/reader_bg (never arbitrary absolute paths). Older backups simply omit it.
            String bgPath = AppPrefs.getReaderBackgroundPath(ctx);
            if (!bgPath.isEmpty() && ReaderBackgroundController.isInBgDir(ctx, bgPath)) {
                File bgFile = new File(bgPath);
                if (bgFile.isFile()) {
                    String bgEntry = "reader_bg/" + bgFile.getName();
                    writeFileEntry(zos, bgEntry, bgFile);
                    prefsJson.put("readerBgEntry", bgEntry);
                }
            }

            zos.putNextEntry(new ZipEntry(MANIFEST_ENTRY));
            zos.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
            return new BackupSummary(books.size(), folders.size(), sessions.size());
        }
    }

    public static RestoreSummary restoreBackup(Context ctx, Uri sourceUri, boolean overwriteExisting) throws Exception {
        File tmpDir = new File(ctx.getCacheDir(), "restore_tmp_" + System.currentTimeMillis());
        if (!tmpDir.mkdirs() && !tmpDir.exists()) {
            throw new IOException("无法创建临时解压目录");
        }
        try {
            try (InputStream is = ctx.getContentResolver().openInputStream(sourceUri);
                 ZipInputStream zis = new ZipInputStream(new BufferedInputStream(is))) {
                if (is == null) throw new IOException("无法读取备份文件");
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    if (entry.isDirectory()) continue;
                    String name = entry.getName();
                    File out = new File(tmpDir, name);
                    if (!out.getCanonicalPath().startsWith(tmpDir.getCanonicalPath())) {
                        throw new IOException("非法备份路径: " + name);
                    }
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = zis.read(buf)) != -1) {
                            fos.write(buf, 0, n);
                        }
                    }
                }
            }

            File manifestFile = new File(tmpDir, MANIFEST_ENTRY);
            if (!manifestFile.isFile()) {
                throw new IOException("无效备份包：缺少 " + MANIFEST_ENTRY);
            }
            JSONObject root = new JSONObject(readTextFile(manifestFile));
            int schema = root.optInt("schemaVersion", 0);
            if (schema < 1 || schema > SCHEMA_VERSION) {
                throw new IOException("不支持的备份 schema 版本: " + schema);
            }

            BookDatabaseHelper db = BookDatabaseHelper.getInstance(ctx);
            if (overwriteExisting) {
                for (BookRecord existing : db.listBooks()) {
                    BookImporter.deleteBookFiles(ctx, existing);
                }
                db.clearAllData();
            }

            JSONObject prefsJson = root.optJSONObject("prefs");
            if (prefsJson != null) {
                if (prefsJson.has("themeMode")) AppPrefs.setThemeMode(ctx, prefsJson.optString("themeMode"));
                if (prefsJson.has("sortMode")) AppPrefs.setSortMode(ctx, prefsJson.optString("sortMode"));
                if (prefsJson.has("fontSizeSp")) AppPrefs.setFontSizeSp(ctx, (float) prefsJson.optDouble("fontSizeSp", 18.0));
                if (prefsJson.has("lineSpacing")) AppPrefs.setLineSpacing(ctx, (float) prefsJson.optDouble("lineSpacing", 1.5));
                if (prefsJson.has("fontFamily")) AppPrefs.setFontFamily(ctx, prefsJson.optString("fontFamily", "sans"));
                if (prefsJson.has("readerTheme")) AppPrefs.setReaderTheme(ctx, prefsJson.optString("readerTheme", AppPrefs.READER_PAPER));
                if (prefsJson.has("pageTurnAnimation")) {
                    AppPrefs.setPageTurnAnimationEnabled(ctx, prefsJson.optBoolean("pageTurnAnimation", true));
                }
                if (prefsJson.has("readerBgDim")) {
                    AppPrefs.setReaderBackgroundDim(ctx, (float) prefsJson.optDouble("readerBgDim", AppPrefs.READER_BG_DIM_DEFAULT));
                } else if (overwriteExisting) {
                    AppPrefs.setReaderBackgroundDim(ctx, AppPrefs.READER_BG_DIM_DEFAULT);
                }
                if (prefsJson.has("ttsBaseUrl")) AppPrefs.setTtsBaseUrl(ctx, prefsJson.optString("ttsBaseUrl", ""));
                if (prefsJson.has("ttsModel")) AppPrefs.setTtsModel(ctx, prefsJson.optString("ttsModel", "tts-1"));
                if (prefsJson.has("ttsVoice")) AppPrefs.setTtsVoice(ctx, prefsJson.optString("ttsVoice", "alloy"));
                if (prefsJson.has("ttsSpeed")) AppPrefs.setTtsSpeed(ctx, (float) prefsJson.optDouble("ttsSpeed", 1.0));
            }
            // 1.9.0 custom reader background file (restore/replace, or clear on overwrite if absent).
            restoreReaderBackground(ctx, tmpDir, prefsJson, overwriteExisting);

            Map<Long, Long> folderIdMap = new HashMap<>();
            int restoredFolders = 0;
            JSONArray foldersArr = root.optJSONArray("folders");
            if (foldersArr != null) {
                for (int i = 0; i < foldersArr.length(); i++) {
                    JSONObject fj = foldersArr.getJSONObject(i);
                    long oldId = fj.getLong("id");
                    String fname = fj.optString("name", "未命名文件夹");
                    FolderRecord existing = overwriteExisting ? null : db.findFolderByName(fname);
                    long newId = existing != null ? existing.id : db.createFolder(fname);
                    folderIdMap.put(oldId, newId);
                    restoredFolders++;
                }
            }

            int restoredBooks = 0;
            int skippedDuplicates = 0;
            Map<Long, Long> bookIdMap = new HashMap<>();
            JSONArray booksArr = root.optJSONArray("books");
            if (booksArr != null) {
                File bookCacheRoot = new File(ctx.getFilesDir(), "book_cache");
                File coverRoot = new File(ctx.getFilesDir(), "covers");
                if (!bookCacheRoot.exists()) bookCacheRoot.mkdirs();
                if (!coverRoot.exists()) coverRoot.mkdirs();

                for (int i = 0; i < booksArr.length(); i++) {
                    JSONObject bj = booksArr.getJSONObject(i);
                    long oldBookId = bj.optLong("id", -1L);
                    String sha256 = bj.optString("sha256", "");
                    if (!overwriteExisting && !sha256.isEmpty()) {
                        BookRecord dup = db.findBySha256(sha256);
                        if (dup != null) {
                            if (oldBookId >= 0L) bookIdMap.put(oldBookId, dup.id);
                            skippedDuplicates++;
                            continue;
                        }
                    }
                    String zipBookEntry = bj.optString("zipBookEntry", "");
                    File srcBook = zipBookEntry.isEmpty() ? null : new File(tmpDir, zipBookEntry);
                    if (srcBook == null || !srcBook.isFile()) {
                        continue;
                    }
                    File destBookDir = new File(bookCacheRoot, UUID.randomUUID().toString());
                    destBookDir.mkdirs();
                    String fileName = srcBook.getName();
                    int underscore = fileName.indexOf('_');
                    String cleanName = underscore > 0 ? fileName.substring(underscore + 1) : fileName;
                    File destBook = new File(destBookDir, cleanName);
                    copyFile(srcBook, destBook);

                    File destCoverDir = new File(coverRoot, UUID.randomUUID().toString());
                    destCoverDir.mkdirs();

                    String newCoverPath = copyOptionalAsset(tmpDir, bj.optString("zipCoverEntry", ""), destCoverDir, "cover");
                    String newOrigCoverPath = copyOptionalAsset(tmpDir, bj.optString("zipOriginalCoverEntry", ""), destCoverDir, "orig");

                    Long newFolderId = null;
                    if (!bj.isNull("folderId")) {
                        newFolderId = folderIdMap.get(bj.getLong("folderId"));
                    }

                    BookRecord rec = new BookRecord(
                            0L,
                            bj.optString("title", "未命名"),
                            bj.optString("author", ""),
                            bj.optString("format", "txt"),
                            destBook.getAbsolutePath(),
                            newCoverPath,
                            newOrigCoverPath,
                            bj.optString("sourceUri", ""),
                            sha256,
                            bj.optLong("fileSize", destBook.length()),
                            bj.optInt("progressChapter", 0),
                            bj.optInt("progressOffset", 0),
                            bj.optString("progressLabel", ""),
                            bj.optLong("lastReadAt", 0L),
                            bj.optLong("addedAt", System.currentTimeMillis()),
                            newFolderId
                    );
                    long newBookId = db.insertBook(rec);
                    if (oldBookId >= 0L) bookIdMap.put(oldBookId, newBookId);
                    JSONArray histArr = bj.optJSONArray("coverHistory");
                    if (histArr != null) {
                        for (int hi = 0; hi < histArr.length(); hi++) {
                            JSONObject hj = histArr.getJSONObject(hi);
                            String copied = copyOptionalAsset(tmpDir, hj.optString("entry", ""), destCoverDir, "hist_" + hi);
                            if (copied != null) {
                                db.addCoverHistory(newBookId, copied, hj.optString("label", "历史封面"));
                            }
                        }
                    }
                    JSONArray notesArr = bj.optJSONArray("notes");
                    if (notesArr != null) {
                        for (int ni = 0; ni < notesArr.length(); ni++) {
                            JSONObject nj = notesArr.getJSONObject(ni);
                            db.insertNote(newBookId, nj.optInt("chapterIndex", 0),
                                    nj.optString("chapterTitle", ""),
                                    nj.optInt("startOffset", 0),
                                    nj.optInt("endOffset", 0),
                                    nj.optString("quoteText", ""),
                                    nj.optString("noteText", ""));
                        }
                    }
                    JSONArray bmArr = bj.optJSONArray("bookmarks");
                    if (bmArr != null) {
                        for (int bi = 0; bi < bmArr.length(); bi++) {
                            JSONObject bmj = bmArr.getJSONObject(bi);
                            int off = bmj.optInt("offset", 0);
                            String snip = bmj.optString("snippet", "");
                            int endOff = bmj.optInt("endOffset", off + snip.length());
                            db.insertBookmark(newBookId, bmj.optInt("chapterIndex", 0),
                                    bmj.optString("chapterTitle", ""),
                                    off,
                                    endOff,
                                    snip);
                        }
                    }
                    restoredBooks++;
                }
            }

            // Restore reading_sessions (backup schema v2+; older backups simply have no such array).
            int restoredSessions = 0;
            JSONArray sessionsArr = root.optJSONArray("readingSessions");
            if (sessionsArr != null) {
                Set<String> existingKeys = new HashSet<>();
                if (!overwriteExisting) {
                    for (ReadingSessionRecord s : db.listReadingSessions()) {
                        existingKeys.add(sessionDedupKey(s.bookId, s.startAt, s.endAt, s.durationMs,
                                s.pagesRead, s.charsRead));
                    }
                }
                ZoneId zone = ZoneId.systemDefault();
                for (int i = 0; i < sessionsArr.length(); i++) {
                    JSONObject sj = sessionsArr.getJSONObject(i);
                    long durationMs = sj.optLong("durationMs", 0L);
                    if (durationMs <= 0L) continue;
                    long startAt = sj.optLong("startAt", 0L);
                    long endAt = sj.optLong("endAt", startAt + durationMs);
                    if (endAt <= startAt) endAt = startAt + durationMs;
                    int pagesRead = Math.max(0, sj.optInt("pagesRead", 0));
                    int charsRead = Math.max(0, sj.optInt("charsRead", 0));

                    long oldBookId = sj.optLong("bookId", -1L);
                    Long mapped = bookIdMap.get(oldBookId);
                    // Unmapped sessions belong to books no longer in the library: book_id 0 groups
                    // them under "已移除的书籍" without colliding with new AUTOINCREMENT ids.
                    long targetBookId = mapped != null ? mapped : 0L;

                    if (!overwriteExisting) {
                        String key = sessionDedupKey(targetBookId, startAt, endAt, durationMs,
                                pagesRead, charsRead);
                        if (!existingKeys.add(key)) continue;
                    }

                    int hour = sj.optInt("hourOfDay", -1);
                    if (hour < 0 || hour > 23) {
                        hour = Instant.ofEpochMilli(startAt).atZone(zone).getHour();
                    }
                    String dateKey = sj.optString("dateKey", "");
                    if (dateKey == null || dateKey.isEmpty()) {
                        dateKey = Instant.ofEpochMilli(startAt).atZone(zone).toLocalDate().toString();
                    }
                    db.insertReadingSession(targetBookId, startAt, endAt, durationMs,
                            pagesRead, charsRead, hour, dateKey);
                    restoredSessions++;
                }
            }
            return new RestoreSummary(restoredBooks, skippedDuplicates, restoredFolders, restoredSessions);
        } finally {
            deleteRecursive(tmpDir);
        }
    }

    /**
     * Restores the custom reader background stored in the backup (if any) into filesDir/reader_bg.
     * Merge mode without a background entry keeps the current local background; overwrite mode
     * without a background entry clears it so the restored state matches the backup exactly.
     */
    private static void restoreReaderBackground(Context ctx, File tmpDir, JSONObject prefsJson,
                                                boolean overwriteExisting) throws IOException {
        String bgEntry = prefsJson == null ? "" : prefsJson.optString("readerBgEntry", "");
        File src = bgEntry.isEmpty() ? null : new File(tmpDir, bgEntry);
        if (src != null && src.isFile()) {
            String tmpCanonical = tmpDir.getCanonicalPath();
            if (!src.getCanonicalPath().startsWith(tmpCanonical + File.separator)) {
                throw new IOException("非法备份路径: " + bgEntry);
            }
            File bgDir = ReaderBackgroundController.getBgDir(ctx);
            if (!bgDir.exists() && !bgDir.mkdirs()) {
                throw new IOException("无法创建背景目录");
            }
            File dest = new File(bgDir, "reader_bg_restored_" + System.currentTimeMillis() + ".jpg");
            copyFile(src, dest);
            AppPrefs.setReaderBackgroundPath(ctx, dest.getAbsolutePath());
            ReaderBackgroundController.deleteBgFiles(ctx, dest.getAbsolutePath());
        } else if (overwriteExisting) {
            ReaderBackgroundController.clearCustomBackground(ctx);
        }
    }

    private static String sessionDedupKey(long bookId, long startAt, long endAt, long durationMs,
                                          int pagesRead, int charsRead) {
        return bookId + "|" + startAt + "|" + endAt + "|" + durationMs + "|" + pagesRead + "|" + charsRead;
    }

    private static String copyOptionalAsset(File tmpDir, String entry, File destDir, String prefix) throws IOException {
        if (entry == null || entry.isEmpty()) return null;
        File src = new File(tmpDir, entry);
        if (!src.isFile()) return null;
        File dst = new File(destDir, prefix + "_" + src.getName());
        copyFile(src, dst);
        return dst.getAbsolutePath();
    }

    private static void writeFileEntry(ZipOutputStream zos, String entryName, File file) throws IOException {
        zos.putNextEntry(new ZipEntry(entryName));
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                zos.write(buf, 0, n);
            }
        }
        zos.closeEntry();
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                fos.write(buf, 0, n);
            }
        }
    }

    private static String readTextFile(File f) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursive(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
