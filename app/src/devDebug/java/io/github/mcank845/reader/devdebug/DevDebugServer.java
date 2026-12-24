package io.github.mcank845.reader.devdebug;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import io.github.mcank845.reader.BuildConfig;
import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.util.BookRouter;
import io.github.mcank845.reader.util.TomatoAutoImporter;

/**
 * Local-only HTTP debug server bound strictly to 127.0.0.1:17891.
 * - Rejects unexpected Host headers with 403 Forbidden.
 * - Requires X-Debug-Token header on /state, /logs, /exec (401 Unauthorized otherwise).
 * - Whitelists /exec commands only.
 *
 * Logs never include book content, full book titles, or Tomato passwords.
 */
final class DevDebugServer {
    static final int PORT = 17891;
    private static final String TAG = "DevDebug";

    private final Context appContext;
    private final String token;
    private final DevLogBuffer logBuffer;
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private volatile boolean running;
    private ServerSocket serverSocket;

    DevDebugServer(Context appContext, String token, DevLogBuffer logBuffer) {
        this.appContext = appContext.getApplicationContext();
        this.token = token;
        this.logBuffer = logBuffer;
    }

    void start() {
        if (running) return;
        running = true;
        Thread acceptThread = new Thread(this::acceptLoop, "dev-debug-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    private void acceptLoop() {
        try {
            serverSocket = new ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1"));
            Log.i(TAG, "listening=127.0.0.1:" + PORT);
            logBuffer.append("I", TAG, "listening=127.0.0.1:" + PORT);
            while (running) {
                Socket client = serverSocket.accept();
                workers.execute(() -> handleClient(client));
            }
        } catch (IOException e) {
            Log.w(TAG, "server stopped: " + e.getClass().getSimpleName());
            logBuffer.append("W", TAG, "server stopped:" + e.getClass().getSimpleName());
        } finally {
            running = false;
        }
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                writeJson(out, 400, "Bad Request", errJson("bad_request"));
                return;
            }
            String method = parts[0].trim().toUpperCase(Locale.ROOT);
            String target = parts[1].trim();
            String path = target;
            String query = "";
            int qIdx = target.indexOf('?');
            if (qIdx >= 0) {
                path = target.substring(0, qIdx);
                query = target.substring(qIdx + 1);
            }

            Map<String, String> headers = new HashMap<>();
            String line;
            int contentLength = 0;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String k = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    String v = line.substring(colon + 1).trim();
                    headers.put(k, v);
                    if ("content-length".equals(k)) {
                        try {
                            contentLength = Math.max(0, Math.min(64 * 1024, Integer.parseInt(v)));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }

            if (!isAllowedHost(headers.get("host"))) {
                logBuffer.append("W", TAG, "403 bad_host");
                writeJson(out, 403, "Forbidden", errJson("forbidden_host"));
                return;
            }

            if ("GET".equals(method) && "/ping".equals(path)) {
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("version", BuildConfig.VERSION_NAME);
                res.put("versionCode", BuildConfig.VERSION_CODE);
                res.put("debug", true);
                writeJson(out, 200, "OK", res.toString());
                return;
            }

            // Require X-Debug-Token for all state/logs/exec endpoints.
            String provided = headers.get("x-debug-token");
            if (!constantTimeEquals(token, provided)) {
                logBuffer.append("W", TAG, "401 unauthorized path=" + path);
                writeJson(out, 401, "Unauthorized", errJson("unauthorized"));
                return;
            }

            if ("GET".equals(method) && "/state".equals(path)) {
                JSONObject state = buildStateJson();
                writeJson(out, 200, "OK", state.toString());
                return;
            }

            if ("GET".equals(method) && "/logs".equals(path)) {
                long since = parseSinceQuery(query);
                String jsonl = logBuffer.toJsonlSince(since);
                writeResponse(out, 200, "OK", "application/x-ndjson; charset=utf-8", jsonl);
                return;
            }

            if ("POST".equals(method) && "/exec".equals(path)) {
                byte[] bodyBytes = readExact(in, contentLength);
                String body = new String(bodyBytes, StandardCharsets.UTF_8);
                handleExec(body, out);
                return;
            }

            writeJson(out, 404, "Not Found", errJson("not_found"));
        } catch (Throwable t) {
            logBuffer.append("W", TAG, "client_err:" + t.getClass().getSimpleName());
        }
    }

    private JSONObject buildStateJson() throws Exception {
        JSONObject root = new JSONObject();
        Activity top = DevDebugInitProvider.getTopActivity();
        root.put("activity", top == null ? "" : top.getClass().getSimpleName());

        List<BookRecord> books = BookDatabaseHelper.getInstance(appContext).listBooks();
        JSONArray shelfArr = new JSONArray();
        for (BookRecord b : books) {
            JSONObject item = new JSONObject();
            item.put("id", b.id);
            item.put("title", b.title);
            item.put("format", b.format);
            item.put("progress", b.progressLabel);
            item.put("chapter", b.progressChapter);
            item.put("offset", b.progressOffset);
            shelfArr.put(item);
        }
        root.put("bookshelf", shelfArr);

        JSONObject readerObj = new JSONObject();
        if (top != null && !top.isFinishing() && !top.isDestroyed()) {
            CountDownLatch latch = new CountDownLatch(1);
            top.runOnUiThread(() -> {
                try {
                    long bookId = top.getIntent() == null ? -1 : top.getIntent().getLongExtra(BookRouter.EXTRA_BOOK_ID, -1);
                    if (bookId > 0) {
                        readerObj.put("bookId", bookId);
                    }
                    putTextIfPresent(top, R.id.tv_chapter_header, readerObj, "chapterHeader");
                    putTextIfPresent(top, R.id.tv_page_footer_left, readerObj, "footerLeft");
                    putTextIfPresent(top, R.id.tv_page_footer_right, readerObj, "footerRight");
                    putTextIfPresent(top, R.id.tv_pdf_size, readerObj, "pdfPageSize");
                    putTextIfPresent(top, R.id.tv_pdf_page_indicator, readerObj, "pdfPageIndicator");
                } catch (Throwable ignored) {
                } finally {
                    latch.countDown();
                }
            });
            latch.await(1500, TimeUnit.MILLISECONDS);
        }
        root.put("reader", readerObj);
        return root;
    }

    private void handleExec(String body, OutputStream out) throws Exception {
        JSONObject req;
        try {
            req = new JSONObject(body == null || body.trim().isEmpty() ? "{}" : body);
        } catch (Throwable t) {
            writeJson(out, 400, "Bad Request", errJson("invalid_json"));
            return;
        }
        String cmd = req.optString("cmd", "").trim().toLowerCase(Locale.ROOT);
        logBuffer.append("I", TAG, "exec cmd=" + cmd);

        switch (cmd) {
            case "refresh": {
                int added = TomatoAutoImporter.scanAndImport(appContext);
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("cmd", cmd);
                res.put("autoImported", added);
                res.put("state", buildStateJson());
                writeJson(out, 200, "OK", res.toString());
                return;
            }
            case "open_book": {
                long bookId = req.optLong("bookId", -1);
                String title = req.optString("title", "").trim();
                BookDatabaseHelper db = BookDatabaseHelper.getInstance(appContext);
                BookRecord target = null;
                if (bookId > 0) {
                    target = db.getById(bookId);
                } else if (!title.isEmpty()) {
                    for (BookRecord b : db.listBooks()) {
                        if (title.equals(b.title)) {
                            target = b;
                            break;
                        }
                    }
                }
                if (target == null) {
                    writeJson(out, 404, "Not Found", errJson("book_not_found"));
                    return;
                }
                final BookRecord bookToOpen = target;
                Activity top = DevDebugInitProvider.getTopActivity();
                if (top != null && !top.isFinishing()) {
                    top.runOnUiThread(() -> BookRouter.open(top, bookToOpen));
                } else {
                    String fmt = BookRouter.normalizeFormat(target.format, target.filePath);
                    Class<?> cls;
                    if ("epub".equals(fmt)) {
                        cls = io.github.mcank845.reader.ui.EpubReadActivity.class;
                    } else if ("pdf".equals(fmt)) {
                        cls = io.github.mcank845.reader.ui.PdfReadActivity.class;
                    } else {
                        cls = io.github.mcank845.reader.ui.TxtReadActivity.class;
                    }
                    Intent intent = new Intent(appContext, cls);
                    intent.putExtra(BookRouter.EXTRA_BOOK_ID, target.id);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    appContext.startActivity(intent);
                }
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("cmd", cmd);
                res.put("bookId", target.id);
                res.put("format", target.format);
                writeJson(out, 200, "OK", res.toString());
                return;
            }
            case "next_page":
                execViewClick(R.id.btn_next_page, cmd, out);
                return;
            case "prev_page":
                execViewClick(R.id.btn_prev_page, cmd, out);
                return;
            case "next_chapter":
                execViewClick(R.id.btn_next_chapter, cmd, out);
                return;
            case "prev_chapter":
                execViewClick(R.id.btn_prev_chapter, cmd, out);
                return;
            case "back": {
                Activity top = DevDebugInitProvider.getTopActivity();
                if (top == null || top.isFinishing()) {
                    writeJson(out, 409, "Conflict", errJson("no_activity"));
                    return;
                }
                top.runOnUiThread(top::finish);
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("cmd", cmd);
                writeJson(out, 200, "OK", res.toString());
                return;
            }
            default:
                writeJson(out, 400, "Bad Request", errJson("unknown_cmd"));
        }
    }

    private void execViewClick(int viewId, String cmd, OutputStream out) throws Exception {
        Activity top = DevDebugInitProvider.getTopActivity();
        if (top == null || top.isFinishing() || top.isDestroyed()) {
            writeJson(out, 409, "Conflict", errJson("no_activity"));
            return;
        }
        final boolean[] clicked = {false};
        CountDownLatch latch = new CountDownLatch(1);
        top.runOnUiThread(() -> {
            try {
                View v = top.findViewById(viewId);
                if (v != null) {
                    clicked[0] = v.callOnClick() || v.performClick();
                }
            } finally {
                latch.countDown();
            }
        });
        latch.await(1500, TimeUnit.MILLISECONDS);
        if (!clicked[0]) {
            writeJson(out, 409, "Conflict", errJson("control_not_available"));
            return;
        }
        JSONObject res = new JSONObject();
        res.put("ok", true);
        res.put("cmd", cmd);
        writeJson(out, 200, "OK", res.toString());
    }

    private static void putTextIfPresent(Activity a, int id, JSONObject out, String key) {
        try {
            View v = a.findViewById(id);
            if (v instanceof TextView) {
                CharSequence cs = ((TextView) v).getText();
                if (cs != null && cs.length() > 0) {
                    out.put(key, cs.toString());
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean isAllowedHost(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        return ("127.0.0.1:" + PORT).equals(h)
                || ("localhost:" + PORT).equals(h)
                || "127.0.0.1".equals(h)
                || "localhost".equals(h);
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }

    private static long parseSinceQuery(String query) {
        if (query == null || query.isEmpty()) return 0;
        for (String pair : query.split("&")) {
            if (pair.startsWith("since=")) {
                try {
                    return Math.max(0, Long.parseLong(pair.substring("since=".length())));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return 0;
    }

    private static String errJson(String code) {
        return "{\"ok\":false,\"error\":\"" + code + "\"}";
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int b;
        int prev = -1;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                byte[] raw = buf.toByteArray();
                int len = raw.length;
                if (prev == '\r' && len > 0) {
                    len--;
                }
                return new String(raw, 0, len, StandardCharsets.US_ASCII);
            }
            buf.write(b);
            prev = b;
            if (buf.size() > 16 * 1024) {
                throw new IOException("header too large");
            }
        }
        return buf.size() == 0 ? null : new String(buf.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static byte[] readExact(InputStream in, int length) throws IOException {
        if (length <= 0) return new byte[0];
        byte[] out = new byte[length];
        int offset = 0;
        while (offset < length) {
            int n = in.read(out, offset, length - offset);
            if (n == -1) break;
            offset += n;
        }
        if (offset < length) {
            byte[] trimmed = new byte[offset];
            System.arraycopy(out, 0, trimmed, 0, offset);
            return trimmed;
        }
        return out;
    }

    private static void writeJson(OutputStream out, int code, String status, String json) throws IOException {
        writeResponse(out, code, status, "application/json; charset=utf-8", json);
    }

    private static void writeResponse(OutputStream out, int code, String status, String contentType, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + code + " " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n"
                + "\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }
}
