package com.local.ctrldeck;

import android.content.Context;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** A line of app icons to open; hidden while it has none. */
final class AppStrip extends HorizontalScrollView {
    private final AppCatalog catalog;
    private final LinearLayout icons;
    private final List<String> shown = new ArrayList<>();
    private Consumer<AppCatalog.App> onOpen = a -> {};

    /** @param side inset of the first icon, so the line can scroll up to the container's edge */
    AppStrip(Context c, AppCatalog catalog, int side) {
        super(c);
        this.catalog = catalog;
        icons = new LinearLayout(c);
        setHorizontalScrollBarEnabled(false);
        setClipToPadding(false);
        setPadding(side, 0, side, 0);
        addView(icons);
        setVisibility(GONE);
    }

    void setOnOpen(Consumer<AppCatalog.App> l) {
        onOpen = l;
    }

    void bind(List<AppCatalog.App> apps) {
        setVisibility(apps.isEmpty() ? GONE : VISIBLE);
        List<String> pkgs = new ArrayList<>();
        for (AppCatalog.App a : apps) pkgs.add(a.pkg);
        if (pkgs.equals(shown)) return;
        shown.clear();
        shown.addAll(pkgs);
        icons.removeAllViews();
        Context c = getContext();
        int size = Ui.dp(c, 56), pad = Ui.dp(c, 6);
        for (AppCatalog.App a : apps) {
            ImageView v = new ImageView(c);
            v.setPadding(pad, pad, pad, pad);
            v.setBackground(Ui.ripple(c, Ui.shape(c.getColor(R.color.group), size / 2f)));
            v.setClipToOutline(true);
            v.setContentDescription(c.getString(R.string.open_app, a.label));
            v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(Button.class.getName());
                }
            });
            v.setOnClickListener(x -> onOpen.accept(a));
            catalog.icon(a, v);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(size, size);
            p.setMarginEnd(Ui.dp(c, 12));
            icons.addView(v, p);
        }
    }
}
