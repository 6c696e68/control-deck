package com.local.ctrldeck;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.LinearLayout;

/** Rows stacked with a thin gap; only the outer corners are large. */
final class Group extends LinearLayout {
    Group(Context c) {
        super(c);
        setOrientation(VERTICAL);
        GradientDrawable gap = new GradientDrawable();
        gap.setSize(0, Ui.dp(c, 2));
        setDividerDrawable(gap);
        setShowDividers(SHOW_DIVIDER_MIDDLE);
    }

    Group add(Row row) {
        addView(row, new LayoutParams(Ui.MATCH, Ui.WRAP));
        shapeRows();
        return this;
    }

    void show(Row row, boolean visible) {
        row.setVisibility(visible ? VISIBLE : GONE);
        shapeRows();
    }

    private void shapeRows() {
        Row first = null, last = null;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (!(v instanceof Row) || v.getVisibility() == GONE) continue;
            if (first == null) first = (Row) v;
            last = (Row) v;
        }
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v instanceof Row) ((Row) v).setCorners(v == first, v == last);
        }
    }
}
