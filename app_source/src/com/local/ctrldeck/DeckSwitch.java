package com.local.ctrldeck;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Draws a switch. Taps and TalkBack belong to the Row around it. */
final class DeckSwitch extends View {
    private static final ArgbEvaluator MIX = new ArgbEvaluator();

    private final float dp;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tick = new Path();
    private final Spinner spinner = new Spinner(this);
    private final int trackOff, trackOn, outline, thumbOff, thumbOn, tickColor;

    private ValueAnimator slide;
    /** 0 is off, 1 is on; the spring may pass 1 for a moment. */
    private float at;
    private boolean on;
    private boolean pending;

    DeckSwitch(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        trackOff = c.getColor(R.color.neutral);
        trackOn = c.getColor(R.color.primary);
        outline = c.getColor(R.color.outline);
        thumbOff = outline;
        thumbOn = c.getColor(R.color.on_primary);
        tickColor = c.getColor(R.color.primary);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void setState(boolean on, boolean pending, boolean animate) {
        this.pending = pending;
        spinner.spin(pending);
        if (this.on == on) {
            if (!animate && slide == null) at = on ? 1f : 0f;
            invalidate();
            return;
        }
        this.on = on;
        if (slide != null) slide.cancel();
        slide = null;
        float end = on ? 1f : 0f;
        if (!animate || !isShown()) {
            at = end;
            invalidate();
            return;
        }
        ValueAnimator a = ValueAnimator.ofFloat(at, end);
        a.setDuration(Motion.SWITCH_MS);
        a.setInterpolator(Motion.SPRING);
        a.addUpdateListener(v -> {
            at = (float) v.getAnimatedValue();
            invalidate();
        });
        a.start();
        slide = a;
    }

    boolean isOn() {
        return on;
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(Math.round(52 * dp), Math.round(32 * dp));
    }

    @Override public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        spinner.visible(isVisible);
    }

    @Override protected void onDraw(Canvas canvas) {
        float mix = Math.max(0f, Math.min(1f, at));
        float w = getWidth(), h = getHeight(), r = h / 2;
        fill.setColor((int) MIX.evaluate(mix, trackOff, trackOn));
        canvas.drawRoundRect(0, 0, w, h, r, r, fill);
        if (mix < 1f) {
            stroke.setStrokeWidth(2 * dp);
            stroke.setColor((int) MIX.evaluate(mix, outline, trackOn));
            canvas.drawRoundRect(dp, dp, w - dp, h - dp, r - dp, r - dp, stroke);
        }

        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        float travel = w - h;
        float cx = r + travel * (rtl ? 1 - at : at);
        cx = Math.max(14 * dp, Math.min(w - 14 * dp, cx));
        // The arc needs the large thumb even when the switch is off.
        float size = pending ? 12 * dp : (8 + 4 * mix) * dp;
        fill.setColor((int) MIX.evaluate(mix, thumbOff, thumbOn));
        canvas.drawCircle(cx, r, size, fill);

        stroke.setStrokeWidth(2 * dp);
        if (pending) {
            stroke.setColor(mix > 0.5f ? tickColor : trackOff);
            spinner.draw(canvas, cx, r, 7 * dp, stroke);
        } else if (mix > 0.5f) {
            stroke.setColor(tickColor);
            stroke.setAlpha(Math.round(255 * (mix - 0.5f) * 2));
            tick.rewind();
            tick.moveTo(cx - 5 * dp, r + 0.2f * dp);
            tick.lineTo(cx - 1.6f * dp, r + 3.6f * dp);
            tick.lineTo(cx + 5 * dp, r - 3.4f * dp);
            canvas.drawPath(tick, stroke);
            stroke.setAlpha(255);
        }
    }
}
