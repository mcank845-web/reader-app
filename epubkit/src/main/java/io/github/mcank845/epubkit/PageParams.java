package io.github.mcank845.epubkit;

import android.graphics.Typeface;

/**
 * 分页参数：内容区宽高（px）+ 字号（px）+ 行距 + 字体。
 *
 * <p>宽高指「正文可用区域」，调用方自行减去页边距后传入。
 */
public final class PageParams {
    private final int widthPx;
    private final int heightPx;
    private final float fontSizePx;
    private final float lineSpacingMultiplier;
    private final float lineSpacingAddPx;
    private final Typeface typeface;

    private PageParams(Builder b) {
        this.widthPx = b.widthPx;
        this.heightPx = b.heightPx;
        this.fontSizePx = b.fontSizePx;
        this.lineSpacingMultiplier = b.lineSpacingMultiplier;
        this.lineSpacingAddPx = b.lineSpacingAddPx;
        this.typeface = b.typeface;
    }

    /** 内容区宽（px），必须 &gt; 0。 */
    public int getWidthPx() {
        return widthPx;
    }

    /** 内容区高（px），必须 &gt; 0。 */
    public int getHeightPx() {
        return heightPx;
    }

    /** 字号（px），必须 &gt; 0。 */
    public float getFontSizePx() {
        return fontSizePx;
    }

    /** 行距倍数（1.0 = 单倍行距）。 */
    public float getLineSpacingMultiplier() {
        return lineSpacingMultiplier;
    }

    /** 行距额外增加值（px）。 */
    public float getLineSpacingAddPx() {
        return lineSpacingAddPx;
    }

    /** 字体；null = 系统默认。 */
    public Typeface getTypeface() {
        return typeface;
    }

    @Override
    public String toString() {
        return "PageParams{w=" + widthPx + ", h=" + heightPx + ", font=" + fontSizePx
                + ", lineMult=" + lineSpacingMultiplier + ", lineAdd=" + lineSpacingAddPx + "}";
    }

    /** 分页参数建造者。 */
    public static final class Builder {
        private int widthPx;
        private int heightPx;
        private float fontSizePx = 16f;
        private float lineSpacingMultiplier = 1.0f;
        private float lineSpacingAddPx = 0f;
        private Typeface typeface;

        public Builder widthPx(int widthPx) {
            this.widthPx = widthPx;
            return this;
        }

        public Builder heightPx(int heightPx) {
            this.heightPx = heightPx;
            return this;
        }

        public Builder fontSizePx(float fontSizePx) {
            this.fontSizePx = fontSizePx;
            return this;
        }

        public Builder lineSpacingMultiplier(float lineSpacingMultiplier) {
            this.lineSpacingMultiplier = lineSpacingMultiplier;
            return this;
        }

        public Builder lineSpacingAddPx(float lineSpacingAddPx) {
            this.lineSpacingAddPx = lineSpacingAddPx;
            return this;
        }

        public Builder typeface(Typeface typeface) {
            this.typeface = typeface;
            return this;
        }

        public PageParams build() {
            if (widthPx <= 0 || heightPx <= 0 || fontSizePx <= 0) {
                throw new IllegalArgumentException(
                        "widthPx/heightPx/fontSizePx must be > 0 (got w=" + widthPx
                                + ", h=" + heightPx + ", font=" + fontSizePx + ")");
            }
            if (lineSpacingMultiplier < 0) {
                throw new IllegalArgumentException("lineSpacingMultiplier must be >= 0");
            }
            return new PageParams(this);
        }
    }
}
