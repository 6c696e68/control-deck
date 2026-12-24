package com.local.ctrldeck;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Which apps the one-click run prepares, and the switch that keeps the phone locked down. */
public final class BankActivity extends Activity implements StateRepo.Listener {
    private DeckApp app;
    private ListView list;
    private AppListAdapter adapter;
    private EditText search;
    private DownStrip down;
    private LinearLayout head;
    private Group bankGroup;
    private Row bank;
    private Button go;
    private TextView note;
    private PrepareSheet sheet;

    private List<AppCatalog.App> all;
    /** Null until both the saved selection and the app list are here. */
    private Set<String> chosen;
    private StateRepo.Snapshot snap;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        app = DeckApp.get(this);
        list = AppListAdapter.list(this);
        head = Ui.column(this);
        down = new DownStrip(this);
        head.addView(down);
        bank = new Row(this).texts(getString(R.string.bank_mode), getString(R.string.bank_mode_sub))
                .toggle(this::onBank);
        bank.lock(true);
        bankGroup = new Group(this).add(bank);
        head.addView(bankGroup);
        list.addHeaderView(head, null, false);
        adapter = new AppListAdapter(this, app.catalog, R.string.list_chosen, this::onTick);
        list.setAdapter(adapter);

        Page page = new Page(this, R.string.bank_title, true, list);
        search = Ui.search(this, getString(R.string.list_search));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void afterTextChanged(Editable e) {
                filter();
                list.setSelection(0);
            }
        });
        page.root.addView(search, 1, Ui.searchParams(this));
        go = Ui.button(this, Ui.Kind.PRIMARY, "", this::onGo);
        note = Ui.text(this, R.style.RowSub);
        note.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        page.bottomBar.addView(go, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        page.bottomBar.addView(note, Ui.lp(this, Ui.MATCH, Ui.WRAP, 8));
        page.bottomBar.setVisibility(View.VISIBLE);
        bind();
    }

    @Override protected void onStart() {
        super.onStart();
        app.repo.addListener(this);
        app.catalog.load(apps -> {
            all = apps;
            if (chosen != null) chosen.retainAll(packages());
            fill();
        });
    }

    @Override protected void onStop() {
        app.repo.removeListener(this);
        super.onStop();
    }

    @Override public void onChanged(StateRepo.Snapshot s) {
        boolean first = snap == null;
        snap = s;
        if (first) fill();
        bind();
        if (sheet != null && sheet.isShowing()) sheet.bind(s);
        else Feedback.timedOut(this, s);
    }

    private void fill() {
        if (all == null || snap == null) return;
        if (chosen == null) {
            chosen = new LinkedHashSet<>(snap.selected);
            chosen.retainAll(packages());
        }
        filter();
        bind();
    }

    private Set<String> packages() {
        Set<String> pkgs = new LinkedHashSet<>();
        for (AppCatalog.App a : all) pkgs.add(a.pkg);
        return pkgs;
    }

    private void filter() {
        if (chosen == null) return;
        String query = search.getText().toString().trim();
        bankGroup.setVisibility(query.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.submit(all, chosen, query);
    }

    private void bind() {
        boolean known = snap != null && snap.state != null && !snap.serviceDown;
        boolean preparing = snap != null && snap.preparing();
        boolean usbOn = known && snap.state.usbOn;
        down.setVisibility(snap != null && snap.serviceDown ? View.VISIBLE : View.GONE);

        Boolean want = snap == null ? null : snap.pending.get(StateRepo.Cmd.BANK);
        boolean on = want != null ? want : known && snap.state.bankOn;
        bank.check(on, want != null, snap != null);
        bank.lock(!known || preparing);
        bank.texts(getString(R.string.bank_mode), getString(want != null
                ? (want ? R.string.turning_on : R.string.turning_off)
                : on && usbOn ? R.string.bank_mode_paused
                : !on && usbOn ? R.string.bank_mode_usb : R.string.bank_mode_sub));

        int n = chosen == null ? 0 : chosen.size();
        go.setText(preparing ? getString(R.string.action_progress)
                : chosen == null ? getString(R.string.list_loading)
                : n == 0 ? getString(R.string.bank_pick_one) : getString(R.string.action_prepare, n));
        Ui.enable(go, preparing || (known && n > 0));
        Ui.set(note, usbOn && n > 0 && !preparing ? getString(R.string.note_adb) : "");
        if (chosen != null) adapter.update(list, chosen, preparing);
    }

    private void onTick(AppCatalog.App a) {
        if (!chosen.remove(a.pkg)) chosen.add(a.pkg);
        app.repo.select(new ArrayList<>(chosen));
        bind();
    }

    private void onBank(boolean on) {
        if (on) {
            app.repo.send(StateRepo.Cmd.BANK, true);
            return;
        }
        Sheet.confirm(this, R.string.bank_off_title, getString(R.string.bank_off_body), R.string.bank_off_yes,
                R.string.bank_off_no, true, () -> app.repo.send(StateRepo.Cmd.BANK, false));
    }

    private void onGo() {
        List<AppCatalog.App> picked = new ArrayList<>();
        for (AppCatalog.App a : all) if (chosen.contains(a.pkg)) picked.add(a);
        if (snap.preparing()) {
            sheet = new PrepareSheet(this, picked);
            sheet.bind(snap);
            sheet.show();
        } else {
            sheet = PrepareSheet.start(this, picked);
        }
    }
}
