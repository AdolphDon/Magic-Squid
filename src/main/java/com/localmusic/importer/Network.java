package com.localmusic.importer;

import org.json.JSONObject;
import org.json.JSONArray;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

final class Network {
    static final long MAX_AUDIO = 768L * 1024 * 1024;
    interface Progress { void read(long bytes, long total) throws IOException; }

    static final class HttpError extends IOException {
        final int status;
        final long retryAfterSeconds;

        HttpError(int status, String description) {
            this(status, description, 0);
        }

        HttpError(int status, String description, long retryAfterSeconds) {
            super(description);
            this.status = status;
            this.retryAfterSeconds = retryAfterSeconds;
        }
    }

    static JSONObject json(String address, String token, JSONObject body) throws Exception {
        Object value = jsonResponse(address, token, body, false);
        if (!(value instanceof JSONObject)) throw new IOException("服务返回的 JSON 对象无法读取");
        return (JSONObject) value;
    }

    static JSONArray jsonArray(String address) throws Exception {
        Object value = jsonResponse(address, null, null, false);
        if (!(value instanceof JSONArray)) throw new IOException("服务返回的 JSON 列表无法读取");
        return (JSONArray) value;
    }

    static JSONObject catalogJson(String address) throws Exception {
        Object value = jsonResponse(address, null, null, true);
        if (!(value instanceof JSONObject)) throw new IOException("无法读取专辑目录");
        return (JSONObject) value;
    }

    private static Object jsonResponse(String address, String token, JSONObject body, boolean catalog) throws Exception {
        HttpURLConnection connection = connect(new URL(address));
        try {
            if (catalog) {
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(7500);
            }
            if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Accept", "application/json");
            if (body != null) {
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setDoOutput(true);
                byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(data.length);
                try (OutputStream stream = connection.getOutputStream()) { stream.write(data); }
            }
            int status = connection.getResponseCode();
            boolean ok = status >= 200 && status < 300;
            long retryAfter = connection.getHeaderFieldInt("Retry-After", 0);
            try (InputStream input = ok ? connection.getInputStream() : connection.getErrorStream()) {
                String text = input == null ? "" : new String(bytes(input, 512 * 1024), StandardCharsets.UTF_8);
                Object response;
                try { response = new JSONTokener(text).nextValue(); }
                catch (Exception invalid) {
                    if (!ok) throw new HttpError(status, "HTTP " + status, retryAfter);
                    throw new IOException("服务返回的 JSON 无法读取");
                }
                if (!ok) {
                    JSONObject failure = response instanceof JSONObject ? (JSONObject) response : new JSONObject();
                    String message = failure.optString("error", failure.optString("message", ""));
                    if (message.contains("No healthy Qobuz tokens")) {
                        message = "Arcod 当前没有可用的 Qobuz 凭据";
                    }
                    throw new HttpError(status, message.isEmpty() ? "HTTP " + status : message, retryAfter);
                }
                return response;
            }
        } finally {
            connection.disconnect();
        }
    }

    static InputStream open(String address, long limit, Progress progress) throws IOException {
        URL url = new URL(address);
        for (int redirects = 0; redirects < 5; redirects++) {
            HttpURLConnection connection = connect(url);
            try {
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("下载地址重定向无效");
                    url = new URL(url, location);
                    connection.disconnect();
                    continue;
                }
                if (status != 200) throw new HttpError(status, "文件请求失败（HTTP " + status + "）");
                long size = connection.getContentLengthLong();
                if (size > limit) throw new IOException("文件超过大小限制");
                return new FilterInputStream(connection.getInputStream()) {
                    long total;
                    private void added(int amount) throws IOException {
                        total += amount;
                        if (total > limit) throw new IOException("文件超过大小限制");
                        if (progress != null) progress.read(total, size);
                    }
                    private void endOfFile() throws IOException {
                        if (size >= 0 && total != size) throw new IOException("音频传输不完整");
                    }
                    @Override public int read() throws IOException {
                        int value = in.read();
                        if (value == -1) endOfFile();
                        else added(1);
                        return value;
                    }
                    @Override public int read(byte[] data, int offset, int length) throws IOException {
                        int count = in.read(data, offset, length);
                        if (count == -1) endOfFile();
                        else if (count > 0) added(count);
                        return count;
                    }
                    @Override public void close() throws IOException {
                        try { super.close(); } finally { connection.disconnect(); }
                    }
                };
            } catch (IOException failure) {
                connection.disconnect();
                throw failure;
            }
        }
        throw new IOException("下载地址重定向次数过多");
    }

    private static HttpURLConnection connect(URL address) throws IOException {
        if (!"https".equals(address.getProtocol()) || address.getUserInfo() != null) {
            throw new IOException("服务地址需要使用 HTTPS");
        }
        HttpURLConnection connection = (HttpURLConnection) address.openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("User-Agent", "MagicSquid/0.6.5 (Android; com.localmusic.importer)");
        return connection;
    }

    static byte[] bytes(InputStream input, int max) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        copy(input, bytes, max);
        return bytes.toByteArray();
    }

    static void copy(InputStream input, OutputStream output, long max) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("任务已取消");
            total += read;
            if (total > max) throw new IOException("文件超过大小限制");
            output.write(buffer, 0, read);
        }
    }

    static String encoded(String value) throws IOException {
        return URLEncoder.encode(value, "UTF-8");
    }

    private Network() {}
}
