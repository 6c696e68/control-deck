package com.local.ctrldeck;

import android.animation.TimeInterpolator;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.animation.PathInterpolator;

/** Curves, durations and vibrations shared by every component. */
final class Motion {
    static final long SWITCH_MS = 300;
    static final long CARD_MS = 400;
    static final long TICK_MS = 200;
    static final long SHEET_IN_MS = 350;
    static final long SHEET_OUT_MS = 250;

    static final TimeInterpolator ENTER = new PathInterpolator(0.05f, 0.7f, 0.1f, 1f);
    static final TimeInterpolator EXIT = new PathInterpolator(0.3f, 0f, 0.8f, 0.15f);
    static final TimeInterpolator STANDARD = new PathInterpolator(0.2f, 0f, 0f, 1f);

    private static final double DAMPING = 0.8;
    private static final double FREQUENCY = 8;

    /** A spring with damping 0.8: overshoots slightly, then rests at 1. */
    static final TimeInterpolator SPRING = t -> {
        if (t >= 1f) return 1f;
        double damped = FREQUENCY * Math.sqrt(1 - DAMPING * DAMPING);
        double decay = Math.exp(-DAMPING * FREQUENCY * t);
        return (float) (1 - decay * (Math.cos(damped * t)
                + DAMPING * FREQUENCY / damped * Math.sin(damped * t)));
    };

    private Motion() {}

    static void toggled(View v, boolean on) {
        v.performHapticFeedback(on ? HapticFeedbackConstants.TOGGLE_ON : HapticFeedbackConstants.TOGGLE_OFF);
    }

    static void confirm(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
    }

    static void reject(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.REJECT);
    }

    static void step(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK);
    }
}
