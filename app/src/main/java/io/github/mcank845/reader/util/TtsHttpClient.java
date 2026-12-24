package io.github.mcank845.reader.util;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * OpenAI-compatible /v1/audio/speech HTTP client. Never logs API keys or book text.
 */
public final class TtsHttpClient {
    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 35_000;

    private TtsHttpClient() {
    }

    public static String resolveSpeechEndpoint(String baseUrl) {
        if (baseUrl == null) return "";
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.isEmpty()) return "";
        if (trimmed.endsWith("/v1/audio/speech") || trimmed.endsWith("/audio/speech")) {
            return trimmed;
        }
        if (trimmed.endsWith("/v1")) {
            return trimmed + "/audio/speech";
        }
        return trimmed + "/v1/audio/speech";
    }

    public static byte[] synthesize(String baseUrl, String apiKey, String model, String voice,
                                    float speed, String inputText) throws IOException {
        String endpoint = resolveSpeechEndpoint(baseUrl);
        if (endpoint.isEmpty()) {
            throw new IOException("请先在设置中配置语音接口 Base URL");
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("Accept", "audio/mpeg, */*");
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
        }

        try {
            JSONObject body = new JSONObject();
            body.put("model", model == null || model.trim().isEmpty() ? "tts-1" : model.trim());
            body.put("input", inputText == null ? "" : inputText);
            body.put("voice", voice == null || voice.trim().isEmpty() ? "alloy" : voice.trim());
            body.put("speed", Math.max(0.5, Math.min(2.0, (double) speed)));
            body.put("response_format", "mp3");

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                try (InputStream is = conn.getInputStream()) {
                    byte[] audio = readAll(is);
                    if (audio.length == 0) {
                        throw new IOException("接口返回空音频数据 (HTTP " + code + ")");
                    }
                    return audio;
                }
            } else {
                String err = "";
                try (InputStream es = conn.getErrorStream()) {
                    if (es != null) {
                        byte[] eb = readAll(es);
                        err = new String(eb, StandardCharsets.UTF_8);
                        if (err.length() > 160) err = err.substring(0, 160);
                    }
                } catch (Throwable ignored) {
                }
                throw new IOException("HTTP " + code + (err.isEmpty() ? "" : ": " + err));
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("请求构建失败: " + e.getMessage(), e);
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readAll(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }
}
