package com.local.ctrldeck;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/** HTTPS fetcher for keybox sources. No Android dependencies so it is host-testable. */
final class KeyboxDownloader {
    static final int DEFAULT_TIMEOUT_MS = 15000;
    static final int DEFAULT_MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;

    private KeyboxDownloader() {}

    static final class Response {
        final int status;
        final byte[] body;
        final String etag;
        final String finalUrl;

        Response(int status, byte[] body, String etag, String finalUrl) {
            this.status = status;
            this.body = body;
            this.etag = etag;
            this.finalUrl = finalUrl;
        }
    }

    static Response fetch(String url, String etag, int timeoutMs, int maxBytes) throws IOException {
        if (url == null || url.trim().length() == 0) throw new IOException("empty url");
        if (timeoutMs <= 0) timeoutMs = DEFAULT_TIMEOUT_MS;
        if (maxBytes <= 0) maxBytes = DEFAULT_MAX_BYTES;
        String current = url.trim();
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            URL u = new URL(current);
            String proto = u.getProtocol().toLowerCase(Locale.US);
            if (!"https".equals(proto)) throw new IOException("https required");
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setRequestMethod("GET");
            c.setRequestProperty("User-Agent", "ControlDeck-Keybox/1.0");
            c.setRequestProperty("Accept", "application/xml,text/xml,application/octet-stream,text/plain,*/*");
            c.setRequestProperty("Accept-Encoding", "identity");
            if (hop == 0 && etag != null && etag.length() > 0) {
                c.setRequestProperty("If-None-Match", etag);
            }
            int status;
            try {
                status = c.getResponseCode();
            } catch (IOException e) {
                c.disconnect();
                throw e;
            }
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null || loc.length() == 0) throw new IOException("redirect without location");
                if (hop == MAX_REDIRECTS) throw new IOException("too many redirects");
                current = new URL(u, loc).toString();
                continue;
            }
            String responseEtag = c.getHeaderField("ETag");
            if (status == 304) {
                c.disconnect();
                return new Response(304, new byte[0], responseEtag, current);
            }
            if (status < 200 || status >= 300) {
                c.disconnect();
                throw new IOException("HTTP " + status);
            }
            long declared = c.getContentLengthLong();
            if (declared > maxBytes) {
                c.disconnect();
                throw new IOException("payload too large");
            }
            InputStream in = c.getInputStream();
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, (int) Math.min(declared > 0 ? declared : 4096, 65536)));
                byte[] buf = new byte[16384];
                int n;
                int total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) throw new IOException("payload too large");
                    out.write(buf, 0, n);
                }
                return new Response(status, out.toByteArray(), responseEtag, current);
            } finally {
                try { in.close(); } catch (Exception ignored) {}
                c.disconnect();
            }
        }
        throw new IOException("too many redirects");
    }
}
