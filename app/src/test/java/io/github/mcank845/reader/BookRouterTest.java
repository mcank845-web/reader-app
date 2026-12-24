package io.github.mcank845.reader;

import org.junit.Test;

import io.github.mcank845.reader.util.BookRouter;
import io.github.mcank845.reader.util.EpubChapterRenderer;

import static org.junit.Assert.assertEquals;

public class BookRouterTest {
    @Test
    public void normalizeFormatByExplicitFieldAndExtension() {
        assertEquals("txt", BookRouter.normalizeFormat("txt", "a.bin"));
        assertEquals("epub", BookRouter.normalizeFormat("EPUB", "a.txt"));
        assertEquals("pdf", BookRouter.normalizeFormat(" pdf ", "a.txt"));
        assertEquals("epub", BookRouter.normalizeFormat("", "/data/cache/book.EPUB"));
        assertEquals("pdf", BookRouter.normalizeFormat(null, "doc.pdf"));
        assertEquals("txt", BookRouter.normalizeFormat("", "novel.txt"));
        assertEquals("", BookRouter.normalizeFormat("", "unknown.mobi"));
    }

    @Test
    public void resolveHrefHandlesRelativeAndParentAndEncoding() {
        assertEquals("OEBPS/images/pic.png",
                EpubChapterRenderer.resolveHref("OEBPS/text/", "../images/pic.png"));
        assertEquals("OEBPS/images/my pic.png",
                EpubChapterRenderer.resolveHref("OEBPS/", "images/my%20pic.png#frag?v=1"));
        assertEquals("images/a+b.png",
                EpubChapterRenderer.resolveHref("", "images/a+b.png"));
        assertEquals("root.png",
                EpubChapterRenderer.resolveHref("a/b/", "../../../../root.png"));
    }
}
