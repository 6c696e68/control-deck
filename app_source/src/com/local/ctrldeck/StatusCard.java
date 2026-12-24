package com.local.ctrldeck;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** The answer at the top of the main screen: is the phone ready, and if not, why. */
final class StatusCard extends LinearLayout {
    enum Action { PREPARE, PICK, KEYBOX, RESTART, PROGRESS }

    /** Everything the card shows. */
    static final class Model {
        Readiness ready;
        OneClickStatus oneClick = OneClickStatus.parse(null);
        boolean bankOn;
        boolean usbOn;
        /** How many chosen apps are still installed. */
        int count;
        /** Time left, for the keybox warning. */
        CharSequence keybox = "";
        List<AppCatalog.App> open = Collections.emptyList();
    }

    private final GradientDrawable shape;
    private final ImageView icon;
    private final TextView title;
    private final TextView sub;
    private final Button primary;
    private final Button tonal;
    private final TextView note;
    private final AppStrip apps;

    private Consumer<Action> onAction = a -> {};
    private Action action;
    private ValueAnimator tint;
    private int color;
    private int iconRes;
    private int painted;
    private Readiness.Level level;

    StatusCard(Context c, AppCatalog catalog) {
        super(c);
        setOrientation(VERTICAL);
        int p = Ui.dp(c, 24);
        setPadding(p, p, p, p);
        color = c.getColor(R.color.neutral);
        shape = Ui.shape(color, Ui.dp(c, 28));
        setBackground(shape);

        icon = Ui.icon(c, R.drawable.ic_shield, R.color.text2);
        addView(icon, new LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)));
        title = Ui.text(c, R.style.Verdict);
        title.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        title.setAccessibilityHeading(true);
        addView(title, Ui.lp(c, Ui.MATCH, Ui.WRAP, 16));
        sub = Ui.text(c, R.style.Body);
        addView(sub, Ui.lp(c, Ui.MATCH, Ui.WRAP, 4));

        apps = new AppStrip(c, catalog, p);
        LayoutParams ap = Ui.lp(c, Ui.MATCH, Ui.WRAP, 16);
        ap.setMargins(-p, ap.topMargin, -p, 0);
        addView(apps, ap);

        primary = Ui.button(c, Ui.Kind.PRIMARY, "", this::act);
        tonal = Ui.button(c, Ui.Kind.TONAL, "", this::act);
        addView(primary, Ui.lp(c, Ui.MATCH, Ui.WRAP, 24));
        addView(tonal, Ui.lp(c, Ui.MATCH, Ui.WRAP, 24));
        note = Ui.text(c, R.style.RowSub);
        note.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        addView(note, Ui.lp(c, Ui.MATCH, Ui.WRAP, 8));
    }

    void setOnAction(Consumer<Action> l) {
        onAction = l;
    }

    void setOnOpen(Consumer<AppCatalog.App> l) {
        apps.setOnOpen(l);
    }

    private void act() {
        if (action != null) onAction.accept(action);
    }

    void bind(Model m) {
        Context c = getContext();
        boolean preparing = m.oneClick.kind == OneClickStatus.Kind.QUEUED
                || m.oneClick.kind == OneClickStatus.Kind.RUNNING;
        Readiness.Level now = m.ready.level;
        List<AppCatalog.App> open = Collections.emptyList();
        boolean adb = false;
        if (preparing && now != Readiness.Level.SERVICE_DOWN) {
            String[] steps = c.getResources().getStringArray(R.array.steps);
            look(R.color.hero, R.color.on_hero, R.drawable.ic_shield);
            say(c.getString(R.string.card_preparing), m.oneClick.step == 0 ? c.getString(R.string.card_queued)
                    : c.getString(R.string.card_step, m.oneClick.step, steps[m.oneClick.step - 1]));
            offer(Action.PROGRESS, c.getString(R.string.action_progress), false);
        } else {
            switch (now) {
                case SERVICE_DOWN:
                    look(R.color.error_bg, R.color.on_error_bg, R.drawable.ic_gpp_bad);
                    say(c.getString(R.string.card_down), c.getString(R.string.card_down_sub));
                    offer(Action.RESTART, c.getString(R.string.action_restart), true);
                    break;
                case CHECKING:
                    look(R.color.neutral, R.color.text, R.drawable.ic_shield);
                    say(c.getString(R.string.card_checking), c.getString(R.string.card_checking_sub));
                    offer(null, "", false);
                    break;
                case NOT_READY:
                    look(R.color.hero, R.color.on_hero, R.drawable.ic_gpp_maybe);
                    say(c.getString(R.string.card_not_ready), reasons(c, m.ready));
                    if (m.count > 0) offer(Action.PREPARE, c.getString(R.string.action_prepare, m.count), true);
                    else offer(Action.PICK, c.getString(R.string.action_pick), true);
                    adb = m.count > 0 && m.usbOn;
                    break;
                case READY_WARN:
                    look(R.color.warn_bg, R.color.on_warn, R.drawable.ic_gpp_maybe);
                    say(c.getString(R.string.card_warn), m.keybox);
                    offer(Action.KEYBOX, c.getString(R.string.action_keybox), true);
                    open = m.open;
                    break;
                case READY:
                    look(R.color.ok_bg, R.color.on_ok, R.drawable.ic_verified_user);
                    say(c.getString(R.string.card_ready),
                            c.getString(m.bankOn ? R.string.card_bank_on : R.string.card_bank_off));
                    offer(m.count > 0 ? null : Action.PICK, c.getString(R.string.action_pick), false);
                    open = m.open;
                    break;
            }
        }
        Ui.set(note, adb ? c.getString(R.string.note_adb) : "");
        apps.bind(open);
        // Opening the app on a phone that is already ready is not news.
        if (now == Readiness.Level.READY && level == Readiness.Level.NOT_READY) Motion.confirm(this);
        level = now;
    }

    /** What is missing, one per line. */
    static String reasons(Context c, Readiness r) {
        StringBuilder s = new StringBuilder();
        for (Readiness.Missing m : r.missing) {
            if (s.length() > 0) s.append('\n');
            s.append(c.getString(m == Readiness.Missing.USB ? R.string.missing_usb
                    : m == Readiness.Missing.MANAGER ? R.string.missing_manager : R.string.missing_props));
        }
        return s.toString();
    }

    private void say(CharSequence headline, CharSequence detail) {
        Ui.set(title, headline);
        Ui.set(sub, detail);
    }

    private void offer(Action a, CharSequence label, boolean main) {
        action = a;
        primary.setVisibility(a != null && main ? VISIBLE : GONE);
        tonal.setVisibility(a != null && !main ? VISIBLE : GONE);
        if (a != null) Ui.set(main ? primary : tonal, label);
    }

    private void look(int bg, int fg, int res) {
        Context c = getContext();
        if (painted != bg) {
            painted = bg;
            recolor(bg, fg);
        }
        if (iconRes != res) {
            iconRes = res;
            icon.setImageResource(res);
            if (level != null && isShown()) {
                icon.setScaleX(0.6f);
                icon.setScaleY(0.6f);
                icon.animate().scaleX(1f).scaleY(1f).setInterpolator(Motion.SPRING).setDuration(Motion.CARD_MS);
            }
        }
        int target = c.getColor(bg);
        if (target == color) return;
        int from = color;
        color = target;
        if (tint != null) tint.cancel();
        if (level == null || !isShown()) {
            shape.setColor(target);
            return;
        }
        tint = ValueAnimator.ofObject(new ArgbEvaluator(), from, target);
        tint.setDuration(Motion.CARD_MS);
        tint.setInterpolator(Motion.STANDARD);
        tint.addUpdateListener(a -> shape.setColor((int) a.getAnimatedValue()));
        tint.start();
    }

    private void recolor(int bg, int fg) {
        int text = getContext().getColor(fg);
        title.setTextColor(text);
        sub.setTextColor(text);
        note.setTextColor(text);
        icon.setImageTintList(ColorStateList.valueOf(text));
        // The theme's own button colours vanish or clash on a tinted card.
        boolean hero = bg == R.color.hero;
        paint(primary, hero ? R.color.primary : fg, hero ? R.color.on_primary : bg);
        paint(tonal, R.color.group, R.color.text);
    }

    private void paint(Button b, int bg, int fg) {
        Context c = getContext();
        b.setBackground(Ui.ripple(c, Ui.shape(c.getColor(bg), Ui.dp(c, 28))));
        b.setTextColor(c.getColor(fg));
    }
}
