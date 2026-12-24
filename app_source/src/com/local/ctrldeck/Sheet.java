package com.local.ctrldeck;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedDispatcher;

/** A panel that slides up from the bottom; drag it down, tap outside or go back to close it. */
class Sheet extends Dialog {
    private static final float MAX_HEIGHT = 0.9f;
    private static final float DIM = 0.4f;

    private final Activity activity;
    private final Panel panel;
    private final ScrollView scroll;
    private final OnBackAnimationCallback back = new OnBackAnimationCallback() {
        @Override public void onBackProgressed(BackEvent e) {
            panel.setTranslationY(e.getProgress() * Ui.dp(activity, 48));
        }

        @Override public void onBackCancelled() {
            panel.settle();
        }

        @Override public void onBackInvoked() {
            dismiss();
        }
    };
    private final Application.ActivityLifecycleCallbacks owner = new Owner();
    private boolean closing;

    Sheet(Activity a) {
        super(a, R.style.SheetTheme);
        activity = a;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        FrameLayout outside = new FrameLayout(a);
        outside.setOnClickListener(v -> dismiss());
        outside.setContentDescription(a.getString(R.string.close_sheet));

        panel = new Panel(a);
        View handle = new View(a);
        handle.setBackground(Ui.shape(a.getColor(R.color.outline), Ui.dp(a, 2)));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(Ui.dp(a, 32), Ui.dp(a, 4));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.topMargin = Ui.dp(a, 12);
        hp.bottomMargin = Ui.dp(a, 12);
        panel.addView(handle, hp);
        scroll = new ScrollView(a);
        panel.addView(scroll, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        outside.addView(panel, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM));
        outside.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            outside.setPadding(bars.left, bars.top, bars.right, 0);
            panel.setPadding(0, 0, 0, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        super.setContentView(outside);
        Window w = getWindow();
        w.setLayout(Ui.MATCH, Ui.MATCH);
        w.setDecorFitsSystemWindows(false);
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(DIM);
    }

    void setContent(View content) {
        int side = Ui.dp(activity, 24);
        content.setPadding(side, Ui.dp(activity, 8), side, side);
        scroll.removeAllViews();
        scroll.addView(content);
    }

    @Override public void show() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        closing = false;
        super.show();
        activity.registerActivityLifecycleCallbacks(owner);
        panel.setVisibility(View.INVISIBLE);
        panel.post(() -> {
            panel.setTranslationY(panel.getHeight());
            panel.setVisibility(View.VISIBLE);
            panel.animate().translationY(0).setInterpolator(Motion.ENTER).setDuration(Motion.SHEET_IN_MS);
        });
    }

    @Override protected void onStart() {
        super.onStart();
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
    }

    @Override protected void onStop() {
        getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
        super.onStop();
    }

    @Override public void dismiss() {
        if (closing || !isShowing()) return;
        closing = true;
        getWindow().setDimAmount(0f);
        panel.animate().translationY(panel.getHeight()).setInterpolator(Motion.EXIT)
                .setDuration(Motion.SHEET_OUT_MS).withEndAction(this::closeNow);
    }

    private void closeNow() {
        activity.unregisterActivityLifecycleCallbacks(owner);
        if (isShowing()) super.dismiss();
    }

    /** Asks before something that is hard to undo. */
    static Sheet confirm(Activity a, int title, CharSequence body, int positive, int negative, boolean danger,
            Runnable onYes) {
        Sheet sheet = new Sheet(a);
        LinearLayout box = Ui.column(a);
        box.addView(title(a, a.getString(title)));
        TextView text = Ui.text(a, R.style.Body);
        text.setText(body);
        box.addView(text, Ui.lp(a, Ui.MATCH, Ui.WRAP, 12));
        box.addView(Ui.button(a, danger ? Ui.Kind.DANGER : Ui.Kind.PRIMARY, a.getString(positive), () -> {
            sheet.dismiss();
            onYes.run();
        }), Ui.lp(a, Ui.MATCH, Ui.WRAP, 24));
        box.addView(Ui.button(a, Ui.Kind.TEXT, a.getString(negative), sheet::dismiss),
                Ui.lp(a, Ui.MATCH, Ui.WRAP, 8));
        sheet.setContent(box);
        sheet.show();
        return sheet;
    }

    static TextView title(Activity a, CharSequence text) {
        TextView v = Ui.text(a, R.style.SheetTitle);
        v.setText(text);
        v.setAccessibilityHeading(true);
        return v;
    }

    /** The visible part: limits its own height and follows the finger downwards. */
    private final class Panel extends LinearLayout {
        private final int slop;
        private final int fling;
        private VelocityTracker speed;
        private float downX, downY;
        private boolean dragging;

        Panel(Activity a) {
            super(a);
            setOrientation(VERTICAL);
            setClickable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            slop = ViewConfiguration.get(a).getScaledTouchSlop();
            fling = Ui.dp(a, 800);
            float r = Ui.dp(a, 28);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(a.getColor(R.color.sheet));
            bg.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
            setBackground(bg);
        }

        @Override protected void onMeasure(int w, int h) {
            int max = Math.round(MeasureSpec.getSize(h) * MAX_HEIGHT);
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
        }

        void settle() {
            animate().translationY(0).setInterpolator(Motion.ENTER).setDuration(Motion.SHEET_OUT_MS);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            track(e);
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE && !dragging) {
                float dy = e.getRawY() - downY;
                // Inside the content the finger scrolls first; only at the top it drags the panel.
                boolean pull = dy > slop && dy > Math.abs(e.getRawX() - downX) && !scroll.canScrollVertically(-1);
                if (pull) startDrag();
            }
            return dragging;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            track(e);
            float dy = e.getRawY() - downY;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    if (!dragging && dy > slop) startDrag();
                    if (dragging) setTranslationY(Math.max(0, dy - slop));
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging && speed != null) {
                        speed.computeCurrentVelocity(1000);
                        boolean close = e.getActionMasked() == MotionEvent.ACTION_UP
                                && (speed.getYVelocity() > fling || getTranslationY() > getHeight() / 3f);
                        if (close) dismiss();
                        else settle();
                    }
                    dragging = false;
                    break;
                default:
                    break;
            }
            return true;
        }

        private void startDrag() {
            dragging = true;
            animate().cancel();
        }

        private void track(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downX = e.getRawX();
                downY = e.getRawY();
                dragging = false;
                if (speed != null) speed.recycle();
                speed = VelocityTracker.obtain();
            }
            if (speed == null) return;
            // Raw positions: the panel itself moves under the finger.
            MotionEvent raw = MotionEvent.obtain(e);
            raw.setLocation(e.getRawX(), e.getRawY());
            speed.addMovement(raw);
            raw.recycle();
        }
    }

    /** Closes the window with its activity, or it would leak. */
    private final class Owner implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityDestroyed(Activity a) { closeNow(); }
        @Override public void onActivityCreated(Activity a, Bundle b) {}
        @Override public void onActivityStarted(Activity a) {}
        @Override public void onActivityResumed(Activity a) {}
        @Override public void onActivityPaused(Activity a) {}
        @Override public void onActivityStopped(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    }
}
