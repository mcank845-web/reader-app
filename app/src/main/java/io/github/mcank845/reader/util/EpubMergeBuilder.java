package io.github.mcank845.reader.util;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import io.github.mcank845.epubkit.ChapterRef;
import io.github.mcank845.epubkit.EpubBook;
import io.github.mcank845.epubkit.EpubKit;
import io.github.mcank845.reader.data.BookRecord;

/**
 * Writes a minimal EPUB3 package from multiple source EPUBs. Each source book becomes a volume
 * title page whose nested TOC children are that book's original chapters in reading order.
 */
public final class EpubMergeBuilder {
    private EpubMergeBuilder() {
    }

    private static final class ChapterData {
        final String id;
        final String file;
        final String title;
        final String text;

        ChapterData(String id, String file, String title, String text) {
            this.id = id;
            this.file = file;
            this.title = title;
            this.text = text;
        }
    }

    private static final class VolumeData {
        final String id;
        final String file;
        final String title;
        final String heading;
        final List<ChapterData> chapters = new ArrayList<>();

        VolumeData(String id, String file, String title, String heading) {
            this.id = id;
            this.file = file;
            this.title = title;
            this.heading = heading;
        }
    }

    public static void build(List<BookRecord> orderedBooks, File output, String bookTitle, String author) throws Exception {
        if (orderedBooks == null || orderedBooks.isEmpty()) {
            throw new IllegalArgumentException("没有可合并的书籍");
        }
        if (output == null) throw new IllegalArgumentException("输出文件无效");
        String title = (bookTitle == null || bookTitle.trim().isEmpty()) ? "未命名合集" : bookTitle.trim();
        String authorName = author == null ? "" : author.trim();

        List<VolumeData> volumes = new ArrayList<>();
        int order = 0;
        for (int i = 0; i < orderedBooks.size(); i++) {
            BookRecord record = orderedBooks.get(i);
            File source = new File(record.filePath);
            if (!source.exists() || !source.isFile()) {
                throw new IllegalStateException("《" + record.title + "》的文件不存在");
            }
            int vIndex = i + 1;
            String volId = "vol" + vIndex;
            String volFile = volId + ".xhtml";
            String volHeading = MergePlan.volumeHeading(vIndex, record.title);
            VolumeData vol = new VolumeData(volId, volFile, record.title, volHeading);
            try (EpubBook epub = EpubKit.open(source)) {
                int count = epub.getChapterCount();
                for (int c = 0; c < count; c++) {
                    ChapterRef ref = epub.getChapter(c);
                    String chTitle = ref == null || ref.getTitle() == null ? "" : ref.getTitle().trim();
                    if (chTitle.isEmpty()) chTitle = "第 " + (c + 1) + " 章";
                    android.text.Spanned spanned = epub.getChapterText(c);
                    String text = spanned == null ? "" : spanned.toString();
                    String chId = "c" + vIndex + "_" + (c + 1);
                    vol.chapters.add(new ChapterData(chId, "chap" + vIndex + "_" + (c + 1) + ".xhtml", chTitle, text));
                }
            }
            if (vol.chapters.isEmpty()) {
                String fallbackTitle = "正文";
                vol.chapters.add(new ChapterData("c" + vIndex + "_1", "chap" + vIndex + "_1.xhtml",
                        fallbackTitle, "（原书没有可提取的章节正文）"));
            }
            volumes.add(vol);
        }
        if (volumes.isEmpty()) throw new IllegalStateException("没有可合并的章节");

        File parent = output.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IllegalStateException("无法创建临时目录");
        }
        String bookUuid = UUID.nameUUIDFromBytes((title + "|" + volumes.size() + "|" + totalChapters(volumes))
                .getBytes(StandardCharsets.UTF_8)).toString();
        String modified = isoModified();

        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(output), StandardCharsets.UTF_8)) {
            byte[] mime = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
            ZipEntry mimeEntry = new ZipEntry("mimetype");
            mimeEntry.setMethod(ZipEntry.STORED);
            mimeEntry.setSize(mime.length);
            mimeEntry.setCompressedSize(mime.length);
            CRC32 crc = new CRC32();
            crc.update(mime);
            mimeEntry.setCrc(crc.getValue());
            mimeEntry.setTime(0L);
            zip.putNextEntry(mimeEntry);
            zip.write(mime);
            zip.closeEntry();

            putText(zip, "META-INF/container.xml", containerXml());
            putText(zip, "OEBPS/content.opf", buildOpf(title, authorName, bookUuid, modified, volumes));
            putText(zip, "OEBPS/nav.xhtml", buildNav(title, volumes));
            putText(zip, "OEBPS/toc.ncx", buildNcx(title, bookUuid, volumes));

            for (VolumeData vol : volumes) {
                putText(zip, "OEBPS/" + vol.file, buildVolumePage(vol));
                for (ChapterData ch : vol.chapters) {
                    putText(zip, "OEBPS/" + ch.file, buildChapterPage(ch));
                }
            }
        }
    }

    private static int totalChapters(List<VolumeData> volumes) {
        int n = 0;
        for (VolumeData v : volumes) n += v.chapters.size();
        return n;
    }

    private static void putText(ZipOutputStream zip, String name, String content) throws Exception {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0L);
        entry.setMethod(ZipEntry.DEFLATED);
        zip.putNextEntry(entry);
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String isoModified() {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date());
    }

    private static String containerXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">\n"
                + "  <rootfiles>\n"
                + "    <rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>\n"
                + "  </rootfiles>\n"
                + "</container>\n";
    }

    private static String buildOpf(String title, String author, String uuid, String modified,
                                   List<VolumeData> volumes) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<package xmlns=\"http://www.idpf.org/2007/opf\" unique-identifier=\"bookid\" version=\"3.0\">\n");
        sb.append("  <metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n");
        sb.append("    <dc:identifier id=\"bookid\">urn:uuid:").append(escapeXml(uuid)).append("</dc:identifier>\n");
        sb.append("    <dc:title>").append(escapeXml(title)).append("</dc:title>\n");
        sb.append("    <dc:language>zh-CN</dc:language>\n");
        if (!author.isEmpty()) {
            sb.append("    <dc:creator>").append(escapeXml(author)).append("</dc:creator>\n");
        }
        sb.append("    <meta property=\"dcterms:modified\">").append(escapeXml(modified)).append("</meta>\n");
        sb.append("  </metadata>\n");
        sb.append("  <manifest>\n");
        sb.append("    <item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n");
        sb.append("    <item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n");
        for (VolumeData vol : volumes) {
            sb.append("    <item id=\"").append(vol.id).append("\" href=\"").append(vol.file)
                    .append("\" media-type=\"application/xhtml+xml\"/>\n");
            for (ChapterData ch : vol.chapters) {
                sb.append("    <item id=\"").append(ch.id).append("\" href=\"").append(ch.file)
                        .append("\" media-type=\"application/xhtml+xml\"/>\n");
            }
        }
        sb.append("  </manifest>\n");
        sb.append("  <spine toc=\"ncx\">\n");
        for (VolumeData vol : volumes) {
            sb.append("    <itemref idref=\"").append(vol.id).append("\"/>\n");
            for (ChapterData ch : vol.chapters) {
                sb.append("    <itemref idref=\"").append(ch.id).append("\"/>\n");
            }
        }
        sb.append("  </spine>\n");
        sb.append("</package>\n");
        return sb.toString();
    }

    private static String buildNav(String title, List<VolumeData> volumes) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<!DOCTYPE html>\n");
        sb.append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" xml:lang=\"zh-CN\">\n");
        sb.append("<head><meta charset=\"utf-8\"/><title>").append(escapeXml(title)).append("</title></head>\n");
        sb.append("<body>\n");
        sb.append("<nav epub:type=\"toc\" id=\"toc\">\n");
        sb.append("<h1>目录</h1>\n<ol>\n");
        for (VolumeData vol : volumes) {
            sb.append("<li><a href=\"").append(vol.file).append("\">").append(escapeXml(vol.heading)).append("</a>\n<ol>\n");
            for (ChapterData ch : vol.chapters) {
                sb.append("<li><a href=\"").append(ch.file).append("\">").append(escapeXml(ch.title)).append("</a></li>\n");
            }
            sb.append("</ol>\n</li>\n");
        }
        sb.append("</ol>\n</nav>\n</body>\n</html>\n");
        return sb.toString();
    }

    private static String buildNcx(String title, String uuid, List<VolumeData> volumes) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n");
        sb.append("  <head>\n");
        sb.append("    <meta name=\"dtb:uid\" content=\"urn:uuid:").append(escapeXml(uuid)).append("\"/>\n");
        sb.append("    <meta name=\"dtb:depth\" content=\"2\"/>\n");
        sb.append("    <meta name=\"dtb:totalPageCount\" content=\"0\"/>\n");
        sb.append("    <meta name=\"dtb:maxPageNumber\" content=\"0\"/>\n");
        sb.append("  </head>\n");
        sb.append("  <docTitle><text>").append(escapeXml(title)).append("</text></docTitle>\n");
        sb.append("  <navMap>\n");
        int play = 1;
        for (VolumeData vol : volumes) {
            sb.append("    <navPoint id=\"np_").append(vol.id).append("\" playOrder=\"").append(play++).append("\">\n");
            sb.append("      <navLabel><text>").append(escapeXml(vol.heading)).append("</text></navLabel>\n");
            sb.append("      <content src=\"").append(vol.file).append("\"/>\n");
            for (ChapterData ch : vol.chapters) {
                sb.append("      <navPoint id=\"np_").append(ch.id).append("\" playOrder=\"").append(play++).append("\">\n");
                sb.append("        <navLabel><text>").append(escapeXml(ch.title)).append("</text></navLabel>\n");
                sb.append("        <content src=\"").append(ch.file).append("\"/>\n");
                sb.append("      </navPoint>\n");
            }
            sb.append("    </navPoint>\n");
        }
        sb.append("  </navMap>\n</ncx>\n");
        return sb.toString();
    }

    private static String xhtmlHead(String title) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<!DOCTYPE html>\n"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"zh-CN\">\n"
                + "<head><meta charset=\"utf-8\"/><title>" + escapeXml(title) + "</title></head>\n<body>\n";
    }

    private static String buildVolumePage(VolumeData vol) {
        StringBuilder sb = new StringBuilder();
        sb.append(xhtmlHead(vol.heading));
        sb.append("<h1>").append(escapeXml(vol.heading)).append("</h1>\n");
        sb.append("</body>\n</html>\n");
        return sb.toString();
    }

    private static String buildChapterPage(ChapterData ch) {
        StringBuilder sb = new StringBuilder();
        sb.append(xhtmlHead(ch.title));
        sb.append("<h2>").append(escapeXml(ch.title)).append("</h2>\n");
        String[] lines = ch.text == null ? new String[0] : ch.text.split("\\r?\\n");
        boolean wroteAny = false;
        for (String raw : lines) {
            String line = raw == null ? "" : raw.trim();
            if (line.isEmpty()) continue;
            sb.append("<p>").append(escapeXml(line)).append("</p>\n");
            wroteAny = true;
        }
        if (!wroteAny) {
            sb.append("<p>（本章无正文）</p>\n");
        }
        sb.append("</body>\n</html>\n");
        return sb.toString();
    }

    public static String escapeXml(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&apos;"); break;
                default:
                    if (c == '\t' || c == '\n' || c == '\r' || c >= 0x20) {
                        sb.append(c);
                    }
                    break;
            }
        }
        return sb.toString();
    }
}