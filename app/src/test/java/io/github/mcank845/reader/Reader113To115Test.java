package io.github.mcank845.reader;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.data.ReadingSessionRecord;
import io.github.mcank845.reader.data.ReadingStats;
import io.github.mcank845.reader.data.ReadingStatsCalculator;
import io.github.mcank845.reader.util.EpubSafetyGuard;
import io.github.mcank845.reader.util.ReaderFontController;
import io.github.mcank845.reader.util.SafeLog;
import io.github.mcank845.reader.util.TreeImportHelper;
import io.github.mcank845.reader.util.TxtEngine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 1.13.0–1.15.0 unit, safety, poison-file, encoding, and data-integrity regression tests.
 */
public class Reader113To115Test {

    @Test
    public void safeLogRedactsSecretsAndTruncates() {
        String leaked = "Authorization: Bearer abcdef123456 key=sk-1234567890abcdef password=mysecret";
        String redacted = SafeLog.redact(leaked);
        assertFalse(redacted.contains("abcdef123456"));
        assertFalse(redacted.contains("1234567890abcdef"));
        assertFalse(redacted.contains("mysecret"));
        assertTrue(redacted.contains("[REDACTED]"));

        StringBuilder longBody = new StringBuilder();
        for (int i = 0; i < 400; i++) longBody.append('正');
        assertTrue(SafeLog.redact(longBody.toString()).length() <= 185);
    }

    @Test
    public void epubSafetyGuardBlocksTraversalXxeAndFakeEpub() throws Exception {
        assertFalse(EpubSafetyGuard.isSafeEntryName("../evil.xml"));
        assertFalse(EpubSafetyGuard.isSafeEntryName("OEBPS/../../secret.txt"));
        assertFalse(EpubSafetyGuard.isSafeEntryName("/etc/passwd"));
        assertFalse(EpubSafetyGuard.isSafeEntryName("OEBPS\\chap1.xhtml"));
        assertFalse(EpubSafetyGuard.isSafeEntryName("C:/Windows/win.ini"));
        assertTrue(EpubSafetyGuard.isSafeEntryName("OEBPS/Text/chapter1.xhtml"));

        assertTrue(EpubSafetyGuard.containsXxeDeclaration("<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"));
        assertFalse(EpubSafetyGuard.containsXxeDeclaration("<html><body>Hello</body></html>"));

        // Poison: 0-byte fake epub
        File empty = File.createTempFile("poison_empty_", ".epub");
        empty.deleteOnExit();
        assertFalse(EpubSafetyGuard.validate(empty).safe);

        // Poison: renamed plain text fake epub
        File fake = File.createTempFile("poison_fake_", ".epub");
        fake.deleteOnExit();
        try (FileOutputStream fos = new FileOutputStream(fake)) {
            fos.write("not a zip archive".getBytes(StandardCharsets.UTF_8));
        }
        assertFalse(EpubSafetyGuard.validate(fake).safe);

        // Poison: zip containing path traversal entry
        File traversal = File.createTempFile("poison_trav_", ".epub");
        traversal.deleteOnExit();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(traversal))) {
            zos.putNextEntry(new ZipEntry("../outside.txt"));
            zos.write("x".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        assertFalse(EpubSafetyGuard.validate(traversal).safe);

        // Poison: zip containing XXE XML
        File xxe = File.createTempFile("poison_xxe_", ".epub");
        xxe.deleteOnExit();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(xxe))) {
            zos.putNextEntry(new ZipEntry("OEBPS/content.opf"));
            zos.write("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/hosts\">]><pkg/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        assertFalse(EpubSafetyGuard.validate(xxe).safe);

        // Valid minimal epub
        File valid = File.createTempFile("valid_min_", ".epub");
        valid.deleteOnExit();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(valid))) {
            zos.putNextEntry(new ZipEntry("mimetype"));
            zos.write("application/epub+zip".getBytes(StandardCharsets.US_ASCII));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("OEBPS/chap1.xhtml"));
            zos.write("<html><body>第一章 正文</body></html>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        assertTrue(EpubSafetyGuard.validate(valid).safe);
    }

    @Test
    public void txtCrossChunkDecoderPreservesUtf8AndGbk() {
        String sample = "第一章 跨块截断测试：你好世界！";
        for (Charset cs : Arrays.asList(StandardCharsets.UTF_8, Charset.forName("GB18030"))) {
            byte[] raw = sample.getBytes(cs);
            for (int step : new int[]{1, 2, 3, 5, 7}) {
                StringBuilder rebuilt = new StringBuilder();
                byte[] carry = new byte[0];
                for (int off = 0; off < raw.length; off += step) {
                    int len = Math.min(step, raw.length - off);
                    byte[] slice = Arrays.copyOfRange(raw, off, off + len);
                    TxtEngine.ChunkDecodeResult res = TxtEngine.decodeChunkWithCarry(slice, len, carry, cs);
                    rebuilt.append(res.text);
                    carry = res.carry;
                }
                assertEquals("carry must be empty at EOF for " + cs + " step=" + step, 0, carry.length);
                assertEquals("rebuilt mismatch for " + cs + " step=" + step, sample, rebuilt.toString());
                assertFalse(rebuilt.toString().contains("\uFFFD"));
            }
        }
    }

    @Test
    public void txtCharsetDetectionHandlesPoisonSamples() throws Exception {
        // 0-byte file
        File empty = File.createTempFile("poison_zero_", ".txt");
        empty.deleteOnExit();
        assertEquals(StandardCharsets.UTF_8, TxtEngine.indexFile(empty).charset);

        // GBK without BOM
        File gbk = File.createTempFile("poison_gbk_", ".txt");
        gbk.deleteOnExit();
        try (FileOutputStream fos = new FileOutputStream(gbk)) {
            fos.write("第一章 汉字编码测试，无BOM纯GBK文本。".getBytes(Charset.forName("GBK")));
        }
        assertEquals(Charset.forName("GB18030"), TxtEngine.indexFile(gbk).charset);

        // UTF-8 with BOM
        File utf8Bom = File.createTempFile("valid_bom_", ".txt");
        utf8Bom.deleteOnExit();
        try (FileOutputStream fos = new FileOutputStream(utf8Bom)) {
            fos.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
            fos.write("第一章 BOM测试".getBytes(StandardCharsets.UTF_8));
        }
        TxtEngine.Index bomIdx = TxtEngine.indexFile(utf8Bom);
        assertEquals(3, bomIdx.bomSkipBytes);
        assertEquals(StandardCharsets.UTF_8, bomIdx.charset);

        // UTF-16LE with BOM
        File u16 = File.createTempFile("valid_u16_", ".txt");
        u16.deleteOnExit();
        try (FileOutputStream fos = new FileOutputStream(u16)) {
            fos.write(new byte[]{(byte) 0xFF, (byte) 0xFE});
            fos.write("第一章 UTF16".getBytes(StandardCharsets.UTF_16LE));
        }
        TxtEngine.Index u16Idx = TxtEngine.indexFile(u16);
        assertEquals(StandardCharsets.UTF_16LE, u16Idx.charset);
        assertEquals(2, u16Idx.bomSkipBytes);
    }

    @Test
    public void fontMagicValidationWorks() {
        assertTrue(ReaderFontController.isValidFontMagic(new byte[]{0x00, 0x01, 0x00, 0x00}, 4));
        assertTrue(ReaderFontController.isValidFontMagic(new byte[]{'O', 'T', 'T', 'O'}, 4));
        assertTrue(ReaderFontController.isValidFontMagic(new byte[]{'t', 'r', 'u', 'e'}, 4));
        assertFalse(ReaderFontController.isValidFontMagic(new byte[]{'P', 'K', 0x03, 0x04}, 4));
        assertFalse(ReaderFontController.isValidFontMagic(new byte[]{0x00, 0x01}, 2));
    }

    @Test
    public void statsSeparatesForegroundAndTtsAcrossMidnight() {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long t1 = ZonedDateTime.of(2026, 12, 26, 23, 50, 0, 0, zone).toInstant().toEpochMilli();
        long dur1 = 20L * 60_000L; // crosses midnight: 10m on 26th + 10m on 27th
        long t2 = ZonedDateTime.of(2026, 12, 27, 9, 0, 0, 0, zone).toInstant().toEpochMilli();
        long dur2 = 15L * 60_000L;

        ReadingSessionRecord fg = new ReadingSessionRecord(1, 10, t1, t1 + dur1, dur1, 5, 1200, 23, "2026-12-26",
                ReadingSessionRecord.SOURCE_FOREGROUND);
        ReadingSessionRecord tts = new ReadingSessionRecord(2, 10, t2, t2 + dur2, dur2, 2, 600, 9, "2026-12-27",
                ReadingSessionRecord.SOURCE_TTS);

        ReadingStats stats = ReadingStatsCalculator.compute(
                Arrays.asList(fg, tts), Collections.<BookRecord>emptyList(), t2 + dur2, zone);

        assertEquals(dur1 + dur2, stats.totalDurationMs);
        assertEquals(dur1, stats.foregroundDurationMs);
        assertEquals(dur2, stats.ttsDurationMs);
        assertEquals(LocalDate.of(2026, 12, 27), stats.today);
        assertEquals(25L * 60_000L, stats.todayDurationMs);
        assertEquals(2, stats.timeline.size());
        assertEquals(ReadingSessionRecord.SOURCE_TTS, stats.timeline.get(0).source);
        assertEquals(ReadingSessionRecord.SOURCE_FOREGROUND, stats.timeline.get(1).source);
    }

    @Test
    public void treeImportHelperFiltersSupportedExtensions() {
        assertTrue(TreeImportHelper.isSupportedBookName("novel.TXT", null));
        assertTrue(TreeImportHelper.isSupportedBookName("book.epub", null));
        assertTrue(TreeImportHelper.isSupportedBookName("doc.PDF", null));
        assertTrue(TreeImportHelper.isSupportedBookName("unknown", "application/epub+zip"));
        assertFalse(TreeImportHelper.isSupportedBookName("image.png", "image/png"));
        assertFalse(TreeImportHelper.isSupportedBookName("readme.mobi", null));
    }
}
