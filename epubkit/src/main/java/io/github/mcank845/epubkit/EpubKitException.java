package io.github.mcank845.epubkit;

/**
 * epubkit 统一异常。
 *
 * <p>调用方通过 {@link #getErrorCode()} 直接判断错误类别，
 * 错误码取值见 {@link Code}。epubkit 保证：解析失败抛本异常，绝不崩溃。
 */
public class EpubKitException extends Exception {

    private static final long serialVersionUID = 1L;

    /** 错误码（字符串常量，便于 switch / 比较）。 */
    public final String code;

    public EpubKitException(String code, String message) {
        super(message);
        this.code = code;
    }

    public EpubKitException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    /** 错误码枚举。 */
    public enum Code {
        /** 不是 zip / 不是 EPUB 容器（坏包）。 */
        NOT_EPUB,
        /** zip 正常但 EPUB 结构损坏（缺 container.xml / OPF / spine 等）。 */
        CORRUPT,
        /** 存在 META-INF/encryption.xml（加密 EPUB，不做解密）。 */
        ENCRYPTED,
        /** 文件读写 IO 错误。 */
        IO,
        /** 格式合法但暂不支持（如未来更高版本）。 */
        UNSUPPORTED;

        /** 反查工具：code 字符串 → 枚举（解析旧日志用）。 */
        public static Code fromString(String value) {
            if (value == null) {
                return null;
            }
            for (Code c : values()) {
                if (c.name().equals(value)) {
                    return c;
                }
            }
            return null;
        }
    }

    /** 错误码枚举形式。 */
    public Code getErrorCode() {
        Code c = Code.fromString(code);
        return c != null ? c : Code.CORRUPT;
    }

    @Override
    public String toString() {
        return "EpubKitException{" + code + ": " + getMessage() + "}";
    }
}
