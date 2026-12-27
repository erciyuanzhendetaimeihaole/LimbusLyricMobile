package com.limbus.lyric.util;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

public class HttpUtil {
    public static final String DEFAULT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    public static class Response {
        public final int code;
        public final String body;
        public final Map<String, List<String>> headers;
        public final String finalUrl;

        public Response(int code, String body, Map<String, List<String>> headers, String finalUrl) {
            this.code = code;
            this.body = body;
            this.headers = headers;
            this.finalUrl = finalUrl;
        }
    }

    public static Response get(String urlStr, Map<String, String> headers) throws IOException {
        return get(urlStr, headers, 10000);
    }

    public static Response get(String urlStr, Map<String, String> headers, int timeoutMs) throws IOException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", DEFAULT_UA);
            conn.setRequestProperty("Accept-Encoding", "gzip");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            int code = conn.getResponseCode();
            InputStream raw = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            String body = "";
            if (raw != null) {
                String enc = conn.getContentEncoding();
                InputStream is = "gzip".equalsIgnoreCase(enc) ? new GZIPInputStream(raw) : raw;
                body = readAll(is);
            }
            return new Response(code, body, conn.getHeaderFields(), conn.getURL().toString());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static String resolveRedirect(String shortUrl) throws IOException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(shortUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", DEFAULT_UA);
            conn.getResponseCode();
            return conn.getURL().toString();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream is) throws IOException {
        try (InputStream in = is; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
