package com.local.ctrldeck;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Apps with a launcher icon, sorted for Vietnamese, and their icons. */
final class AppCatalog {
    static final class App {
        final String pkg;
        final String label;

        App(String pkg, String label) {
            this.pkg = pkg;
            this.label = label;
        }
    }

    private static final int ICON_DP = 40;

    private final Context context;
    private final Executor io;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> icons = new LruCache<>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };

    AppCatalog(Context context, Executor io) {
        this.context = context;
        this.io = io;
    }

    /** Reads the installed apps again on every call; calls back on the main thread. */
    void load(Consumer<List<App>> cb) {
        io.execute(() -> {
            List<App> apps = query();
            main.post(() -> cb.accept(apps));
        });
    }

    private List<App> query() {
        PackageManager pm = context.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<App> apps = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ResolveInfo ri : pm.queryIntentActivities(launcher, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(context.getPackageName()) || !seen.add(pkg)) continue;
            apps.add(new App(pkg, ri.activityInfo.applicationInfo.loadLabel(pm).toString()));
        }
        Collator order = Collator.getInstance(Locale.forLanguageTag("vi"));
        apps.sort((a, b) -> order.compare(a.label, b.label));
        return apps;
    }

    /** Shows the icon now when cached, otherwise as soon as it is loaded. */
    void icon(App app, ImageView view) {
        view.setTag(app.pkg);
        Bitmap hit = icons.get(app.pkg);
        view.setImageBitmap(hit);
        if (hit != null) return;
        int size = Math.round(ICON_DP * context.getResources().getDisplayMetrics().density);
        io.execute(() -> {
            Bitmap bmp = render(app.pkg, size);
            if (bmp == null) return;
            icons.put(app.pkg, bmp);
            main.post(() -> {
                // The row may have been recycled for another app meanwhile.
                if (app.pkg.equals(view.getTag())) view.setImageBitmap(bmp);
            });
        });
    }

    private Bitmap render(String pkg, int size) {
        try {
            Drawable d = context.getPackageManager().getApplicationIcon(pkg);
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, size, size);
            d.draw(new Canvas(bmp));
            return bmp;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    /** Null when the app has no launcher activity or was removed. */
    Intent launchIntent(App app) {
        return context.getPackageManager().getLaunchIntentForPackage(app.pkg);
    }
}
