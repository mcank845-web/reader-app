package io.github.mcank845.reader.util;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;

import io.github.mcank845.reader.data.BookRecord;

/**
 * Builds a merged TXT file from multiple TXT books in the given order. Every source book is
 * wrapped in a volume heading ("第 N 卷 书名") and keeps its own indexed chapters untouched.
 */
public final class TxtMergeBuilder {
    private TxtMergeBuilder() {
    }

    public static void build(List<BookRecord> orderedBooks, File output) throws Exception {
        if (orderedBooks == null || orderedBooks.isEmpty()) {
            throw new IllegalArgumentException("没有可合并的书籍");
        }
        if (output == null) throw new IllegalArgumentException("输出文件无效");
        File parent = output.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IllegalStateException("无法创建临时目录");
        }
        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(output), StandardCharsets.UTF_8), 64 * 1024)) {
            for (int i = 0; i < orderedBooks.size(); i++) {
                BookRecord book = orderedBooks.get(i);
                if (book == null) throw new IllegalArgumentException("书籍数据无效");
                File source = new File(book.filePath);
                if (!source.exists() || !source.isFile()) {
                    throw new IllegalStateException("《" + book.title + "》的文件不存在");
                }
                if (i > 0) {
                    writer.write("\n\n");
                }
                writer.write(MergePlan.volumeHeading(i + 1, book.title));
                writer.write("\n\n");
                TxtEngine.Index idx = TxtEngine.indexFile(source,
                        book.txtSplitRule == null ? "" : book.txtSplitRule);
                for (int c = 0; c < idx.chapters.size(); c++) {
                    String text = TxtEngine.readChapter(idx, c);
                    if (text == null) continue;
                    writer.write(text);
                    if (text.length() > 0 && text.charAt(text.length() - 1) != '\n') {
                        writer.write("\n");
                    }
                    if (c + 1 < idx.chapters.size()) {
                        writer.write("\n");
                    }
                }
            }
            writer.flush();
        }
    }
}