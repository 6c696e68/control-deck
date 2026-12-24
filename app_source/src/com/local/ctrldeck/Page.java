package com.local.ctrldeck;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** The frame of every screen: title, content and an optional bar with the main button. */
final class Page {
    final LinearLayout root;
    final LinearLayout bottomBar;

    /** @param content the scrolling part; it gets the free height */
    Page(Activity a, int title, boolean back, View content) {
        root = Ui.column(a);
        // Takes the first focus, or a search field would grab it and pull the page and keyboard up.
        root.setFocusableInTouchMode(true);
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(a, back ? 4 : 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12));
        if (back) {
            ImageView up = Ui.icon(a, R.drawable.ic_arrow_back, R.color.text);
            up.getDrawable().setAutoMirrored(true);
            up.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            up.setContentDescription(a.getString(R.string.back));
            up.setScaleType(ImageView.ScaleType.CENTER);
            up.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(a.getColor(R.color.ripple)), null,
                    Ui.shape(a.getColor(R.color.text), Ui.dp(a, 24))));
            up.setOnClickListener(v -> a.finish());
            head.addView(up, new LinearLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 48)));
        }
        TextView name = Ui.text(a, R.style.ScreenTitle);
        name.setText(title);
        name.setAccessibilityHeading(true);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
        np.setMarginStart(Ui.dp(a, back ? 4 : 0));
        head.addView(name, np);
        root.addView(head);
        root.addView(content, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        bottomBar = Ui.column(a);
        bottomBar.setId(R.id.bottom_bar);
        bottomBar.setPadding(Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 16), Ui.dp(a, 16));
        bottomBar.setVisibility(View.GONE);
        root.addView(bottomBar);

        Ui.applyInsets(root, content, bottomBar);
        a.setContentView(root);
    }

    static ScrollView scroll(LinearLayout body) {
        ScrollView s = new ScrollView(body.getContext());
        int side = Ui.dp(body.getContext(), 16);
        s.setPadding(side, 0, side, side);
        s.setClipToPadding(false);
        s.addView(body);
        return s;
    }
}
