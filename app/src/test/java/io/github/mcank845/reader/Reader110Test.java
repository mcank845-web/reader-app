package io.github.mcank845.reader;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import io.github.mcank845.reader.ui.BookshelfActivity;

import static org.junit.Assert.assertEquals;

public class Reader110Test {
    @Test
    public void aggregatesMultipleImportFailureReasons() {
        Map<String, Integer> one = new LinkedHashMap<>();
        one.put("不支持打开已加密的 EPUB", 1);
        assertEquals("不支持打开已加密的 EPUB", BookshelfActivity.formatImportFailureSummary(one));

        Map<String, Integer> two = new LinkedHashMap<>();
        two.put("不支持打开已加密的 EPUB", 1);
        two.put("不支持打开已加密的 PDF", 1);
        assertEquals("不支持打开已加密的 EPUB、不支持打开已加密的 PDF",
                BookshelfActivity.formatImportFailureSummary(two));

        Map<String, Integer> dup = new LinkedHashMap<>();
        dup.put("不支持打开已加密的 EPUB", 2);
        assertEquals("不支持打开已加密的 EPUB ×2", BookshelfActivity.formatImportFailureSummary(dup));

        Map<String, Integer> many = new LinkedHashMap<>();
        many.put("原因1", 1);
        many.put("原因2", 1);
        many.put("原因3", 1);
        many.put("原因4", 1);
        assertEquals("原因1、原因2、原因3 等", BookshelfActivity.formatImportFailureSummary(many));
    }
}
