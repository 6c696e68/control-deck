package com.local.ctrldeck;

import java.text.Normalizer;
import java.util.Locale;

/** Case- and Vietnamese-diacritic-insensitive substring search over app label and package. */
public final class TextMatch {
    private TextMatch() {}

    /**
     * Returns true when query matches label or package, ignoring case and
     * Vietnamese diacritics (including đ/Đ). An empty or null query matches all.
     */
    public static boolean matches(String query, String label, String pkg) {
        String q = fold(query);
        if (q.isEmpty()) return true;
        return fold(label).contains(q) || fold(pkg).contains(q);
    }

    private static String fold(String s) {
        if (s == null) return "";
        String lower = s.toLowerCase(Locale.ROOT).replace('đ', 'd');
        String nfd = Normalizer.normalize(lower, Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder(nfd.length());
        for (int i = 0; i < nfd.length(); i++) {
            char c = nfd.charAt(i);
            int type = Character.getType(c);
            if (type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK
                    || type == Character.ENCLOSING_MARK) {
                continue;
            }
            out.append(c);
        }
        return out.toString().trim();
    }
}
