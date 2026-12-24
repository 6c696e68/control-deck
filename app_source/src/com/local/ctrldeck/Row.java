package com.local.ctrldeck;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Consumer;

/** One line of a group: icon, two texts and a trailing switch, tick, value or arrow. */
final class Row extends LinearLayout {
    private enum Tail { NONE, SWITCH, TICK }

    final ImageView icon;
    private final TextView title;
    private final TextView sub;
    private final GradientDrawable shape = new GradientDrawable();
    private final GradientDrawable mask = new GradientDrawable();

    private Tail tail = Tail.NONE;
    private DeckSwitch toggle;
    private Tick tick;
    private TextView value;
    private boolean checked;
    private boolean pending;

    Row(Context c) {
        super(c);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(Ui.dp(c, 72));
        setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12));
        shape.setColor(c.getColor(R.color.group));
        mask.setColor(c.getColor(R.color.group));
        setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(c.getColor(R.color.ripple)), shape, mask));
        setCorners(true, true);

        icon = new ImageView(c);
        icon.setVisibility(GONE);
        LayoutParams ip = new LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40));
        ip.setMarginEnd(Ui.dp(c, 16));
        addView(icon, ip);

        LinearLayout texts = Ui.column(c);
        title = Ui.text(c, R.style.RowTitle);
        sub = Ui.text(c, R.style.RowSub);
        sub.setVisibility(GONE);
        texts.addView(title);
        texts.addView(sub);
        addView(texts, new LayoutParams(0, Ui.WRAP, 1));
        for (View v : new View[] {icon, title, sub}) v.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    /** A symbol on a round tinted plate. App icons go into {@link #icon} directly. */
    Row symbol(int res) {
        Context c = getContext();
        icon.setVisibility(VISIBLE);
        icon.setImageResource(res);
        icon.setImageTintList(android.content.res.ColorStateList.valueOf(c.getColor(R.color.on_tonal)));
        icon.setBackground(Ui.shape(c.getColor(R.color.tonal), Ui.dp(c, 20)));
        int p = Ui.dp(c, 8);
        icon.setPadding(p, p, p, p);
        return this;
    }

    Row texts(CharSequence titleText, CharSequence subText) {
        Ui.set(title, titleText);
        Ui.set(sub, subText);
        describe();
        return this;
    }

    Row chevron() {
        ImageView v = Ui.icon(getContext(), R.drawable.ic_chevron_right, R.color.text2);
        v.getDrawable().setAutoMirrored(true);
        addTail(v);
        return this;
    }

    Row value(CharSequence text) {
        if (value == null) {
            value = Ui.text(getContext(), R.style.RowSub);
            value.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addTail(value);
        }
        value.setText(text);
        describe();
        return this;
    }

    /** Turns the whole row into a switch. The caller answers a tap by calling {@link #check}. */
    Row toggle(Consumer<Boolean> onToggle) {
        tail = Tail.SWITCH;
        toggle = new DeckSwitch(getContext());
        addTail(toggle);
        return onCheck(onToggle);
    }

    /** Turns the whole row into a check box. */
    Row tick(Consumer<Boolean> onToggle) {
        tail = Tail.TICK;
        tick = new Tick(getContext());
        addTail(tick);
        return onCheck(onToggle);
    }

    /** The row opens something; only the switch itself switches. */
    Row split(Consumer<Boolean> onToggle, Runnable onOpen) {
        Context c = getContext();
        toggle = new DeckSwitch(c);
        FrameLayout box = new FrameLayout(c);
        box.setMinimumHeight(Ui.dp(c, 48));
        box.addView(toggle, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER));
        box.setOnClickListener(v -> {
            Motion.toggled(this, !checked);
            onToggle.accept(!checked);
        });
        box.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Switch.class.getName());
                info.setCheckable(true);
                info.setChecked(checked);
                info.setContentDescription(c.getString(R.string.source_enable, title.getText()));
            }
        });
        addTail(box);
        setOnClickListener(v -> onOpen.run());
        return this;
    }

    private Row onCheck(Consumer<Boolean> onToggle) {
        setOnClickListener(v -> {
            if (pending) return;
            Motion.toggled(this, !checked);
            onToggle.accept(!checked);
        });
        return this;
    }

    private void addTail(View v) {
        LayoutParams p = new LayoutParams(Ui.WRAP, Ui.WRAP);
        p.setMarginStart(Ui.dp(getContext(), 16));
        addView(v, p);
    }

    void check(boolean on, boolean waiting, boolean animate) {
        checked = on;
        pending = waiting;
        if (toggle != null) toggle.setState(on, waiting, animate);
        if (tick != null) tick.setState(on ? Tick.State.DONE : Tick.State.EMPTY, animate);
        setStateDescription(waiting ? getContext().getString(R.string.pending) : null);
    }

    /** Locked rows keep their text readable: it says why they are locked. */
    void lock(boolean locked) {
        setEnabled(!locked);
        float a = locked ? 0.38f : 1f;
        icon.setAlpha(a);
        if (toggle != null) toggle.setAlpha(a);
        if (tick != null) tick.setAlpha(a);
        title.setAlpha(locked ? 0.6f : 1f);
    }

    void setCorners(boolean first, boolean last) {
        float big = Ui.dp(getContext(), 24), small = Ui.dp(getContext(), 4);
        float t = first ? big : small, b = last ? big : small;
        float[] r = {t, t, t, t, b, b, b, b};
        shape.setCornerRadii(r);
        mask.setCornerRadii(r);
    }

    private void describe() {
        StringBuilder s = new StringBuilder(title.getText());
        if (!TextUtils.isEmpty(sub.getText())) s.append(", ").append(sub.getText());
        if (value != null) s.append(", ").append(value.getText());
        setContentDescription(s);
    }

    @Override public CharSequence getAccessibilityClassName() {
        switch (tail) {
            case SWITCH: return android.widget.Switch.class.getName();
            case TICK: return android.widget.CheckBox.class.getName();
            default: return hasOnClickListeners() ? android.widget.Button.class.getName() : super.getAccessibilityClassName();
        }
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setCheckable(tail != Tail.NONE);
        info.setChecked(checked);
    }
}
