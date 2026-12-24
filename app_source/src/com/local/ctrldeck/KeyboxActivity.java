package com.local.ctrldeck;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** When the keybox runs out and which apps get it. */
public final class KeyboxActivity extends Activity implements StateRepo.Listener {
    private DeckApp app;
    private ListView list;
    private AppListAdapter adapter;
    private EditText search;
    private DownStrip down;
    private LinearLayout card;
    private TextView left;
    private TextView until;
    private Button sources;
    private Button again;
    private TextView others;

    private List<AppCatalog.App> all;
    private StateRepo.Snapshot snap;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        app = DeckApp.get(this);
        list = AppListAdapter.list(this);
        LinearLayout head = Ui.column(this);
        down = new DownStrip(this);
        head.addView(down);
        card = Ui.column(this);
        int p = Ui.dp(this, 24);
        card.setPadding(p, p, p, p);
        left = Ui.text(this, R.style.Verdict);
        left.setAccessibilityHeading(true);
        card.addView(left);
        until = Ui.text(this, R.style.Body);
        card.addView(until, Ui.lp(this, Ui.MATCH, Ui.WRAP, 4));
        LinearLayout buttons = new LinearLayout(this);
        sources = Ui.button(this, Ui.Kind.PRIMARY, getString(R.string.sources_title),
                () -> startActivity(new Intent(this, SourcesActivity.class)));
        again = Ui.button(this, Ui.Kind.TONAL, getString(R.string.keybox_again), () -> read(true));
        for (Button x : new Button[] {sources, again}) {
            x.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, Ui.MATCH, 1);
            if (x == again) bp.setMarginStart(Ui.dp(this, 8));
            buttons.addView(x, bp);
        }
        card.addView(buttons, Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
        head.addView(card);
        list.addHeaderView(head, null, false);
        others = Ui.text(this, R.style.RowSub);
        others.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));
        list.addFooterView(others, null, false);
        adapter = new AppListAdapter(this, app.catalog, R.string.keybox_given, this::onTick);
        list.setAdapter(adapter);

        Page page = new Page(this, R.string.keybox_title, true, list);
        search = Ui.search(this, getString(R.string.list_search));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void afterTextChanged(Editable e) {
                boolean empty = e.toString().trim().isEmpty();
                card.setVisibility(empty ? View.VISIBLE : View.GONE);
                submit();
                bind();
                list.setSelection(0);
            }
        });
        page.root.addView(search, 1, Ui.searchParams(this));
        show(null);
        bind();
    }

    @Override protected void onStart() {
        super.onStart();
        app.repo.addListener(this);
        app.catalog.load(apps -> {
            all = apps;
            submit();
            bind();
        });
        read(false);
    }

    @Override protected void onStop() {
        app.repo.removeListener(this);
        super.onStop();
    }

    @Override public void onChanged(StateRepo.Snapshot s) {
        boolean first = snap == null;
        snap = s;
        if (first) submit();
        bind();
        Feedback.timedOut(this, s);
    }

    private void read(boolean force) {
        if (force) show(null);
        app.probe.read(force, this::show);
    }

    /** @param i null while reading */
    private void show(KeyboxProbe.Info i) {
        Ui.enable(again, i != null);
        String title, detail = "";
        int bg = R.color.group, fg = R.color.text;
        if (i == null) {
            title = getString(R.string.keybox_reading);
        } else if (i.ok) {
            title = KbText.left(i.daysLeft, i.hoursLeft);
            detail = getString(R.string.keybox_until, KbText.date(i.expiresAt, null));
            if (i.level == Readiness.KbLevel.SOON) {
                bg = R.color.warn_bg;
                fg = R.color.on_warn;
            } else if (i.level == Readiness.KbLevel.EXPIRED) {
                bg = R.color.error_bg;
                fg = R.color.on_error_bg;
            }
        } else {
            title = getString(R.string.keybox_unknown);
            detail = getString(i.code.equals("no_root") ? R.string.need_root
                    : i.code.equals("missing") ? R.string.keybox_missing : R.string.keybox_unreadable);
        }
        Ui.set(left, title);
        Ui.set(until, detail);
        left.setTextColor(getColor(fg));
        until.setTextColor(getColor(bg == R.color.group ? R.color.text2 : fg));
        card.setBackground(Ui.shape(getColor(bg), Ui.dp(this, 28)));
        // On a tinted card the theme's own button colours would clash.
        boolean plain = bg == R.color.group;
        paint(sources, plain ? R.color.primary : fg, plain ? R.color.on_primary : bg);
        paint(again, plain ? R.color.tonal : R.color.group, plain ? R.color.on_tonal : R.color.text);
    }

    private void paint(Button b, int bg, int fg) {
        b.setBackground(Ui.ripple(this, Ui.shape(getColor(bg), Ui.dp(this, 28))));
        b.setTextColor(getColor(fg));
    }

    private void submit() {
        if (all == null || snap == null) return;
        adapter.submit(all, snap.keyboxPkgs, search.getText().toString().trim());
    }

    private void bind() {
        down.setVisibility(snap != null && snap.serviceDown ? View.VISIBLE : View.GONE);
        if (all == null || snap == null) {
            Ui.set(others, "");
            return;
        }
        adapter.update(list, snap.keyboxPkgs, snap.serviceDown || snap.preparing());
        Set<String> rest = new LinkedHashSet<>(snap.keyboxPkgs);
        for (AppCatalog.App a : all) rest.remove(a.pkg);
        Ui.set(others, rest.isEmpty() || !search.getText().toString().trim().isEmpty() ? "" : getString(R.string.keybox_others, rest.size()));
    }

    private void onTick(AppCatalog.App a) {
        boolean on = !snap.keyboxPkgs.contains(a.pkg);
        app.repo.setKeybox(a.pkg, on);
        Snack.show(this, getString(on ? R.string.keybox_added : R.string.keybox_removed, a.label), R.string.undo,
                () -> app.repo.setKeybox(a.pkg, !on));
    }
}
