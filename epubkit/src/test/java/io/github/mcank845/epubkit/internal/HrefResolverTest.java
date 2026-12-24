package io.github.mcank845.epubkit.internal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** href 归一化单测（纯 JVM）。 */
public class HrefResolverTest {

    @Test
    public void resolvesRelativeAgainstBaseDir() {
        assertEquals("OEBPS/ch1.xhtml", HrefResolver.resolve("OEBPS/", "ch1.xhtml"));
        assertEquals("OEBPS/ch1.xhtml", HrefResolver.resolve("OEBPS/", "./ch1.xhtml"));
        assertEquals("OEBPS/a/b.xhtml", HrefResolver.resolve("OEBPS/", "a/./b.xhtml"));
    }

    @Test
    public void stripsFragmentAndQuery() {
        assertEquals("OEBPS/ch1.xhtml", HrefResolver.resolve("OEBPS/", "ch1.xhtml#sec2"));
        assertEquals("OEBPS/ch1.xhtml", HrefResolver.resolve("OEBPS/", "ch1.xhtml?x=1"));
        assertEquals("sec2", HrefResolver.anchorOf("ch1.xhtml#sec2"));
        assertEquals("", HrefResolver.anchorOf("ch1.xhtml"));
    }

    @Test
    public void normalizesParentDirs() {
        assertEquals("OEBPS/a.xhtml", HrefResolver.resolve("OEBPS/sub/", "../a.xhtml"));
        assertEquals("OEBPS/a/b.xhtml", HrefResolver.resolve("OEBPS/", "OEBPS%2F../a/b.xhtml"));
        assertEquals("OEBPS/y.png", HrefResolver.resolve("OEBPS/", "x/../../OEBPS/y.png"));
    }

    @Test
    public void urlDecodesPercentButKeepsPlus() {
        assertEquals("OEBPS/ch x.html", HrefResolver.resolve("OEBPS/", "ch%20x%2Ehtml"));
        assertEquals("a+b.xhtml", HrefResolver.urlDecode("a+b.xhtml"));
        assertEquals("a b.xhtml", HrefResolver.urlDecode("a%20b.xhtml"));
        assertEquals("中", HrefResolver.urlDecode("%E4%B8%AD"));
    }

    @Test
    public void absolutePathIsZipRootRelative() {
        assertEquals("ch1.xhtml", HrefResolver.resolve("OEBPS/", "/ch1.xhtml"));
    }

    @Test
    public void zipEntrySanity() {
        assertTrue(HrefResolver.looksLikeZipEntry("OEBPS/ch1.xhtml"));
        assertFalse(HrefResolver.looksLikeZipEntry("/etc/passwd"));
        assertFalse(HrefResolver.looksLikeZipEntry("a\\b.png"));
        assertFalse(HrefResolver.looksLikeZipEntry(""));
    }
}
