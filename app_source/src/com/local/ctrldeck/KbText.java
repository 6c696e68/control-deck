package com.local.ctrldeck;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.TimeZone;

/** User-visible keybox expiry text and local-time date formatting. */
public final class KbText {
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.ROOT);

    private KbText() {}

    /**
     * Formats remaining keybox lifetime. Positive days win over hours.
     * Negative days or hours read as expired; zero hours with zero days
     * means under one hour left.
     */
    public static String left(long daysLeft, long hoursLeft) {
        if (daysLeft < 0L || hoursLeft < 0L) return "Đã hết hạn";
        if (daysLeft > 0L) return "Còn " + daysLeft + " ngày";
        if (hoursLeft > 0L) return "Còn " + hoursLeft + " giờ";
        return "Còn dưới 1 giờ";
    }

    /** Formats epochMs as dd/MM/yyyy HH:mm in tz (device default when tz is null). */
    public static String date(long epochMs, TimeZone tz) {
        TimeZone zone = tz != null ? tz : TimeZone.getDefault();
        ZoneId zoneId = zone.toZoneId();
        return DATE_FORMAT.withZone(zoneId).format(Instant.ofEpochMilli(epochMs));
    }
}
