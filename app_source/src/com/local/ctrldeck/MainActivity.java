package com.local.ctrldeck;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;

/** The verdict, the switches behind it and the way to the other screens. */
public final class MainActivity extends Activity implements StateRepo.Listener {
    private DeckApp app;
    private StatusCard card;
    private Row manager;
    private Row props;
    private Row usb;
    private Row banks;
    private Row keybox;
    private PrepareSheet sheet;

    private StateRepo.Snapshot snap;
    private List<AppCatalog.App> all;
    private KeyboxProbe.Info info;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        app = DeckApp.get(this);
        LinearLayout body = Ui.column(this);
        card = new StatusCard(this, app.catalog);
        card.setOnAction(this::onCard);
        card.setOnOpen(a -> Feedback.open(this, a));
        body.addView(card, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        body.addView(Ui.label(this, getString(R.string.main_conditions)), Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
        manager = new Row(this).symbol(R.drawable.ic_visibility_off)
                .toggle(on -> app.repo.send(StateRepo.Cmd.MANAGER, on));
        props = new Row(this).symbol(R.drawable.ic_smartphone)
                .toggle(on -> app.repo.send(StateRepo.Cmd.PROPS, on));
        usb = new Row(this).symbol(R.drawable.ic_usb).toggle(on -> app.repo.send(StateRepo.Cmd.USB, on));
        body.addView(new Group(this).add(manager).add(props).add(usb));

        banks = new Row(this).symbol(R.drawable.ic_account_balance).chevron();
        banks.setOnClickListener(v -> startActivity(new Intent(this, BankActivity.class)));
        keybox = new Row(this).symbol(R.drawable.ic_key).chevron();
        keybox.setOnClickListener(v -> startActivity(new Intent(this, KeyboxActivity.class)));
        body.addView(new Group(this).add(banks).add(keybox), Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
        new Page(this, R.string.app_name, false, Page.scroll(body));
        bind();
        if (b == null) app.io.execute(() -> app.keybox().maybeAutoCheck());
    }

    @Override protected void onStart() {
        super.onStart();
        app.repo.addListener(this);
        app.catalog.load(apps -> {
            all = apps;
            bind();
        });
        app.probe.read(false, i -> {
            info = i;
            bind();
        });
    }

    @Override protected void onStop() {
        app.repo.removeListener(this);
        super.onStop();
    }

    @Override public void onChanged(StateRepo.Snapshot s) {
        snap = s;
        bind();
        if (sheet != null && sheet.isShowing()) sheet.bind(s);
        else Feedback.timedOut(this, s);
    }

    /** The chosen apps that are still installed. */
    private List<AppCatalog.App> chosen() {
        List<AppCatalog.App> l = new ArrayList<>();
        if (all == null || snap == null) return l;
        for (AppCatalog.App a : all) if (snap.selected.contains(a.pkg)) l.add(a);
        return l;
    }

    private void bind() {
        boolean down = snap != null && snap.serviceDown;
        DeckState s = snap == null || down ? null : snap.state;
        List<AppCatalog.App> apps = chosen();
        StatusCard.Model m = new StatusCard.Model();
        // Until the app list is here the count is unknown, and 0 would ask to choose apps again.
        m.ready = Readiness.of(all == null ? null : s, down, info == null ? Readiness.KbLevel.UNKNOWN : info.level);
        if (snap != null) m.oneClick = snap.run();
        m.bankOn = s != null && s.bankOn;
        m.usbOn = s != null && s.usbOn;
        m.count = apps.size();
        m.open = apps;
        String left = info == null ? getString(R.string.keybox_reading)
                : info.ok ? KbText.left(info.daysLeft, info.hoursLeft) : getString(R.string.keybox_unknown);
        m.keybox = getString(R.string.card_keybox, left);
        card.bind(m);

        boolean locked = s == null || snap.preparing();
        row(manager, StateRepo.Cmd.MANAGER, s != null && s.managerHidden, locked, R.string.main_manager,
                R.string.hiding, R.string.unhiding, R.string.hidden, R.string.manager_visible);
        boolean held = m.bankOn && !snap.pending.containsKey(StateRepo.Cmd.PROPS);
        row(props, StateRepo.Cmd.PROPS, s != null && s.propsClean, locked || held, R.string.main_props,
                R.string.hiding, R.string.unhiding, held ? R.string.props_held : R.string.hidden,
                R.string.props_visible);
        row(usb, StateRepo.Cmd.USB, m.usbOn, locked, R.string.main_usb,
                R.string.turning_on, R.string.turning_off, R.string.usb_on, R.string.usb_off);

        String count = apps.isEmpty() ? getString(R.string.bank_none) : getString(R.string.bank_count, apps.size());
        banks.texts(getString(R.string.bank_title), s == null || all == null ? null : count + " · " + getString(
                !m.bankOn ? R.string.bank_is_off : m.usbOn ? R.string.bank_mode_paused : R.string.bank_is_on));
        keybox.texts(getString(R.string.keybox_title), left);
    }

    /** @param toOn what the row says while the switch waits to turn on; {@code on} once it is on */
    private void row(Row row, StateRepo.Cmd cmd, boolean now, boolean locked, int title,
            int toOn, int toOff, int on, int off) {
        Boolean want = snap == null ? null : snap.pending.get(cmd);
        boolean known = snap != null && snap.state != null && !snap.serviceDown;
        row.texts(getString(title), want != null ? getString(want ? toOn : toOff)
                : known ? getString(now ? on : off) : null);
        row.check(want != null ? want : now, want != null, known);
        row.lock(locked);
    }

    private void onCard(StatusCard.Action a) {
        switch (a) {
            case PREPARE:
                sheet = PrepareSheet.start(this, chosen());
                break;
            case PROGRESS:
                sheet = new PrepareSheet(this, chosen());
                sheet.bind(snap);
                sheet.show();
                break;
            case PICK:
                startActivity(new Intent(this, BankActivity.class));
                break;
            case KEYBOX:
                startActivity(new Intent(this, KeyboxActivity.class));
                break;
            case RESTART:
                app.repo.restartService();
                break;
        }
    }
}
