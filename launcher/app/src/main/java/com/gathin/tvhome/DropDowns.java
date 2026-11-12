package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

/**
 * The glass dropdowns that hang under the top-bar pills (Inputs, the Settings menu, Module cards), and the one
 * that is open, so Home can close it when it pauses or the App library opens.
 */
final class DropDowns {
    private final Activity activity;
    private final float density;
    private PopupWindow open;

    DropDowns(Activity activity, float density) {
        this.activity = activity;
        this.density = density;
    }

    /** A focusable, transparent popup around panel; it counts as the open one from now on. */
    PopupWindow create(View panel, int width) {
        final PopupWindow popup = new PopupWindow(panel, width, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));   // needed for Back to dismiss
        popup.setOutsideTouchable(true);
        popup.setAnimationStyle(0);
        popup.setElevation(0f);
        popup.setOnDismissListener(() -> {
            if (open == popup) open = null;
        });
        open = popup;
        return popup;
    }

    /** Drop in: fade and unfold from the top edge, hanging under the anchor pill. */
    void dropIn(PopupWindow popup, View panel, View anchor, int gravity) {
        panel.setAlpha(0f);
        panel.setPivotY(0f);
        panel.setScaleY(0.92f);
        panel.setTranslationY(-8 * density);
        popup.showAsDropDown(anchor, 0, (int) (10 * density), gravity);
        panel.animate().alpha(1f).scaleY(1f).translationY(0f).setDuration(220)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    /** Adds an item_input row titled title; OK closes the popup, then runs action. Returns the row to finish. */
    View addRow(LinearLayout rows, PopupWindow popup, CharSequence title, Runnable action) {
        View row = activity.getLayoutInflater().inflate(R.layout.item_input, rows, false);
        ((TextView) row.findViewById(R.id.title)).setText(title);
        row.setOnClickListener(v -> {
            popup.dismiss();
            action.run();
        });
        rows.addView(row);
        return row;
    }

    /** A popup created elsewhere (the App library) is now the open one. */
    void track(PopupWindow popup) {
        open = popup;
    }

    void forget() {
        open = null;
    }

    void dismiss() {
        if (open != null) open.dismiss();
    }
}
