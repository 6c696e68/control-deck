package com.local.ctrldeck;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small builders that keep every screen on the same colours, sizes and touch behaviour. */
final class Ui {
    enum Kind { PRIMARY, TONAL, TEXT, DANGER }

    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context c, int style) {
        return new TextView(c, null, 0, style);
    }

    static GradientDrawable shape(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    static RippleDrawable ripple(Context c, Drawable shape) {
        Drawable mask = shape.getConstantState().newDrawable().mutate();
        return new RippleDrawable(ColorStateList.valueOf(c.getColor(R.color.ripple)), shape, mask);
    }

    static ImageView icon(Context c, int res, int color) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(c.getColor(color)));
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    static Button button(Context c, Kind kind, CharSequence label, Runnable onClick) {
        Button b = new Button(c, null, 0, R.style.ButtonText);
        int bg = kind == Kind.PRIMARY ? R.color.primary : kind == Kind.DANGER ? R.color.error : R.color.tonal;
        int fg = kind == Kind.PRIMARY ? R.color.on_primary : kind == Kind.DANGER ? R.color.on_error
                : kind == Kind.TONAL ? R.color.on_tonal : R.color.primary;
        GradientDrawable shape = shape(kind == Kind.TEXT ? 0 : c.getColor(bg), dp(c, 28));
        if (kind == Kind.TEXT) {
            // A clear shape cannot mask the ripple, so the mask gets its own solid one.
            b.setBackground(new RippleDrawable(ColorStateList.valueOf(c.getColor(R.color.ripple)), null,
                    shape(c.getColor(R.color.text), dp(c, 28))));
        } else {
            b.setBackground(ripple(c, shape));
        }
        b.setTextColor(c.getColor(fg));
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, kind == Kind.TEXT ? 48 : 56));
        b.setPadding(dp(c, 24), dp(c, 8), dp(c, 24), dp(c, 8));
        b.setStateListAnimator(press(b));
        if (onClick != null) b.setOnClickListener(v -> onClick.run());
        return b;
    }

    /** Shrinks to 97% while held. */
    private static StateListAnimator press(View v) {
        StateListAnimator s = new StateListAnimator();
        s.addState(new int[] {android.R.attr.state_pressed}, scale(v, 0.97f, 80));
        s.addState(new int[0], scale(v, 1f, 160));
        return s;
    }

    private static AnimatorSet scale(View v, float to, long ms) {
        AnimatorSet set = new AnimatorSet();
        set.playTogether(ObjectAnimator.ofFloat(v, View.SCALE_X, to), ObjectAnimator.ofFloat(v, View.SCALE_Y, to));
        set.setDuration(ms);
        return set;
    }

    static void enable(View v, boolean on) {
        v.setEnabled(on);
        v.setAlpha(on ? 1f : 0.38f);
    }

    static TextView label(Context c, CharSequence text) {
        TextView v = text(c, R.style.GroupLabel);
        v.setText(text);
        v.setPadding(dp(c, 16), 0, dp(c, 16), dp(c, 8));
        v.setAccessibilityHeading(true);
        return v;
    }

    static EditText search(Context c, CharSequence hint) {
        EditText v = field(c, hint);
        v.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        Drawable glass = c.getDrawable(R.drawable.ic_search).mutate();
        glass.setTint(c.getColor(R.color.text2));
        v.setCompoundDrawablesRelativeWithIntrinsicBounds(glass, null, null, null);
        v.setCompoundDrawablePadding(dp(c, 16));
        return v;
    }

    static EditText field(Context c, CharSequence hint) {
        EditText v = new EditText(c, null, 0, R.style.RowTitle);
        v.setHint(hint);
        v.setHintTextColor(c.getColor(R.color.text2));
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        v.setFocusableInTouchMode(true);
        v.setMinHeight(dp(c, 56));
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setBackground(shape(c.getColor(R.color.field), dp(c, 28)));
        v.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
        return v;
    }

    /** Where a search field sits: fixed between the title and the list. */
    static LinearLayout.LayoutParams searchParams(Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.setMargins(dp(c, 16), 0, dp(c, 16), dp(c, 16));
        return p;
    }

    static LinearLayout column(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    static LinearLayout.LayoutParams lp(Context c, int w, int h, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(c, topDp);
        return p;
    }

    /** Changes the text only when it differs, so live regions speak once. */
    static void set(TextView v, CharSequence text) {
        if (!TextUtils.equals(v.getText(), text)) v.setText(text);
        v.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
    }

    /**
     * Draws behind the system bars: the root clears the status bar and the sides, and
     * whichever of bottomBar (when visible) or scroll is lowest clears the navigation bar.
     */
    static void applyInsets(View root, View scroll, View bottomBar) {
        int scrollBottom = scroll.getPaddingBottom();
        int barBottom = bottomBar == null ? 0 : bottomBar.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int bottom = Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom);
            root.setPadding(bars.left, bars.top, bars.right, 0);
            boolean bar = bottomBar != null && bottomBar.getVisibility() == View.VISIBLE;
            pad(scroll, scrollBottom + (bar ? 0 : bottom));
            if (bottomBar != null) pad(bottomBar, barBottom + bottom);
            return WindowInsets.CONSUMED;
        });
    }

    private static void pad(View v, int bottom) {
        v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bottom);
    }
}
