package io.github.mcank845.reader;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import io.github.mcank845.reader.util.TxtEngine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TxtEngineTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void parsesUtf8ChaptersCorrectly() throws Exception {
        File f = tmp.newFile("utf8.txt");
        String content = "测试小说·第一卷\n\n第一章 开始\n\n这是正文第一段。\n\n第二章 继续\n\n第二章内容。\n";
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        }

        TxtEngine.Index idx = TxtEngine.indexFile(f);
        assertEquals(StandardCharsets.UTF_8, idx.charset);
        assertEquals(3, idx.chapters.size()); // 开头 + 第一章 + 第二章
        assertEquals("第一章 开始", idx.chapters.get(1).title);
        assertEquals("第二章 继续", idx.chapters.get(2).title);
        String ch2 = TxtEngine.readChapter(idx, 2);
        assertTrue(ch2.contains("第二章内容。"));
    }

    @Test
    public void detectsGbkAndSplitsChapterlessText() throws Exception {
        File f = tmp.newFile("gbk.txt");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 2000; i++) {
            sb.append("这是一段没有章节标题的中文测试正文。\n");
        }
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(sb.toString().getBytes(Charset.forName("GBK")));
        }

        TxtEngine.Index idx = TxtEngine.indexFile(f);
        assertEquals("GB18030", idx.charset.name());
        assertTrue(idx.chapters.size() >= 2);
        String first = TxtEngine.readChapter(idx, 0);
        assertTrue(first.contains("没有章节标题"));
    }
}
