package io.github.mcank845.epubkit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.text.Spanned;
import android.text.style.ImageSpan;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.io.File;
import java.util.List;
import java.util.StringJoiner;

/**
 * 渲染层 / 分页层单测（Robolectric：真实 android.text.Html / StaticLayout / Bitmap）。
 * 覆盖任务书验收表：正文中文正确、图片 ImageSpan、分页不丢不重、无空页。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@ConscryptMode(ConscryptMode.Mode.OFF) // 单测不需要 TLS；避免加载缺失的 aarch64 原生库
public class RenderingTests {

    private static File sample(String name) {
        File f = new File("src/test/resources/epub/" + name);
        assertTrue("missing sample: " + f.getAbsolutePath(), f.isFile());
        return f;
    }

    @Test
    public void chapterTextRendersChineseWithImageSpan() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB2.epub"))) {
            Spanned text = book.getChapterText(0);
            assertNotNull(text);
            assertTrue("章节标题", text.toString().contains("第一章 起"));
            assertTrue("中文正文", text.toString().contains("这是一段中文正文。EPUB2 的章节。"));
            assertTrue("段落换行", text.toString().contains("\n"));
            int images = countImages(text);
            assertTrue("第 1 章应有 1 张图（ImageSpan），实际 " + images, images >= 1);
        }
    }

    @Test
    public void secondChapterKeepsEntitiesAndText() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB2.epub"))) {
            Spanned text = book.getChapterText(1);
            assertTrue(text.toString().contains("第二章的正文。"));
            assertTrue(text.toString().contains("第二段（带 & 符号）。"));
        }
    }

    @Test
    public void missingImageDoesNotCrash() throws Exception {
        File f = MissingImageZips.missingImageEpub();
        try (EpubBook book = EpubKit.open(f)) {
            Spanned text = book.getChapterText(0);
            assertTrue("正文仍在", text.toString().contains("正文还在"));
            // 缺图不崩即可（Html 可能放占位 ImageSpan，不作硬性断言）
        }
    }

    @Test
    public void paginationTilesExactlyWithoutEmptyPages() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB2.epub"))) {
            Spanned text = book.getChapterText(0);
            PageParams params = new PageParams.Builder()
                    .widthPx(200)
                    .heightPx(96)
                    .fontSizePx(20f)
                    .build();
            List<Page> pages = book.paginate(text, params);

            assertTrue("应分出多页，实际 " + pages.size(), pages.size() > 1);
            StringJoiner joiner = new StringJoiner("");
            for (Page p : pages) {
                assertTrue("无空页: " + p, !p.isEmpty());
                joiner.add(p.extract(text));
            }
            assertEquals("所有页拼起来 == 原文本（不丢不重）", text.toString(), joiner.toString());
        }
    }

    @Test
    public void paginationHandlesHugeChapter() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB2.epub"))) {
            // 合成超大 Spanned（> BLOCK_CHARS=200k 字符，真实触发分块测量路径）
            StringBuilder sb = new StringBuilder(240_000);
            for (int i = 0; i < 9000; i++) {
                sb.append("这是第 ").append(i).append(" 段中文正文，用来验证大章分块分页。\n");
            }
            assertTrue("合成文本应超过分块阈值", sb.length() > 200_000);
            Spanned text = new android.text.SpannableStringBuilder(sb);
            PageParams params = new PageParams.Builder()
                    .widthPx(200)
                    .heightPx(120)
                    .fontSizePx(18f)
                    .build();

            long t0 = System.currentTimeMillis();
            List<Page> pages = book.paginate(text, params);
            long elapsed = System.currentTimeMillis() - t0;
            assertTrue("大章分页应在 15s 内完成，实际 " + elapsed + "ms", elapsed < 15_000);

            StringJoiner joiner = new StringJoiner("");
            for (Page p : pages) {
                assertTrue("无空页: " + p, !p.isEmpty());
                joiner.add(p.extract(text));
            }
            assertEquals("大章分页不丢不重", text.toString(), joiner.toString());
            assertTrue("大章应分多页，实际 " + pages.size(), pages.size() > 10);
        }
    }

    @Test
    public void paginationRejectsBadParams() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB2.epub"))) {
            Spanned text = book.getChapterText(0);
            // 1) Builder 层校验：非法参数直接 IllegalArgumentException
            try {
                new PageParams.Builder()
                        .widthPx(0)
                        .heightPx(100)
                        .fontSizePx(16f)
                        .build();
                fail("expected IllegalArgumentException");
            } catch (IllegalArgumentException expected) {
                // builder 校验
            }
            // 2) paginate 层校验：null params 收口成 EpubKitException
            try {
                book.paginate(text, null);
                fail("expected EpubKitException");
            } catch (EpubKitException e) {
                assertEquals(EpubKitException.Code.UNSUPPORTED.name(), e.code);
            }
        }
    }

    @Test
    public void coverFallbackToFirstImage() throws Exception {
        try (EpubBook book = EpubKit.open(sample("测试书-EPUB3.epub"))) {
            byte[] cover = book.getInfo().getCover();
            assertNotNull("样例未声明封面，应兜底取第一张图", cover);
            assertEquals(0x89, cover[0] & 0xFF);
            byte[] direct = book.getResource("images/pic.png");
            assertNotNull(direct);
            assertEquals(direct.length, cover.length);
        }
    }

    private static int countImages(Spanned text) {
        if (text == null) {
            return 0;
        }
        ImageSpan[] spans = text.getSpans(0, text.length(), ImageSpan.class);
        return spans == null ? 0 : spans.length;
    }

    /** 缺图 EPUB 的构造工具（img src 指向不存在资源）。 */
    static final class MissingImageZips {
        static File missingImageEpub() {
            File f = new File("build/test-zips/missing-image.epub");
            // 惰性构造一次（多测试共享）
            if (f.isFile()) {
                return f;
            }
            try {
                java.nio.file.Files.createDirectories(f.getParentFile().toPath());
                try (java.util.zip.ZipOutputStream out =
                             new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(f))) {
                    write(out, "mimetype", "application/epub+zip".getBytes());
                    write(out, "META-INF/container.xml",
                            ("<?xml version=\"1.0\"?>"
                                    + "<container xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\""
                                    + " version=\"1.0\"><rootfiles>"
                                    + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                                    + "</rootfiles></container>").getBytes());
                    write(out, "OEBPS/content.opf",
                            ("<?xml version=\"1.0\"?>"
                                    + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\">"
                                    + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                                    + "<dc:title>缺图书</dc:title></metadata>"
                                    + "<manifest><item id=\"c1\" href=\"c1.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                                    + "<spine><itemref idref=\"c1\"/></spine></package>").getBytes());
                    write(out, "OEBPS/c1.xhtml",
                            ("<?xml version=\"1.0\"?>"
                                    + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body>"
                                    + "<p>正文还在</p><p><img src=\"nope.png\" alt=\"x\"/></p>"
                                    + "</body></html>").getBytes());
                }
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            return f;
        }

        private static void write(java.util.zip.ZipOutputStream out, String name, byte[] data)
                throws java.io.IOException {
            out.putNextEntry(new java.util.zip.ZipEntry(name));
            out.write(data);
            out.closeEntry();
        }
    }
}
