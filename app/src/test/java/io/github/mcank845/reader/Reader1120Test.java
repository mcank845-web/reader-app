package io.github.mcank845.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.util.AnchorLocator;
import io.github.mcank845.reader.util.EpubMergeBuilder;
import io.github.mcank845.reader.util.MergePlan;
import io.github.mcank845.reader.util.PdfPageTransform;
import io.github.mcank845.reader.util.TxtAnchorRemapper;
import io.github.mcank845.reader.util.TxtChapterRules;
import io.github.mcank845.reader.util.TxtEngine;
import io.github.mcank845.reader.util.TxtMergeBuilder;

/** JVM unit tests for 1.12.0 pure-Java logic (chapter rules, anchors, remap, PDF transform, merge). */
public class Reader1120Test {

    private static BookRecord book(long id, String title, String format, String path) {
        return new BookRecord(id, title, "", format, path, null, null, "", "sha" + id,
                1L, 0, 0, "未读", 0L, 1L, null);
    }

    private static File tempTxt(String content) throws Exception {
        File f = Files.createTempFile("reader1120_", ".txt").toFile();
        f.deleteOnExit();
        Files.write(f.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return f;
    }

    // ---- TXT chapter rules ----

    @Test
    public void presetRulesResolveAndMatch() {
        assertEquals(4, TxtChapterRules.presets().size());
        assertTrue(TxtChapterRules.matches(TxtChapterRules.resolve(""), "第十二章 风起"));
        assertTrue(TxtChapterRules.matches(TxtChapterRules.resolve("preset:chinese"), "第 3 回 标题"));
        assertTrue(TxtChapterRules.matches(TxtChapterRules.resolve("preset:english"), "Chapter 7: Dawn"));
        assertTrue(TxtChapterRules.matches(TxtChapterRules.resolve("preset:english"), "Part IV"));
        assertTrue(TxtChapterRules.matches(TxtChapterRules.resolve("preset:special"), "番外 春游"));
        assertFalse(TxtChapterRules.matches(TxtChapterRules.resolve("preset:special"), "第十二章 风起"));
    }

    @Test
    public void customRegexValidationAndEncoding() {
        assertNotNull(TxtChapterRules.validateCustomRegex(""));
        assertNotNull(TxtChapterRules.validateCustomRegex("^[bad"));
        assertNull(TxtChapterRules.validateCustomRegex("^【.*】$"));
        String spec = TxtChapterRules.encodeCustom("^【.*】$");
        assertTrue(TxtChapterRules.isCustomSpec(spec));
        assertEquals("^【.*】$", TxtChapterRules.customPattern(spec));
        assertTrue(TxtChapterRules.matches(TxtChapterRules.resolve(spec), "【上卷】"));
        // Invalid stored spec falls back to default rule.
        assertEquals("default", TxtChapterRules.resolve("custom:[").id);
    }

    @Test
    public void txtEngineIndexesWithCustomRuleAndPreview() throws Exception {
        File f = tempTxt("序章\n甲\n【上卷】\n乙\n【下卷】\n丙\n");
        String custom = TxtChapterRules.encodeCustom("^【.*】$");
        assertEquals(2, TxtEngine.previewMatchCount(f, custom));
        assertEquals(1, TxtEngine.previewMatchCount(f, ""));
        TxtEngine.Index idx = TxtEngine.indexFile(f, custom);
        List<String> titles = new ArrayList<>();
        for (TxtEngine.Chapter c : idx.chapters) titles.add(c.title);
        assertEquals(Arrays.asList("开头", "【上卷】", "【下卷】"), titles);
    }

    // ---- Anchors ----

    @Test
    public void anchorHashAndPercentResolveAfterShift() {
        String original = "前言一些字 高亮文字 后面还有字";
        int s = original.indexOf("高亮文字");
        int e = s + 4;
        String hash = AnchorLocator.computeHash(original, s, e, "高亮文字");
        assertEquals(16, hash.length());
        float pct = AnchorLocator.percentOf(original, s);
        String shifted = "新增内容\n\n" + original;
        int[] resolved = AnchorLocator.resolveRange(shifted, s, e, "高亮文字", hash, pct);
        assertEquals(shifted.indexOf("高亮文字"), resolved[0]);
        assertEquals(4, resolved[1] - resolved[0]);
    }

    @Test
    public void anchorLegacyWithoutHashAndPercentFallback() {
        String text = "第一段 旧的选中 结尾";
        int s = text.indexOf("旧的选中");
        int e = s + 4;
        int[] legacy = AnchorLocator.resolveRange(text, s, e, "旧的选中", "", -1f);
        assertEquals(s, legacy[0]);
        assertEquals(e, legacy[1]);

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 100; i++) sb.append('字');
        String hundred = sb.toString();
        int[] byPct = AnchorLocator.resolveRange(hundred, 0, 4, "不存在", "deadbeef", 0.5f);
        assertEquals(50, byPct[0]);
    }

    @Test
    public void anchorWhitespaceNormalizedQuoteFallback() {
        String text = "开头\n高亮   文字\n结尾";
        int[] r = AnchorLocator.resolveRange(text, 0, 1, "高亮 文字", "deadbeef", 0.1f);
        assertEquals(text.indexOf("高亮"), r[0]);
    }

    // ---- Chapter remap across re-split ----

    @Test
    public void anchorRemapperPreservesGlobalOffset() {
        List<TxtEngine.Chapter> oldCh = Arrays.asList(
                new TxtEngine.Chapter("a", 0, 10),
                new TxtEngine.Chapter("b", 10, 30));
        List<TxtEngine.Chapter> newCh = Arrays.asList(
                new TxtEngine.Chapter("x", 0, 5),
                new TxtEngine.Chapter("y", 5, 20),
                new TxtEngine.Chapter("z", 20, 30));
        TxtEngine.Index oldIndex = new TxtEngine.Index(null, StandardCharsets.UTF_8, 0, oldCh, 30);
        TxtEngine.Index newIndex = new TxtEngine.Index(null, StandardCharsets.UTF_8, 0, newCh, 30);

        TxtAnchorRemapper.Mapped m = TxtAnchorRemapper.remap(1, 2, oldIndex, newIndex);
        assertEquals(12L, m.globalOffset);
        assertEquals(1, m.chapterIndex);
        assertEquals(7, m.offset);

        assertEquals(10L, TxtAnchorRemapper.toGlobal(oldIndex, 0, 99));
        assertEquals(2, TxtAnchorRemapper.chapterIndexForGlobal(newIndex, 25));
        assertEquals(2, TxtAnchorRemapper.chapterIndexForGlobal(newIndex, 999));
    }

    // ---- PDF soft invert + zoom ----

    @Test
    public void pdfWarmInvertMatrixMapsBlackAndWhiteToWarmEndpoints() {
        float[] m = PdfPageTransform.warmInvertMatrix();
        assertEquals(20, m.length);
        assertEquals(220f, PdfPageTransform.applyChannel(m, 0, 0f), 0.01f);
        assertEquals(213f, PdfPageTransform.applyChannel(m, 1, 0f), 0.01f);
        assertEquals(200f, PdfPageTransform.applyChannel(m, 2, 0f), 0.01f);
        assertEquals(38f, PdfPageTransform.applyChannel(m, 0, 255f), 0.01f);
        assertEquals(35f, PdfPageTransform.applyChannel(m, 1, 255f), 0.01f);
        assertEquals(31f, PdfPageTransform.applyChannel(m, 2, 255f), 0.01f);
    }

    @Test
    public void pdfZoomClampAndRenderTargetCaps() {
        assertEquals(1f, PdfPageTransform.clampZoom(0.2f), 0.001f);
        assertEquals(4f, PdfPageTransform.clampZoom(99f), 0.001f);
        assertEquals(2f, PdfPageTransform.multiplyZoom(1f, 2f), 0.001f);
        assertEquals(4f, PdfPageTransform.multiplyZoom(3f, 2f), 0.001f);
        assertTrue(PdfPageTransform.shouldResetZoom(1.02f));
        assertFalse(PdfPageTransform.shouldResetZoom(1.5f));

        int[] z1 = PdfPageTransform.computeRenderTarget(1000, 2000, 1f);
        assertEquals(1000, z1[0]);
        assertEquals(2000, z1[1]);
        int[] z2 = PdfPageTransform.computeRenderTarget(1000, 1000, 4f);
        assertTrue(z2[0] <= PdfPageTransform.MAX_RENDER_DIM);
        assertTrue(z2[1] <= PdfPageTransform.MAX_RENDER_DIM);
        assertTrue((long) z2[0] * z2[1] <= PdfPageTransform.MAX_RENDER_PIXELS + 4000L);
        assertTrue(z2[0] > 2000);
    }

    // ---- Merge ----

    @Test
    public void mergePlanValidationOrderAndTitles() {
        BookRecord a = book(1, "甲书", "txt", "/a.txt");
        BookRecord b = book(2, "乙书", "txt", "/b.txt");
        BookRecord epub = book(3, "丙书", "epub", "/c.epub");
        BookRecord pdf = book(4, "丁书", "pdf", "/d.pdf");
        assertNotNull(MergePlan.validateSelection(Arrays.asList(a)));
        assertNull(MergePlan.validateSelection(Arrays.asList(a, b)));
        assertNotNull(MergePlan.validateSelection(Arrays.asList(a, epub)));
        assertNotNull(MergePlan.validateSelection(Arrays.asList(epub, pdf)));
        assertNull(MergePlan.validateSelection(Arrays.asList(epub, book(5, "戊", "epub", "/e.epub"))));

        List<BookRecord> reordered = MergePlan.reorder(Arrays.asList(a, b, epub), 2, 0);
        assertEquals("丙书", reordered.get(0).title);
        assertEquals("甲书", reordered.get(1).title);
        assertEquals("乙书", reordered.get(2).title);

        assertEquals("甲书 合集", MergePlan.defaultTitle(Arrays.asList(a, b)));
        Set<String> existing = new HashSet<>(Arrays.asList("甲书 合集", "甲书 合集 (2)"));
        assertEquals("甲书 合集 (3)", MergePlan.uniqueTitle("甲书 合集", existing::contains));
        assertEquals("全新合集", MergePlan.uniqueTitle("全新合集", existing::contains));
        assertEquals("A_B_C_D", MergePlan.safeFileName("A/B:C*D"));
        assertEquals("第 2 卷 乙书", MergePlan.volumeHeading(2, "乙书"));
    }

    @Test
    public void txtMergeKeepsOrderVolumesAndChapters() throws Exception {
        File f1 = tempTxt("第1章 开端\n\n甲书正文一。\n第2章 继续\n\n甲书正文二。\n");
        File f2 = tempTxt("序章\n\n乙书正文。\n");
        BookRecord b1 = book(1, "甲书", "txt", f1.getAbsolutePath());
        BookRecord b2 = book(2, "乙书", "txt", f2.getAbsolutePath());
        File out = new File(f1.getParentFile(), "merged_" + System.nanoTime() + ".txt");
        out.deleteOnExit();
        TxtMergeBuilder.build(Arrays.asList(b1, b2), out);
        String merged = new String(Files.readAllBytes(out.toPath()), StandardCharsets.UTF_8);
        int v1 = merged.indexOf("第 1 卷 甲书");
        int v2 = merged.indexOf("第 2 卷 乙书");
        assertTrue(v1 >= 0);
        assertTrue(v2 > v1);
        assertTrue(merged.contains("第1章 开端"));
        assertTrue(merged.contains("甲书正文二。"));
        assertTrue(merged.indexOf("甲书正文二。") < v2);
        assertTrue(merged.contains("乙书正文。"));

        TxtEngine.Index idx = TxtEngine.indexFile(out, "");
        List<String> titles = new ArrayList<>();
        for (TxtEngine.Chapter c : idx.chapters) titles.add(c.title);
        assertTrue(titles.contains("第 1 卷 甲书"));
        assertTrue(titles.contains("第1章 开端"));
        assertTrue(titles.contains("第 2 卷 乙书"));
    }

    @Test
    public void epubMergeEscapesXml() {
        assertEquals("&lt;a &amp; &quot;b&quot; &apos;c&apos;&gt;", EpubMergeBuilder.escapeXml("<a & \"b\" 'c'>"));
    }

    @Test
    public void normalizeCollapsesWhitespace() {
        assertEquals("a b c", AnchorLocator.normalize("  a\t b\n c  "));
    }
}