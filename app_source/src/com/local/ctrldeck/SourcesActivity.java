package com.local.ctrldeck;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Where keyboxes come from, the best one found, and the automatic check. */
public final class SourcesActivity extends Activity implements StateRepo.Listener {
    private static final int POLL_MS = 1000;
    private static final int MAX_SOURCES = 20;
    private static final int[] HOURS = {1, 2, 3, 6, 12, 24, 48, 72, 168};
    private static final int[] DAYS = {0, 1, 3, 7, 14, 30, 60, 90, 180, 365};

    /** One change of the settings at a time: each reads them, changes them and saves them. */
    private static final Object EDIT = new Object();

    private interface Edit { void apply(JSONObject config) throws JSONException; }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::load;
    private final List<String> shownIds = new ArrayList<>();
    private final List<Row> sourceRows = new ArrayList<>();

    private DeckApp app;
    private boolean started;
    private StateRepo.Snapshot snap;
    private KeyboxProbe.Info probe;
    /** What KeyboxManager last said; null until read. */
    private JSONObject state;
    private boolean installing;

    private DownStrip down;
    private Row current;
    private LinearLayout bestBox;
    private TextView bestText;
    private Button install;
    private Group sources;
    private Row auto;
    private Row hours;
    private Row days;
    private Row restore;
    private Row log;
    private Button check;
    private TextView last;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        app = DeckApp.get(this);
        LinearLayout body = Ui.column(this);
        down = new DownStrip(this);
        body.addView(down);
        body.addView(Ui.label(this, getString(R.string.sources_current)));
        current = new Row(this).texts(getString(R.string.keybox_reading), null);
        body.addView(new Group(this).add(current));

        bestBox = Ui.column(this);
        bestBox.addView(Ui.label(this, getString(R.string.sources_best)), Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
        LinearLayout best = Ui.column(this);
        int p = Ui.dp(this, 16);
        best.setPadding(p, p, p, p);
        best.setBackground(Ui.shape(getColor(R.color.group), Ui.dp(this, 24)));
        bestText = Ui.text(this, R.style.RowTitle);
        best.addView(bestText);
        install = Ui.button(this, Ui.Kind.TONAL, getString(R.string.sources_install), this::askInstall);
        best.addView(install, Ui.lp(this, Ui.MATCH, Ui.WRAP, 12));
        bestBox.addView(best);
        bestBox.setVisibility(View.GONE);
        body.addView(bestBox);

        body.addView(Ui.label(this, getString(R.string.sources_list)), Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
        sources = new Group(this);
        body.addView(sources);

        body.addView(Ui.label(this, getString(R.string.sources_auto)), Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
        auto = new Row(this).texts(getString(R.string.auto_check), getString(R.string.auto_check_sub))
                .toggle(on -> setAuto(on, null, null));
        hours = new Row(this).texts(getString(R.string.auto_hours), null);
        hours.setOnClickListener(v -> number(R.string.auto_hours, R.string.auto_hours_value, HOURS,
                config().optInt("intervalHours", 6), n -> setAuto(null, n, null)));
        days = new Row(this).texts(getString(R.string.auto_days), getString(R.string.auto_days_sub));
        days.setOnClickListener(v -> number(R.string.auto_days, R.string.auto_days_value, DAYS,
                config().optInt("minValidityDays", 1), n -> setAuto(null, null, n)));
        body.addView(new Group(this).add(auto).add(hours).add(days));

        restore = new Row(this).texts(getString(R.string.sources_restore), null).chevron();
        restore.setOnClickListener(v -> Sheet.confirm(this, R.string.restore_title, getString(R.string.restore_body),
                R.string.restore_yes, R.string.cancel, false, () -> run(KeyboxManager::rollback)));
        log = new Row(this).texts(getString(R.string.sources_log), null).chevron();
        log.setOnClickListener(v -> showLog());
        body.addView(new Group(this).add(restore).add(log), Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));

        Page page = new Page(this, R.string.sources_title, true, Page.scroll(body));
        check = Ui.button(this, Ui.Kind.PRIMARY, "", () -> run(k -> k.checkNow(false)));
        last = Ui.text(this, R.style.RowSub);
        last.setGravity(Gravity.CENTER_HORIZONTAL);
        page.bottomBar.addView(check, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        page.bottomBar.addView(last, Ui.lp(this, Ui.MATCH, Ui.WRAP, 8));
        page.bottomBar.setVisibility(View.VISIBLE);
        bind();
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        app.repo.addListener(this);
        readProbe(false);
        load();
    }

    @Override protected void onStop() {
        started = false;
        main.removeCallbacks(poll);
        app.repo.removeListener(this);
        super.onStop();
    }

    @Override public void onChanged(StateRepo.Snapshot s) {
        snap = s;
        bind();
    }

    private void readProbe(boolean force) {
        app.probe.read(force, i -> {
            probe = i;
            bind();
        });
    }

    // KeyboxManager, always off the main thread

    private void load() {
        run(k -> {});
    }

    /** Runs a command, then shows what the manager says afterwards. */
    private void run(Consumer<KeyboxManager> command) {
        app.io.execute(() -> {
            KeyboxManager k = app.keybox();
            command.accept(k);
            JSONObject s;
            try {
                s = new JSONObject(k.getStatus());
            } catch (JSONException e) {
                return;
            }
            main.post(() -> loaded(s));
        });
    }

    private void edit(Edit e) {
        run(k -> {
            synchronized (EDIT) {
                try {
                    JSONObject c = new JSONObject(k.getConfig());
                    e.apply(c);
                    k.saveConfig(c.toString());
                } catch (JSONException ignored) {
                    // The status read next shows that nothing changed.
                }
            }
        });
    }

    private void setAuto(Boolean on, Integer h, Integer d) {
        run(k -> {
            synchronized (EDIT) {
                try {
                    JSONObject c = new JSONObject(k.getConfig());
                    k.setAuto(on != null ? on : c.optBoolean("auto"), h != null ? h : c.optInt("intervalHours", 6),
                            d != null ? d : c.optInt("minValidityDays", 1));
                } catch (JSONException ignored) {
                    // The status read next shows that nothing changed.
                }
            }
        });
    }

    private void loaded(JSONObject s) {
        if (isDestroyed()) return;
        state = s;
        JSONObject li = s.optJSONObject("lastInstall");
        boolean pending = li != null && "pending".equals(li.optString("status"));
        if (installing && !pending && li != null) finished(li);
        installing = pending;
        bind();
        main.removeCallbacks(poll);
        if (started && (checking() || pending)) main.postDelayed(poll, POLL_MS);
    }

    private void finished(JSONObject li) {
        boolean ok = "ok".equals(li.optString("status")), back = "rollback".equals(li.optString("op"));
        if (ok) {
            Motion.confirm(check);
            Snack.show(this, getString(back ? R.string.restored : R.string.installed), 0, null);
            readProbe(true);
            // Only a new check tells the state of the keybox now in use.
            run(k -> k.checkNow(false));
            return;
        }
        Motion.reject(check);
        String m = li.optString("message");
        Snack.show(this, m.startsWith("timeout") ? getString(R.string.no_answer)
                : m.contains("backup") && back ? getString(R.string.restore_none)
                : getString(back ? R.string.restore_failed : R.string.install_failed, m), 0, null);
    }

    /** A check that was running when the app was killed never ends, so only this process counts. */
    private boolean checking() {
        if (state == null || !state.optBoolean("checking")) return false;
        long born = System.currentTimeMillis() - SystemClock.elapsedRealtime() + Process.getStartElapsedRealtime();
        return state.optLong("checkingStarted") >= born - 1000;
    }

    private JSONObject config() {
        JSONObject c = state == null ? null : state.optJSONObject("config");
        return c == null ? new JSONObject() : c;
    }

    // Showing it

    private void bind() {
        boolean isDown = snap != null && snap.serviceDown;
        boolean daemon = snap != null && snap.state != null && !isDown && !snap.preparing();
        down.setVisibility(isDown ? View.VISIBLE : View.GONE);
        boolean checking = checking();
        JSONObject cur = state == null ? null : state.optJSONObject("current");
        bindCurrent(cur);

        JSONObject best = state == null ? null : state.optJSONObject("best");
        boolean checked = state != null && state.optLong("lastCheck") > 0;
        bestBox.setVisibility(checked ? View.VISIBLE : View.GONE);
        boolean same = best != null && cur != null && !best.optString("sha256").isEmpty()
                && best.optString("sha256").equals(cur.optString("sha256"));
        Ui.set(bestText, best == null ? getString(R.string.best_none)
                : best.optString("name") + " · " + SourceText.left(best));
        install.setVisibility(best == null ? View.GONE : View.VISIBLE);
        install.setText(installing ? R.string.sources_installing : same ? R.string.sources_same : R.string.sources_install);
        Ui.enable(install, best != null && !same && !installing && !checking && daemon);

        JSONArray list = config().optJSONArray("sources");
        int enabled = bindSources(list == null ? new JSONArray() : list);

        auto.check(config().optBoolean("auto"), false, state != null);
        auto.lock(state == null);
        hours.value(getString(R.string.auto_hours_value, config().optInt("intervalHours", 6)));
        days.value(getString(R.string.auto_days_value, config().optInt("minValidityDays", 1)));
        for (Row r : new Row[] {hours, days, log}) r.lock(state == null);
        restore.lock(!daemon || installing || checking);

        check.setText(state == null ? getString(R.string.keybox_reading)
                : checking ? getString(R.string.checking, enabled) : getString(R.string.check_now));
        Ui.enable(check, state != null && !checking && !installing && enabled > 0);
        Ui.set(last, checked ? getString(R.string.last_check, KbText.date(state.optLong("lastCheck"), null)) : "");
    }

    private void bindCurrent(JSONObject cur) {
        if (cur != null) {
            current.texts(SourceText.status(this, cur), SourceText.serial(this, cur));
        } else if (probe != null) {
            // Never checked: the phone's own keybox can still be read.
            current.texts(probe.ok ? KbText.left(probe.daysLeft, probe.hoursLeft)
                    : getString(probe.code.equals("no_root") ? R.string.need_root
                    : probe.code.equals("missing") ? R.string.keybox_missing : R.string.keybox_unreadable),
                    getString(R.string.source_unchecked));
        }
    }

    /** Returns how many sources are switched on. */
    private int bindSources(JSONArray list) {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) ids.add(list.optJSONObject(i).optString("id"));
        if (state == null) return 0;
        // Same sources: keep the rows, or a switch would lose its animation half way.
        if (sources.getChildCount() == 0 || !ids.equals(shownIds)) {
            shownIds.clear();
            shownIds.addAll(ids);
            sources.removeAllViews();
            sourceRows.clear();
            for (String id : ids) {
                Row r = new Row(this).split(on -> enable(id, on), () -> details(id));
                sourceRows.add(r);
                sources.add(r);
            }
            Row add = new Row(this).symbol(R.drawable.ic_add).texts(getString(R.string.source_add),
                    ids.isEmpty() ? getString(R.string.sources_none) : null);
            add.setOnClickListener(v -> add());
            sources.add(add);
        }
        int enabled = 0;
        for (int i = 0; i < ids.size(); i++) {
            JSONObject src = list.optJSONObject(i);
            boolean on = src.optBoolean("enabled", true);
            if (on) enabled++;
            sourceRows.get(i).texts(src.optString("name"), SourceText.status(this, src, result(ids.get(i))));
            sourceRows.get(i).check(on, false, true);
        }
        return enabled;
    }

    private JSONObject result(String id) {
        JSONArray all = state.optJSONArray("results");
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject r = all.optJSONObject(i);
            if (r != null && id.equals(r.optString("sourceId"))) return r;
        }
        return null;
    }

    private JSONObject source(JSONObject config, String id) {
        JSONArray all = config.optJSONArray("sources");
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject s = all.optJSONObject(i);
            if (s != null && id.equals(s.optString("id"))) return s;
        }
        return null;
    }

    // What the user can do

    private void enable(String id, boolean on) {
        edit(c -> {
            JSONObject s = source(c, id);
            if (s != null) s.put("enabled", on);
        });
    }

    private void details(String id) {
        JSONObject src = source(config(), id);
        if (src == null) return;
        SourceSheet.details(this, src, result(id), () -> edit(c -> {
            JSONArray old = c.optJSONArray("sources"), left = new JSONArray();
            for (int i = 0; old != null && i < old.length(); i++) {
                JSONObject s = old.optJSONObject(i);
                if (s != null && !id.equals(s.optString("id"))) left.put(s);
            }
            c.put("sources", left);
        }));
    }

    private void add() {
        JSONArray now = config().optJSONArray("sources");
        Set<String> urls = new HashSet<>();
        for (int i = 0; now != null && i < now.length(); i++) urls.add(now.optJSONObject(i).optString("url"));
        if (urls.size() >= MAX_SOURCES) {
            Snack.show(this, getString(R.string.sources_full, MAX_SOURCES), 0, null);
            return;
        }
        SourceSheet.add(this, urls, (url, name, evoker) -> edit(c -> {
            JSONArray all = c.optJSONArray("sources");
            if (all == null) c.put("sources", all = new JSONArray());
            int priority = 0;
            for (int i = 0; i < all.length(); i++) {
                priority = Math.max(priority, all.optJSONObject(i).optInt("priority"));
            }
            // The manager fills in the id, and the host when the name is empty.
            all.put(new JSONObject().put("url", url).put("name", name).put("enabled", true)
                    .put("priority", priority + 1).put("format", evoker ? "evoker" : "auto"));
        }));
    }

    private void askInstall() {
        JSONObject best = state.optJSONObject("best"), cur = state.optJSONObject("current");
        if (best == null) return;
        long end = best.optLong("expiresAt"), old = cur == null ? 0 : cur.optLong("expiresAt");
        StringBuilder s = new StringBuilder(getString(R.string.install_body, best.optString("name"), KbText.date(end, null)));
        if (old > 0) {
            long more = Math.round((end - old) / 86_400_000.0);
            s.append('\n').append(more >= 0 ? getString(R.string.install_longer, more)
                    : getString(R.string.install_shorter, -more));
        }
        s.append("\n").append(getString(R.string.install_backup));
        Sheet.confirm(this, R.string.install_title, s, R.string.install_yes, R.string.cancel, false,
                () -> run(KeyboxManager::installBest));
    }

    private void number(int title, int format, int[] steps, int now, Consumer<Integer> onSave) {
        Sheet sheet = new Sheet(this);
        LinearLayout box = Ui.column(this);
        box.addView(Sheet.title(this, getString(title)));
        int[] n = {now};
        TextView value = Ui.text(this, R.style.Verdict);
        value.setGravity(Gravity.CENTER);
        value.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Button[] b = new Button[2];
        Runnable show = () -> {
            value.setText(getString(format, n[0]));
            Ui.enable(b[0], n[0] > steps[0]);
            Ui.enable(b[1], n[0] < steps[steps.length - 1]);
        };
        b[0] = Ui.button(this, Ui.Kind.TONAL, "−", () -> {
            for (int i = steps.length - 1; i >= 0; i--) {
                if (steps[i] < n[0]) {
                    n[0] = steps[i];
                    break;
                }
            }
            Motion.step(value);
            show.run();
        });
        b[1] = Ui.button(this, Ui.Kind.TONAL, "+", () -> {
            for (int s : steps) {
                if (s > n[0]) {
                    n[0] = s;
                    break;
                }
            }
            Motion.step(value);
            show.run();
        });
        b[0].setContentDescription(getString(R.string.less));
        b[1].setContentDescription(getString(R.string.more));
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        int size = Ui.dp(this, 64);
        line.addView(b[0], new LinearLayout.LayoutParams(size, Ui.WRAP));
        line.addView(value, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        line.addView(b[1], new LinearLayout.LayoutParams(size, Ui.WRAP));
        box.addView(line, Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
        box.addView(Ui.button(this, Ui.Kind.PRIMARY, getString(R.string.save), () -> {
            sheet.dismiss();
            onSave.accept(n[0]);
        }), Ui.lp(this, Ui.MATCH, Ui.WRAP, 24));
        show.run();
        sheet.setContent(box);
        sheet.show();
    }

    private void showLog() {
        Sheet sheet = new Sheet(this);
        LinearLayout box = Ui.column(this);
        box.addView(Sheet.title(this, getString(R.string.sources_log)));
        JSONArray lines = state.optJSONArray("log");
        int n = lines == null ? 0 : lines.length();
        if (n == 0) {
            TextView none = Ui.text(this, R.style.Body);
            none.setText(R.string.log_none);
            box.addView(none, Ui.lp(this, Ui.MATCH, Ui.WRAP, 16));
        }
        for (int i = 0; i < n; i++) {
            JSONObject l = lines.optJSONObject(i);
            if (l == null) continue;
            TextView when = Ui.text(this, R.style.RowSub);
            when.setText(KbText.date(l.optLong("t"), null));
            box.addView(when, Ui.lp(this, Ui.MATCH, Ui.WRAP, 16));
            TextView what = Ui.text(this, R.style.Body);
            what.setText(l.optString("m"));
            what.setTextColor(getColor(R.color.text));
            box.addView(what);
        }
        sheet.setContent(box);
        sheet.show();
    }
}
