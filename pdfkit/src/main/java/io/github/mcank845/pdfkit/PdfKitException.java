package io.github.mcank845.pdfkit;

/**
 * pdfkit 统一异常。所有失败都收口到这一个异常，通过 {@link #code} 区分原因。
 *
 * <p>code 取值：
 * <ul>
 *   <li>{@link #NOT_PDF} —— 文件不是 PDF（头部 magic 不对，或渲染器拒绝）</li>
 *   <li>{@link #CORRUPT} —— 是 PDF 但结构损坏（渲染器解析失败）</li>
 *   <li>{@link #ENCRYPTED} —— PDF 加密，本模块不解密</li>
 *   <li>{@link #IO} —— 文件读不了 / 打不开</li>
 *   <li>{@link #BAD_INDEX} —— 页码越界（负数或超出页数）</li>
 * </ul>
 *
 * <p>消息里只带文件名（不带完整路径、不带正文），日志可放心打。
 */
public class PdfKitException extends Exception {

    private static final long serialVersionUID = 1L;

    /** 文件不是 PDF。 */
    public static final String NOT_PDF = "NOT_PDF";
    /** PDF 结构损坏。 */
    public static final String CORRUPT = "CORRUPT";
    /** PDF 加密（本模块不尝试解密）。 */
    public static final String ENCRYPTED = "ENCRYPTED";
    /** 文件级 I/O 失败。 */
    public static final String IO = "IO";
    /** 页码越界。 */
    public static final String BAD_INDEX = "BAD_INDEX";

    /** 错误码，取值见类注释。 */
    public final String code;

    public PdfKitException(String code, String message) {
        super(message);
        this.code = code;
    }

    public PdfKitException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }
}
