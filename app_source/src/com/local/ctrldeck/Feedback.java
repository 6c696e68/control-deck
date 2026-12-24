package com.local.ctrldeck;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;

/** Short messages several screens share. */
final class Feedback {
    private Feedback() {}

    /** Says that a command got no answer; switches offer to send it again. */
    static void timedOut(Activity a, StateRepo.Snapshot s) {
        // A dead daemon already has its own card or strip.
        if (s.failed == null || s.serviceDown) return;
        Motion.reject(a.getWindow().getDecorView());
        StateRepo repo = DeckApp.get(a).repo;
        if (s.failed == StateRepo.Cmd.KEYBOX || s.failed == StateRepo.Cmd.PREPARE || s.state == null) {
            Snack.show(a, a.getString(R.string.no_answer), 0, null);
            return;
        }
        boolean now = s.failed == StateRepo.Cmd.MANAGER ? s.state.managerHidden
                : s.failed == StateRepo.Cmd.USB ? s.state.usbOn
                : s.failed == StateRepo.Cmd.PROPS ? s.state.propsClean : s.state.bankOn;
        Snack.show(a, a.getString(R.string.no_answer), R.string.retry, () -> repo.send(s.failed, !now));
    }

    static void open(Activity a, AppCatalog.App app) {
        Intent i = DeckApp.get(a).catalog.launchIntent(app);
        try {
            if (i != null) {
                a.startActivity(i);
                return;
            }
        } catch (ActivityNotFoundException | SecurityException ignored) {
            // Said below.
        }
        Snack.show(a, a.getString(R.string.open_failed, app.label), 0, null);
    }
}
