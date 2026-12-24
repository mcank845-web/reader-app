package io.github.mcank845.epubkit;

import java.io.File;

/**
 * epubkit 入口：打开 EPUB，得到可查询/渲染/分页的 {@link EpubBook}。
 *
 * <pre>{@code
 * try (EpubBook book = EpubKit.open(new File(path))) {
 *     BookInfo info = book.getInfo();
 *     int chapters = book.getChapterCount();
 *     ChapterRef ch = book.getChapter(0);
 *     Spanned text = book.getChapterText(0);   // 后台线程
 *     List<Page> pages = book.paginate(text, params); // 后台线程
 * }
 * }</pre>
 *
 * <p><b>线程约定：</b>{@code open / getChapterText / paginate} 都是耗时方法，
 * 调用方必须在后台线程调用；{@code close()} 建议与打开在同一个线程（或至少
 * 在读取线程退出前）调用。
 */
public final class EpubKit {

    private EpubKit() {
    }

    /**
     * 打开 EPUB：解析结构（container.xml / OPF / spine / 目录），不读正文。
     *
     * @param epubFile EPUB 文件（调用方负责把 SAF Uri 复制到 cache 再传入；
     *                 模块只读不删）
     * @throws EpubKitException NOT_EPUB / CORRUPT / ENCRYPTED / IO
     */
    public static EpubBook open(File epubFile) throws EpubKitException {
        return EpubBook.open(epubFile);
    }
}
