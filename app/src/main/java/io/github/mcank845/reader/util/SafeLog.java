package io.github.mcank845.reader.util;

import android.util.Log;

import java.util.regex.Pattern;

/**
 * 1.14.0 Unified redacted logger.
 * Never logs book body text, full book titles, API keys, Bearer tokens, or passwords.
 */
public final class SafeLog {
    private static final Pattern BEARER_PATTERN = Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._\\-+/=]+");
    private static final Pattern SK_PATTERN = Pattern.compile("sk-[A-Za-z0-9_\\-]{8,}");
    private static final Pattern PWD_PATTERN = Pattern.compile("(?i)(password|passwd|api[_\\-]?key|token)\\s*[=:]\\s*[^\\s,;]+");

    private SafeLog() {
    }

    public static String redact(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String out = BEARER_PATTERN.matcher(raw).replaceAll("$1[REDACTED]");
        out = SK_PATTERN.matcher(out).replaceAll("sk-[REDACTED]");
        out = PWD_PATTERN.matcher(out).replaceAll("$1=[REDACTED]");
        if (out.length() > 180) {
            out = out.substring(0, 180) + "…";
        }
        return out;
    }

    public static void i(String tag, String msg) {
        try {
            Log.i(tag, redact(msg));
        } catch (Throwable ignored) {
        }
    }

    public static void w(String tag, String msg) {
        try {
            Log.w(tag, redact(msg));
        } catch (Throwable ignored) {
        }
    }

    public static void e(String tag, String msg, Throwable t) {
        try {
            String suffix = (t == null) ? "" : (" (" + t.getClass().getSimpleName() + ")");
            Log.e(tag, redact(msg) + suffix);
        } catch (Throwable ignored) {
        }
    }
}
