package com.local.ctrldeck;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The seven steps the daemon reports while it prepares the phone. */
final class StepList extends LinearLayout {
    private final String[] names;
    private final Tick[] ticks;
    private final LinearLayout[] lines;
    private final TextView[] labels;
    /** The last step seen running; an error status does not say which step it was. */
    private int last;

    StepList(Context c) {
        super(c);
        setOrientation(VERTICAL);
        names = c.getResources().getStringArray(R.array.steps);
        ticks = new Tick[names.length];
        lines = new LinearLayout[names.length];
        labels = new TextView[names.length];
        for (int i = 0; i < names.length; i++) {
            LinearLayout line = new LinearLayout(c);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(Ui.dp(c, 44));
            line.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6));
            line.addView(ticks[i] = new Tick(c));
            TextView label = labels[i] = Ui.text(c, R.style.RowTitle);
            label.setText(names[i]);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams p = new LayoutParams(0, Ui.WRAP, 1);
            p.setMarginStart(Ui.dp(c, 16));
            line.addView(label, p);
            line.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            lines[i] = line;
            addView(line, new LayoutParams(Ui.MATCH, Ui.WRAP));
        }
    }

    void bind(OneClickStatus s, boolean animate) {
        int before = last;
        if (s.kind == OneClickStatus.Kind.QUEUED) last = 0;
        if (s.kind == OneClickStatus.Kind.RUNNING && s.step > 0) last = s.step;
        boolean done = s.kind == OneClickStatus.Kind.OK;
        for (int i = 0; i < ticks.length; i++) {
            int step = i + 1;
            Tick.State t = done || step < last ? Tick.State.DONE
                    : step > last ? Tick.State.WAITING
                    : s.kind == OneClickStatus.Kind.ERROR ? Tick.State.FAILED : Tick.State.RUNNING;
            ticks[i].setState(t, animate);
            labels[i].setTextColor(getContext().getColor(t == Tick.State.WAITING ? R.color.text2 : R.color.text));
            lines[i].setContentDescription(names[i] + ", " + getContext().getString(
                    t == Tick.State.DONE ? R.string.step_done : t == Tick.State.RUNNING ? R.string.step_running
                    : t == Tick.State.FAILED ? R.string.step_failed : R.string.step_waiting));
        }
        if (animate && last > before && before > 0) Motion.step(this);
    }
}
