package io.github.mcank845.epubkit.internal;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.text.Html;
import android.text.Spanned;
import android.text.style.ImageSpan;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;

import java.util.ArrayList;
import java.util.List;

/**
 * XHTML → {@link Spanned} 渲染器。
 *
 * <ul>
 *   <li>主路径：{@code Html.fromHtml}（FROM_HTML_MODE_COMPACT）+ 自定义
 *       {@code ImageGetter}，图片按「章节文档所在目录」解析 → zip 字节 →
 *       降采样 {@link Bitmap} → {@link ImageSpan}；任何一步失败都跳过该图，
 *       不崩。</li>
 *   <li>兜底：{@code Html.fromHtml} 自身抛异常时（如极端畸形 XHTML），
 *       用 jsoup 抽取段落文本生成 {@link Spanned}——保证「不能崩」。</li>
 * </ul>
 *
 * <p>CSS 忽略（任务书允许），但 CSS 语法错误/怪异文件不会到达本类（图片字节
 * 按 manifest 走，CSS 不参与渲染）。
 */
public final class ChapterTextRenderer {

    /** 图片最长边上限（px），避免大图撑爆内存。 */
    static final int MAX_IMAGE_DIM = 1600;

    private ChapterTextRenderer() {
    }

    /**
     * 渲染章节 XHTML。
     *
     * @param xhtml      章节原始 XHTML
     * @param chapterDir 章节文档所在目录（相对 zip 根，如 {@code OEBPS/}）
     * @param zip        zip 句柄
     * @return 渲染结果；绝不返回 null（最差返回空文本）
     */
    public static Spanned render(String xhtml, String chapterDir, EpubZip zip) {
        if (xhtml == null || xhtml.isEmpty()) {
            return new android.text.SpannableStringBuilder("");
        }
        try {
            Html.ImageGetter imageGetter = src -> loadImageDrawable(src, chapterDir, zip);
            Spanned spanned = Html.fromHtml(xhtml, Html.FROM_HTML_MODE_COMPACT,
                    imageGetter, null);
            return spanned != null ? spanned : new android.text.SpannableStringBuilder("");
        } catch (Throwable t) {
            // 兜底：jsoup 抽文本，保证不崩、不丢正文
            return fallbackText(xhtml);
        }
    }

    /** {@code <img src>} → Drawable（失败返回 null，Html 框架会跳过该图）。 */
    private static BitmapDrawable loadImageDrawable(String src, String chapterDir, EpubZip zip) {
        try {
            if (src == null || src.isEmpty()) {
                return null;
            }
            String resolved = HrefResolver.resolve(chapterDir, src);
            if (resolved.isEmpty()) {
                return null;
            }
            byte[] data = zip.readBytes(resolved);
            if (data == null || data.length == 0) {
                return null; // 找不到就跳过
            }
            Bitmap bitmap = decodeSampled(data, MAX_IMAGE_DIM);
            if (bitmap == null) {
                return null;
            }
            BitmapDrawable drawable = new BitmapDrawable();
            drawable.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
            return drawable;
        } catch (Throwable t) {
            return null; // 任何异常都跳过该图，不崩
        }
    }

    /** 两步降采样解码：先读 bounds，再按 2 的幂 sampleSize 解码。 */
    private static Bitmap decodeSampled(byte[] data, int maxDim) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inPreferredConfig = Bitmap.Config.ARGB_8888;
            bounds.inJustDecodeBounds = true;
            Bitmap ignored = BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (ignored != null) {
                ignored.recycle();
            }
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            if (w <= 0 || h <= 0) {
                return null;
            }
            int sample = 1;
            while (w > maxDim || h > maxDim) {
                w >>>= 1;
                h >>>= 1;
                sample <<= 1;
            }
            BitmapFactory.Options real = new BitmapFactory.Options();
            real.inSampleSize = Math.max(1, sample);
            return BitmapFactory.decodeByteArray(data, 0, data.length, real);
        } catch (Throwable t) {
            return null;
        }
    }

    /** jsoup 兜底：抽取段落文本（含标题层级换行），图片位置输出占位符。 */
    private static Spanned fallbackText(String xhtml) {
        try {
            Document doc = Jsoup.parse(xhtml, "", Parser.xmlParser());
            Element body = doc.selectFirst("body");
            if (body == null) {
                body = doc;
            }
            android.text.SpannableStringBuilder sb =
                    new android.text.SpannableStringBuilder();
            appendNodeText(body, sb);
            return sb;
        } catch (Throwable t) {
            return new android.text.SpannableStringBuilder("");
        }
    }

    private static void appendNodeText(Element el, android.text.SpannableStringBuilder sb) {
        for (Node node : el.childNodes()) {
            if (node instanceof TextNode) {
                String text = ((TextNode) node).text();
                if (text != null && !text.isEmpty()) {
                    sb.append(text);
                }
            } else if (node instanceof Element) {
                Element child = (Element) node;
                String name = child.tagName();
                if ("img".equalsIgnoreCase(name) || "image".equalsIgnoreCase(name)) {
                    sb.append("[图]");
                } else if (isBlock(name)) {
                    if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') {
                        sb.append('\n');
                    }
                    appendNodeText(child, sb);
                    if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') {
                        sb.append('\n');
                    }
                } else {
                    appendNodeText(child, sb);
                }
            }
        }
    }

    private static boolean isBlock(String tag) {
        return "p".equalsIgnoreCase(tag) || "div".equalsIgnoreCase(tag)
                || "h1".equalsIgnoreCase(tag) || "h2".equalsIgnoreCase(tag)
                || "h3".equalsIgnoreCase(tag) || "h4".equalsIgnoreCase(tag)
                || "h5".equalsIgnoreCase(tag) || "h6".equalsIgnoreCase(tag)
                || "li".equalsIgnoreCase(tag) || "blockquote".equalsIgnoreCase(tag)
                || "pre".equalsIgnoreCase(tag) || "section".equalsIgnoreCase(tag)
                || "article".equalsIgnoreCase(tag);
    }

    /** 统计渲染结果里的 {@link ImageSpan} 数（测试/调试用）。 */
    public static int countImageSpans(Spanned spanned) {
        if (spanned == null) {
            return 0;
        }
        ImageSpan[] spans = spanned.getSpans(0, spanned.length(), ImageSpan.class);
        return spans == null ? 0 : spans.length;
    }
}
