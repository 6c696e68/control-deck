package com.local.ctrldeck;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A short message at the bottom of the screen, with at most one action. */
final class Snack {
    private static final int SHOW_MS = 4000;

    private Snack() {}

    /** @param actionRes text of the button, or 0 for none */
    static void show(Activity a, CharSequence text, int actionRes, Runnable action) {
        ViewGroup content = a.findViewById(android.R.id.content);
        View old = content.findViewById(R.id.snack);
        if (old != null) content.removeView(old);

        LinearLayout box = new LinearLayout(a);
        box.setId(R.id.snack);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setMinimumHeight(Ui.dp(a, 56));
        box.setPadding(Ui.dp(a, 16), Ui.dp(a, 4), Ui.dp(a, actionRes == 0 ? 16 : 4), Ui.dp(a, 4));
        box.setBackground(Ui.shape(a.getColor(R.color.snack), Ui.dp(a, 16)));
        TextView message = Ui.text(a, R.style.RowSub);
        message.setText(text);
        message.setTextColor(a.getColor(R.color.on_snack));
        message.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 10));
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        box.addView(message, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        Runnable hide = () -> hide(content, box);
        if (actionRes != 0) {
            Button b = Ui.button(a, Ui.Kind.TEXT, a.getString(actionRes), () -> {
                hide.run();
                action.run();
            });
            b.setTextColor(a.getColor(R.color.snack_action));
            b.setPadding(Ui.dp(a, 12), 0, Ui.dp(a, 12), 0);
            box.addView(b);
        }

        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM);
        int side = Ui.dp(a, 16);
        p.setMargins(side, 0, side, side / 2 + below(a, content));
        content.addView(box, p);

        box.setAlpha(0f);
        box.setTranslationY(Ui.dp(a, 24));
        box.animate().alpha(1f).translationY(0).setInterpolator(Motion.ENTER).setDuration(Motion.SHEET_OUT_MS);
        // People who use accessibility tools may need longer to reach the button.
        int ms = a.getSystemService(AccessibilityManager.class).getRecommendedTimeoutMillis(SHOW_MS,
                AccessibilityManager.FLAG_CONTENT_TEXT
                        | (actionRes == 0 ? 0 : AccessibilityManager.FLAG_CONTENT_CONTROLS));
        box.postDelayed(hide, ms);
    }

    /** Height already taken at the bottom: the main button's bar, or the navigation bar. */
    private static int below(Activity a, View content) {
        View bar = a.findViewById(R.id.bottom_bar);
        if (bar != null && bar.getVisibility() == View.VISIBLE && bar.getHeight() > 0) return bar.getHeight();
        WindowInsets insets = content.getRootWindowInsets();
        return insets == null ? 0
                : insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime()).bottom;
    }

    private static void hide(ViewGroup content, View box) {
        if (box.getParent() == null) return;
        box.animate().alpha(0f).setInterpolator(Motion.EXIT).setDuration(Motion.TICK_MS)
                .withEndAction(() -> content.removeView(box));
    }
}
