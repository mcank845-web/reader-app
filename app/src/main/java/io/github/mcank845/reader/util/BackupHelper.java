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
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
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
import io.github.mcank845.reader.data.ReadingPositionStore;
import io.github.mcank845.reader.data.ReadingSessionRecord;

/**
 * Versioned ZIP backup and restore for bookshelf, folders, reading progress, covers,
 * notes, bookmarks, reading_sessions (schema v2), personalized shelf covers and reader prefs.
 *
 * 1.10.0 hardening:
 * - Zip Slip protection: rejects "..", absolute paths, drive letters, backslashes and validates
 *   canonical paths under the temp extraction root.
 * - Entry count and uncompressed size limits protect against zip bombs.
 * - Manifest v2 stores manifestVersion + SHA-256 checksums for every entry.
 * - Restore validates the whole package before touching data and rolls back DB, prefs and
 *   newly copied files atomically on any failure.
 * - TTS API key and downloader cookies are NEVER exported; prefs use a strict whitelist.
 */
public final class BackupHelper {
    public static final int SCHEMA_VERSION = 2;
    public static final int MANIFEST_VERSION = 2;
    private static final String MANIFEST_ENTRY = "backup_manifest.json";

    public static final int MAX_ENTRY_COUNT = 5000;
    public static final long MAX_SINGLE_ENTRY_BYTES = 512L * 1024L * 1024L;
    public static final long MAX_TOTAL_UNCOMPRESSED_BYTES = 1024L * 1024L * 1024L;

    public enum ConflictPolicy {
        /** Keep existing books; dedup by sha256 / folder name / reading-session key. */
        MERGE,
        /** Clear existing shelf first, then restore the backup exactly. */
        OVERWRITE
    }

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

    // ---------------------------------------------------------------------
    // Export
    // ---------------------------------------------------------------------

    public static BackupSummary exportBackup(Context ctx, Uri targetUri) throws Exception {
        BookDatabaseHelper db = BookDatabaseHelper.getInstance(ctx);
        List<FolderRecord> folders = db.listFolders();
        List<BookRecord> books = db.listBooks();

        JSONObject root = new JSONObject();
        root.put("schemaVersion", SCHEMA_VERSION);
        root.put("manifestVersion", MANIFEST_VERSION);
        root.put("appVersion", BuildConfig.VERSION_NAME);
        root.put("createdAt", System.currentTimeMillis());

        // Strict whitelist: never export ttsApiKey, tomatoPassword, WebView/downloader cookies.
        JSONObject prefsJson = new JSONObject();
        prefsJson.put("themeMode", AppPrefs.getThemeMode(ctx));
        prefsJson.put("sortMode", AppPrefs.getSortMode(ctx));
        prefsJson.put("filterMode", AppPrefs.getFilterMode(ctx));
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
        prefsJson.put("ttsEngine", AppPrefs.getTtsEngine(ctx));
        root.put("prefs", prefsJson);

        JSONObject checksums = new JSONObject();

        OutputStream openedOs = ctx.getContentResolver().openOutputStream(targetUri);
        if (openedOs == null) throw new IOException("无法写入目标备份文件");
        try (OutputStream os = openedOs;
             ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(os))) {

            JSONArray foldersArr = new JSONArray();
            for (FolderRecord f : folders) {
                JSONObject fj = new JSONObject();
                fj.put("id", f.id);
                fj.put("name", f.name);
                fj.put("createdAt", f.createdAt);
                fj.put("parentId", f.parentId == null ? JSONObject.NULL : f.parentId);
                if (f.personalCoverPath != null && new File(f.personalCoverPath).isFile()) {
                    File pf = new File(f.personalCoverPath);
                    String entry = "personal_covers/folder_" + f.id + "_" + safeEntryLeaf(pf.getName());
                    writeFileEntry(zos, entry, pf, checksums);
                    fj.put("zipPersonalCoverEntry", entry);
                }
                foldersArr.put(fj);
            }
            root.put("folders", foldersArr);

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
                bj.put("progressPercent", b.progressPercent);
                bj.put("readingStatus", b.readingStatus);
                bj.put("lastReadAt", b.lastReadAt);
                bj.put("addedAt", b.addedAt);
                bj.put("folderId", b.folderId == null ? JSONObject.NULL : b.folderId);
                bj.put("txtSplitRule", b.txtSplitRule == null ? "" : b.txtSplitRule);

                if (b.filePath != null && new File(b.filePath).isFile()) {
                    File f = new File(b.filePath);
                    String zipBookEntry = "books/" + b.id + "_" + safeEntryLeaf(f.getName());
                    writeFileEntry(zos, zipBookEntry, f, checksums);
                    bj.put("zipBookEntry", zipBookEntry);
                }

                if (b.coverPath != null && new File(b.coverPath).isFile()) {
                    File cf = new File(b.coverPath);
                    String zipCoverEntry = "covers/" + b.id + "_active_" + safeEntryLeaf(cf.getName());
                    writeFileEntry(zos, zipCoverEntry, cf, checksums);
                    bj.put("zipCoverEntry", zipCoverEntry);
                }

                if (b.originalCoverPath != null && new File(b.originalCoverPath).isFile()) {
                    File ocf = new File(b.originalCoverPath);
                    String zipOrigEntry = "covers/" + b.id + "_orig_" + safeEntryLeaf(ocf.getName());
                    writeFileEntry(zos, zipOrigEntry, ocf, checksums);
                    bj.put("zipOriginalCoverEntry", zipOrigEntry);
                }

                if (b.personalCoverPath != null && new File(b.personalCoverPath).isFile()) {
                    File pcf = new File(b.personalCoverPath);
                    String entry = "personal_covers/book_" + b.id + "_" + safeEntryLeaf(pcf.getName());
                    writeFileEntry(zos, entry, pcf, checksums);
                    bj.put("zipPersonalCoverEntry", entry);
                }

                List<CoverHistoryRecord> history = db.listCoverHistory(b.id);
                JSONArray histArr = new JSONArray();
                for (int hi = 0; hi < history.size(); hi++) {
                    CoverHistoryRecord hr = history.get(hi);
                    if (hr.coverPath != null && new File(hr.coverPath).isFile()) {
                        File hf = new File(hr.coverPath);
                        String entry = "covers/" + b.id + "_hist_" + hi + "_" + safeEntryLeaf(hf.getName());
                        writeFileEntry(zos, entry, hf, checksums);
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
                    nj.put("anchorHash", n.anchorHash == null ? "" : n.anchorHash);
                    nj.put("anchorPercent", n.anchorPercent);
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
                    bmj.put("anchorHash", bm.anchorHash == null ? "" : bm.anchorHash);
                    bmj.put("anchorPercent", bm.anchorPercent);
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
                    String bgEntry = "reader_bg/" + safeEntryLeaf(bgFile.getName());
                    writeFileEntry(zos, bgEntry, bgFile, checksums);
                    prefsJson.put("readerBgEntry", bgEntry);
                }
            }

            root.put("entryCount", checksums.length());
            root.put("checksums", checksums);
            zos.putNextEntry(new ZipEntry(MANIFEST_ENTRY));
            zos.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
            return new BackupSummary(books.size(), folders.size(), sessions.size());
        }
    }

    // ---------------------------------------------------------------------
    // Restore
    // ---------------------------------------------------------------------

    public static RestoreSummary restoreBackup(Context ctx, Uri sourceUri, boolean overwriteExisting) throws Exception {
        return restoreBackup(ctx, sourceUri, overwriteExisting ? ConflictPolicy.OVERWRITE : ConflictPolicy.MERGE);
    }

    public static RestoreSummary restoreBackup(Context ctx, Uri sourceUri, ConflictPolicy policy) throws Exception {
        final ConflictPolicy effectivePolicy = policy == null ? ConflictPolicy.MERGE : policy;
        File tmpDir = new File(ctx.getCacheDir(), "restore_tmp_" + System.currentTimeMillis());
        if (!tmpDir.mkdirs() && !tmpDir.exists()) {
            throw new IOException("无法创建临时解压目录");
        }
        try {
            Map<String, String> extractedChecksums = new LinkedHashMap<>();
            extractBackupSafely(ctx, sourceUri, tmpDir, extractedChecksums);

            File manifestFile = safeResolve(tmpDir, MANIFEST_ENTRY);
            if (!manifestFile.isFile()) {
                throw new IOException("无效备份包：缺少 " + MANIFEST_ENTRY);
            }
            JSONObject root = new JSONObject(readTextFile(manifestFile));
            validateManifest(root, tmpDir, extractedChecksums);
            validateReferencedEntries(tmpDir, root);

            return applyValidatedRestore(ctx, tmpDir, root, effectivePolicy);
        } finally {
            deleteRecursive(tmpDir);
        }
    }

    private static void extractBackupSafely(Context ctx, Uri sourceUri, File tmpDir,
                                            Map<String, String> checksumsOut) throws Exception {
        int entryCount = 0;
        long totalBytes = 0L;
        Set<String> seenNames = new HashSet<>();
        InputStream raw = ctx.getContentResolver().openInputStream(sourceUri);
        if (raw == null) throw new IOException("无法读取备份文件");
        try (InputStream is = raw;
             ZipInputStream zis = new ZipInputStream(new BufferedInputStream(is))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ENTRY_COUNT) {
                    throw new IOException("备份包条目数量超过上限（" + MAX_ENTRY_COUNT + "）");
                }
                String name = entry.getName();
                if (name == null || name.isEmpty()) {
                    throw new IOException("非法备份路径：空条目");
                }
                if (entry.isDirectory()) {
                    String dirName = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
                    if (!dirName.isEmpty()) safeResolve(tmpDir, dirName);
                    continue;
                }
                File out = safeResolve(tmpDir, name);
                if (!seenNames.add(name)) {
                    throw new IOException("备份包包含重复条目: " + safeLogName(name));
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("无法创建临时解压目录");
                }
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                long entryBytes = 0L;
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = zis.read(buf)) != -1) {
                        entryBytes += n;
                        totalBytes += n;
                        if (entryBytes > MAX_SINGLE_ENTRY_BYTES) {
                            throw new IOException("备份条目过大: " + safeLogName(name));
                        }
                        if (totalBytes > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                            throw new IOException("备份包解压总大小超过上限");
                        }
                        fos.write(buf, 0, n);
                        md.update(buf, 0, n);
                    }
                }
                checksumsOut.put(name, toHex(md.digest()));
                zis.closeEntry();
            }
        }
    }

    /**
     * Resolves a zip entry under root, rejecting "..", ".", absolute paths, drive/colon paths,
     * backslashes and anything whose canonical path escapes the extraction directory.
     */
    private static File safeResolve(File root, String entryName) throws IOException {
        if (entryName == null || entryName.isEmpty()) {
            throw new IOException("非法备份路径：空路径");
        }
        if (entryName.indexOf('\\') >= 0) {
            throw new IOException("非法备份路径（禁止反斜杠）: " + safeLogName(entryName));
        }
        if (entryName.startsWith("/") || entryName.indexOf(':') >= 0 || new File(entryName).isAbsolute()) {
            throw new IOException("非法备份路径（禁止绝对路径）: " + safeLogName(entryName));
        }
        String[] parts = entryName.split("/", -1);
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)) {
                throw new IOException("非法备份路径（禁止 ..）: " + safeLogName(entryName));
            }
        }
        String rootCanonical = root.getCanonicalPath();
        File out = new File(root, entryName);
        String outCanonical = out.getCanonicalPath();
        if (!outCanonical.startsWith(rootCanonical + File.separator)) {
            throw new IOException("非法备份路径: " + safeLogName(entryName));
        }
        return out;
    }

    private static void validateManifest(JSONObject root, File tmpDir,
                                         Map<String, String> extractedChecksums) throws Exception {
        int schema = root.optInt("schemaVersion", 0);
        if (schema < 1 || schema > SCHEMA_VERSION) {
            throw new IOException("不支持的备份 schema 版本: " + schema);
        }
        int manifestVersion = root.optInt("manifestVersion", 1);
        if (manifestVersion < 1 || manifestVersion > MANIFEST_VERSION) {
            throw new IOException("不支持的备份 manifest 版本: " + manifestVersion);
        }
        JSONObject checksums = root.optJSONObject("checksums");
        if (manifestVersion >= 2) {
            if (checksums == null) {
                throw new IOException("备份 manifest 缺少校验和信息");
            }
            // Every extracted file (except the manifest itself) must be declared and match.
            for (Map.Entry<String, String> e : extractedChecksums.entrySet()) {
                String name = e.getKey();
                if (MANIFEST_ENTRY.equals(name)) continue;
                String expected = checksums.optString(name, "");
                if (expected.isEmpty()) {
                    throw new IOException("备份包含未登记条目: " + safeLogName(name));
                }
                if (!expected.equalsIgnoreCase(e.getValue())) {
                    throw new IOException("备份校验和不匹配: " + safeLogName(name));
                }
            }
            // Every declared checksum must correspond to an extracted file with matching content.
            Iterator<String> keys = checksums.keys();
            while (keys.hasNext()) {
                String declared = keys.next();
                File f = safeResolve(tmpDir, declared);
                if (!f.isFile()) {
                    throw new IOException("备份缺少校验条目: " + safeLogName(declared));
                }
                String actual = extractedChecksums.get(declared);
                if (actual == null || !checksums.optString(declared, "").equalsIgnoreCase(actual)) {
                    throw new IOException("备份校验和不匹配: " + safeLogName(declared));
                }
            }
        } else if (checksums != null) {
            // Legacy manifest with optional checksums: still verify any declared hashes.
            Iterator<String> keys = checksums.keys();
            while (keys.hasNext()) {
                String declared = keys.next();
                File f = safeResolve(tmpDir, declared);
                if (!f.isFile()) throw new IOException("备份缺少校验条目: " + safeLogName(declared));
                String actual = extractedChecksums.get(declared);
                if (actual == null || !checksums.optString(declared, "").equalsIgnoreCase(actual)) {
                    throw new IOException("备份校验和不匹配: " + safeLogName(declared));
                }
            }
        }
    }

    /** Rejects unsafe or missing asset references before any database/file mutation happens. */
    private static void validateReferencedEntries(File tmpDir, JSONObject root) throws Exception {
        JSONArray foldersArr = root.optJSONArray("folders");
        if (foldersArr != null) {
            for (int i = 0; i < foldersArr.length(); i++) {
                JSONObject fj = foldersArr.getJSONObject(i);
                validateOptionalEntry(tmpDir, fj.optString("zipPersonalCoverEntry", ""), false);
            }
        }
        JSONArray booksArr = root.optJSONArray("books");
        if (booksArr != null) {
            for (int i = 0; i < booksArr.length(); i++) {
                JSONObject bj = booksArr.getJSONObject(i);
                validateOptionalEntry(tmpDir, bj.optString("zipBookEntry", ""), true);
                validateOptionalEntry(tmpDir, bj.optString("zipCoverEntry", ""), false);
                validateOptionalEntry(tmpDir, bj.optString("zipOriginalCoverEntry", ""), false);
                validateOptionalEntry(tmpDir, bj.optString("zipPersonalCoverEntry", ""), false);
                JSONArray histArr = bj.optJSONArray("coverHistory");
                if (histArr != null) {
                    for (int hi = 0; hi < histArr.length(); hi++) {
                        validateOptionalEntry(tmpDir, histArr.getJSONObject(hi).optString("entry", ""), false);
                    }
                }
            }
        }
        JSONObject prefsJson = root.optJSONObject("prefs");
        if (prefsJson != null) {
            validateOptionalEntry(tmpDir, prefsJson.optString("readerBgEntry", ""), false);
        }
    }

    private static void validateOptionalEntry(File tmpDir, String entry, boolean requiredIfPresent) throws IOException {
        if (entry == null || entry.isEmpty()) return;
        File f = safeResolve(tmpDir, entry);
        if (requiredIfPresent && !f.isFile()) {
            throw new IOException("备份缺少引用文件: " + safeLogName(entry));
        }
    }

    private static RestoreSummary applyValidatedRestore(Context ctx, File tmpDir, JSONObject root,
                                                        ConflictPolicy policy) throws Exception {
        final boolean overwrite = policy == ConflictPolicy.OVERWRITE;
        BookDatabaseHelper db = BookDatabaseHelper.getInstance(ctx);

        List<BookRecord> oldBooks = overwrite ? new ArrayList<>(db.listBooks()) : new ArrayList<>();
        List<FolderRecord> oldFolders = overwrite ? new ArrayList<>(db.listFolders()) : new ArrayList<>();
        PrefsSnapshot prefsSnapshot = PrefsSnapshot.capture(ctx);

        List<File> createdDirs = new ArrayList<>();
        List<File> createdFiles = new ArrayList<>();
        boolean batchStarted = false;
        boolean committed = false;
        try {
            db.beginRestoreBatch();
            batchStarted = true;
            if (overwrite) {
                db.clearAllDataInBatch();
            }

            JSONObject prefsJson = root.optJSONObject("prefs");

            Map<Long, Long> folderIdMap = new HashMap<>();
            int restoredFolders = 0;
            JSONArray foldersArr = root.optJSONArray("folders");
            if (foldersArr != null) {
                List<long[]> pendingFolderParents = new ArrayList<>(); // [newId, oldParentId]
                for (int i = 0; i < foldersArr.length(); i++) {
                    JSONObject fj = foldersArr.getJSONObject(i);
                    long oldId = fj.optLong("id", -1L);
                    String fname = fj.optString("name", "未命名文件夹");
                    FolderRecord existing = overwrite ? null : db.findFolderByName(fname);
                    long newId = existing != null ? existing.id : db.createFolder(fname);
                    if (oldId >= 0L) folderIdMap.put(oldId, newId);
                    if (existing == null && !fj.isNull("parentId")) {
                        long oldParent = fj.optLong("parentId", -1L);
                        if (oldParent >= 0L) pendingFolderParents.add(new long[]{newId, oldParent});
                    }
                    String personalEntry = fj.optString("zipPersonalCoverEntry", "");
                    if (existing == null && !personalEntry.isEmpty()) {
                        File src = safeResolve(tmpDir, personalEntry);
                        if (src.isFile()) {
                            String copied = CoverManager.copyIntoPersonalCoverDir(ctx, src, "folder_" + newId);
                            if (copied != null) {
                                createdFiles.add(new File(copied));
                                db.updateFolderPersonalCover(newId, copied);
                            }
                        }
                    }
                    restoredFolders++;
                }
                // 1.12.0 nested folders: resolve parent links after all folder ids are mapped.
                for (long[] pending : pendingFolderParents) {
                    Long mappedParent = folderIdMap.get(pending[1]);
                    if (mappedParent != null && mappedParent != pending[0]) {
                        db.updateFolderParent(pending[0], mappedParent);
                    }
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
                    if (!overwrite && !sha256.isEmpty()) {
                        BookRecord dup = db.findBySha256(sha256);
                        if (dup != null) {
                            if (oldBookId >= 0L) bookIdMap.put(oldBookId, dup.id);
                            skippedDuplicates++;
                            continue;
                        }
                    }
                    String zipBookEntry = bj.optString("zipBookEntry", "");
                    File srcBook = zipBookEntry.isEmpty() ? null : safeResolve(tmpDir, zipBookEntry);
                    if (srcBook == null || !srcBook.isFile()) {
                        continue;
                    }
                    File destBookDir = new File(bookCacheRoot, UUID.randomUUID().toString());
                    if (!destBookDir.mkdirs()) throw new IOException("无法创建书籍缓存目录");
                    createdDirs.add(destBookDir);
                    String fileName = srcBook.getName();
                    int underscore = fileName.indexOf('_');
                    String cleanName = underscore > 0 ? fileName.substring(underscore + 1) : fileName;
                    File destBook = new File(destBookDir, cleanName);
                    copyFile(srcBook, destBook);

                    File destCoverDir = new File(coverRoot, UUID.randomUUID().toString());
                    if (!destCoverDir.mkdirs()) throw new IOException("无法创建封面目录");
                    createdDirs.add(destCoverDir);

                    String newCoverPath = copyOptionalAsset(tmpDir, bj.optString("zipCoverEntry", ""), destCoverDir, "cover");
                    String newOrigCoverPath = copyOptionalAsset(tmpDir, bj.optString("zipOriginalCoverEntry", ""), destCoverDir, "orig");

                    String personalCoverPath = null;
                    String personalEntry = bj.optString("zipPersonalCoverEntry", "");
                    if (!personalEntry.isEmpty()) {
                        File srcPersonal = safeResolve(tmpDir, personalEntry);
                        if (srcPersonal.isFile()) {
                            personalCoverPath = CoverManager.copyIntoPersonalCoverDir(ctx, srcPersonal,
                                    "book_" + (oldBookId >= 0L ? oldBookId : i));
                            if (personalCoverPath != null) createdFiles.add(new File(personalCoverPath));
                        }
                    }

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
                            newFolderId,
                            personalCoverPath,
                            bj.optString("readingStatus", BookDatabaseHelper.STATUS_UNREAD),
                            (float) bj.optDouble("progressPercent", 0.0),
                            0L,
                            bj.optString("txtSplitRule", "")
                    );
                    long newBookId = db.insertBook(rec);
                    if (newBookId < 0) throw new IOException("写入恢复书籍失败");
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
                                    nj.optString("noteText", ""),
                                    nj.optString("anchorHash", ""),
                                    (float) nj.optDouble("anchorPercent", -1.0));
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
                                    snip,
                                    bmj.optString("anchorHash", ""),
                                    (float) bmj.optDouble("anchorPercent", -1.0));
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
                if (!overwrite) {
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

                    if (!overwrite) {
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

            // Prepare restored custom reader background file (not yet applied to prefs).
            FileReaderBackground preparedBg = prepareRestoredBackground(ctx, tmpDir, prefsJson, overwrite);
            if (preparedBg != null && preparedBg.newFile != null) {
                createdFiles.add(preparedBg.newFile);
            }

            // Apply whitelisted prefs only after all DB writes succeeded; snapshot restores on error.
            if (prefsJson != null) {
                applyPrefsWhitelist(ctx, prefsJson);
            }
            if (preparedBg != null) {
                if (preparedBg.newFilePath != null) {
                    AppPrefs.setReaderBackgroundPath(ctx, preparedBg.newFilePath);
                } else if (preparedBg.clearLocalBackground) {
                    AppPrefs.setReaderBackgroundPath(ctx, "");
                }
            }

            db.markRestoreBatchSuccessful();
            db.endRestoreBatch();
            batchStarted = false;
            committed = true;

            // Post-commit cleanup is best-effort and must never turn a committed restore into failure.
            try {
                if (preparedBg != null) {
                    if (preparedBg.newFilePath != null) {
                        ReaderBackgroundController.deleteBgFiles(ctx, preparedBg.newFilePath);
                    } else if (preparedBg.clearLocalBackground) {
                        ReaderBackgroundController.clearCustomBackground(ctx);
                    }
                }
                if (overwrite) {
                    for (BookRecord oldBook : oldBooks) {
                        try {
                            BookImporter.deleteBookFiles(ctx, oldBook);
                        } catch (Throwable ignored) {
                        }
                    }
                    for (FolderRecord oldFolder : oldFolders) {
                        try {
                            CoverManager.deletePersonalCoverFile(ctx, oldFolder.personalCoverPath);
                        } catch (Throwable ignored) {
                        }
                    }
                    ReadingPositionStore.clearAll(ctx);
                }
            } catch (Throwable ignored) {
            }
            return new RestoreSummary(restoredBooks, skippedDuplicates, restoredFolders, restoredSessions);
        } catch (Throwable t) {
            if (batchStarted) {
                try {
                    db.endRestoreBatch(); // no mark -> rollback
                } catch (Throwable ignored) {
                }
            }
            if (!committed) {
                try {
                    prefsSnapshot.restore(ctx);
                } catch (Throwable ignored) {
                }
                for (File f : createdFiles) {
                    try {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    } catch (Throwable ignored) {
                    }
                }
                for (File d : createdDirs) {
                    deleteRecursive(d);
                }
            }
            if (t instanceof Exception) throw (Exception) t;
            throw new IOException("恢复失败: " + t.getClass().getSimpleName());
        }
    }

    private static final class FileReaderBackground {
        File newFile;
        String newFilePath;
        boolean clearLocalBackground;
    }

    private static FileReaderBackground prepareRestoredBackground(Context ctx, File tmpDir,
                                                                  JSONObject prefsJson,
                                                                  boolean overwrite) throws Exception {
        String bgEntry = prefsJson == null ? "" : prefsJson.optString("readerBgEntry", "");
        FileReaderBackground out = new FileReaderBackground();
        if (bgEntry != null && !bgEntry.isEmpty()) {
            File src = safeResolve(tmpDir, bgEntry);
            if (!src.isFile()) throw new IOException("备份缺少阅读背景文件");
            File bgDir = ReaderBackgroundController.getBgDir(ctx);
            if (!bgDir.exists() && !bgDir.mkdirs()) throw new IOException("无法创建背景目录");
            File dest = new File(bgDir, "reader_bg_restored_" + System.currentTimeMillis()
                    + "_" + UUID.randomUUID().toString().substring(0, 8) + ".jpg");
            copyFile(src, dest);
            out.newFile = dest;
            out.newFilePath = dest.getAbsolutePath();
        } else if (overwrite) {
            out.clearLocalBackground = true;
        }
        return out;
    }

    private static void applyPrefsWhitelist(Context ctx, JSONObject prefsJson) {
        // Whitelist only. ttsApiKey / tomatoPassword / cookies are intentionally never read or applied.
        if (prefsJson.has("themeMode")) AppPrefs.setThemeMode(ctx, prefsJson.optString("themeMode"));
        if (prefsJson.has("sortMode")) AppPrefs.setSortMode(ctx, prefsJson.optString("sortMode"));
        if (prefsJson.has("filterMode")) AppPrefs.setFilterMode(ctx, prefsJson.optString("filterMode"));
        if (prefsJson.has("fontSizeSp")) AppPrefs.setFontSizeSp(ctx, (float) prefsJson.optDouble("fontSizeSp", 18.0));
        if (prefsJson.has("lineSpacing")) AppPrefs.setLineSpacing(ctx, (float) prefsJson.optDouble("lineSpacing", 1.5));
        if (prefsJson.has("fontFamily")) AppPrefs.setFontFamily(ctx, prefsJson.optString("fontFamily", "sans"));
        if (prefsJson.has("readerTheme")) AppPrefs.setReaderTheme(ctx, prefsJson.optString("readerTheme", AppPrefs.READER_PAPER));
        if (prefsJson.has("pageTurnAnimation")) {
            AppPrefs.setPageTurnAnimationEnabled(ctx, prefsJson.optBoolean("pageTurnAnimation", true));
        }
        if (prefsJson.has("readerBgDim")) {
            AppPrefs.setReaderBackgroundDim(ctx, (float) prefsJson.optDouble("readerBgDim", AppPrefs.READER_BG_DIM_DEFAULT));
        }
        if (prefsJson.has("ttsBaseUrl")) AppPrefs.setTtsBaseUrl(ctx, prefsJson.optString("ttsBaseUrl", ""));
        if (prefsJson.has("ttsModel")) AppPrefs.setTtsModel(ctx, prefsJson.optString("ttsModel", "tts-1"));
        if (prefsJson.has("ttsVoice")) AppPrefs.setTtsVoice(ctx, prefsJson.optString("ttsVoice", "alloy"));
        if (prefsJson.has("ttsSpeed")) AppPrefs.setTtsSpeed(ctx, (float) prefsJson.optDouble("ttsSpeed", 1.0));
        if (prefsJson.has("ttsEngine")) AppPrefs.setTtsEngine(ctx, prefsJson.optString("ttsEngine", AppPrefs.TTS_ENGINE_OPENAI));
    }

    /** Snapshot of every preference touched by restore, used for atomic rollback. */
    private static final class PrefsSnapshot {
        final String themeMode;
        final String sortMode;
        final String filterMode;
        final float fontSizeSp;
        final float lineSpacing;
        final String fontFamily;
        final String readerTheme;
        final float readerBgDim;
        final boolean pageTurnAnimation;
        final String ttsBaseUrl;
        final String ttsModel;
        final String ttsVoice;
        final float ttsSpeed;
        final String ttsEngine;
        final String readerBgPath;

        private PrefsSnapshot(String themeMode, String sortMode, String filterMode, float fontSizeSp,
                              float lineSpacing, String fontFamily, String readerTheme, float readerBgDim,
                              boolean pageTurnAnimation, String ttsBaseUrl, String ttsModel,
                              String ttsVoice, float ttsSpeed, String ttsEngine, String readerBgPath) {
            this.themeMode = themeMode;
            this.sortMode = sortMode;
            this.filterMode = filterMode;
            this.fontSizeSp = fontSizeSp;
            this.lineSpacing = lineSpacing;
            this.fontFamily = fontFamily;
            this.readerTheme = readerTheme;
            this.readerBgDim = readerBgDim;
            this.pageTurnAnimation = pageTurnAnimation;
            this.ttsBaseUrl = ttsBaseUrl;
            this.ttsModel = ttsModel;
            this.ttsVoice = ttsVoice;
            this.ttsSpeed = ttsSpeed;
            this.ttsEngine = ttsEngine;
            this.readerBgPath = readerBgPath;
        }

        static PrefsSnapshot capture(Context ctx) {
            return new PrefsSnapshot(
                    AppPrefs.getThemeMode(ctx),
                    AppPrefs.getSortMode(ctx),
                    AppPrefs.getFilterMode(ctx),
                    AppPrefs.getFontSizeSp(ctx),
                    AppPrefs.getLineSpacing(ctx),
                    AppPrefs.getFontFamily(ctx),
                    AppPrefs.getReaderTheme(ctx),
                    AppPrefs.getReaderBackgroundDim(ctx),
                    AppPrefs.isPageTurnAnimationEnabled(ctx),
                    AppPrefs.getTtsBaseUrl(ctx),
                    AppPrefs.getTtsModel(ctx),
                    AppPrefs.getTtsVoice(ctx),
                    AppPrefs.getTtsSpeed(ctx),
                    AppPrefs.getTtsEngine(ctx),
                    AppPrefs.getReaderBackgroundPath(ctx));
        }

        void restore(Context ctx) {
            AppPrefs.setThemeMode(ctx, themeMode);
            AppPrefs.setSortMode(ctx, sortMode);
            AppPrefs.setFilterMode(ctx, filterMode);
            AppPrefs.setFontSizeSp(ctx, fontSizeSp);
            AppPrefs.setLineSpacing(ctx, lineSpacing);
            AppPrefs.setFontFamily(ctx, fontFamily);
            AppPrefs.setReaderTheme(ctx, readerTheme);
            AppPrefs.setReaderBackgroundDim(ctx, readerBgDim);
            AppPrefs.setPageTurnAnimationEnabled(ctx, pageTurnAnimation);
            AppPrefs.setTtsBaseUrl(ctx, ttsBaseUrl);
            AppPrefs.setTtsModel(ctx, ttsModel);
            AppPrefs.setTtsVoice(ctx, ttsVoice);
            AppPrefs.setTtsSpeed(ctx, ttsSpeed);
            AppPrefs.setTtsEngine(ctx, ttsEngine);
            AppPrefs.setReaderBackgroundPath(ctx, readerBgPath);
        }
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private static String sessionDedupKey(long bookId, long startAt, long endAt, long durationMs,
                                          int pagesRead, int charsRead) {
        return bookId + "|" + startAt + "|" + endAt + "|" + durationMs + "|" + pagesRead + "|" + charsRead;
    }

    private static String copyOptionalAsset(File tmpDir, String entry, File destDir, String prefix) throws IOException {
        if (entry == null || entry.isEmpty()) return null;
        File src = safeResolve(tmpDir, entry);
        if (!src.isFile()) return null;
        File dst = new File(destDir, prefix + "_" + safeEntryLeaf(src.getName()));
        copyFile(src, dst);
        return dst.getAbsolutePath();
    }

    private static void writeFileEntry(ZipOutputStream zos, String entryName, File file,
                                       JSONObject checksums) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        zos.putNextEntry(new ZipEntry(entryName));
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                zos.write(buf, 0, n);
                md.update(buf, 0, n);
            }
        }
        zos.closeEntry();
        checksums.put(entryName, toHex(md.digest()));
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /** Keeps exported zip leaf names safe for strict restore path validation. */
    private static String safeEntryLeaf(String name) {
        if (name == null) return "file";
        String s = name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1F]", "_").trim();
        if (s.isEmpty() || ".".equals(s) || "..".equals(s)) return "file";
        return s;
    }

    private static String safeLogName(String name) {
        if (name == null) return "null";
        return name.length() > 80 ? name.substring(0, 80) + "…" : name;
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