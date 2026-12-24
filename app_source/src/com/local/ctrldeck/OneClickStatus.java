package com.local.ctrldeck;

/** Parsed files/oneclick_status written by the daemon. */
public final class OneClickStatus {
    public enum Kind { IDLE, QUEUED, RUNNING, OK, ERROR }

    private static final OneClickStatus IDLE_STATUS =
            new OneClickStatus(Kind.IDLE, 0, "");

    public final Kind kind;
    public final int step;
    public final String message;

    private OneClickStatus(Kind kind, int step, String message) {
        this.kind = kind;
        this.step = step;
        this.message = message;
    }

    /**
     * Parses oneclick_status text. Unknown, null or empty text is IDLE and
     * never throws. Step is 1..7 only for RUNNING, otherwise 0.
     */
    public static OneClickStatus parse(String raw) {
        if (raw == null) return IDLE_STATUS;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return IDLE_STATUS;

        int bar = trimmed.indexOf('|');
        String tag = (bar >= 0 ? trimmed.substring(0, bar) : trimmed).trim();
        String msg = bar >= 0 ? trimmed.substring(bar + 1).trim() : "";

        Kind kind;
        switch (tag) {
            case "queued":
                kind = Kind.QUEUED;
                break;
            case "run":
                kind = Kind.RUNNING;
                break;
            case "ok":
                kind = Kind.OK;
                break;
            case "err":
                kind = Kind.ERROR;
                break;
            case "idle":
                return IDLE_STATUS;
            default:
                return IDLE_STATUS;
        }
        int step = kind == Kind.RUNNING ? parseStep(msg) : 0;
        return new OneClickStatus(kind, step, msg);
    }

    private static int parseStep(String msg) {
        if (msg.isEmpty()) return 0;
        int space = msg.indexOf(' ');
        String token = space >= 0 ? msg.substring(0, space) : msg;
        if (!token.endsWith("/7")) return 0;
        String num = token.substring(0, token.length() - 2);
        if (num.isEmpty()) return 0;
        for (int i = 0; i < num.length(); i++) {
            char c = num.charAt(i);
            if (c < '0' || c > '9') return 0;
        }
        int value;
        try {
            value = Integer.parseInt(num);
        } catch (NumberFormatException e) {
            return 0;
        }
        return value >= 1 && value <= 7 ? value : 0;
    }
}
