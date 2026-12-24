package com.local.ctrldeck;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Multi-source keybox manager: fetch, validate, score, stage and queue atomic install via root daemon. */
final class KeyboxManager {
    static final String CONFIG_FILE = "keybox_sources.json";
    static final String STATE_FILE = "keybox_state.json";
    static final String BEST_FILE = "keybox_best.xml";
    static final String CMD_FILE = "kbx_cmd";
    static final String STATUS_FILE = "kbx_status";
    static final String REVOCATION_URL = "https://android.googleapis.com/attestation/status";
    static final String REVOCATION_CACHE = "keybox_revocation.json";
    private static final long HOUR_MS = 3600000L;
    private static final long DAY_MS = 86400000L;
    private static final long REVOCATION_FRESH_MS = 12L * HOUR_MS;
    private static final long REVOCATION_STALE_MS = 48L * HOUR_MS;
    private static final long UPGRADE_MARGIN_MS = 24L * HOUR_MS;
    private static final long PENDING_TIMEOUT_MS = 180000L;
    private static final int MAX_SOURCES = 20;
    private static final int DOWNLOAD_TIMEOUT_MS = 15000;
    private static final int MAX_DOWNLOAD_BYTES = 2 * 1024 * 1024;
    private static final int MAX_REVOCATION_BYTES = 4 * 1024 * 1024;

    private final File dir;
    private final Object lock = new Object();
    private JSONObject state = new JSONObject();
    private boolean busy = false;
    private String lastDaemonRaw = null;
    private int idCounter = 0;

    KeyboxManager(File filesDir) {
        this.dir = filesDir;
        if (!dir.exists()) dir.mkdirs();
        loadState();
    }

    String getConfig() {
        synchronized (lock) {
            return loadConfig().toString();
        }
    }

    void saveConfig(String json) {
        synchronized (lock) {
            try {
                JSONObject cfg = normalizeConfig(new JSONObject(json == null ? "{}" : json));
                writeAtomic(new File(dir, CONFIG_FILE), cfg.toString().getBytes(StandardCharsets.UTF_8));
                addLog(state, "đã lưu cấu hình nguồn (" + cfg.optJSONArray("sources").length() + " nguồn)");
                saveState();
            } catch (Exception e) {
                addLog(state, "lưu cấu hình lỗi: " + safe(e.getMessage()));
                saveState();
            }
        }
    }

    void setAuto(boolean on, int intervalHours, int minValidityDays) {
        synchronized (lock) {
            JSONObject cfg = loadConfig();
            try {
                cfg.put("auto", on);
                cfg.put("intervalHours", clamp(intervalHours, 1, 168, 6));
                cfg.put("minValidityDays", clamp(minValidityDays, 0, 365, 1));
                writeAtomic(new File(dir, CONFIG_FILE), cfg.toString().getBytes(StandardCharsets.UTF_8));
                addLog(state, "tự động " + (on ? "BẬT" : "TẮT") + " · mỗi " + cfg.optInt("intervalHours", 6)
                        + "h · hạn tối thiểu " + cfg.optInt("minValidityDays", 1) + "d");
                saveState();
            } catch (Exception e) {
                addLog(state, "lưu tự động lỗi: " + safe(e.getMessage()));
                saveState();
            }
        }
    }

    void maybeAutoCheck() {
        synchronized (lock) {
            JSONObject cfg = loadConfig();
            if (!cfg.optBoolean("auto", false) || busy) return;
            long last = state.optLong("lastCheck", 0L);
            long now = System.currentTimeMillis();
            long interval = clamp(cfg.optInt("intervalHours", 6), 1, 168, 6) * HOUR_MS;
            if (last > 0L && now - last < interval) return;
        }
        checkNow(true);
    }

    void checkNow(final boolean autoInstall) {
        synchronized (lock) {
            if (busy) return;
            busy = true;
            try {
                state.put("checking", true);
                state.put("checkingStarted", System.currentTimeMillis());
            } catch (Exception ignored) {}
            saveState();
        }
        Thread t = new Thread(new Runnable() {
            public void run() {
                runCheck(autoInstall);
            }
        }, "keybox-check");
        t.setDaemon(true);
        t.start();
    }

    void installBest() {
        synchronized (lock) {
            JSONObject best = state.optJSONObject("best");
            if (best == null) {
                addLog(state, "cài thất bại: chưa có keybox hợp lệ");
                saveState();
                return;
            }
            String sha = best.optString("sha256", "");
            if (!isSha256(sha) || !new File(dir, BEST_FILE).isFile()) {
                addLog(state, "cài thất bại: thiếu file keybox_best.xml");
                saveState();
                return;
            }
            queueCmd("install " + sha, "install", sha);
        }
    }

    void rollback() {
        synchronized (lock) {
            queueCmd("rollback", "rollback", "");
        }
    }

    String getStatus() {
        synchronized (lock) {
            reconcileDaemon();
            JSONObject out;
            try {
                out = new JSONObject(state.toString());
                out.put("config", loadConfig());
                out.put("serverTime", System.currentTimeMillis());
            } catch (Exception e) {
                out = state;
            }
            return out.toString();
        }
    }

    private void queueCmd(String line, String op, String sha) {
        try {
            writeAtomic(new File(dir, CMD_FILE), (line + "\n").getBytes(StandardCharsets.UTF_8));
            JSONObject li = new JSONObject();
            li.put("op", op);
            li.put("sha", sha);
            li.put("queuedAt", System.currentTimeMillis());
            li.put("status", "pending");
            li.put("message", "đã gửi daemon");
            state.put("lastInstall", li);
            addLog(state, "đã xếp hàng " + op + (sha.length() > 0 ? " " + sha.substring(0, Math.min(12, sha.length())) : ""));
            saveState();
        } catch (Exception e) {
            addLog(state, "gửi lệnh daemon lỗi: " + safe(e.getMessage()));
            saveState();
        }
    }

    private void reconcileDaemon() {
        JSONObject li = state.optJSONObject("lastInstall");
        if (li == null) return;
        String status = li.optString("status", "");
        String raw = readText(new File(dir, STATUS_FILE), 4096).trim();
        long now = System.currentTimeMillis();
        if ("pending".equals(status)) {
            long queued = li.optLong("queuedAt", 0L);
            File sf = new File(dir, STATUS_FILE);
            boolean fresh = sf.isFile() && sf.lastModified() >= queued;
            if (raw.length() > 0 && fresh) {
                int bar = raw.indexOf('|');
                String kind = bar >= 0 ? raw.substring(0, bar) : raw;
                String msg = bar >= 0 ? raw.substring(bar + 1) : "";
                try {
                    li.put("status", "ok".equals(kind) ? "ok" : "err");
                    li.put("message", msg);
                    li.put("doneAt", now);
                    addLog(state, ("ok".equals(kind) ? "daemon: " : "daemon lỗi: ") + msg);
                    lastDaemonRaw = raw;
                    saveState();
                } catch (Exception ignored) {}
                return;
            }
            if (queued > 0L && now - queued > PENDING_TIMEOUT_MS) {
                try {
                    li.put("status", "err");
                    li.put("message", "timeout chờ daemon root");
                    li.put("doneAt", now);
                    addLog(state, "daemon không phản hồi sau " + (PENDING_TIMEOUT_MS / 1000) + "s");
                    saveState();
                } catch (Exception ignored) {}
            }
        } else if (raw.length() > 0 && !raw.equals(lastDaemonRaw)) {
            lastDaemonRaw = raw;
        }
    }

    private void runCheck(boolean autoInstall) {
        try {
            JSONObject cfg = loadConfig();
            final List<String> events = new ArrayList<String>();
            int minDays = clamp(cfg.optInt("minValidityDays", 1), 0, 365, 1);
            long now = System.currentTimeMillis();
            JSONObject pendingInstall = null;
            Rev rev = loadRevocation(now);
            Map<String, String> revoked = rev.entries;

            JSONArray results = new JSONArray();
            JSONObject bestObj = null;
            String bestXml = null;

            JSONArray sources = cfg.optJSONArray("sources");
            int count = sources == null ? 0 : sources.length();
            for (int i = 0; i < count; i++) {
                JSONObject src = sources.optJSONObject(i);
                if (src == null || !src.optBoolean("enabled", true)) continue;
                Eval ev = evaluateSource(src, revoked, minDays, now);
                JSONObject res = ev.res;
                results.put(res);
                if (res.optBoolean("valid", false) && ev.xml != null) {
                    JSONObject cand = new JSONObject(res.toString());
                    cand.put("xmlFile", BEST_FILE);
                    if (bestObj == null || better(cand, bestObj)) {
                        bestObj = cand;
                        bestXml = ev.xml;
                    }
                }
            }

            try {
                if (bestObj != null && bestXml != null) {
                    writeAtomic(new File(dir, BEST_FILE), bestXml.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception e) {
                bestObj = null;
                events.add("ghi keybox_best.xml lỗi: " + safe(e.getMessage()));
            }

            JSONObject current = probeCurrent(revoked, minDays, now);

            if (bestObj != null) {
                String bestSha = bestObj.optString("sha256", "");
                bestObj.put("minNotAfter", bestObj.optLong("expiresAt", 0L));
            }

            if (autoInstall && bestObj != null) {
                boolean should = shouldAutoInstall(current, bestObj, revoked != null);
                if (should) {
                    String sha = bestObj.optString("sha256", "");
                    if (isSha256(sha)) {
                        try {
                            writeAtomic(new File(dir, CMD_FILE), ("install " + sha + "\n").getBytes(StandardCharsets.UTF_8));
                            JSONObject li = new JSONObject();
                            li.put("op", "install");
                            li.put("sha", sha);
                            li.put("queuedAt", System.currentTimeMillis());
                            li.put("status", "pending");
                            li.put("message", "auto-check đã gửi daemon");
                            pendingInstall = li;
                            events.add("auto cài keybox " + sha.substring(0, 12) + " từ " + bestObj.optString("name", "?"));
                        } catch (Exception e) {
                            events.add("auto gửi lệnh lỗi: " + safe(e.getMessage()));
                        }
                    }
                }
            }

            int validCount = 0;
            for (int i = 0; i < results.length(); i++) {
                if ("VALID".equals(results.optJSONObject(i).optString("status", ""))) validCount++;
            }
            events.add("kiểm tra xong: " + validCount + "/" + results.length() + " nguồn hợp lệ · revocation "
                    + rev.status + " · hiện tại " + current.optString("status", current.optString("code", "?")));
            synchronized (lock) {
                state.put("checking", false);
                state.put("lastCheck", now);
                state.put("lastCheckUtc", KeyboxValidator.utc(now));
                state.put("revocationStatus", rev.status);
                state.put("revocationFetched", rev.fetchedAt);
                state.put("revocationFetchedUtc", KeyboxValidator.utc(rev.fetchedAt));
                state.put("revocationCount", rev.count);
                state.put("results", results);
                state.put("current", current);
                if (bestObj != null) state.put("best", bestObj);
                else state.remove("best");
                if (pendingInstall != null) state.put("lastInstall", pendingInstall);
                for (String ev : events) addLog(state, ev);
                busy = false;
                saveState();
            }
        } catch (Exception e) {
            synchronized (lock) {
                try {
                    state.put("checking", false);
                    addLog(state, "kiểm tra lỗi: " + safe(e.getMessage()));
                } catch (Exception ignored) {}
                busy = false;
                saveState();
            }
        }
    }

    private static final class Eval {
        JSONObject res;
        String xml;
    }

    private static JSONObject baseRes(JSONObject src) throws Exception {
        JSONObject res = new JSONObject();
        res.put("sourceId", src.optString("id", "source"));
        res.put("name", src.optString("name", "source"));
        res.put("url", src.optString("url", ""));
        res.put("priority", src.optInt("priority", 99));
        res.put("checkedAt", System.currentTimeMillis());
        return res;
    }

    private static void applyValidation(JSONObject res, KeyboxValidator.Result vr) throws Exception {
        res.put("valid", vr.valid);
        res.put("reason", vr.reason);
        res.put("detail", vr.detail);
        res.put("sha256", vr.sha256);
        res.put("serial", vr.serial);
        res.put("subject", vr.subject);
        res.put("rootSubject", vr.rootSubject);
        res.put("expiresUtc", vr.expiresUtc);
        res.put("expiresAt", vr.minNotAfter);
        res.put("daysLeft", vr.daysLeft);
        res.put("strongBox", vr.strongBox);
        res.put("deviceId", vr.deviceId);
        res.put("algorithm", vr.algorithm);
        res.put("unverifiedRevocation", vr.unverifiedRevocation);
        res.put("status", statusOf(vr));
    }

    private Eval evaluateSource(JSONObject src, Map<String, String> revoked, int minDays, long now) throws Exception {
        if ("evoker".equals(src.optString("format", "auto"))) {
            return evaluateEvoker(src, revoked, minDays, now);
        }
        Eval ev = new Eval();
        JSONObject res = baseRes(src);
        ev.res = res;
        String id = src.optString("id", "source");
        String url = src.optString("url", "");
        try {
            File cacheFile = cacheFile(id, "keybox_cache_");
            File etagFile = cacheFile(id, "keybox_etag_");
            String etag = readText(etagFile, 512).trim();
            byte[] payload;
            KeyboxDownloader.Response resp = KeyboxDownloader.fetch(url, etag, DOWNLOAD_TIMEOUT_MS, MAX_DOWNLOAD_BYTES);
            if (resp.status == 304) {
                if (!cacheFile.isFile()) throw new java.io.IOException("HTTP 304 nhưng không có cache");
                payload = readBytes(cacheFile, MAX_DOWNLOAD_BYTES);
                res.put("notModified", true);
            } else {
                payload = resp.body;
                writeAtomic(cacheFile, payload);
                if (resp.etag != null && resp.etag.length() > 0) {
                    writeAtomic(etagFile, resp.etag.getBytes(StandardCharsets.UTF_8));
                }
            }
            res.put("bytes", payload.length);
            String xml = KeyboxCodec.decode(payload, src.optString("format", "auto"));
            KeyboxValidator.Result vr = KeyboxValidator.validate(xml, revoked, now, minDays);
            applyValidation(res, vr);
            if (vr.valid) ev.xml = xml;
        } catch (Exception e) {
            res.put("status", "ERROR");
            res.put("valid", false);
            res.put("reason", "FETCH");
            res.put("detail", safe(e.getMessage()));
        }
        return ev;
    }

    private Eval evaluateEvoker(JSONObject src, Map<String, String> revoked, int minDays, long now) {
        Eval out = new Eval();
        JSONObject res;
        try {
            res = baseRes(src);
        } catch (Exception e) {
            res = new JSONObject();
        }
        out.res = res;
        String indexUrl = src.optString("url", "");
        try {
            KeyboxDownloader.Response idx = KeyboxDownloader.fetch(indexUrl, null, DOWNLOAD_TIMEOUT_MS, 512 * 1024);
            if (idx.status != 200) throw new java.io.IOException("index HTTP " + idx.status);
            String body = new String(idx.body, StandardCharsets.UTF_8).trim();
            JSONArray arr;
            if (body.startsWith("[")) {
                arr = new JSONArray(body);
            } else {
                JSONObject root = new JSONObject(body);
                arr = root.optJSONArray("entries");
                if (arr == null) arr = root.optJSONArray("keys");
            }
            if (arr == null) throw new java.io.IOException("index has no entries");
            final List<JSONObject> candidates = new ArrayList<JSONObject>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String file = item.optString("file", "").trim();
                if (file.length() == 0) continue;
                if (item.optBoolean("crl_revoked", false)) continue;
                if (item.has("chain_ok") && !item.optBoolean("chain_ok", true)) continue;
                if (item.has("key_match") && !item.optBoolean("key_match", true)) continue;
                if ("expired".equalsIgnoreCase(item.optString("status", ""))) continue;
                candidates.add(item);
            }
            if (candidates.isEmpty()) throw new java.io.IOException("index has no usable entries");
            Collections.sort(candidates, new Comparator<JSONObject>() {
                public int compare(JSONObject a, JSONObject b) {
                    return b.optString("expires_at", "").compareTo(a.optString("expires_at", ""));
                }
            });
            int maxAttempts = Math.min(candidates.size(), 8);
            int tried = 0;
            JSONObject firstFail = null;
            Exception lastErr = null;
            String base = indexUrl;
            for (int i = 0; i < maxAttempts; i++) {
                JSONObject item = candidates.get(i);
                String file = item.optString("file", "");
                String keyUrl;
                try {
                    keyUrl = new java.net.URL(new java.net.URL(base), file).toString();
                } catch (Exception e) {
                    continue;
                }
                tried++;
                try {
                    KeyboxDownloader.Response kr = KeyboxDownloader.fetch(keyUrl, null, DOWNLOAD_TIMEOUT_MS, MAX_DOWNLOAD_BYTES);
                    if (kr.status != 200) throw new java.io.IOException("key HTTP " + kr.status);
                    String xml = KeyboxCodec.decode(kr.body, "auto");
                    KeyboxValidator.Result vr = KeyboxValidator.validate(xml, revoked, now, minDays);
                    JSONObject cand = baseRes(src);
                    applyValidation(cand, vr);
                    cand.put("entry", file);
                    cand.put("bytes", kr.body.length);
                    cand.put("indexCount", candidates.size());
                    cand.put("entriesTried", tried);
                    if (vr.valid) {
                        out.res = cand;
                        out.xml = xml;
                        return out;
                    }
                    if (firstFail == null) firstFail = cand;
                } catch (Exception e) {
                    lastErr = e;
                }
            }
            if (firstFail != null) {
                firstFail.put("indexCount", candidates.size());
                firstFail.put("entriesTried", tried);
                out.res = firstFail;
                return out;
            }
            throw lastErr != null ? lastErr : new java.io.IOException("no valid entries fetched");
        } catch (Exception e) {
            try {
                res.put("status", "ERROR");
                res.put("valid", false);
                res.put("reason", "FETCH");
                res.put("detail", safe(e.getMessage()));
            } catch (Exception ignored) {}
            out.res = res;
        }
        return out;
    }

    private boolean shouldAutoInstall(JSONObject current, JSONObject best, boolean revocationAvailable) {
        if (!current.optBoolean("ok", false)) return false;
        boolean curValid = current.optBoolean("valid", false);
        String bestSha = best.optString("sha256", "");
        String curSha = current.optString("sha256", "");
        if (bestSha.equals(curSha) && bestSha.length() > 0) return false;
        if (!curValid) return true;
        if (!revocationAvailable) return false;
        long bestEnd = best.optLong("expiresAt", 0L);
        long curEnd = current.optLong("expiresAt", 0L);
        return bestEnd >= curEnd + UPGRADE_MARGIN_MS;
    }

    private JSONObject probeCurrent(Map<String, String> revoked, int minDays, long now) {
        JSONObject out = new JSONObject();
        try {
            String cmd = "p=/data/adb/tricky_store/keybox.xml; if [ -f \"$p\" ]; then cat \"$p\"; else echo __KB_MISSING__; fi";
            String raw = suRead(cmd, 8000L);
            if (raw == null) {
                out.put("ok", false);
                out.put("code", "no_root");
                out.put("status", "NO_ROOT");
                return out;
            }
            if (raw.indexOf("__KB_MISSING__") >= 0 || raw.trim().length() == 0) {
                out.put("ok", false);
                out.put("code", "missing");
                out.put("status", "MISSING");
                return out;
            }
            KeyboxValidator.Result vr = KeyboxValidator.validate(raw, revoked, now, minDays);
            out.put("ok", true);
            out.put("valid", vr.valid);
            out.put("status", statusOf(vr));
            out.put("reason", vr.reason);
            out.put("detail", vr.detail);
            out.put("sha256", vr.sha256);
            out.put("serial", vr.serial);
            out.put("subject", vr.subject);
            out.put("expiresUtc", vr.expiresUtc);
            out.put("expiresAt", vr.minNotAfter);
            out.put("daysLeft", vr.daysLeft);
            out.put("strongBox", vr.strongBox);
            out.put("unverifiedRevocation", vr.unverifiedRevocation);
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("code", "probe");
                out.put("status", "ERROR");
                out.put("detail", safe(e.getMessage()));
            } catch (Exception ignored) {}
        }
        return out;
    }

    private static String statusOf(KeyboxValidator.Result vr) {
        if (vr.valid) return "VALID";
        if ("REVOKED".equals(vr.reason)) return "REVOKED";
        if ("EXPIRED".equals(vr.reason)) return "EXPIRED";
        if ("SOON".equals(vr.reason)) return "SOON";
        if ("NOT_YET_VALID".equals(vr.reason)) return "INVALID";
        return "INVALID";
    }

    private static boolean better(JSONObject a, JSONObject b) {
        long ea = a.optLong("expiresAt", 0L);
        long eb = b.optLong("expiresAt", 0L);
        if (ea != eb) return ea > eb;
        int pa = a.optInt("priority", 99);
        int pb = b.optInt("priority", 99);
        if (pa != pb) return pa < pb;
        boolean sa = a.optBoolean("strongBox", false);
        boolean sb = b.optBoolean("strongBox", false);
        if (sa != sb) return sa;
        return a.optString("sourceId", "").compareTo(b.optString("sourceId", "")) < 0;
    }

    static final class Rev {
        Map<String, String> entries;
        String status = "unavailable";
        long fetchedAt = 0L;
        int count = 0;
    }

    private Rev loadRevocation(long now) {
        Rev r = new Rev();
        File cache = new File(dir, REVOCATION_CACHE);
        long age = cache.isFile() ? now - cache.lastModified() : Long.MAX_VALUE;
        if (cache.isFile() && age >= 0L && age < REVOCATION_FRESH_MS) {
            Map<String, String> m = parseRevocation(readText(cache, MAX_REVOCATION_BYTES));
            if (m != null) {
                r.entries = m;
                r.status = "ok";
                r.fetchedAt = cache.lastModified();
                r.count = m.size();
                return r;
            }
        }
        try {
            KeyboxDownloader.Response resp = KeyboxDownloader.fetch(REVOCATION_URL, null, DOWNLOAD_TIMEOUT_MS, MAX_REVOCATION_BYTES);
            if (resp.status == 200) {
                String body = new String(resp.body, StandardCharsets.UTF_8);
                Map<String, String> m = parseRevocation(body);
                if (m != null) {
                    writeAtomic(cache, resp.body);
                    r.entries = m;
                    r.status = "ok";
                    r.fetchedAt = System.currentTimeMillis();
                    r.count = m.size();
                    return r;
                }
            }
        } catch (Exception ignored) {}
        if (cache.isFile() && age >= 0L && age <= REVOCATION_STALE_MS) {
            Map<String, String> m = parseRevocation(readText(cache, MAX_REVOCATION_BYTES));
            if (m != null) {
                r.entries = m;
                r.status = "stale";
                r.fetchedAt = cache.lastModified();
                r.count = m.size();
                return r;
            }
        }
        return r;
    }

    private static Map<String, String> parseRevocation(String body) {
        if (body == null || body.trim().length() == 0) return null;
        try {
            JSONObject root = new JSONObject(body);
            JSONObject entries = root.optJSONObject("entries");
            if (entries == null) return null;
            Map<String, String> map = new HashMap<String, String>();
            Iterator<String> it = entries.keys();
            while (it.hasNext()) {
                String key = it.next();
                JSONObject val = entries.optJSONObject(key);
                String reason = val == null ? "REVOKED" : val.optString("reason", val.optString("status", "REVOKED"));
                String norm = normalizeRevocationKey(key);
                if (norm.length() > 0) map.put(norm, reason);
            }
            return map;
        } catch (Exception e) {
            return null;
        }
    }

    private static String normalizeRevocationKey(String key) {
        if (key == null) return "";
        String k = key.trim().toLowerCase(Locale.US);
        if (k.matches("[0-9a-f]+")) return KeyboxValidator.normalizeSerialHex(k);
        return k;
    }

    private JSONObject loadConfig() {
        try {
            File f = new File(dir, CONFIG_FILE);
            if (f.isFile()) {
                JSONObject raw = new JSONObject(readText(f, 128 * 1024));
                JSONObject cfg = normalizeConfig(raw);
                if (raw.optInt("configVersion", 0) < 2) {
                    mergeDefaultSources(cfg);
                    try { writeAtomic(f, cfg.toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception ignored) {}
                }
                return cfg;
            }
        } catch (Exception ignored) {}
        return defaultConfig();
    }

    private void mergeDefaultSources(JSONObject cfg) {
        try {
            JSONArray src = cfg.optJSONArray("sources");
            if (src == null) {
                src = new JSONArray();
                cfg.put("sources", src);
            }
            Set<String> urls = new HashSet<String>();
            Set<String> ids = new HashSet<String>();
            int maxPriority = 0;
            for (int i = 0; i < src.length(); i++) {
                JSONObject s = src.optJSONObject(i);
                if (s == null) continue;
                urls.add(s.optString("url", ""));
                ids.add(s.optString("id", ""));
                if (s.optInt("priority", 0) > maxPriority) maxPriority = s.optInt("priority", 0);
            }
            JSONObject def = defaultConfig();
            JSONArray ds = def.optJSONArray("sources");
            if (ds != null) {
                for (int i = 0; i < ds.length() && src.length() < MAX_SOURCES; i++) {
                    JSONObject d = ds.optJSONObject(i);
                    if (d == null) continue;
                    String url = d.optString("url", "");
                    String id = d.optString("id", "");
                    if (urls.contains(url) || ids.contains(id)) continue;
                    JSONObject copy = new JSONObject(d.toString());
                    copy.put("priority", ++maxPriority);
                    src.put(copy);
                    urls.add(url);
                    ids.add(id);
                }
            }
            cfg.put("configVersion", 2);
        } catch (Exception ignored) {}
    }

    private static JSONObject defaultSource(String id, String name, String url, int priority, String format) throws Exception {
        JSONObject s = new JSONObject();
        s.put("id", id);
        s.put("name", name);
        s.put("url", url);
        s.put("enabled", true);
        s.put("priority", priority);
        s.put("format", format);
        return s;
    }

    private static JSONObject defaultConfig() {
        JSONObject cfg = new JSONObject();
        try {
            JSONArray arr = new JSONArray();
            arr.put(defaultSource("keyboxhub-rkp", "Keybox Hub RKP",
                    "https://keybox.hzzmonet.io.vn/api/download?profile=rkp", 1, "auto"));
            arr.put(defaultSource("keyboxhub", "Keybox Hub",
                    "https://keybox.hzzmonet.io.vn/api/download", 2, "auto"));
            arr.put(defaultSource("evoker-index", "Evoker Index",
                    "https://evoker.qzz.io/keys.json", 3, "evoker"));
            arr.put(defaultSource("evoker", "Evoker Direct",
                    "https://evoker.qzz.io/key", 4, "auto"));
            arr.put(defaultSource("yurikey", "Yurikey",
                    "https://raw.githubusercontent.com/Yurii0307/yurikey/main/key", 5, "auto"));
            cfg.put("sources", arr);
            cfg.put("auto", false);
            cfg.put("intervalHours", 6);
            cfg.put("minValidityDays", 1);
            cfg.put("configVersion", 2);
        } catch (Exception ignored) {}
        return cfg;
    }

    private JSONObject normalizeConfig(JSONObject in) {
        JSONObject out = new JSONObject();
        JSONArray srcOut = new JSONArray();
        JSONArray srcIn = in == null ? null : in.optJSONArray("sources");
        int n = srcIn == null ? 0 : srcIn.length();
        for (int i = 0; i < n && srcOut.length() < MAX_SOURCES; i++) {
            JSONObject s = srcIn.optJSONObject(i);
            if (s == null) continue;
            String url = s.optString("url", "").trim();
            String low = url.toLowerCase(Locale.US);
            if (!low.startsWith("https://") || url.length() > 2048) continue;
            try {
                JSONObject o = new JSONObject();
                String id = s.optString("id", "").trim();
                if (!id.matches("[A-Za-z0-9_-]{1,40}")) id = "s" + Long.toString(System.currentTimeMillis(), 36) + "-" + (++idCounter);
                o.put("id", id);
                String name = s.optString("name", "").trim();
                if (name.length() == 0) name = hostOf(url);
                if (name.length() > 60) name = name.substring(0, 60);
                o.put("name", name);
                o.put("url", url);
                o.put("enabled", s.optBoolean("enabled", true));
                o.put("priority", clamp(s.optInt("priority", i + 1), 1, 999, i + 1));
                String fmt = s.optString("format", "auto").trim().toLowerCase(Locale.US);
                if (!"auto".equals(fmt) && !"xml".equals(fmt) && !"base64".equals(fmt)
                        && !"gzip".equals(fmt) && !"zip".equals(fmt) && !"evoker".equals(fmt)) fmt = "auto";
                o.put("format", fmt);
                srcOut.put(o);
            } catch (Exception ignored) {}
        }
        try {
            out.put("sources", srcOut);
            out.put("auto", in != null && in.optBoolean("auto", false));
            out.put("intervalHours", clamp(in == null ? 6 : in.optInt("intervalHours", 6), 1, 168, 6));
            out.put("minValidityDays", clamp(in == null ? 1 : in.optInt("minValidityDays", 1), 0, 365, 1));
            out.put("configVersion", in == null ? 0 : in.optInt("configVersion", 0));
        } catch (Exception ignored) {}
        return out;
    }

    private void loadState() {
        try {
            File f = new File(dir, STATE_FILE);
            if (f.isFile()) {
                String raw = readText(f, 512 * 1024);
                if (raw.trim().length() > 0) state = new JSONObject(raw);
            }
        } catch (Exception ignored) {
            state = new JSONObject();
        }
        try {
            if (!state.has("results")) state.put("results", new JSONArray());
            if (!state.has("log")) state.put("log", new JSONArray());
            if (!state.has("checking")) state.put("checking", false);
        } catch (Exception ignored) {}
    }

    private void saveState() {
        try {
            synchronized (lock) {
                writeAtomic(new File(dir, STATE_FILE), state.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    private void addLog(JSONObject st, String msg) {
        try {
            JSONArray log = st.optJSONArray("log");
            if (log == null) {
                log = new JSONArray();
                st.put("log", log);
            }
            long now = System.currentTimeMillis();
            JSONObject e = new JSONObject();
            e.put("t", now);
            e.put("utc", KeyboxValidator.utc(now));
            e.put("m", safe(msg));
            JSONArray next = new JSONArray();
            next.put(e);
            int max = Math.min(log.length(), 29);
            for (int i = 0; i < max; i++) next.put(log.opt(i));
            st.put("log", next);
        } catch (Exception ignored) {}
    }

    private File cacheFile(String id, String prefix) {
        String safe = id.replaceAll("[^A-Za-z0-9_-]", "_");
        return new File(dir, prefix + safe + ".bin");
    }

    private static boolean isSha256(String s) {
        return s != null && s.matches("[0-9a-f]{64}");
    }

    private static int clamp(int v, int lo, int hi, int def) {
        if (v < lo || v > hi) {
            if (v == 0 && lo > 0) return def;
            if (v < lo) return lo;
            if (v > hi) return hi;
        }
        return v;
    }

    private static String hostOf(String url) {
        try {
            String h = new java.net.URL(url).getHost();
            return h == null || h.length() == 0 ? "source" : h;
        } catch (Exception e) {
            return "source";
        }
    }

    private static String safe(String s) {
        if (s == null) return "";
        if (s.length() > 240) s = s.substring(0, 240);
        return s.replace('\n', ' ').replace('\r', ' ');
    }

    private static void writeAtomic(File dst, byte[] data) throws Exception {
        File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(data);
            out.flush();
            try { out.getFD().sync(); } catch (Exception ignored) {}
        } finally {
            try { out.close(); } catch (Exception ignored) {}
        }
        try {
            tmp.setReadable(true, true);
            tmp.setWritable(true, true);
            tmp.setExecutable(false, false);
        } catch (Exception ignored) {}
        if (!tmp.renameTo(dst)) {
            FileOutputStream direct = new FileOutputStream(dst);
            try { direct.write(data); } finally { direct.close(); }
            tmp.delete();
        }
    }

    private static byte[] readBytes(File f, int max) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > max) throw new java.io.IOException("file too large");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
    }

    private static String readText(File f, int max) {
        try {
            if (!f.isFile()) return "";
            return new String(readBytes(f, max), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static String suRead(String cmd, long timeoutMs) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            final Process fp = p;
            Thread killer = new Thread(new Runnable() {
                public void run() {
                    try { Thread.sleep(timeoutMs); fp.destroy(); } catch (Exception ignored) {}
                }
            });
            killer.setDaemon(true);
            killer.start();
            InputStream in = p.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 4 * 1024 * 1024) break;
            }
            int code = p.waitFor();
            killer.interrupt();
            if (code != 0) return null;
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            try { if (p != null) p.destroy(); } catch (Exception ignored) {}
            return null;
        }
    }
}
