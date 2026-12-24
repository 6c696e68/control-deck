package com.local.ctrldeck;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import java.io.ByteArrayInputStream;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads when the installed keybox expires: the earliest end date among its certificates. */
final class KeyboxProbe {
    private static final String PATH = "/data/adb/tricky_store/keybox.xml";
    private static final String MISSING = "__KB_MISSING__";
    private static final long HOUR_MS = 3_600_000L;
    private static final long DAY_MS = 24 * HOUR_MS;
    private static final long WARN_DAYS = 5;
    private static final long CACHE_MS = 60_000L;
    private static final Pattern CERT =
            Pattern.compile("<Certificate(?:\\s[^>]*)?>(.*?)</Certificate>", Pattern.DOTALL);

    static final class Info {
        final boolean ok;
        /** no_root, missing, bad_cert or no_cert when not ok; empty otherwise. */
        final String code;
        final long expiresAt;
        final long daysLeft;
        final long hoursLeft;
        final Readiness.KbLevel level;

        private Info(String code, long expiresAt, long now) {
            this.ok = code.isEmpty();
            this.code = code;
            this.expiresAt = expiresAt;
            long left = expiresAt - now;
            // floorDiv: a keybox that expired minutes ago must read as negative, not as zero.
            this.daysLeft = Math.floorDiv(left, DAY_MS);
            this.hoursLeft = Math.floorDiv(left, HOUR_MS);
            if (!ok) level = Readiness.KbLevel.UNKNOWN;
            else if (left <= 0) level = Readiness.KbLevel.EXPIRED;
            else if (left <= WARN_DAYS * DAY_MS) level = Readiness.KbLevel.SOON;
            else level = Readiness.KbLevel.OK;
        }
    }

    private final Executor io;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Info cache;
    private long cacheAt;

    KeyboxProbe(Executor io) {
        this.io = io;
    }

    /** Calls back on the main thread. Failures are never cached. */
    void read(boolean force, Consumer<Info> cb) {
        io.execute(() -> {
            Info info = load(force);
            main.post(() -> cb.accept(info));
        });
    }

    private synchronized Info load(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && cache != null && Math.abs(now - cacheAt) < CACHE_MS) return cache;
        Info info = probe(now);
        cache = info.ok ? info : null;
        cacheAt = now;
        return info;
    }

    private static Info probe(long now) {
        // Only the certificates leave the root shell, never the private keys.
        String raw = Shell.root("if [ -r " + PATH + " ]; then sed -n '/<Certificate[ >]/,/<\\/Certificate>/p' "
                + PATH + "; else echo " + MISSING + "; fi", 6000);
        if (raw == null) return new Info("no_root", 0, now);
        if (raw.contains(MISSING)) return new Info("missing", 0, now);
        long first = Long.MAX_VALUE;
        try {
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            Matcher m = CERT.matcher(raw);
            while (m.find()) {
                String b64 = m.group(1).replaceAll("-----(BEGIN|END) CERTIFICATE-----|\\s+", "");
                if (b64.isEmpty()) continue;
                X509Certificate cert = (X509Certificate) factory.generateCertificate(
                        new ByteArrayInputStream(Base64.decode(b64, Base64.DEFAULT)));
                first = Math.min(first, cert.getNotAfter().getTime());
            }
        } catch (Exception e) {
            return new Info("bad_cert", 0, now);
        }
        return first == Long.MAX_VALUE ? new Info("no_cert", 0, now) : new Info("", first, now);
    }
}
