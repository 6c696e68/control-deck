package com.local.ctrldeck;

import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Says at the top of a screen that the daemon is not running, with the button that starts it. */
final class DownStrip extends LinearLayout {
    DownStrip(Context c) {
        super(c);
        setOrientation(VERTICAL);
        LinearLayout box = Ui.column(c);
        int p = Ui.dp(c, 16);
        box.setPadding(p, p, p, p);
        box.setBackground(Ui.shape(c.getColor(R.color.error_bg), Ui.dp(c, 24)));
        TextView title = Ui.text(c, R.style.RowTitle);
        title.setText(R.string.card_down);
        title.setTextColor(c.getColor(R.color.on_error_bg));
        box.addView(title);
        Button b = Ui.button(c, Ui.Kind.PRIMARY, c.getString(R.string.action_restart),
                () -> DeckApp.get(c).repo.restartService());
        b.setBackground(Ui.ripple(c, Ui.shape(c.getColor(R.color.on_error_bg), Ui.dp(c, 28))));
        b.setTextColor(c.getColor(R.color.error_bg));
        box.addView(b, Ui.lp(c, Ui.MATCH, Ui.WRAP, 12));
        LayoutParams lp = new LayoutParams(Ui.MATCH, Ui.WRAP);
        lp.bottomMargin = p;
        addView(box, lp);
        setVisibility(View.GONE);
    }
}
