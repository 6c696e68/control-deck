package com.local.ctrldeck;

import android.content.Context;
import android.database.ContentObserver;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * The app's only link to the daemon: sends command files, watches the files the daemon
 * publishes. All public methods and callbacks run on the main thread.
 */
final class StateRepo {
    enum Cmd { MANAGER, USB, PROPS, BANK, PREPARE, KEYBOX }

    interface Listener { void onChanged(Snapshot s); }

    static final class Snapshot {
        /** Null until the daemon has published a state since this boot. */
        final DeckState state;
        final boolean serviceDown;
        private final OneClickStatus oneClick;
        final List<String> selected;
        final Set<String> keyboxPkgs;
        /** Commands still waiting for the daemon, with the value asked for. */
        final Map<Cmd, Boolean> pending;
        /** The command that just timed out; set for one callback only. */
        final Cmd failed;

        Snapshot(DeckState state, boolean serviceDown, OneClickStatus oneClick, List<String> selected,
                Set<String> keyboxPkgs, Map<Cmd, Boolean> pending, Cmd failed) {
            this.state = state;
            this.serviceDown = serviceDown;
            this.oneClick = oneClick;
            this.selected = selected;
            this.keyboxPkgs = keyboxPkgs;
            this.pending = pending;
            this.failed = failed;
        }

        boolean preparing() {
            OneClickStatus.Kind k = run().kind;
            return k == OneClickStatus.Kind.QUEUED || k == OneClickStatus.Kind.RUNNING;
        }

        /** The one-click run as the user sees it: just sent counts as queued, not as the last result. */
        OneClickStatus run() {
            return pending.containsKey(Cmd.PREPARE) ? OneClickStatus.parse("queued|") : oneClick;
        }
    }

    private static final class Wait {
        final boolean want;
        final long deadline;

        Wait(boolean want) {
            this.want = want;
            this.deadline = SystemClock.uptimeMillis() + COMMAND_MS;
        }
    }

    /** What the files said, read off the main thread. */
    private static final class Disk {
        DeckState state;
        OneClickStatus oneClick;
        List<String> selected;
        Set<String> keyboxPkgs;
    }

    private static final String STATE = "deck_state";
    private static final String STATUS = "oneclick_status";
    private static final String SELECTED = "oneclick_sel";
    private static final String KEYBOX_LIST = "keybox_list";
    private static final Set<String> WATCHED = Set.of(STATE, STATUS, SELECTED, KEYBOX_LIST);

    // uptimeMillis based: time spent asleep never counts as the daemon being late.
    private static final long COMMAND_MS = 12_000;
    private static final long PING_MS = 8_000;
    private static final long RESTART_MS = 30_000;
    private static final long PREPARE_STALL_MS = 60_000;

    private static final String RESTART =
            "m=/data/adb/modules/roottoggle; p=/data/adb/ctrldeck.pid; old=$(cat $p 2>/dev/null); "
            + "case \"$(tr '\\0' ' ' </proc/$old/cmdline 2>/dev/null)\" in *roottoggle/service.sh*) kill $old;; esac; "
            + "rm -f $p; [ -f $m/service.sh ] || exit 1; "
            + "ASH_STANDALONE=1 setsid /data/adb/ksu/bin/busybox sh $m/service.sh </dev/null >/dev/null 2>&1 &";

    private final Context context;
    private final File dir;
    private final Executor io;
    /** One thread, so files are written and read in the order asked. */
    private final Executor files = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private final Map<Cmd, Wait> waits = new EnumMap<>(Cmd.class);
    private final Map<String, Wait> keyboxWaits = new HashMap<>();
    private final FileObserver observer;
    private final ContentObserver usbObserver;
    private final Runnable tick = () -> reload(true);

    private Disk disk;
    private boolean serviceDown;
    private long pingDeadline;
    /** Wall clock, only to compare with the time the daemon writes into its state. */
    private long pingSentAt;
    private int prepares;
    private Snapshot last;

    StateRepo(Context context, Executor io) {
        this.context = context;
        this.dir = context.getFilesDir();
        this.io = io;
        observer = new FileObserver(dir, FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO) {
            @Override public void onEvent(int event, String name) {
                if (name == null || !WATCHED.contains(name)) return;
                main.post(() -> onFile(name));
            }
        };
        // USB debugging can also change in system settings; the daemon alone would notice late.
        usbObserver = new ContentObserver(main) {
            @Override public void onChange(boolean self) { ping(); }
        };
    }

    // Listeners

    void addListener(Listener l) {
        if (listeners.isEmpty()) {
            observer.startWatching();
            context.getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.ADB_ENABLED), false, usbObserver);
            reload();
            ping();
        }
        listeners.add(l);
        if (last != null) l.onChanged(last);
    }

    void removeListener(Listener l) {
        listeners.remove(l);
        if (listeners.isEmpty()) {
            observer.stopWatching();
            context.getContentResolver().unregisterContentObserver(usbObserver);
            // Nobody is watching for the answer any more; the next screen asks again.
            pingDeadline = 0;
        }
    }

    // Commands

    void send(Cmd cmd, boolean on) {
        waits.put(cmd, new Wait(on));
        write(file(cmd), cmd == Cmd.MANAGER ? (on ? "hide" : "unhide")
                : cmd == Cmd.BANK ? (on ? "on" : "off") : (on ? "1" : "0"));
        publish(null);
        schedule();
    }

    /** Remembers the ticked apps without applying anything. */
    void select(List<String> pkgs) {
        write(SELECTED, String.join("\n", pkgs));
    }

    void prepare(List<String> pkgs) {
        if (pkgs.isEmpty()) return;
        prepares++;
        waits.put(Cmd.PREPARE, new Wait(true));
        // In this order: the daemon's first status must never be overwritten by ours.
        write(STATUS, "queued|" + pkgs.size() + " app");
        write(SELECTED, String.join("\n", pkgs));
        write(file(Cmd.PREPARE), String.join("\n", pkgs));
        publish(null);
        schedule();
    }

    void setKeybox(String pkg, boolean on) {
        keyboxWaits.put(pkg, new Wait(on));
        files.execute(() -> {
            // Appended, not replaced: an earlier tick may still be waiting in the file.
            try (FileOutputStream out = new FileOutputStream(new File(dir, file(Cmd.KEYBOX)), true)) {
                out.write(((on ? "+" : "-") + pkg + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // The wait times out and the tick goes back.
            }
        });
        publish(null);
        schedule();
    }

    /** Asks the daemon to publish a fresh state; no answer in time means it is not running. */
    void ping() {
        pingDeadline = Math.max(pingDeadline, SystemClock.uptimeMillis() + PING_MS);
        pingSentAt = System.currentTimeMillis();
        write("ping_cmd", "1");
        schedule();
    }

    void restartService() {
        serviceDown = false;
        if (disk != null) disk.state = null;
        pingDeadline = SystemClock.uptimeMillis() + RESTART_MS;
        pingSentAt = System.currentTimeMillis();
        publish(null);
        schedule();
        io.execute(() -> {
            if (Shell.root(RESTART, 10_000) == null) {
                main.post(() -> {
                    pingDeadline = 0;
                    serviceDown = true;
                    publish(null);
                });
            }
        });
    }

    // Reading back

    private void onFile(String name) {
        if (name.equals(STATE)) {
            pingDeadline = 0;
            serviceDown = false;
        }
        reload();
    }

    private void reload() {
        reload(false);
    }

    /** @param judge also give up on whatever is overdue, once the files have been read */
    private void reload(boolean judge) {
        int asked = prepares;
        files.execute(() -> {
            Disk d = new Disk();
            long boot = System.currentTimeMillis() - SystemClock.elapsedRealtime();
            DeckState state = DeckState.parse(read(STATE));
            // A state from before the reboot says nothing about now.
            d.state = state != null && state.ts * 1000 >= boot ? state : null;
            File status = new File(dir, STATUS);
            OneClickStatus oc = OneClickStatus.parse(read(STATUS));
            boolean active = oc.kind == OneClickStatus.Kind.QUEUED || oc.kind == OneClickStatus.Kind.RUNNING;
            boolean stalled = active && (status.lastModified() < boot
                    || System.currentTimeMillis() - status.lastModified() > PREPARE_STALL_MS);
            d.oneClick = stalled ? OneClickStatus.parse(null) : oc;
            d.selected = Collections.unmodifiableList(new ArrayList<>(lines(SELECTED)));
            d.keyboxPkgs = lines(KEYBOX_LIST);
            main.post(() -> {
                disk = d;
                settle(asked == prepares);
                publish(judge ? expire() : null);
                if (judge) schedule();
            });
        });
    }

    /** Drops every wait whose result is now visible in the files. */
    private void settle(boolean statusIsFresh) {
        DeckState s = disk.state;
        if (s != null) {
            settle(Cmd.MANAGER, s.managerHidden);
            settle(Cmd.USB, s.usbOn);
            settle(Cmd.PROPS, s.propsClean);
            settle(Cmd.BANK, s.bankOn);
        }
        // A status read before the latest request still describes the previous run.
        if (statusIsFresh && disk.oneClick.kind != OneClickStatus.Kind.QUEUED) waits.remove(Cmd.PREPARE);
        keyboxWaits.entrySet().removeIf(e -> disk.keyboxPkgs.contains(e.getKey()) == e.getValue().want);
    }

    private void settle(Cmd cmd, boolean now) {
        Wait w = waits.get(cmd);
        if (w != null && w.want == now) waits.remove(cmd);
    }

    private void schedule() {
        main.removeCallbacks(tick);
        long next = pingDeadline == 0 ? Long.MAX_VALUE : pingDeadline;
        for (Wait w : waits.values()) next = Math.min(next, w.deadline);
        for (Wait w : keyboxWaits.values()) next = Math.min(next, w.deadline);
        if (next != Long.MAX_VALUE) main.postAtTime(tick, next);
    }

    /** Gives up on everything overdue and returns the last command that failed, or null. */
    private Cmd expire() {
        long now = SystemClock.uptimeMillis();
        if (pingDeadline != 0 && now >= pingDeadline) {
            boolean answered = disk.state != null && disk.state.ts * 1000 >= pingSentAt - 1000;
            // While preparing the daemon is busy, not dead; ask again later.
            boolean busy = disk.oneClick.kind == OneClickStatus.Kind.RUNNING;
            pingDeadline = !answered && busy ? now + PING_MS : 0;
            serviceDown = !answered && !busy;
        }
        Cmd failed = null;
        for (Iterator<Map.Entry<Cmd, Wait>> it = waits.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Cmd, Wait> e = it.next();
            if (now < e.getValue().deadline) continue;
            it.remove();
            failed = e.getKey();
            withdraw(failed);
        }
        if (keyboxWaits.values().stream().anyMatch(w -> now >= w.deadline)) {
            // All ticks share one command file, so they are withdrawn together.
            keyboxWaits.clear();
            failed = Cmd.KEYBOX;
            withdraw(failed);
        }
        return failed;
    }

    /** A command nobody took must not run by surprise later. */
    private void withdraw(Cmd cmd) {
        files.execute(() -> {
            boolean unclaimed = new File(dir, file(cmd)).delete();
            if (cmd == Cmd.PREPARE && unclaimed) writeNow(STATUS, "idle");
        });
    }

    private void publish(Cmd failed) {
        if (disk == null) return;
        Map<Cmd, Boolean> pending = new EnumMap<>(Cmd.class);
        for (Map.Entry<Cmd, Wait> e : waits.entrySet()) pending.put(e.getKey(), e.getValue().want);
        Set<String> keybox = new LinkedHashSet<>(disk.keyboxPkgs);
        for (Map.Entry<String, Wait> e : keyboxWaits.entrySet()) {
            if (e.getValue().want) keybox.add(e.getKey());
            else keybox.remove(e.getKey());
        }
        last = new Snapshot(disk.state, serviceDown, disk.oneClick, disk.selected, keybox, pending, null);
        Snapshot now = failed == null ? last : new Snapshot(disk.state, serviceDown, disk.oneClick,
                disk.selected, keybox, pending, failed);
        for (Listener l : new ArrayList<>(listeners)) l.onChanged(now);
    }

    // Files

    private static String file(Cmd cmd) {
        switch (cmd) {
            case MANAGER: return "manager_trig";
            case USB: return "usb_trig";
            case PROPS: return "props_trig";
            case BANK: return "bank_trig";
            case PREPARE: return "oneclick_cmd";
            default: return "keybox_cmd";
        }
    }

    private void write(String name, String text) {
        files.execute(() -> writeNow(name, text));
    }

    private void writeNow(String name, String text) {
        File tmp = new File(dir, name + ".tmp");
        try {
            Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), new File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ignored) {
            // The wait for this command times out and the screen says so.
        }
    }

    private String read(String name) {
        try {
            return new String(Files.readAllBytes(new File(dir, name).toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private Set<String> lines(String name) {
        Set<String> out = new LinkedHashSet<>();
        String raw = read(name);
        if (raw != null) for (String line : raw.split("\n")) if (!line.trim().isEmpty()) out.add(line.trim());
        return out;
    }
}