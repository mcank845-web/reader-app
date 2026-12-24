package io.github.mcank845.reader;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.mcank845.reader.data.BookBookmarkRecord;
import io.github.mcank845.reader.data.BookNoteRecord;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.ui.InBookSearchDialog;
import io.github.mcank845.reader.util.NotesExportHelper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class Reader191Test {
    @Test
    public void bookmarkRecordTracksParagraphRange() {
        BookBookmarkRecord bm = new BookBookmarkRecord(
                1L, 2L, 3, "第三章 启程", 120, 168, "微风拂过湖面，船帆缓缓升起。", 1700000000000L);
        assertEquals(120, bm.offset);
        assertEquals(168, bm.endOffset);
        assertEquals("第三章 启程", bm.chapterTitle);
    }

    @Test
    public void notesExportFormatsMarkdownAndPlainText() {
        BookRecord book = new BookRecord(1L, "测试小说", "作者甲", "txt", "/tmp/a.txt",
                null, "", "abc", 1024L, 0, 0, "", 0L, 0L);
        List<BookNoteRecord> notes = Collections.singletonList(
                new BookNoteRecord(1L, 1L, 0, "第一章 初见", 10, 25, "星光落入深海。", "很美的意象", 1700000000000L, 1700000000000L));
        List<BookBookmarkRecord> bms = Collections.singletonList(
                new BookBookmarkRecord(2L, 1L, 2, "第三章 重逢", 300, 320, "久违的声音在风中响起。", 1700000000000L));

        String md = NotesExportHelper.formatMarkdown(book, notes, bms);
        assertTrue(md.contains("# 《测试小说》笔记与书签"));
        assertTrue(md.contains("### 第一章 初见"));
        assertTrue(md.contains("> 星光落入深海。"));
        assertTrue(md.contains("很美的意象"));
        assertTrue(md.contains("**第三章 重逢**"));

        String txt = NotesExportHelper.formatPlainText(book, notes, bms);
        assertTrue(txt.contains("[第一章 初见]"));
        assertTrue(txt.contains("摘录：星光落入深海。"));
        assertTrue(txt.contains("批注：很美的意象"));
        assertTrue(txt.contains("第三章 重逢"));
    }

    @Test
    public void inBookSearchFindsChapterHitsAcrossChapters() {
        List<String> chapters = Arrays.asList(
                "第一章\n天色微明，列车驶出站台。",
                "第二章\n雨后的站台格外安静，列车鸣笛远去。"
        );
        List<InBookSearchDialog.SearchHit> hits = InBookSearchDialog.performSearch(
                new InBookSearchDialog.SearchProvider() {
                    @Override public int getChapterCount() { return chapters.size(); }
                    @Override public String getChapterTitle(int ch) { return "第" + (ch + 1) + "章"; }
                    @Override public String getChapterPlainText(int ch) { return chapters.get(ch); }
                }, "列车", 50);
        assertEquals(2, hits.size());
        assertEquals(0, hits.get(0).chapterIndex);
        assertEquals(1, hits.get(1).chapterIndex);
    }
}
