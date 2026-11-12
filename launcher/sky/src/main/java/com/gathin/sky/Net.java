package com.gathin.sky;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Small blocking HTTP calls: the weather, the picture of the day, the sky packs, the launcher's YouTube history. Call off the main thread. */
public final class Net {
    private static final int TIMEOUT_MS = 15_000;

    private Net() {
    }

    public static String get(String url) throws IOException {
        return request("GET", url, null, null, null);
    }

    /** GET with request headers, such as a bearer token. */
    public static String get(String url, Map<String, String> headers) throws IOException {
        return request("GET", url, null, null, headers);
    }

    /** POST with a body; contentType null skips the header. Headers may be null. */
    public static String post(String url, String contentType, String body, Map<String, String> headers) throws IOException {
        return request("POST", url, contentType, body, headers);
    }

    /** Downloads to a temporary file next to target, then renames it, so a cut connection never leaves half a file. */
    public static void download(String url, File target) throws IOException {
        HttpURLConnection c = open("GET", url, null);
        File part = new File(target.getPath() + ".part");
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part)) {
            check(c);
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        } finally {
            c.disconnect();
        }
        if (!part.renameTo(target)) throw new IOException("rename failed: " + target);
    }

    private static String request(String method, String url, String contentType, String body,
                                  Map<String, String> headers) throws IOException {
        HttpURLConnection c = open(method, url, headers);
        try {
            if (body != null) {
                c.setDoOutput(true);
                if (contentType != null) c.setRequestProperty("Content-Type", contentType);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            // Google's OAuth answers 4xx with a JSON error ("authorization_pending"), so return that body too.
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in == null) throw new IOException("HTTP " + code);
            try (InputStream stream = in) {
                return readAll(stream);
            }
        } finally {
            c.disconnect();
        }
    }

    private static HttpURLConnection open(String method, String url, Map<String, String> headers) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        if (headers != null) {
            for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
        }
        return c;
    }

    private static void check(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        if (code >= 400) throw new IOException("HTTP " + code + " for " + c.getURL());
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }
}
