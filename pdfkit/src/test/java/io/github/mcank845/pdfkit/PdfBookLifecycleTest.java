package io.github.mcank845.pdfkit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

import org.junit.Test;

/**
 * {@link PdfBook} 的生命周期单测（纯 JVM）：renderer 传 null，
 * 只测不碰渲染器的方法 —— 页码校验 / close 幂等 / closed 后行为。
 * 渲染路径只能真机验收（见任务书第 5 节）。
 */
public class PdfBookLifecycleTest {

    private static PdfBook newBook(int pageCount) {
        // renderer / pfd 传 null：以下测试路径不会触达它们
        return new PdfBook(null, null, pageCount);
    }

    @Test
    public void pageCountExposed() {
        assertEquals(3, newBook(3).getPageCount());
        assertEquals(1, newBook(1).getPageCount());
        assertEquals(0, newBook(0).getPageCount());
    }

    @Test
    public void closeIsIdempotent() {
        PdfBook book = newBook(3);
        book.close();
        book.close();
        book.close();
        // 连调多次不崩、不重复关
    }

    @Test
    public void methodsAfterCloseThrowIllegalState() throws Exception {
        PdfBook book = newBook(3);
        book.close();

        try {
            book.getPageCount();
            fail("expected IllegalStateException");
        } catch (IllegalStateException expected) {
            // ok：README 写明 closed 后行为
        }
        try {
            book.getPageSize(0);
            fail("expected IllegalStateException");
        } catch (IllegalStateException expected) {
            // ok
        }
        try {
            book.renderPage(0, 100, 100);
            fail("expected IllegalStateException");
        } catch (IllegalStateException expected) {
            // ok
        }
    }

    @Test
    public void outOfRangePageIndexIsBadIndex() throws Exception {
        PdfBook book = newBook(3);

        try {
            book.getPageSize(99);
            fail("expected PdfKitException");
        } catch (PdfKitException e) {
            assertEquals(PdfKitException.BAD_INDEX, e.code);
        }
        try {
            book.getPageSize(-1);
            fail("expected PdfKitException");
        } catch (PdfKitException e) {
            assertEquals(PdfKitException.BAD_INDEX, e.code);
        }
        try {
            book.renderPage(99, 100, 100);
            fail("expected PdfKitException");
        } catch (PdfKitException e) {
            assertEquals(PdfKitException.BAD_INDEX, e.code);
        }
        try {
            book.renderPage(-1, 100, 100);
            fail("expected PdfKitException");
        } catch (PdfKitException e) {
            assertEquals(PdfKitException.BAD_INDEX, e.code);
        }
    }

    @Test
    public void outOfRangeCheckHappensBeforeRendererUse() throws Exception {
        // renderer 为 null 时越界仍抛 BAD_INDEX（而不是 NPE），
        // 证明校验在触碰渲染器之前完成
        PdfBook book = newBook(3);
        try {
            book.getPageSize(3);
            fail("expected PdfKitException");
        } catch (PdfKitException e) {
            assertEquals(PdfKitException.BAD_INDEX, e.code);
        }
    }

    @Test
    public void zeroPageCountRejectsEveryIndex() throws Exception {
        PdfBook book = newBook(0);
        try {
            book.getPageSize(0);
            fail("expected PdfKitException");
        } catch (PdfKitException e) {
            assertEquals(PdfKitException.BAD_INDEX, e.code);
        }
    }

    @Test
    public void exceptionCarriesCause() {
        Throwable cause = new RuntimeException("boom");
        PdfKitException e = new PdfKitException(PdfKitException.IO, "msg", cause);
        assertSame(cause, e.getCause());
        assertEquals(PdfKitException.IO, e.code);
    }
}
