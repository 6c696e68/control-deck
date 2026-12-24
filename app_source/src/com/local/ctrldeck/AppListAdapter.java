package com.local.ctrldeck;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Apps with a tick each: the ticked ones first, in an order that only changes when the screen opens. */
final class AppListAdapter extends BaseAdapter {
    private static final int HEADER = 0, APP = 1, SKELETON = 2, NOTE = 3;
    private static final int SKELETON_ROWS = 6;

    private static final class Item {
        final int type;
        AppCatalog.App app;
        boolean first, last;
        /** For headers: the ticked section, whose title counts. */
        boolean top;

        Item(int type) {
            this.type = type;
        }
    }

    private final Context context;
    private final AppCatalog catalog;
    private final Consumer<AppCatalog.App> onToggle;
    private final int topTitle;
    private final List<Item> items = new ArrayList<>();
    /** Packages of the first section, fixed at the first submit. */
    private Set<String> top;
    private Set<String> checked = Collections.emptySet();
    private Set<String> known = Collections.emptySet();
    private boolean locked;

    /** @param topTitle title of the ticked section, with one number in it */
    AppListAdapter(Context context, AppCatalog catalog, int topTitle, Consumer<AppCatalog.App> onToggle) {
        this.context = context;
        this.catalog = catalog;
        this.topTitle = topTitle;
        this.onToggle = onToggle;
        for (int i = 0; i < SKELETON_ROWS; i++) {
            Item it = new Item(SKELETON);
            it.first = i == 0;
            it.last = i == SKELETON_ROWS - 1;
            items.add(it);
        }
    }

    /** A list with the look every app list shares. */
    static ListView list(Context c) {
        ListView v = new ListView(c);
        v.setDivider(null);
        v.setDividerHeight(Ui.dp(c, 2));
        v.setSelector(android.R.color.transparent);
        v.setHeaderDividersEnabled(false);
        v.setFooterDividersEnabled(false);
        v.setClipToPadding(false);
        v.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        v.setItemsCanFocus(true);
        int side = Ui.dp(c, 16);
        v.setPadding(side, 0, side, side);
        return v;
    }

    void submit(List<AppCatalog.App> all, Set<String> checkedPkgs, String query) {
        checked = checkedPkgs;
        if (top == null) top = new LinkedHashSet<>(checkedPkgs);
        Set<String> pkgs = new LinkedHashSet<>();
        List<Item> chosen = new ArrayList<>(), rest = new ArrayList<>();
        for (AppCatalog.App a : all) {
            pkgs.add(a.pkg);
            if (!TextMatch.matches(query, a.label, a.pkg)) continue;
            Item it = new Item(APP);
            it.app = a;
            (top.contains(a.pkg) ? chosen : rest).add(it);
        }
        known = pkgs;
        items.clear();
        section(chosen, true);
        section(rest, false);
        if (items.isEmpty()) items.add(new Item(NOTE));
        notifyDataSetChanged();
    }

    private void section(List<Item> apps, boolean isTop) {
        if (apps.isEmpty()) return;
        Item head = new Item(HEADER);
        head.top = isTop;
        items.add(head);
        apps.get(0).first = true;
        apps.get(apps.size() - 1).last = true;
        items.addAll(apps);
    }

    /** Shows other ticks without touching the rows that stay the same. */
    void update(ListView list, Set<String> checkedPkgs, boolean lock) {
        checked = checkedPkgs;
        locked = lock;
        for (int i = 0; i < list.getChildCount(); i++) {
            View v = list.getChildAt(i);
            if (!(v.getTag() instanceof Item)) continue;
            Item it = (Item) v.getTag();
            if (it.type == APP) {
                Row row = (Row) v;
                row.check(checked.contains(it.app.pkg), false, true);
                row.lock(locked);
            } else if (it.type == HEADER) {
                title((TextView) v, it);
            }
        }
    }

    private void title(TextView v, Item it) {
        if (!it.top) {
            Ui.set(v, context.getString(R.string.list_all));
            return;
        }
        int n = 0;
        for (String p : checked) if (known.contains(p)) n++;
        Ui.set(v, context.getString(topTitle, n));
    }

    @Override public int getCount() { return items.size(); }
    @Override public Object getItem(int i) { return items.get(i); }
    @Override public long getItemId(int i) { return i; }
    @Override public int getViewTypeCount() { return 4; }
    @Override public int getItemViewType(int i) { return items.get(i).type; }
    @Override public boolean areAllItemsEnabled() { return false; }
    /** Screen readers take a disabled item for a row that cannot be tapped. */
    @Override public boolean isEnabled(int i) { return items.get(i).type == APP; }

    @Override public View getView(int i, View old, ViewGroup parent) {
        Item it = items.get(i);
        View v = old != null ? old : create(it.type);
        v.setTag(it);
        if (it.type == HEADER) {
            title((TextView) v, it);
        } else if (it.type == APP) {
            Row row = (Row) v;
            row.texts(it.app.label, null);
            catalog.icon(it.app, row.icon);
            row.check(checked.contains(it.app.pkg), false, false);
            row.lock(locked);
            row.setCorners(it.first, it.last);
        } else if (it.type == SKELETON) {
            ((Row) v).setCorners(it.first, it.last);
        }
        return v;
    }

    private View create(int type) {
        switch (type) {
            case HEADER: {
                TextView v = Ui.label(context, "");
                v.setPadding(v.getPaddingLeft(), Ui.dp(context, 24), v.getPaddingRight(), v.getPaddingBottom());
                return v;
            }
            case APP: {
                Row row = new Row(context);
                row.icon.setVisibility(View.VISIBLE);
                row.tick(on -> onToggle.accept(((Item) row.getTag()).app));
                return row;
            }
            case SKELETON: {
                Row row = new Row(context);
                row.icon.setVisibility(View.VISIBLE);
                row.icon.setBackground(Ui.shape(context.getColor(R.color.field), Ui.dp(context, 20)));
                View bar = new View(context);
                bar.setBackground(Ui.shape(context.getColor(R.color.field), Ui.dp(context, 8)));
                row.addView(bar, 1, new LinearLayout.LayoutParams(Ui.dp(context, 160), Ui.dp(context, 16)));
                row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                return row;
            }
            default: {
                TextView v = Ui.text(context, R.style.Body);
                v.setText(R.string.list_none);
                v.setGravity(Gravity.CENTER);
                v.setPadding(0, Ui.dp(context, 48), 0, Ui.dp(context, 48));
                return v;
            }
        }
    }
}
