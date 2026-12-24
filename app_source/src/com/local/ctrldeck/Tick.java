package com.local.ctrldeck;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.view.View;

/** A 24 dp mark: an empty ring, a turning arc, a drawn tick, a cross or a waiting dot. */
final class Tick extends View {
    enum State { EMPTY, WAITING, RUNNING, DONE, FAILED }

    private final float dp;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tick = new Path();
    private final Path part = new Path();
    private final PathMeasure length;
    private final Spinner spinner = new Spinner(this);

    private State state = State.EMPTY;
    private ValueAnimator draw;
    private float drawn = 1f;

    Tick(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeWidth(2 * dp);
        tick.moveTo(7 * dp, 12.2f * dp);
        tick.lineTo(10.6f * dp, 15.8f * dp);
        tick.lineTo(17.2f * dp, 8.8f * dp);
        length = new PathMeasure(tick, false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void setState(State s, boolean animate) {
        if (state == s) return;
        state = s;
        spinner.spin(s == State.RUNNING);
        if (draw != null) draw.cancel();
        draw = null;
        drawn = 1f;
        if (s == State.DONE && animate && isShown()) {
            draw = ValueAnimator.ofFloat(0f, 1f);
            draw.setDuration(Motion.TICK_MS);
            draw.setInterpolator(Motion.STANDARD);
            draw.addUpdateListener(a -> {
                drawn = (float) a.getAnimatedValue();
                invalidate();
            });
            draw.start();
        }
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        int size = Math.round(24 * dp);
        setMeasuredDimension(size, size);
    }

    @Override public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        spinner.visible(isVisible);
    }

    @Override protected void onDraw(Canvas canvas) {
        Context c = getContext();
        float mid = 12 * dp;
        switch (state) {
            case EMPTY:
                stroke.setColor(c.getColor(R.color.outline));
                canvas.drawCircle(mid, mid, 9 * dp, stroke);
                break;
            case WAITING:
                fill.setColor(c.getColor(R.color.outline));
                canvas.drawCircle(mid, mid, 3 * dp, fill);
                break;
            case RUNNING:
                stroke.setColor(c.getColor(R.color.primary));
                spinner.draw(canvas, mid, mid, 8 * dp, stroke);
                break;
            case DONE:
                fill.setColor(c.getColor(R.color.primary));
                canvas.drawCircle(mid, mid, 10 * dp, fill);
                stroke.setColor(c.getColor(R.color.on_primary));
                part.rewind();
                length.getSegment(0, length.getLength() * drawn, part, true);
                canvas.drawPath(part, stroke);
                break;
            case FAILED:
                fill.setColor(c.getColor(R.color.error));
                canvas.drawCircle(mid, mid, 10 * dp, fill);
                stroke.setColor(c.getColor(R.color.on_error));
                float a = 8.5f * dp, b = 15.5f * dp;
                canvas.drawLine(a, a, b, b, stroke);
                canvas.drawLine(a, b, b, a, stroke);
                break;
        }
    }
}
