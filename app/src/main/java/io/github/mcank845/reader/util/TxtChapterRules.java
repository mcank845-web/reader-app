package io.github.mcank845.reader.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Built-in and custom chapter heading rules for TXT files (1.12.0).
 * Rule spec stored on BookRecord:
 *   ""               -> default preset
 *   "preset:<id>"    -> one of the built-in presets
 *   "custom:<regex>" -> user supplied Java regular expression
 */
public final class TxtChapterRules {
    public static final String SPEC_DEFAULT = "";
    public static final String PREFIX_PRESET = "preset:";
    public static final String PREFIX_CUSTOM = "custom:";
    public static final int MAX_CUSTOM_PATTERN_LENGTH = 300;

    public static final class Rule {
        public final String id;
        public final String label;
        public final String regex;

        Rule(String id, String label, String regex) {
            this.id = id;
            this.label = label;
            this.regex = regex;
        }
    }

    private static final List<Rule> PRESETS;

    static {
        List<Rule> list = new ArrayList<>();
        list.add(new Rule("default", "通用分章（第X章/节/回/卷/部/篇/集、序章、番外、Chapter X）",
                "^\\s*(?:"
                        + "第\\s*[零一二三四五六七八九十百千万〇0-9]{1,9}\\s*[章节回卷部篇集](?:[\\s:：—\\-·、\\u3000].*)?"
                        + "|(?:序章|楔子|前言|引子|尾声|后记|番外)(?:[\\s:：].*)?"
                        + "|[Cc][Hh][Aa][Pp][Tt][Ee][Rr]\\s+\\d+(?:[\\s:：—\\-].*)?"
                        + ")\\s*$"));
        list.add(new Rule("chinese", "第X章 / 第X回 / 第X节（带标题）",
                "^\\s*第\\s*[零一二三四五六七八九十百千万〇0-9]{1,9}\\s*[章节回卷部篇集](?:[\\s:：—\\-·、\\u3000].*)?\\s*$"));
        list.add(new Rule("english", "Chapter X / Part X（英文分章）",
                "^\\s*(?:[Cc][Hh][Aa][Pp][Tt][Ee][Rr]|[Pp][Aa][Rr][Tt]|[Vv][Oo][Ll][Uu][Mm][Ee])\\s+"
                        + "(?:[0-9]{1,4}|[IVXLCDMivxlcdm]{1,10})(?:[\\s:：.\\-—].*)?\\s*$"));
        list.add(new Rule("special", "序章 / 楔子 / 尾声 / 番外等特殊章节",
                "^\\s*(?:序章|楔子|引子|前言|序言|尾声|终章|后记|番外篇?|外传|附录)"
                        + "(?:[\\s:：—\\-·、\\u3000].*)?\\s*$"));
        PRESETS = Collections.unmodifiableList(list);
    }

    private TxtChapterRules() {
    }

    public static List<Rule> presets() {
        return PRESETS;
    }

    public static Rule defaultRule() {
        return PRESETS.get(0);
    }

    public static Rule findPreset(String id) {
        if (id == null) return null;
        for (Rule r : PRESETS) {
            if (r.id.equals(id)) return r;
        }
        return null;
    }

    public static String encodePreset(Rule rule) {
        if (rule == null || "default".equals(rule.id)) return SPEC_DEFAULT;
        return PREFIX_PRESET + rule.id;
    }

    public static String encodeCustom(String pattern) {
        return PREFIX_CUSTOM + (pattern == null ? "" : pattern.trim());
    }

    /** Returns true when spec is a custom rule. */
    public static boolean isCustomSpec(String spec) {
        return spec != null && spec.startsWith(PREFIX_CUSTOM);
    }

    /** Raw custom pattern (without prefix), or "" when spec is not custom. */
    public static String customPattern(String spec) {
        if (!isCustomSpec(spec)) return "";
        return spec.substring(PREFIX_CUSTOM.length());
    }

    /** Validates a user-supplied regular expression. Returns null when valid. */
    public static String validateCustomRegex(String pattern) {
        if (pattern == null || pattern.trim().isEmpty()) {
            return "请输入正则表达式";
        }
        String p = pattern.trim();
        if (p.length() > MAX_CUSTOM_PATTERN_LENGTH) {
            return "正则表达式过长（最多 " + MAX_CUSTOM_PATTERN_LENGTH + " 个字符）";
        }
        try {
            Pattern.compile(p);
            return null;
        } catch (Throwable t) {
            return "正则语法错误：" + (t.getMessage() == null ? "无法解析" : t.getMessage());
        }
    }

    /** Resolves a stored spec into an executable rule; invalid specs fall back to default. */
    public static Rule resolve(String spec) {
        if (spec == null || spec.trim().isEmpty()) {
            return defaultRule();
        }
        String s = spec.trim();
        if (s.startsWith(PREFIX_PRESET)) {
            Rule p = findPreset(s.substring(PREFIX_PRESET.length()));
            return p == null ? defaultRule() : p;
        }
        if (s.startsWith(PREFIX_CUSTOM)) {
            String regex = s.substring(PREFIX_CUSTOM.length()).trim();
            if (validateCustomRegex(regex) == null) {
                return new Rule("custom", "自定义正则", regex);
            }
            return defaultRule();
        }
        // Legacy/raw regex support.
        if (validateCustomRegex(s) == null) {
            return new Rule("custom", "自定义正则", s);
        }
        Rule p = findPreset(s);
        return p == null ? defaultRule() : p;
    }

    public static Pattern compile(String spec) {
        Rule rule = resolve(spec);
        return Pattern.compile(rule.regex);
    }

    /** Preset rules use matches(); custom rules use find() so unanchored user patterns work too. */
    public static boolean matches(Rule rule, String trimmedLine) {
        if (rule == null || trimmedLine == null || trimmedLine.isEmpty()) return false;
        Pattern p = Pattern.compile(rule.regex);
        return "custom".equals(rule.id) ? p.matcher(trimmedLine).find() : p.matcher(trimmedLine).matches();
    }

    public static int maxHeadingLength(String spec) {
        Rule rule = resolve(spec);
        return "custom".equals(rule.id) ? 120 : 48;
    }

    /** Human-readable label for stored spec, e.g. "通用分章…" or "自定义：^第…". */
    public static String labelForSpec(String spec) {
        Rule r = resolve(spec);
        if ("custom".equals(r.id)) {
            String p = r.regex;
            return "自定义正则：" + (p.length() > 24 ? p.substring(0, 24) + "…" : p);
        }
        return r.label;
    }
}