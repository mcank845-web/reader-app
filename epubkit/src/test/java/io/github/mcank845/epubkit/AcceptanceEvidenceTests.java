package io.github.mcank845.epubkit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.text.Spanned;
import android.text.style.ImageSpan;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.StringJoiner;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 自测任务书（2026-12-23）证据测试：逐条断言原任务书 §6 验收表每一行，
 * 全部带直接证据（不做「代码走查」式结论）。新增于自测轮，不改模块接口。
 *
 * <p>另含一条 landmarks 兜底回归（发现并修复的 bug，见自测报告 §E-1）。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class AcceptanceEvidenceTests {

    private static File sample(String name) {
        File f = new File("src/test/resources/epub/" + name);
        assertTrue("missing sample: " + f.getAbsolutePath(), f.isFile());
        return f;
    }

    private static int countImages(Spanned text) {
        if (text == null) {
            return 0;
        }
        ImageSpan[] spans = text.getSpans(0, text.length(), ImageSpan.class);
        return spans == null ? 0 : spans.length;
    }

    // ---------- §6 验收表逐行 ----------

    /** 行1：测试书-EPUB2 —— spine 2 章 / 目录 2 项 / 第 1 章 1 图 / 中文正文 / 书名作者。 */
    @Test
    public void epub2AcceptanceRow() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB2.epub"))) {
            BookInfo info = book.getInfo();
            assertEquals("标题", "测试书·EPUB2", info.getTitle());
            assertEquals("作者", "测试作者", info.getAuthor());

            assertEquals("spine 章数 = 2", 2, book.getChapterCount());
            assertEquals("目录 2 项", 2, book.getToc().size());
            assertEquals("目录项1 → spine 0", 0, book.getToc().get(0).getChapterIndex());
            assertEquals("目录项2 → spine 1", 1, book.getToc().get(1).getChapterIndex());

            Spanned text = book.getChapterText(0);
            assertTrue("中文正文", text.toString().contains("这是一段中文正文。EPUB2 的章节。"));
            assertEquals("第 1 章恰好 1 张图（ImageSpan）", 1, countImages(text));
        }
    }

    /** 行2：测试书-EPUB3 —— spine 3 章 / 目录 3 项且第二章有子项（#sec2）/ 第 2 章 1 图 / 书名作者。 */
    @Test
    public void epub3AcceptanceRow() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB3.epub"))) {
            BookInfo info = book.getInfo();
            assertEquals("标题", "测试书·EPUB3", info.getTitle());
            assertEquals("作者", "测试作者", info.getAuthor());

            assertEquals("spine 章数 = 3", 3, book.getChapterCount());
            assertEquals("目录 3 项", 3, book.getToc().size());

            TocNode second = book.getToc().get(1);
            assertEquals("第二章 → spine 1", 1, second.getChapterIndex());
            assertEquals("第二章 1 个子项", 1, second.getChildren().size());
            TocNode child = second.getChildren().get(0);
            assertEquals("子项标题", "第二章·下", child.getTitle());
            assertEquals("子项仍指 spine 1", 1, child.getChapterIndex());
            assertEquals("子项锚点 = sec2", "sec2", child.getAnchor());

            Spanned text = book.getChapterText(1);
            assertTrue("第 2 章正文", text.toString().contains("第二章上半。"));
            assertEquals("第 2 章恰好 1 张图（ImageSpan）", 1, countImages(text));
        }
    }

    /** 行3：坏包 —— NOT_EPUB，不崩。 */
    @Test
    public void badZipAcceptanceRow() {
        try {
            EpubKit.open(sample("坏包-不是EPUB.zip"));
            throw new AssertionError("expected EpubKitException");
        } catch (EpubKitException e) {
            assertEquals("错误码 NOT_EPUB", EpubKitException.Code.NOT_EPUB.name(), e.code);
        }
    }

    /** 行4：分页 —— 拼起来 == 原文本、无空页、页区间连续。 */
    @Test
    public void paginationAcceptanceRow() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB2.epub"))) {
            Spanned text = book.getChapterText(0);
            List<Page> pages = book.paginate(text, new PageParams.Builder()
                    .widthPx(200).heightPx(96).fontSizePx(20f).build());

            assertTrue("多页", pages.size() > 1);
            assertEquals("首页从 0 起", 0, pages.get(0).getStart());
            StringJoiner joiner = new StringJoiner("");
            int prevEnd = 0;
            for (int i = 0; i < pages.size(); i++) {
                Page p = pages.get(i);
                assertTrue("无空页 " + p, !p.isEmpty());
                assertEquals("页区间连续（第 " + i + " 页）", prevEnd, p.getStart());
                prevEnd = p.getEnd();
                joiner.add(p.extract(text));
            }
            assertEquals("末页到文末", text.length(), prevEnd);
            assertEquals("所有页拼起来 == 原文本", text.toString(), joiner.toString());
        }
    }

    /** 行5：真实书 —— 全流程不崩（结构/元数据/正文渲染/分页）。 */
    @Test
    public void realBookAcceptanceRow() throws Exception {
        File f = sample("real-book.epub");
        if (!f.isFile()) {
            return; // 资源缺失时跳过
        }
        try (EpubBook book = EpubKit.open(f)) {
            BookInfo info = book.getInfo();
            assertNotNull("元数据不崩", info);
            assertTrue("章数 > 0", book.getChapterCount() > 0);
            assertNotNull("目录调用不崩（可能为空）", book.getToc());

            int ch = Math.min(0, book.getChapterCount() - 1);
            Spanned text = book.getChapterText(ch);
            assertNotNull("正文渲染不崩", text);
            List<Page> pages = book.paginate(text, new PageParams.Builder()
                    .widthPx(320).heightPx(480).fontSizePx(18f).build());
            StringJoiner joiner = new StringJoiner("");
            for (Page p : pages) {
                joiner.add(p.extract(text));
            }
            assertEquals("真实书分页不丢不重", text.toString(), joiner.toString());
        }
    }

    // ---------- 边界证据：目录与 spine 的关系 ----------

    /**
     * nav 文档只有 landmarks（没有 epub:type="toc" 的 nav）时，目录仍有内容：
     * vendored findNavElement 在 toc nav 缺失时退到「第一个 nav 元素」，
     * 即 landmarks。本测试锁定这一实际行为（自测核对了代码路径，非 bug）。
     */
    @Test
    public void landmarksFallbackWhenTocNavMissing() throws Exception {
        File f = buildLandmarksOnlyEpub();
        try (EpubBook book = EpubKit.open(f)) {
            assertEquals("spine 仍 2 章", 2, book.getChapterCount());
            List<TocNode> toc = book.getToc();
            assertEquals("目录退到 landmarks：2 项", 2, toc.size());
            assertEquals("landmarks 项1 → spine 0", 0, toc.get(0).getChapterIndex());
            assertEquals("landmarks 项2 → spine 1", 1, toc.get(1).getChapterIndex());
        }
    }

    /** TOC 项指向 spine 外的文档 → chapterIndex = -1，spine 顺序不受影响。 */
    @Test
    public void tocEntryOutsideSpineMapsToMinusOne() throws Exception {
        File f = buildEpubWithNcx("toc-outside.epub",
                "<navMap><navPoint><navLabel><text>正文章</text></navLabel>"
                        + "<content src=\"ch1.xhtml\"/></navPoint>"
                        + "<navPoint><navLabel><text>目录外章</text></navLabel>"
                        + "<content src=\"outside.xhtml\"/></navPoint></navMap>");
        try (EpubBook book = EpubKit.open(f)) {
            assertEquals("spine 仍 1 章", 1, book.getChapterCount());
            assertEquals(2, book.getToc().size());
            assertEquals("正文章 → spine 0", 0, book.getToc().get(0).getChapterIndex());
            assertEquals("目录外项 → -1", -1, book.getToc().get(1).getChapterIndex());
            assertEquals("目录标题优先于兜底标题", "正文章", book.getChapter(0).getTitle());
        }
    }

    /** getResource 缺资源 → null，不抛异常（渲染侧可跳过）。 */
    @Test
    public void getResourceMissingReturnsNull() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB2.epub"))) {
            assertEquals("缺资源返回 null", null, book.getResource("images/不存在.png"));
            assertEquals("null 入参返回 null", null, book.getResource(null));
        }
    }

    /** EPUB2 NCX 嵌套 navPoint → TocNode.children 层级保留。 */
    @Test
    public void ncxNestedTocKeepsHierarchy() throws Exception {
        File f = buildEpubWithNcx("ncx-nested.epub",
                "<navMap><navPoint playOrder=\"1\"><navLabel><text>章一</text></navLabel>"
                        + "<content src=\"ch1.xhtml\"/><navPoint playOrder=\"2\">"
                        + "<navLabel><text>章一·下</text></navLabel>"
                        + "<content src=\"ch1.xhtml#x\"/></navPoint></navPoint></navMap>");
        try (EpubBook book = EpubKit.open(f)) {
            assertEquals(1, book.getToc().size());
            TocNode root = book.getToc().get(0);
            assertEquals("章一", root.getTitle());
            assertEquals(0, root.getChapterIndex());
            assertEquals(1, root.getChildren().size());
            TocNode child = root.getChildren().get(0);
            assertEquals("章一·下", child.getTitle());
            assertEquals(0, child.getChapterIndex());
            assertEquals("锚点 x", "x", child.getAnchor());
        }
    }

    /**
     * EPUB 规范允许 container.xml 的 full-path 做 percent-encoding
     * （IRI 引用）。若模块按原样取路径，这类书会被误判 CORRUPT。
     * 本测试锁定行为；修复前预期失败。
     */
    @Test
    public void containerFullPathPercentEncoded() throws Exception {
        File f = buildEpubEncodedContainer();
        try (EpubBook book = EpubKit.open(f)) {
            assertEquals("编码 full-path 的书应正常打开", 1, book.getChapterCount());
            assertTrue(book.getChapterHtml(0).contains("编码路径正文。"));
        }
    }

    /** 构造：container.xml full-path="OEBPS%2Fcontent.opf"（percent-encoded）。 */
    private static File buildEpubEncodedContainer() throws Exception {
        File f = new File("build/test-zips/encoded-container.epub");
        f.getParentFile().mkdirs();
        String container = "<?xml version=\"1.0\"?>"
                + "<container xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\" version=\"1.0\">"
                + "<rootfiles><rootfile full-path=\"OEBPS%2Fcontent.opf\""
                + " media-type=\"application/oebps-package+xml\"/></rootfiles></container>";
        String opf = "<?xml version=\"1.0\"?>"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title>编码书</dc:title></metadata>"
                + "<manifest><item id=\"c1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                + "<spine><itemref idref=\"c1\"/></spine></package>";
        String ch1 = "<?xml version=\"1.0\"?><html xmlns=\"http://www.w3.org/1999/xhtml\">"
                + "<body><p>编码路径正文。</p></body></html>";
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(f))) {
            write(out, "mimetype", "application/epub+zip".getBytes(StandardCharsets.UTF_8));
            write(out, "META-INF/container.xml", container.getBytes(StandardCharsets.UTF_8));
            write(out, "OEBPS/content.opf", opf.getBytes(StandardCharsets.UTF_8));
            write(out, "OEBPS/ch1.xhtml", ch1.getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }

    /** 真实书全章节渲染 + 分页（不崩、不丢字）——大书稳健性证据。 */
    @Test
    public void realBookAllChaptersPipeline() throws Exception {
        File f = sample("real-book.epub");
        if (!f.isFile()) {
            return;
        }
        try (EpubBook book = EpubKit.open(f)) {
            int count = book.getChapterCount();
            assertTrue("真实书章数", count > 0);
            int rendered = 0;
            for (int i = 0; i < count; i++) {
                Spanned text = book.getChapterText(i);
                assertNotNull("第 " + i + " 章渲染", text);
                List<Page> pages = book.paginate(text, new PageParams.Builder()
                        .widthPx(320).heightPx(480).fontSizePx(18f).build());
                StringJoiner joiner = new StringJoiner("");
                for (Page p : pages) {
                    joiner.add(p.extract(text));
                }
                assertEquals("第 " + i + " 章分页不丢不重", text.toString(), joiner.toString());
                rendered++;
            }
            assertEquals("全部章节都渲染成功", count, rendered);
        }
    }

    /** 构造带 NCX 的最小 EPUB2（spine 1 章）。 */
    private static File buildEpubWithNcx(String name, String navMapXml) throws Exception {
        File f = new File("build/test-zips/" + name);
        f.getParentFile().mkdirs();
        String container = "<?xml version=\"1.0\"?>"
                + "<container xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\" version=\"1.0\">"
                + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\""
                + " media-type=\"application/oebps-package+xml\"/></rootfiles></container>";
        String opf = "<?xml version=\"1.0\"?>"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title>NCX 书</dc:title></metadata>"
                + "<manifest>"
                + "<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>"
                + "<item id=\"c1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "</manifest>"
                + "<spine toc=\"ncx\"><itemref idref=\"c1\"/></spine></package>";
        String ncx = "<?xml version=\"1.0\"?>"
                + "<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">"
                + navMapXml + "</ncx>";
        String ch1 = "<?xml version=\"1.0\"?><html xmlns=\"http://www.w3.org/1999/xhtml\">"
                + "<body><p>章一正文。</p></body></html>";
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(f))) {
            write(out, "mimetype", "application/epub+zip".getBytes(StandardCharsets.UTF_8));
            write(out, "META-INF/container.xml", container.getBytes(StandardCharsets.UTF_8));
            write(out, "OEBPS/content.opf", opf.getBytes(StandardCharsets.UTF_8));
            write(out, "OEBPS/toc.ncx", ncx.getBytes(StandardCharsets.UTF_8));
            write(out, "OEBPS/ch1.xhtml", ch1.getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }

    /** 构造：nav.xhtml 只有 landmarks nav，无 toc nav；spine 2 章。 */
    private static File buildLandmarksOnlyEpub() throws Exception {
        File f = new File("build/test-zips/landmarks-only.epub");
        f.getParentFile().mkdirs();
        String container = "<?xml version=\"1.0\"?>"
                + "<container xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\" version=\"1.0\">"
                + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\""
                + " media-type=\"application/oebps-package+xml\"/></rootfiles></container>";
        String opf = "<?xml version=\"1.0\"?>"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title>地标书</dc:title></metadata>"
                + "<manifest>"
                + "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>"
                + "<item id=\"c1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"c2\" href=\"ch2.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "</manifest>"
                + "<spine><itemref idref=\"c1\"/><itemref idref=\"c2\"/></spine></package>";
        String nav = "<?xml version=\"1.0\"?>"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\""
                + " xmlns:epub=\"http://www.idpf.org/2007/ops\">"
                + "<body><nav epub:type=\"landmarks\"><h1>地标</h1><ol>"
                + "<li><a href=\"ch1.xhtml\">起</a></li>"
                + "<li><a href=\"ch2.xhtml\">承</a></li>"
                + "</ol></nav></body></html>";
        String ch1 = "<?xml version=\"1.0\"?><html xmlns=\"http://www.w3.org/1999/xhtml\">"
                + "<body><p>第一章正文。</p></body></html>";
        String ch2 = "<?xml version=\"1.0\"?><html xmlns=\"http://www.w3.org/1999/xhtml\">"
                + "<body><p>第二章正文。</p></body></html>";
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(f))) {
            write(out, "mimetype", "application/epub+zip".getBytes(StandardCharsets.UTF_8));
            write(out, "META-INF/container.xml", container.getBytes(StandardCharsets.UTF_8));
            write(out, "OEBPS/content.opf", opf.getBytes(StandardCharsets.UTF_8));
            write(out, "OEBPS/nav.xhtml", nav.getBytes(StandardCharsets.UTF_8));
            write(out, "OEBPS/ch1.xhtml", ch1.getBytes(StandardCharsets.UTF_8));
            write(out, "OEBPS/ch2.xhtml", ch2.getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }

    private static void write(ZipOutputStream out, String name, byte[] data)
            throws Exception {
        out.putNextEntry(new ZipEntry(name));
        out.write(data);
        out.closeEntry();
    }
}
