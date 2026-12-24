package com.local.ctrldeck;

/** Immutable snapshot of files/deck_state written by the daemon (v=1). */
public final class DeckState {
    public final long ts;
    public final boolean managerHidden;
    public final boolean usbOn;
    public final boolean propsClean;
    public final boolean bankOn;

    private DeckState(long ts, boolean managerHidden, boolean usbOn, boolean propsClean, boolean bankOn) {
        this.ts = ts;
        this.managerHidden = managerHidden;
        this.usbOn = usbOn;
        this.propsClean = propsClean;
        this.bankOn = bankOn;
    }

    /**
     * Parses deck_state text. Returns null when the text is null, incomplete,
     * malformed or not version 1. Unknown extra keys are ignored.
     */
    public static DeckState parse(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String version = null;
        String manager = null;
        String usb = null;
        String props = null;
        String bank = null;
        boolean hasTs = false;
        long ts = 0L;

        for (String line : raw.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            int eq = trimmed.indexOf('=');
            if (eq <= 0) return null;
            String key = trimmed.substring(0, eq).trim();
            String value = trimmed.substring(eq + 1).trim();
            switch (key) {
                case "v":
                    if (version != null) return null;
                    version = value;
                    break;
                case "ts":
                    if (hasTs) return null;
                    hasTs = true;
                    try {
                        ts = Long.parseLong(value);
                    } catch (NumberFormatException e) {
                        return null;
                    }
                    if (ts < 0L) return null;
                    break;
                case "manager":
                    if (manager != null) return null;
                    manager = value;
                    break;
                case "usb":
                    if (usb != null) return null;
                    usb = value;
                    break;
                case "props":
                    if (props != null) return null;
                    props = value;
                    break;
                case "bank":
                    if (bank != null) return null;
                    bank = value;
                    break;
                default:
                    // Unknown keys are ignored for forward compatibility.
                    break;
            }
        }

        if (!"1".equals(version) || !hasTs || manager == null || usb == null
                || props == null || bank == null) {
            return null;
        }
        boolean managerHidden;
        switch (manager) {
            case "hidden":
                managerHidden = true;
                break;
            case "visible":
                managerHidden = false;
                break;
            default:
                return null;
        }
        boolean usbOn;
        switch (usb) {
            case "on":
                usbOn = true;
                break;
            case "off":
                usbOn = false;
                break;
            default:
                return null;
        }
        boolean propsClean;
        switch (props) {
            case "clean":
                propsClean = true;
                break;
            case "raw":
                propsClean = false;
                break;
            default:
                return null;
        }
        boolean bankOn;
        switch (bank) {
            case "on":
                bankOn = true;
                break;
            case "off":
                bankOn = false;
                break;
            default:
                return null;
        }
        return new DeckState(ts, managerHidden, usbOn, propsClean, bankOn);
    }
}
