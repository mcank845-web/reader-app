package io.github.mcank845.epubkit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 结构层单测（纯 JVM）：spine 章数 / 目录树 / 章节标题 / 元数据 / href / 错误码。
 * 覆盖任务书验收表：EPUB2（2 章）、EPUB3（3 章 + 子项锚点）、坏包（NOT_EPUB）。
 */
public class StructureTests {

    private static File sample(String name) {
        File f = new File("src/test/resources/epub/" + name);
        assertTrue("missing sample: " + f.getAbsolutePath(), f.isFile());
        return f;
    }

    // ---------- 坏包：NOT_EPUB，不崩 ----------

    @Test
    public void badZipThrowsNotEpub() {
        try {
            EpubKit.open(sample("坏包-不是EPUB.zip"));
            fail("expected EpubKitException");
        } catch (EpubKitException e) {
            assertEquals(EpubKitException.Code.NOT_EPUB.name(), e.code);
        }
    }

    @Test
    public void missingFileThrowsIo() {
        try {
            EpubKit.open(new File("src/test/resources/epub/不存在.epub"));
            fail("expected EpubKitException");
        } catch (EpubKitException e) {
            assertEquals(EpubKitException.Code.IO.name(), e.code);
        }
    }

    @Test
    public void encryptedEpubThrowsEncrypted() throws Exception {
        File f = buildEpub("encrypted.epub", true, false);
        try {
            EpubKit.open(f);
            fail("expected EpubKitException");
        } catch (EpubKitException e) {
            assertEquals(EpubKitException.Code.ENCRYPTED.name(), e.code);
        }
    }

    @Test
    public void zipWithoutContainerThrowsCorrupt() throws Exception {
        File f = buildEpub("no-container.epub", false, true);
        try {
            EpubKit.open(f);
            fail("expected EpubKitException");
        } catch (EpubKitException e) {
            assertEquals(EpubKitException.Code.CORRUPT.name(), e.code);
        }
    }

    // ---------- EPUB2 样例 ----------

    @Test
    public void epub2Structure() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB2.epub"))) {
            BookInfo info = book.getInfo();
            assertEquals("测试书·EPUB2", info.getTitle());
            assertEquals("测试作者", info.getAuthor());
            assertEquals("zh-CN", info.getLanguage());
            assertEquals("2.0", info.getEpubVersion());

            assertEquals(2, book.getChapterCount());
            ChapterRef ch0 = book.getChapter(0);
            assertEquals("第一章 起", ch0.getTitle());
            assertEquals("OEBPS/ch1.xhtml", ch0.getHref());
            ChapterRef ch1 = book.getChapter(1);
            assertEquals("第二章 承", ch1.getTitle());
            assertEquals("OEBPS/ch2.xhtml", ch1.getHref());

            // 目录 2 项，映射到 spine 下标
            assertEquals(2, book.getToc().size());
            assertEquals(0, book.getToc().get(0).getChapterIndex());
            assertEquals(1, book.getToc().get(1).getChapterIndex());

            // 正文：中文正确、含图片标签
            String html = book.getChapterHtml(0);
            assertTrue(html.contains("第一章 起"));
            assertTrue(html.contains("这是一段中文正文。EPUB2 的章节。"));
            assertTrue(html.contains("<img"));

            // 图片字节可取（PNG 魔数；两种传参都支持：相对 OPF 目录 / zip 根路径）
            byte[] pic = book.getResource("images/pic.png");
            assertNotNull(pic);
            assertEquals(0x89, pic[0] & 0xFF);
            assertEquals(0x50, pic[1] & 0xFF);
            assertEquals(0x4E, pic[2] & 0xFF);
            assertEquals(0x47, pic[3] & 0xFF);
            byte[] picByZipPath = book.getResource("OEBPS/images/pic.png");
            assertNotNull(picByZipPath);
            assertEquals(pic.length, picByZipPath.length);

            // 越界 / 关闭后状态
            assertThrows(IndexOutOfBoundsException.class, () -> book.getChapter(9));
            book.close();
            assertThrows(IllegalStateException.class, book::getChapterCount);
        }
    }

    // ---------- EPUB3 样例 ----------

    @Test
    public void epub3Structure() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB3.epub"))) {
            BookInfo info = book.getInfo();
            assertEquals("测试书·EPUB3", info.getTitle());
            assertEquals("测试作者", info.getAuthor());
            assertEquals("3.0", info.getEpubVersion());

            assertEquals(3, book.getChapterCount());
            assertEquals("第一章 开", book.getChapter(0).getTitle());
            assertEquals("第二章 承", book.getChapter(1).getTitle());
            assertEquals("第三章 合", book.getChapter(2).getTitle());

            // 目录 3 项，第二章有子项（锚点 #sec2 → chapterIndex=1, anchor=sec2）
            assertEquals(3, book.getToc().size());
            TocNode second = book.getToc().get(1);
            assertEquals(1, second.getChapterIndex());
            assertEquals(1, second.getChildren().size());
            TocNode child = second.getChildren().get(0);
            assertEquals("第二章·下", child.getTitle());
            assertEquals(1, child.getChapterIndex());
            assertEquals("sec2", child.getAnchor());

            // 第 2 章正文 + 图片
            String html = book.getChapterHtml(1);
            assertTrue(html.contains("第二章上半。"));
            assertTrue(html.contains("第二章下半（锚点）。"));
            assertTrue(html.contains("<img"));

            // 封面兜底：样例未声明 cover → 第一张图
            byte[] cover = info.getCover();
            assertNotNull(cover);
            assertEquals(0x89, cover[0] & 0xFF);
        }
    }

    // ---------- 标题兜底：无目录项、无 <title> → 第 N 章 ----------

    @Test
    public void chapterTitleFallback() throws Exception {
        String opf = "<?xml version=\"1.0\"?>"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title>兜底书</dc:title></metadata>"
                + "<manifest><item id=\"c1\" href=\"c1.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                + "<spine><itemref idref=\"c1\"/></spine></package>";
        File f = buildEpubWithOpf("fallback.epub", opf,
                "<?xml version=\"1.0\"?><html xmlns=\"http://www.w3.org/1999/xhtml\">"
                        + "<body><p>没有标题的章。</p></body></html>", "c1.xhtml");
        try (EpubBook book = EpubKit.open(f)) {
            assertEquals(1, book.getChapterCount());
            assertEquals("第一章", book.getChapter(0).getTitle());
            assertTrue(book.getToc().isEmpty());
            assertTrue(book.getChapterHtml(0).contains("没有标题的章。"));
        }
    }

    // ---------- 真实书（附加验收） ----------

    @Test
    public void realBookOpens() throws Exception {
        File f = sample("real-book.epub");
        if (!f.isFile()) {
            return; // 资源缺失时跳过（CI 离线环境容错）
        }
        try (EpubBook book = EpubKit.open(f)) {
            assertTrue("real book chapter count", book.getChapterCount() > 0);
            assertTrue(book.getChapterHtml(0).length() > 0);
        }
    }

    // ---------- 构造坏包的工具 ----------

    /** 造一个最小 EPUB；encryption 控制 encryption.xml，noContainer 去掉 container.xml。 */
    private static File buildEpub(String name, boolean encryption, boolean noContainer)
            throws IOException {
        String opf = "<?xml version=\"1.0\"?>"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title>t</dc:title></metadata>"
                + "<manifest><item id=\"c1\" href=\"ch.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                + "<spine><itemref idref=\"c1\"/></spine></package>";
        return buildEpubWithOpf(name, opf,
                "<?xml version=\"1.0\"?><html xmlns=\"http://www.w3.org/1999/xhtml\">"
                        + "<body><p>hello</p></body></html>",
                "ch.xhtml", encryption, noContainer);
    }

    private static File buildEpubWithOpf(String name, String opf, String chapter)
            throws IOException {
        return buildEpubWithOpf(name, opf, chapter, "ch.xhtml", false, false);
    }

    private static File buildEpubWithOpf(String name, String opf, String chapter,
                                         String chapterEntryName)
            throws IOException {
        return buildEpubWithOpf(name, opf, chapter, chapterEntryName, false, false);
    }

    private static File buildEpubWithOpf(String name, String opf, String chapter,
                                         String chapterEntryName,
                                         boolean encryption, boolean noContainer)
            throws IOException {
        File f = new File("build/test-zips/" + name);
        f.getParentFile().mkdirs();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(f))) {
            writeEntry(out, "mimetype", "application/epub+zip".getBytes(StandardCharsets.UTF_8));
            if (!noContainer) {
                writeEntry(out, "META-INF/container.xml",
                        ("<?xml version=\"1.0\"?>"
                                + "<container xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\""
                                + " version=\"1.0\"><rootfiles>"
                                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                                + "</rootfiles></container>")
                                .getBytes(StandardCharsets.UTF_8));
            }
            if (encryption) {
                writeEntry(out, "META-INF/encryption.xml",
                        ("<encryption xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                                + "<encrypt><algorithm>dummy</algorithm></encrypt></encryption>")
                                .getBytes(StandardCharsets.UTF_8));
            }
            writeEntry(out, "OEBPS/content.opf", opf.getBytes(StandardCharsets.UTF_8));
            writeEntry(out, "OEBPS/" + chapterEntryName, chapter.getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }

    private static void writeEntry(ZipOutputStream out, String name, byte[] data)
            throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(data);
        out.closeEntry();
    }
}
