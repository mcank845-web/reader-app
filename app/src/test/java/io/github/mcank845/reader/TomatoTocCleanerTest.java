package io.github.mcank845.reader;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import io.github.mcank845.reader.util.TomatoTocCleaner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TomatoTocCleanerTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void stripsTomatoInlineTocPageAndKeepsBodyChapters() throws Exception {
        File src = tmp.newFile("tomato_src.epub");
        File dst = tmp.newFile("tomato_cleaned.epub");

        String opf = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\">\n"
                + "  <metadata><dc:title xmlns:dc=\"http://purl.org/dc/elements/1.1/\">测试番茄书</dc:title></metadata>\n"
                + "  <manifest>\n"
                + "    <item id=\"cover\" href=\"Text/cover.xhtml\" media-type=\"application/xhtml+xml\"/>\n"
                + "    <item id=\"tocpage\" href=\"Text/toc.xhtml\" media-type=\"application/xhtml+xml\"/>\n"
                + "    <item id=\"ch1\" href=\"Text/ch1.xhtml\" media-type=\"application/xhtml+xml\"/>\n"
                + "    <item id=\"ch2\" href=\"Text/ch2.xhtml\" media-type=\"application/xhtml+xml\"/>\n"
                + "    <item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n"
                + "  </manifest>\n"
                + "  <spine toc=\"ncx\">\n"
                + "    <itemref idref=\"cover\"/>\n"
                + "    <itemref idref=\"tocpage\"/>\n"
                + "    <itemref idref=\"ch1\"/>\n"
                + "    <itemref idref=\"ch2\"/>\n"
                + "  </spine>\n"
                + "</package>\n";

        String tocHtml = "<html><head><title>目录</title></head><body>"
                + "<h1>目录</h1>"
                + "<p>点击章节标题可跳转到对应正文位置。</p>"
                + "<h2>第一卷：默认</h2>"
                + "<p><a href=\"ch1.xhtml\">第1章 开学第一天</a></p>"
                + "<p><a href=\"ch2.xhtml\">第2章 第二天故事</a></p>"
                + "</body></html>";

        writeEpub(src, opf, false, new String[][]{
                {"OEBPS/Text/cover.xhtml", "<html><body><h1>测试番茄书</h1><p>简介正文</p></body></html>"},
                {"OEBPS/Text/toc.xhtml", tocHtml},
                {"OEBPS/Text/ch1.xhtml", "<html><body><h1>第1章 开学第一天</h1><p>这里是真正的第一章正文内容。</p></body></html>"},
                {"OEBPS/Text/ch2.xhtml", "<html><body><h1>第2章 第二天故事</h1><p>这里是第二章正文。</p></body></html>"},
                {"OEBPS/toc.ncx", "<ncx/>"},
        });

        int removed = TomatoTocCleaner.stripInlineTocFromEpub(src, dst);
        assertEquals(1, removed);

        try (ZipFile zf = new ZipFile(dst)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            assertTrue(en.hasMoreElements());
            ZipEntry first = en.nextElement();
            assertEquals("mimetype", first.getName());
            assertEquals(ZipEntry.STORED, first.getMethod());

            String cleanedOpf = readEntry(zf, "OEBPS/content.opf");
            assertFalse(cleanedOpf.contains("idref=\"tocpage\""));
            assertTrue(cleanedOpf.contains("idref=\"cover\""));
            assertTrue(cleanedOpf.contains("idref=\"ch1\""));
            assertTrue(cleanedOpf.contains("idref=\"ch2\""));
            // Manifest entry preserved so NCX/nav remain valid.
            assertTrue(cleanedOpf.contains("id=\"tocpage\""));
            assertTrue(readEntry(zf, "OEBPS/Text/ch1.xhtml").contains("真正的第一章正文内容"));
        }
    }

    @Test
    public void stripsEpub3NavDocumentInSpine() throws Exception {
        File src = tmp.newFile("epub3_nav.epub");
        File dst = tmp.newFile("epub3_clean.epub");

        String opf = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\">\n"
                + "  <metadata/>\n"
                + "  <manifest>\n"
                + "    <item id=\"nav\" href=\"nav.xhtml\" properties=\"nav\" media-type=\"application/xhtml+xml\"/>\n"
                + "    <item id=\"ch1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/>\n"
                + "  </manifest>\n"
                + "  <spine>\n"
                + "    <itemref idref=\"nav\"/>\n"
                + "    <itemref idref=\"ch1\"/>\n"
                + "  </spine>\n"
                + "</package>\n";

        writeEpub(src, opf, false, new String[][]{
                {"OEBPS/nav.xhtml", "<html><body><nav><ol><li><a href=\"ch1.xhtml\">第一章</a></li></ol></nav></body></html>"},
                {"OEBPS/ch1.xhtml", "<html><body><h1>第一章</h1><p>正文内容很长很完整。</p></body></html>"},
        });

        assertEquals(1, TomatoTocCleaner.stripInlineTocFromEpub(src, dst));
        try (ZipFile zf = new ZipFile(dst)) {
            String cleanedOpf = readEntry(zf, "OEBPS/content.opf");
            assertFalse(cleanedOpf.contains("idref=\"nav\""));
            assertTrue(cleanedOpf.contains("idref=\"ch1\""));
        }
    }

    @Test
    public void keepsRealChapterTitledDirectoryAndCleanBooks() throws Exception {
        File src = tmp.newFile("real_ch.epub");
        File dst = tmp.newFile("real_ch_out.epub");

        String opf = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\">\n"
                + "  <metadata/>\n"
                + "  <manifest>\n"
                + "    <item id=\"ch1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/>\n"
                + "    <item id=\"ch2\" href=\"ch2.xhtml\" media-type=\"application/xhtml+xml\"/>\n"
                + "  </manifest>\n"
                + "  <spine>\n"
                + "    <itemref idref=\"ch1\"/>\n"
                + "    <itemref idref=\"ch2\"/>\n"
                + "  </spine>\n"
                + "</package>\n";

        writeEpub(src, opf, false, new String[][]{
                {"OEBPS/ch1.xhtml", "<html><body><h1>目录</h1><p>他翻开桌上那本泛黄的旧目录，上面记录着二十年前失踪的船员名单，故事就这样开始了。</p></body></html>"},
                {"OEBPS/ch2.xhtml", "<html><body><h1>第二章</h1><p>继续的正文内容。</p></body></html>"},
        });

        assertEquals(0, TomatoTocCleaner.stripInlineTocFromEpub(src, dst));
    }

    @Test
    public void skipsEncryptedEpub() throws Exception {
        File src = tmp.newFile("enc.epub");
        File dst = tmp.newFile("enc_out.epub");

        String opf = "<package><manifest><item id=\"nav\" href=\"nav.xhtml\" properties=\"nav\"/>"
                + "<item id=\"ch1\" href=\"ch1.xhtml\"/></manifest>"
                + "<spine><itemref idref=\"nav\"/><itemref idref=\"ch1\"/></spine></package>";
        writeEpub(src, opf, true, new String[][]{
                {"OEBPS/nav.xhtml", "<html><body><a href=\"ch1.xhtml\">ch1</a></body></html>"},
                {"OEBPS/ch1.xhtml", "<html><body>secret</body></html>"},
        });

        assertEquals(0, TomatoTocCleaner.stripInlineTocFromEpub(src, dst));
    }

    private static void writeEpub(File out, String opf, boolean encrypted, String[][] entries) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) {
            byte[] mime = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
            ZipEntry me = new ZipEntry("mimetype");
            me.setMethod(ZipEntry.STORED);
            me.setSize(mime.length);
            me.setCompressedSize(mime.length);
            CRC32 crc = new CRC32();
            crc.update(mime);
            me.setCrc(crc.getValue());
            zos.putNextEntry(me);
            zos.write(mime);
            zos.closeEntry();

            writeEntry(zos, "META-INF/container.xml",
                    "<?xml version=\"1.0\"?><container><rootfiles>"
                            + "<rootfile full-path=\"OEBPS/content.opf\"/>"
                            + "</rootfiles></container>");
            if (encrypted) {
                writeEntry(zos, "META-INF/encryption.xml", "<encryption/>");
            }
            writeEntry(zos, "OEBPS/content.opf", opf);
            for (String[] pair : entries) {
                writeEntry(zos, pair[0], pair[1]);
            }
        }
    }

    private static void writeEntry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static String readEntry(ZipFile zf, String name) throws IOException {
        ZipEntry e = zf.getEntry(name);
        try (InputStream in = zf.getInputStream(e)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
