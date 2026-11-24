package com.gathin.tvhome;

import android.app.Activity;
import android.content.Intent;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;

/**
 * The Settings pill and the remote's Settings key. A click opens the TV's Settings; hold OK opens the
 * launcher's own menu (next wallpaper, Launcher settings, Module cards, Edit dock, Reorder, App info).
 */
final class SettingsMenu {
    static final int LAUNCHER_SETTINGS_REQUEST = 42;

    private final Activity activity;
    private final FrameLayout root;
    private final DropDowns dropDowns;
    private final View pill;
    private final float density;
    /** config settings_key_keycodes / settings_key_panel, so the Settings button works on Home without HomeKeyService. */
    private final int[] keycodes;
    private final boolean keyPanel;
    /** remote_broadcast set: KeyBroadcast opens Settings for this key, so Home only consumes it. */
    private final boolean keyBroadcast;
    private final boolean dockRow;
    private final DailyWallpaper dailyWallpaper;
    private final ModuleCards cards;
    private final Reorder reorder;
    private final TileFocus focus;
    private final AppAdapter adapter;

    SettingsMenu(Activity activity, FrameLayout root, DropDowns dropDowns, Config cfg, DailyWallpaper dailyWallpaper,
                 ModuleCards cards, Reorder reorder, TileFocus focus, AppAdapter adapter, float density) {
        this.activity = activity;
        this.root = root;
        this.dropDowns = dropDowns;
        this.dailyWallpaper = dailyWallpaper;
        this.cards = cards;
        this.reorder = reorder;
        this.focus = focus;
        this.adapter = adapter;
        this.density = density;
        keycodes = cfg.settingsKeycodes;
        keyPanel = cfg.settingsKeyPanel;
        keyBroadcast = !cfg.remoteBroadcast.isEmpty();
        dockRow = cfg.dockRow;
        pill = activity.findViewById(R.id.btnSettings);
        pill.setOnClickListener(v -> Launch.open(activity, Launch.systemIntent(activity, Settings.ACTION_SETTINGS)));
        pill.setOnLongClickListener(v -> {
            show();
            return true;
        });
    }

    /** Launcher settings, for a result: Home rebuilds when they close with a change. */
    void openLauncherSettings() {
        activity.startActivityForResult(new Intent(activity, LauncherSettingsActivity.class), LAUNCHER_SETTINGS_REQUEST);
    }

    /**
     * A Settings button sent as a keycode (settings_key_keycodes, e.g. 83 on TCL Google TV remotes) opens the same
     * thing HomeKeyService would. While that service runs it consumes the key first; without it (not enabled,
     * or switched off by a force-stop) the stock launcher is gone too, so Home handles the key itself.
     */
    boolean handleKey(KeyEvent event) {
        for (int code : keycodes) {
            if (event.getKeyCode() != code) continue;
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled() && !keyBroadcast) {
                Launch.open(activity, keyPanel ? new Intent(activity, QuickSettingsActivity.class)
                        : Launch.systemIntent(activity, Settings.ACTION_SETTINGS));
            }
            return true;
        }
        return false;
    }

    private void show() {
        View panel = activity.getLayoutInflater().inflate(R.layout.popup_inputs, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);
        PopupWindow popup = dropDowns.create(panel, (int) (200 * density));
        if (dailyWallpaper != null) addRow(rows, popup, R.string.next_wallpaper, dailyWallpaper::next);
        addRow(rows, popup, R.string.launcher_settings, this::openLauncherSettings);
        if (cards != null) addRow(rows, popup, R.string.module_cards, cards::showList);
        if (dockRow) addRow(rows, popup, R.string.dock_edit, reorder::startDockEdit);
        addRow(rows, popup, R.string.reorder, reorder::toggle);
        // A long press on a tile moves it, so App info for the last focused tile is here.
        int infoPos = focus.lastSlot();
        addRow(rows, popup, R.string.library_app_info, () -> adapter.openAppInfo(infoPos));
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        popup.setWidth(Math.max((int) (200 * density), panel.getMeasuredWidth()));
        // Hebrew puts Settings at the left of the header: grow the menu inward from it.
        dropDowns.dropIn(popup, panel, pill, activity.getResources().getBoolean(R.bool.rtl_menu_bar)
                ? Gravity.START : Gravity.END);
        rows.getChildAt(0).requestFocus();
    }

    private void addRow(LinearLayout rows, PopupWindow popup, int title, Runnable action) {
        View row = dropDowns.addRow(rows, popup, activity.getText(title), action);
        row.findViewById(R.id.icon).setVisibility(View.GONE);
        row.findViewById(R.id.dot).setVisibility(View.GONE);
        row.findViewById(R.id.status).setVisibility(View.GONE);
        // The OK-up after opening the menu must not activate its first row.
        final boolean[] pressed = {false};
        row.setOnKeyListener((v, code, event) -> {
            if (code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) pressed[0] = true;
                return true;
            }
            boolean activate = pressed[0];
            pressed[0] = false;
            if (activate) {
                popup.dismiss();
                action.run();
            }
            return true;
        });
    }
}
