package com.local.ctrldeck;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Decodes direct XML, base64, gzip and zip keybox payloads. Pure Java, host-testable. */
final class KeyboxCodec {
    static final int MAX_DECODED_BYTES = 4 * 1024 * 1024;
    private static final int MAX_DEPTH = 3;

    private KeyboxCodec() {}

    static String decode(byte[] raw, String format) throws IOException {
        if (raw == null || raw.length == 0) throw new IOException("empty payload");
        String fmt = format == null ? "auto" : format.trim().toLowerCase(Locale.US);
        String out;
        if ("xml".equals(fmt)) {
            out = text(raw);
        } else if ("base64".equals(fmt)) {
            out = text(base64(raw));
        } else if ("gzip".equals(fmt)) {
            out = text(gunzip(raw));
        } else if ("zip".equals(fmt)) {
            out = text(unzip(raw));
        } else {
            out = auto(raw, 0);
        }
        out = out.trim();
        if (out.startsWith("\ufeff")) out = out.substring(1).trim();
        if (out.length() == 0) throw new IOException("empty payload");
        return out;
    }

    private static String auto(byte[] data, int depth) throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("payload nesting too deep");
        if (data.length >= 2 && (data[0] & 0xff) == 0x1f && (data[1] & 0xff) == 0x8b) {
            return auto(gunzip(data), depth + 1);
        }
        if (data.length >= 4 && data[0] == 'P' && data[1] == 'K'
                && (data[2] == 3 || data[2] == 5 || data[2] == 7) && (data[3] == 4 || data[3] == 6 || data[3] == 8)) {
            return auto(unzip(data), depth + 1);
        }
        String s = text(data).trim();
        if (s.startsWith("\ufeff")) s = s.substring(1).trim();
        if (s.startsWith("<")) return s;
        String compact = s.replaceAll("\\s+", "");
        if (compact.length() >= 16 && compact.matches("[A-Za-z0-9+/=]+")) {
            byte[] decoded;
            try {
                decoded = java.util.Base64.getMimeDecoder().decode(compact);
            } catch (Exception e) {
                throw new IOException("invalid base64");
            }
            if (decoded.length > 0) return auto(decoded, depth + 1);
        }
        return s;
    }

    private static byte[] base64(byte[] data) throws IOException {
        String s = text(data).replaceAll("\\s+", "");
        if (s.length() == 0) throw new IOException("empty base64");
        try {
            return java.util.Base64.getMimeDecoder().decode(s);
        } catch (Exception e) {
            throw new IOException("invalid base64");
        }
    }

    private static byte[] gunzip(byte[] data) throws IOException {
        InputStream in = null;
        try {
            in = new GZIPInputStream(new ByteArrayInputStream(data));
            return readCapped(in);
        } catch (IOException e) {
            throw new IOException("invalid gzip: " + e.getMessage());
        } finally {
            closeQuietly(in);
        }
    }

    private static byte[] unzip(byte[] data) throws IOException {
        ZipInputStream zin = null;
        try {
            zin = new ZipInputStream(new ByteArrayInputStream(data));
            ZipEntry entry;
            byte[] fallback = null;
            while ((entry = zin.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                byte[] content = readCapped(zin);
                String name = entry.getName() == null ? "" : entry.getName().toLowerCase(Locale.US);
                if (name.endsWith(".xml") || name.endsWith(".key")) return content;
                if (fallback == null) fallback = content;
            }
            if (fallback != null) return fallback;
            throw new IOException("zip has no files");
        } catch (IOException e) {
            throw new IOException("invalid zip: " + e.getMessage());
        } finally {
            closeQuietly(zin);
        }
    }

    private static byte[] readCapped(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n, total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > MAX_DECODED_BYTES) throw new IOException("decoded payload too large");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static String text(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try { in.close(); } catch (Exception ignored) {}
        }
    }
}
