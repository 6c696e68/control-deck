package com.local.ctrldeck;

import android.content.Context;
import org.json.JSONObject;

/** Words for what KeyboxManager reports about a keybox. */
final class SourceText {
    private SourceText() {}

    /** @param res the last check of this source, or null */
    static String status(Context c, JSONObject src, JSONObject res) {
        if (!src.optBoolean("enabled", true)) return c.getString(R.string.source_off);
        return res == null ? c.getString(R.string.source_unchecked) : status(c, res);
    }

    /** Works for a source result and for the keybox in use. */
    static String status(Context c, JSONObject r) {
        switch (r.optString("status")) {
            case "VALID": {
                String s = c.getString(R.string.status_valid) + " · " + left(r);
                return r.optBoolean("unverifiedRevocation")
                        ? s + " · " + c.getString(R.string.status_unverified) : s;
            }
            case "SOON": return c.getString(R.string.status_soon) + " · " + left(r);
            case "REVOKED": return c.getString(R.string.status_revoked);
            case "EXPIRED": return c.getString(R.string.status_expired);
            case "NO_ROOT": return c.getString(R.string.need_root);
            case "MISSING": return c.getString(R.string.keybox_missing);
            case "ERROR": return c.getString("FETCH".equals(r.optString("reason"))
                    ? R.string.status_network : R.string.keybox_unreadable);
            default: return c.getString(R.string.status_invalid);
        }
    }

    static String left(JSONObject r) {
        long ms = r.optLong("expiresAt") - System.currentTimeMillis();
        String s = KbText.left(Math.floorDiv(ms, 86_400_000L), Math.floorDiv(ms, 3_600_000L));
        return s.substring(0, 1).toLowerCase(java.util.Locale.ROOT) + s.substring(1);
    }

    /** "Serial 6a3f… · TEE", or nothing when the keybox could not be read. */
    static String serial(Context c, JSONObject r) {
        String s = r.optString("serial");
        if (s.isEmpty()) return "";
        return c.getString(R.string.serial, s.length() > 12 ? s.substring(0, 12) + "…" : s)
                + " · " + (r.optBoolean("strongBox") ? "StrongBox" : "TEE");
    }
}
