package com.local.ctrldeck;

import android.app.Activity;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;
import org.json.JSONObject;

/** The sheets for one keybox source: its details, or the form that adds a new one. */
final class SourceSheet {
    interface Added { void accept(String url, String name, boolean evoker); }

    private static final int MAX_URL = 2048;
    private static final int MAX_NAME = 60;

    private SourceSheet() {}

    /** @param res the last check of this source, or null */
    static Sheet details(Activity a, JSONObject src, JSONObject res, Runnable onDelete) {
        Sheet sheet = new Sheet(a);
        LinearLayout box = Ui.column(a);
        box.addView(Sheet.title(a, src.optString("name")));
        line(a, box, R.string.source_status, SourceText.status(a, src, res));
        if (res != null) line(a, box, R.string.source_reason, res.optBoolean("valid") ? "" : res.optString("detail"));
        line(a, box, R.string.source_url, src.optString("url"));
        line(a, box, R.string.source_priority, String.valueOf(src.optInt("priority")));
        String format = src.optString("format", "auto");
        line(a, box, R.string.source_format, "auto".equals(format) ? a.getString(R.string.source_format_auto) : format);
        if (res != null) {
            long end = res.optLong("expiresAt");
            line(a, box, R.string.source_expires, end > 0 ? KbText.date(end, null) : "");
            line(a, box, R.string.source_serial, res.optString("serial"));
            line(a, box, R.string.source_sha, res.optString("sha256"));
        }
        Button delete = Ui.button(a, Ui.Kind.TEXT, a.getString(R.string.source_delete), () -> {
            sheet.dismiss();
            Sheet.confirm(a, R.string.source_delete_title, a.getString(R.string.source_delete_body, src.optString("name")),
                    R.string.delete, R.string.cancel, true, onDelete);
        });
        delete.setTextColor(a.getColor(R.color.error));
        box.addView(delete, Ui.lp(a, Ui.MATCH, Ui.WRAP, 24));
        sheet.setContent(box);
        sheet.show();
        return sheet;
    }

    private static void line(Activity a, LinearLayout box, int name, String value) {
        if (value.isEmpty()) return;
        TextView n = Ui.text(a, R.style.RowSub);
        n.setText(name);
        box.addView(n, Ui.lp(a, Ui.MATCH, Ui.WRAP, 16));
        TextView v = Ui.text(a, R.style.Body);
        v.setText(value);
        v.setTextColor(a.getColor(R.color.text));
        v.setTextIsSelectable(true);
        box.addView(v, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
    }

    /** @param urls addresses already in the list */
    static Sheet add(Activity a, Set<String> urls, Added onAdd) {
        Sheet sheet = new Sheet(a);
        LinearLayout box = Ui.column(a);
        box.addView(Sheet.title(a, a.getString(R.string.source_add_title)));
        EditText url = Ui.field(a, "https://");
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setContentDescription(a.getString(R.string.source_url));
        TextView error = Ui.text(a, R.style.RowSub);
        error.setTextColor(a.getColor(R.color.error));
        error.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), 0);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        error.setVisibility(View.GONE);
        EditText name = Ui.field(a, a.getString(R.string.source_name));
        name.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(MAX_NAME)});
        box.addView(url, Ui.lp(a, Ui.MATCH, Ui.WRAP, 16));
        box.addView(error, Ui.lp(a, Ui.MATCH, Ui.WRAP, 4));
        box.addView(name, Ui.lp(a, Ui.MATCH, Ui.WRAP, 12));

        boolean[] evoker = new boolean[1];
        Row[] format = new Row[1];
        format[0] = new Row(a).texts(a.getString(R.string.source_evoker), a.getString(R.string.source_evoker_sub))
                .toggle(on -> {
                    evoker[0] = on;
                    format[0].check(on, false, true);
                });
        box.addView(format[0], Ui.lp(a, Ui.MATCH, Ui.WRAP, 12));
        box.addView(Ui.button(a, Ui.Kind.PRIMARY, a.getString(R.string.source_add), () -> {
            String u = url.getText().toString().trim();
            int wrong = check(u, urls);
            Ui.set(error, wrong == 0 ? "" : a.getString(wrong));
            if (wrong != 0) {
                Motion.reject(url);
                url.requestFocus();
                return;
            }
            sheet.dismiss();
            onAdd.accept(u, name.getText().toString().trim(), evoker[0]);
        }), Ui.lp(a, Ui.MATCH, Ui.WRAP, 24));
        sheet.setContent(box);
        sheet.show();
        return sheet;
    }

    /** The message for a bad address, or 0. */
    private static int check(String url, Set<String> urls) {
        if (url.isEmpty()) return R.string.source_url_empty;
        if (!url.toLowerCase(Locale.ROOT).startsWith("https://")) return R.string.source_url_https;
        if (url.length() > MAX_URL) return R.string.source_url_bad;
        try {
            String host = new URI(url).getHost();
            if (host == null || host.isEmpty()) return R.string.source_url_bad;
        } catch (URISyntaxException e) {
            return R.string.source_url_bad;
        }
        return urls.contains(url) ? R.string.source_url_twice : 0;
    }
}
