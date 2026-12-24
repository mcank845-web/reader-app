package io.github.mcank845.reader.devdebug;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded in-memory JSONL ring buffer for DevDebug /logs endpoint.
 * Callers must never pass book content, full book titles, or passwords.
 */
final class DevLogBuffer {
    private static final int MAX_ENTRIES = 500;

    private final AtomicLong seqGen = new AtomicLong(0);
    private final Deque<Entry> entries = new ArrayDeque<>(MAX_ENTRIES);

    private static final class Entry {
        final long seq;
        final long ts;
        final String level;
        final String tag;
        final String msg;

        Entry(long seq, long ts, String level, String tag, String msg) {
            this.seq = seq;
            this.ts = ts;
            this.level = level;
            this.tag = tag;
            this.msg = msg;
        }

        String toJsonLine() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("seq", seq);
                obj.put("ts", ts);
                obj.put("level", level);
                obj.put("tag", tag);
                obj.put("msg", msg);
            } catch (JSONException ignored) {
            }
            return obj.toString();
        }
    }

    synchronized void append(String level, String tag, String msg) {
        if (entries.size() >= MAX_ENTRIES) {
            entries.removeFirst();
        }
        entries.addLast(new Entry(
                seqGen.incrementAndGet(),
                System.currentTimeMillis(),
                level == null ? "I" : level,
                tag == null ? "DevDebug" : tag,
                msg == null ? "" : msg
        ));
    }

    synchronized String toJsonlSince(long sinceSeq) {
        List<String> lines = new ArrayList<>();
        for (Entry e : entries) {
            if (e.seq > sinceSeq) {
                lines.add(e.toJsonLine());
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines.get(i));
        }
        if (sb.length() > 0) {
            sb.append('\n');
        }
        return sb.toString();
    }
}
