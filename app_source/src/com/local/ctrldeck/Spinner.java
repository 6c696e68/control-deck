package com.local.ctrldeck;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** The turning arc drawn inside a switch or a tick; runs only while its view is on screen. */
final class Spinner {
    private final View host;
    private final ValueAnimator turn = ValueAnimator.ofFloat(0f, 360f);
    private boolean wanted;
    private boolean visible;

    Spinner(View host) {
        this.host = host;
        turn.setDuration(900);
        turn.setRepeatCount(ValueAnimator.INFINITE);
        turn.setInterpolator(new LinearInterpolator());
        turn.addUpdateListener(a -> host.invalidate());
    }

    void spin(boolean on) {
        wanted = on;
        update();
    }

    /** Call from onVisibilityAggregated. */
    void visible(boolean on) {
        visible = on;
        update();
    }

    private void update() {
        boolean run = wanted && visible;
        if (run && !turn.isStarted()) turn.start();
        else if (!run && turn.isStarted()) turn.cancel();
        host.invalidate();
    }

    void draw(Canvas canvas, float cx, float cy, float radius, Paint stroke) {
        // Animations may be off system-wide; the arc then stands still but still shows.
        float start = turn.isStarted() ? (float) turn.getAnimatedValue() : 0f;
        canvas.drawArc(cx - radius, cy - radius, cx + radius, cy + radius, start - 90, 270, false, stroke);
    }
}
