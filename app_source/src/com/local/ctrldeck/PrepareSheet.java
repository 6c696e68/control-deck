package com.local.ctrldeck;

import android.app.Activity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Follows a one-click run step by step. The screen that shows it passes every snapshot on. */
final class PrepareSheet extends Sheet {
    private final Activity activity;
    private final List<AppCatalog.App> apps;
    private final TextView title;
    private final TextView detail;
    private final StepList steps;
    private final AppStrip open;
    private final Button main;
    private final Button hide;
    /** No answer came for this run. */
    private boolean lost;
    private boolean bound;

    PrepareSheet(Activity a, List<AppCatalog.App> apps) {
        super(a);
        activity = a;
        this.apps = apps;
        LinearLayout box = Ui.column(a);
        title = Sheet.title(a, "");
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        box.addView(title);
        detail = Ui.text(a, R.style.Body);
        box.addView(detail, Ui.lp(a, Ui.MATCH, Ui.WRAP, 8));
        steps = new StepList(a);
        box.addView(steps, Ui.lp(a, Ui.MATCH, Ui.WRAP, 16));
        int side = Ui.dp(a, 24);
        open = new AppStrip(a, DeckApp.get(a).catalog, side);
        open.setOnOpen(app -> Feedback.open(a, app));
        LinearLayout.LayoutParams op = Ui.lp(a, Ui.MATCH, Ui.WRAP, 16);
        op.setMargins(-side, op.topMargin, -side, 0);
        box.addView(open, op);
        main = Ui.button(a, Ui.Kind.PRIMARY, "", null);
        box.addView(main, Ui.lp(a, Ui.MATCH, Ui.WRAP, 16));
        hide = Ui.button(a, Ui.Kind.TONAL, a.getString(R.string.sheet_hide), this::dismiss);
        box.addView(hide, Ui.lp(a, Ui.MATCH, Ui.WRAP, 16));
        setContent(box);
    }

    /** Sends the command and opens the sheet on it. */
    static PrepareSheet start(Activity a, List<AppCatalog.App> apps) {
        PrepareSheet s = new PrepareSheet(a, apps);
        s.run();
        s.show();
        return s;
    }

    private void run() {
        lost = false;
        List<String> pkgs = new ArrayList<>();
        for (AppCatalog.App app : apps) pkgs.add(app.pkg);
        // The repo answers at once with a snapshot that says "queued".
        DeckApp.get(activity).repo.prepare(pkgs);
        bind(OneClickStatus.parse("queued|"), null, false);
    }

    void bind(StateRepo.Snapshot s) {
        // Nothing is running any more, yet no result came: the command or the daemon got lost.
        if (s.failed == StateRepo.Cmd.PREPARE || s.run().kind == OneClickStatus.Kind.IDLE) lost = true;
        else if (s.run().kind != OneClickStatus.Kind.QUEUED) lost = false;
        bind(s.run(), Readiness.of(s.state, false, Readiness.KbLevel.UNKNOWN), lost);
    }

    private void bind(OneClickStatus s, Readiness ready, boolean noAnswer) {
        boolean failed = noAnswer || s.kind == OneClickStatus.Kind.ERROR;
        boolean done = !failed && s.kind == OneClickStatus.Kind.OK;
        boolean met = done && ready != null && ready.level == Readiness.Level.READY;
        Ui.set(title, failed ? activity.getString(R.string.sheet_failed)
                : met ? activity.getString(R.string.card_ready)
                : done ? activity.getString(R.string.sheet_done)
                : activity.getString(R.string.sheet_preparing, apps.size()));
        Ui.set(detail, noAnswer ? activity.getString(R.string.no_answer)
                : failed ? reason(s.message)
                : done && !met && ready != null ? StatusCard.reasons(activity, ready) : "");
        detail.setTextColor(activity.getColor(failed ? R.color.error : R.color.text2));
        steps.bind(noAnswer ? OneClickStatus.parse("err|") : s, bound);
        bound = true;
        open.bind(met ? apps : Collections.emptyList());
        hide.setVisibility(failed || done ? View.GONE : View.VISIBLE);
        Ui.set(main, activity.getString(failed ? R.string.retry : R.string.sheet_close));
        if (!failed && !done) main.setVisibility(View.GONE);
        main.setOnClickListener(v -> {
            if (failed) run();
            else dismiss();
        });
    }

    private String reason(String message) {
        return activity.getString(message.contains("package") ? R.string.sheet_no_app : R.string.sheet_error, message);
    }
}
