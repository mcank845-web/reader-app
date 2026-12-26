package io.github.mcank845.reader.util;

import android.content.Context;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * 1.14.0 Persistent TXT chapter-index cache stored in cacheDir/txt_index/.
 * Keyed by canonical path + file length + lastModified + chapter rule spec so reopening large
 * TXT novels skips full streaming scans safely.
 */
public final class TxtIndexCache {
    private static final String CACHE_DIR = "txt_index";
    private static final String HEADER = "TXTIDX1";

    private TxtIndexCache() {
    }

    private static File cacheFile(Context ctx, File txtFile, String ruleSpec) throws Exception {
        File dir = new File(ctx.getApplicationContext().getCacheDir(), CACHE_DIR);
        if (!dir.exists()) //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        String key = txtFile.getCanonicalPath() + "|" + txtFile.length() + "|"
                + txtFile.lastModified() + "|" + (ruleSpec == null ? "" : ruleSpec);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(key.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < 16; i++) {
            hex.append(String.format("%02x", digest[i] & 0xFF));
        }
        return new File(dir, hex + ".idx");
    }

    public static TxtEngine.Index load(Context ctx, File txtFile, String ruleSpec) {
        if (ctx == null || txtFile == null || !txtFile.isFile()) return null;
        try {
            File cf = cacheFile(ctx, txtFile, ruleSpec);
            if (!cf.isFile()) return null;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(
                    new FileInputStream(cf), StandardCharsets.UTF_8))) {
                String hdr = br.readLine();
                if (!HEADER.equals(hdr)) return null;
                String charsetName = br.readLine();
                int bomSkip = Integer.parseInt(br.readLine());
                long totalChars = Long.parseLong(br.readLine());
                int count = Integer.parseInt(br.readLine());
                if (count <= 0 || count > 200_000) return null;
                Charset cs = Charset.forName(charsetName);
                List<TxtEngine.Chapter> chapters = new ArrayList<>(Math.min(count, 1024));
                for (int i = 0; i < count; i++) {
                    String line = br.readLine();
                    if (line == null) return null;
                    int t1 = line.indexOf('\t');
                    int t2 = t1 < 0 ? -1 : line.indexOf('\t', t1 + 1);
                    if (t1 < 0 || t2 < 0) return null;
                    long s = Long.parseLong(line.substring(0, t1));
                    long e = Long.parseLong(line.substring(t1 + 1, t2));
                    String title = line.substring(t2 + 1);
                    chapters.add(new TxtEngine.Chapter(title, s, e));
                }
                return new TxtEngine.Index(txtFile, cs, bomSkip, chapters, totalChars);
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void save(Context ctx, TxtEngine.Index index, String ruleSpec) {
        if (ctx == null || index == null || index.file == null || index.chapters == null) return;
        try {
            File cf = cacheFile(ctx, index.file, ruleSpec);
            try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(cf), StandardCharsets.UTF_8))) {
                bw.write(HEADER);
                bw.newLine();
                bw.write(index.charset.name());
                bw.newLine();
                bw.write(String.valueOf(index.bomSkipBytes));
                bw.newLine();
                bw.write(String.valueOf(index.totalChars));
                bw.newLine();
                bw.write(String.valueOf(index.chapters.size()));
                bw.newLine();
                for (TxtEngine.Chapter ch : index.chapters) {
                    String safeTitle = ch.title == null ? "" : ch.title.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
                    bw.write(ch.startChar + "\t" + ch.endChar + "\t" + safeTitle);
                    bw.newLine();
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
