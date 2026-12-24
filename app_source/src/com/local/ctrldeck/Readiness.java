package com.local.ctrldeck;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Computes the five levels of the top status card from daemon state. */
public final class Readiness {
    public enum Level { CHECKING, SERVICE_DOWN, NOT_READY, READY_WARN, READY }

    public enum Missing { USB, MANAGER, PROPS }

    public enum KbLevel { UNKNOWN, OK, SOON, EXPIRED }

    public final Level level;
    public final List<Missing> missing;

    private Readiness(Level level, List<Missing> missing) {
        this.level = level;
        this.missing = missing;
    }

    /**
     * Levels are checked in order: SERVICE_DOWN, CHECKING, NOT_READY,
     * READY_WARN, READY. A null state is CHECKING unless serviceDown is set;
     * an unknown keybox does not block READY.
     */
    public static Readiness of(DeckState s, boolean serviceDown, KbLevel kb) {
        List<Missing> missing = new ArrayList<Missing>(3);
        if (s != null) {
            if (s.usbOn) missing.add(Missing.USB);
            if (!s.managerHidden) missing.add(Missing.MANAGER);
            if (!s.propsClean) missing.add(Missing.PROPS);
        }
        List<Missing> unmodifiable = Collections.unmodifiableList(missing);

        if (serviceDown) {
            return new Readiness(Level.SERVICE_DOWN, unmodifiable);
        }
        if (s == null) {
            return new Readiness(Level.CHECKING, unmodifiable);
        }
        if (!missing.isEmpty()) {
            return new Readiness(Level.NOT_READY, unmodifiable);
        }
        if (kb == KbLevel.SOON || kb == KbLevel.EXPIRED) {
            return new Readiness(Level.READY_WARN, unmodifiable);
        }
        return new Readiness(Level.READY, unmodifiable);
    }
}
