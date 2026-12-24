package com.local.ctrldeck;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Timer;
import java.util.TimerTask;

/** Runs a root command and returns its output. Never call on the main thread. */
final class Shell {
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    private Shell() {}

    /** Returns stdout, or null when root is denied, the command fails or it times out. */
    static String root(String cmd, long timeoutMs) {
        Process p = null;
        Timer killer = new Timer(true);
        try {
            p = new ProcessBuilder("su", "-c", cmd).redirectError(new java.io.File("/dev/null")).start();
            final Process running = p;
            killer.schedule(new TimerTask() {
                @Override public void run() { running.destroy(); }
            }, timeoutMs);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            InputStream in = p.getInputStream();
            for (int n; (n = in.read(buf)) > 0 && out.size() <= MAX_BYTES; ) out.write(buf, 0, n);
            return p.waitFor() == 0 ? out.toString("UTF-8") : null;
        } catch (Exception e) {
            return null;
        } finally {
            killer.cancel();
            if (p != null) p.destroy();
        }
    }
}
