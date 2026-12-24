package com.local.ctrldeck;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

/**
 * Shows the components with made-up data. Extras: page, night (bool), font (percent).
 * Never talks to the daemon and never runs a command.
 */
public final class DemoActivity extends Activity {
    private static boolean night;
    private static int font = 100;
    private static String page = "not_ready";

    private AppCatalog catalog;
    private Sheet sheet;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Configuration c = new Configuration();
        c.fontScale = font / 100f;
        c.uiMode = Configuration.UI_MODE_TYPE_NORMAL
                | (night ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        applyOverrideConfiguration(c);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean n = night;
        int f = font;
        read(getIntent());
        if (n != night || f != font) {
            recreate();
            return;
        }
        catalog = new AppCatalog(this, Executors.newSingleThreadExecutor());
        build();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        read(i);
        recreate();
    }

    private void read(Intent i) {
        night = i.getBooleanExtra("night", night);
        font = i.getIntExtra("font", font);
        if (i.hasExtra("page")) page = i.getStringExtra("page");
    }

    private void build() {
        switch (page) {
            case "list": list(false); break;
            case "empty": list(true); break;
            case "progress":
                main("preparing");
                progress("run|4/7 keybox");
                break;
            case "failed":
                main("not_ready");
                progress("err|loi");
                break;
            case "confirm":
                main("ready");
                sheet = Sheet.confirm(this, R.string.demo_bank_title, getString(R.string.demo_bank_body),
                        R.string.demo_bank_yes, R.string.demo_bank_no, true, () -> {});
                break;
            case "snack":
                main("ready");
                getWindow().getDecorView().post(() ->
                        Snack.show(this, getString(R.string.demo_snack), R.string.demo_undo, () -> {}));
                break;
            default: main(page); break;
        }
    }

    private List<AppCatalog.App> apps() {
        List<AppCatalog.App> l = new ArrayList<>();
        l.add(new AppCatalog.App("com.mbmobile", "MB Bank"));
        l.add(new AppCatalog.App("com.tpb.mb.gprsandroid", "TPBank Mobile"));
        l.add(new AppCatalog.App("vn.com.techcombank.bb.app", "Techcombank Mobile"));
        l.add(new AppCatalog.App("com.vnid", "VNeID"));
        return l;
    }

    private void main(String state) {
        boolean down = state.equals("down"), checking = state.equals("checking");
        boolean bad = state.equals("not_ready") || state.equals("preparing");
        boolean warn = state.equals("warn");
        DeckState s = checking || down ? null : DeckState.parse("v=1\nts=1\nmanager=" + (bad ? "visible" : "hidden")
                + "\nusb=" + (bad ? "on" : "off") + "\nprops=clean\nbank=" + (bad ? "off" : "on") + "\n");
        LinearLayout body = Ui.column(this);
        StatusCard card = new StatusCard(this, catalog);
        StatusCard.Model m = new StatusCard.Model();
        m.ready = Readiness.of(s, down, warn ? Readiness.KbLevel.SOON : Readiness.KbLevel.OK);
        m.count = 4;
        m.usbOn = bad;
        m.bankOn = !bad;
        m.keybox = "Keybox: " + KbText.left(3, 72);
        m.open = apps();
        if (state.equals("preparing")) m.oneClick = OneClickStatus.parse("run|4/7 keybox");
        card.bind(m);
        body.addView(card, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        body.addView(Ui.label(this, getString(R.string.demo_conditions)), Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
        Group g = new Group(this);
        Row manager = row(R.drawable.ic_visibility_off, R.string.demo_manager,
                bad ? R.string.demo_hiding : R.string.demo_hidden);
        manager.check(!checking && !down, bad, false);
        Row props = row(R.drawable.ic_smartphone, R.string.demo_props,
                bad ? R.string.demo_hidden : R.string.demo_held);
        props.check(!checking && !down, false, false);
        props.lock(!bad);
        Row usb = row(R.drawable.ic_usb, R.string.demo_usb, bad ? R.string.demo_usb_on : R.string.demo_usb_off);
        usb.check(bad, false, false);
        if (checking || down) {
            manager.lock(true);
            usb.lock(true);
        }
        g.add(manager).add(props).add(usb);
        body.addView(g);

        Group links = new Group(this);
        links.add(new Row(this).symbol(R.drawable.ic_account_balance)
                .texts(getString(R.string.demo_banks), getString(R.string.demo_banks_sub)).chevron());
        links.add(new Row(this).symbol(R.drawable.ic_key)
                .texts("Keybox", warn ? KbText.left(3, 72) : KbText.left(23, 552)).chevron());
        body.addView(links, Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
        for (int i = 0; i < links.getChildCount(); i++) links.getChildAt(i).setOnClickListener(v -> {});
        new Page(this, R.string.app_name, false, Page.scroll(body));
    }

    private Row row(int icon, int title, int sub) {
        Row[] r = new Row[1];
        r[0] = new Row(this).symbol(icon).texts(getString(title), getString(sub))
                .toggle(on -> r[0].check(on, false, true));
        return r[0];
    }

    private void list(boolean empty) {
        LinearLayout body = Ui.column(this);
        body.addView(Ui.search(this, getString(R.string.demo_search)), new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        if (empty) {
            TextView none = Ui.text(this, R.style.Body);
            none.setText(R.string.demo_none);
            none.setGravity(android.view.Gravity.CENTER);
            body.addView(none, Ui.lp(this, Ui.MATCH, Ui.WRAP, 48));
        } else {
            Row[] bank = new Row[1];
            bank[0] = new Row(this).texts(getString(R.string.demo_bank), getString(R.string.demo_bank_sub))
                    .toggle(on -> bank[0].check(on, false, true));
            bank[0].check(true, false, false);
            body.addView(new Group(this).add(bank[0]), Ui.lp(this, Ui.MATCH, Ui.WRAP, 16));
            List<AppCatalog.App> a = apps();
            body.addView(Ui.label(this, getString(R.string.demo_chosen)), Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
            body.addView(ticks(a, true));
            a.clear();
            a.add(new AppCatalog.App("com.vnpay.Agribank3g", "Agribank Plus"));
            a.add(new AppCatalog.App("com.VCB", getString(R.string.demo_long)));
            a.add(new AppCatalog.App("com.vietinbank.ipay", "VietinBank iPay"));
            body.addView(Ui.label(this, getString(R.string.demo_all)), Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
            body.addView(ticks(a, false));
        }
        Page p = new Page(this, R.string.demo_banks, true, Page.scroll(body));
        android.widget.Button go = Ui.button(this, Ui.Kind.PRIMARY,
                empty ? getString(R.string.demo_pick_one) : getString(R.string.action_prepare, 4), null);
        Ui.enable(go, !empty);
        p.bottomBar.addView(go, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        p.bottomBar.setVisibility(View.VISIBLE);
    }

    private Group ticks(List<AppCatalog.App> apps, boolean on) {
        Group g = new Group(this);
        for (AppCatalog.App app : apps) {
            Row[] r = new Row[1];
            r[0] = new Row(this).texts(app.label, null).tick(x -> r[0].check(x, false, true));
            r[0].icon.setVisibility(View.VISIBLE);
            catalog.icon(app, r[0].icon);
            r[0].check(on, false, false);
            g.add(r[0]);
        }
        return g;
    }

    private void progress(String status) {
        sheet = new Sheet(this);
        LinearLayout box = Ui.column(this);
        boolean failed = status.startsWith("err");
        box.addView(Sheet.title(this, getString(failed ? R.string.demo_failed : R.string.demo_preparing)));
        StepList steps = new StepList(this);
        steps.bind(OneClickStatus.parse("run|4/7 keybox"), false);
        steps.bind(OneClickStatus.parse(status), false);
        box.addView(steps, Ui.lp(this, Ui.MATCH, Ui.WRAP, 16));
        if (failed) {
            TextView why = Ui.text(this, R.style.Body);
            why.setText(R.string.demo_why);
            why.setTextColor(getColor(R.color.error));
            box.addView(why, Ui.lp(this, Ui.MATCH, Ui.WRAP, 8));
        }
        box.addView(Ui.button(this, failed ? Ui.Kind.PRIMARY : Ui.Kind.TONAL,
                getString(failed ? R.string.demo_retry : R.string.demo_hide), sheet::dismiss),
                Ui.lp(this, Ui.MATCH, Ui.WRAP, 16));
        sheet.setContent(box);
        sheet.show();
    }

    /** adb shell dumpsys activity com.local.ctrldeck.demo: measures what a screenshot only shows. */
    @Override public void dump(String prefix, java.io.FileDescriptor fd, java.io.PrintWriter w, String[] args) {
        int[] n = new int[3];
        walk(getWindow().getDecorView(), n, w);
        if (sheet != null) walk(sheet.getWindow().getDecorView(), n, w);
        contrast(w);
        w.println("AUDIT page=" + page + " night=" + night + " font=" + font + " scale="
                + getResources().getConfiguration().fontScale + " texts=" + n[0] + " touch=" + n[1] + " bad=" + n[2]);
    }

    private void walk(View v, int[] n, java.io.PrintWriter w) {
        if (v.getVisibility() != View.VISIBLE) return;
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        if (v instanceof TextView && ((TextView) v).getLayout() != null) {
            TextView t = (TextView) v;
            Layout l = t.getLayout();
            n[0]++;
            boolean cut = l.getHeight() + t.getTotalPaddingTop() + t.getTotalPaddingBottom() > t.getHeight() + 1;
            for (int i = 0; i < l.getLineCount(); i++) cut |= l.getEllipsisCount(i) > 0;
            View p = (View) t.getParent();
            boolean out = t.getRight() > p.getWidth() || t.getLeft() < 0 || t.getWidth() <= 0;
            if (cut || out) n[2]++;
            w.println((cut || out ? "CUT " : "TEXT ") + at[0] + "," + at[1] + " " + t.getWidth() + "x" + t.getHeight()
                    + " lines=" + l.getLineCount() + " " + t.getText().toString().replace('\n', '/'));
        }
        if (v.isClickable() && v.getWidth() > 0) {
            n[1]++;
            int min = Ui.dp(this, 48);
            if (v.getWidth() < min || v.getHeight() < min) {
                n[2]++;
                w.println("SMALL " + v.getClass().getSimpleName() + " " + v.getWidth() + "x" + v.getHeight());
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), n, w);
        }
    }

    private void contrast(java.io.PrintWriter w) {
        int[][] pairs = {
            {R.color.text, R.color.bg}, {R.color.text2, R.color.bg}, {R.color.primary, R.color.bg},
            {R.color.text, R.color.group}, {R.color.text2, R.color.group}, {R.color.text2, R.color.field},
            {R.color.text, R.color.sheet}, {R.color.text2, R.color.sheet}, {R.color.primary, R.color.sheet},
            {R.color.error, R.color.sheet}, {R.color.text, R.color.neutral}, {R.color.on_primary, R.color.primary},
            {R.color.on_tonal, R.color.tonal}, {R.color.on_hero, R.color.hero}, {R.color.on_error_bg, R.color.error_bg},
            {R.color.on_error, R.color.error}, {R.color.on_ok, R.color.ok_bg}, {R.color.on_warn, R.color.warn_bg},
            {R.color.on_snack, R.color.snack}, {R.color.snack_action, R.color.snack},
            {R.color.outline, R.color.group}, {R.color.primary, R.color.group},
            {R.color.primary, R.color.error_bg}, {R.color.primary, R.color.warn_bg}, {R.color.primary, R.color.hero},
            {R.color.tonal, R.color.ok_bg}, {R.color.tonal, R.color.hero}, {R.color.group, R.color.bg}};
        for (int[] p : pairs) {
            double a = android.graphics.Color.luminance(getColor(p[0])), b = android.graphics.Color.luminance(getColor(p[1]));
            w.println(String.format(java.util.Locale.ROOT, "RATIO %s on %s %.1f", getResources().getResourceEntryName(p[0]),
                    getResources().getResourceEntryName(p[1]), (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05)));
        }
    }
}
