package com.local.ctrldeck;

import android.app.Application;
import android.content.Context;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Holds the objects every screen shares. */
public final class DeckApp extends Application {
    final ExecutorService io = Executors.newFixedThreadPool(3);
    StateRepo repo;
    KeyboxProbe probe;
    AppCatalog catalog;
    private KeyboxManager keybox;

    static DeckApp get(Context c) {
        return (DeckApp) c.getApplicationContext();
    }

    @Override public void onCreate() {
        super.onCreate();
        repo = new StateRepo(this, io);
        probe = new KeyboxProbe(io);
        catalog = new AppCatalog(this, io);
    }

    /** Reads its files on first use, so call it off the main thread. */
    synchronized KeyboxManager keybox() {
        if (keybox == null) keybox = new KeyboxManager(getFilesDir());
        return keybox;
    }
}
