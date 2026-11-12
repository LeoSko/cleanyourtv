package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The Inputs pill and its dropdown: HDMI ports with their connection state, AV, and Live TV on the TV's tuner,
 * or the TV's own source panel where there is no TvInputManager. The pill hides when there is nothing to list.
 */
final class InputsMenu {
    private static final String CHANNEL_TYPE = "vnd.android.cursor.item/channel";

    private final Activity activity;
    private final FrameLayout root;
    private final DropDowns dropDowns;
    private final View button;
    private final float density;
    private final boolean enabled;
    private final String liveTvPkg;
    private final String liveTvAction;
    private final String inputAction;
    private final String sourcePanelService;
    private final String sourcePanelAction;
    /** Shows the pill once the TV registers an input: at boot HDMI inputs can appear after Home is shown. */
    private final TvInputManager.TvInputCallback inputCallback = new TvInputManager.TvInputCallback() {
        @Override
        public void onInputAdded(String inputId) {
            updateButton();
        }

        @Override
        public void onInputRemoved(String inputId) {
            updateButton();
        }
    };

    InputsMenu(Activity activity, FrameLayout root, DropDowns dropDowns, Config cfg, float density) {
        this.activity = activity;
        this.root = root;
        this.dropDowns = dropDowns;
        this.density = density;
        enabled = cfg.inputsButton;
        liveTvPkg = cfg.liveTvPackage;
        liveTvAction = cfg.liveTvAction;
        inputAction = cfg.inputAction;
        sourcePanelService = cfg.sourcePanelService;
        sourcePanelAction = cfg.sourcePanelAction;
        button = activity.findViewById(R.id.btnInputs);
        button.setOnClickListener(v -> show());
    }

    private TvInputManager inputManager() {
        return (TvInputManager) activity.getSystemService(Activity.TV_INPUT_SERVICE);
    }

    void register(Handler handler) {
        TvInputManager tim = inputManager();
        if (tim != null) tim.registerCallback(inputCallback, handler);
    }

    void unregister() {
        TvInputManager tim = inputManager();
        if (tim != null) tim.unregisterCallback(inputCallback);
    }

    /** Hides the pill when it would have nothing to list: streaming boxes have no HDMI-in, AV or tuner. */
    void updateButton() {
        boolean any = liveTvIntent() != null || !sourcePanelService.isEmpty();
        TvInputManager tim = inputManager();
        if (!any && tim != null) {
            for (TvInputInfo info : tim.getTvInputList()) {
                // Inputs hidden in Settings > Inputs are left out of the menu, so they don't count here either.
                if (info.isPassthroughInput() && !info.isHidden(activity)) {
                    any = true;
                    break;
                }
            }
        }
        button.setVisibility(any && enabled ? View.VISIBLE : View.GONE);
    }

    /** The Live TV app's launch intent: its leanback entry point, or the configured action if it has none. */
    private Intent liveTvIntent() {
        if (liveTvPkg.isEmpty()) return null;
        Intent i = activity.getPackageManager().getLeanbackLaunchIntentForPackage(liveTvPkg);
        if (i != null || liveTvAction.isEmpty()) return i;
        Intent byAction = new Intent(liveTvAction).setPackage(liveTvPkg);
        return activity.getPackageManager().resolveActivity(byAction, 0) != null ? byAction : null;
    }

    /**
     * Live TV on the system tuner tunerId, when the Live TV package itself handles that input's URI.
     * The unrestricted input player also resolves it (that is how HDMI opens), but on the
     * AIWA AI PONT SA that player stays black, and the Live TV package does not handle the
     * URI at all, which used to toast "Not available on this TV". Keep the leanback activity
     * then: it is the same path as the Live TV tile. Do not drop the package restriction.
     */
    private Intent liveTvOn(String tunerId) {
        Intent liveTv = liveTvIntent();
        if (liveTv == null || tunerId == null) return liveTv;
        Intent tuned = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(TvContract.buildChannelUriForPassthroughInput(tunerId), CHANNEL_TYPE)
                .setPackage(liveTvPkg);
        return tuned.resolveActivity(activity.getPackageManager()) != null ? tuned : liveTv;
    }

    /** The TV's own source-selection panel, for TVs that have no TvInputManager (TCL Android TV 9). */
    private void openSourcePanel() {
        Intent i = new Intent(sourcePanelAction);
        ComponentName c = ComponentName.unflattenFromString(sourcePanelService);
        if (c != null) i.setComponent(c);
        try {
            activity.startService(i);
        } catch (Exception e) {
            Toast.makeText(activity, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    /** Switches to a passthrough input (HDMI, AV). The standard way is ACTION_VIEW on its channel URI,
     *  which the Live TV app handles; where nothing takes that, the configured `input_action` is sent
     *  with the same URI instead (XGIMI's HDMI player only answers com.xgimi.action.hdmiPlayer). */
    private void openInput(String inputId) {
        Uri uri = TvContract.buildChannelUriForPassthroughInput(inputId);
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, CHANNEL_TYPE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(view);
            return;
        } catch (ActivityNotFoundException e) {
            if (inputAction.isEmpty()) {
                Toast.makeText(activity, R.string.not_available, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        Launch.open(activity, new Intent(inputAction).setDataAndType(uri, CHANNEL_TYPE));
    }

    /** Dropdown menu under the Inputs pill: HDMI ports (with connection state), AV and Live TV. */
    void show() {
        View panel = activity.getLayoutInflater().inflate(R.layout.popup_inputs, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);
        // Compact: as wide as the Inputs pill (a touch wider so "HDMI 1" fits), hanging right below it.
        int width = Math.max(button.getWidth(), (int) (150 * density));
        final PopupWindow popup = dropDowns.create(panel, width);

        TvInputManager tim = inputManager();
        String tunerId = null;
        if (tim != null) {
            List<TvInputInfo> inputs = sortedInputs(tim);
            tunerId = systemTuner(inputs);
            addPassthroughRows(rows, popup, tim, inputs);
        }
        // Nothing to list where there is no TvInputManager: the TV's own source panel switches inputs.
        if (rows.getChildCount() == 0 && !sourcePanelService.isEmpty()) {
            addRow(rows, popup, R.drawable.ic_input, activity.getString(R.string.inputs), -1, this::openSourcePanel);
        }
        Intent liveTv = liveTvOn(tunerId);
        if (liveTv != null) {
            if (rows.getChildCount() > 0) addSeparator(rows);
            addRow(rows, popup, R.drawable.ic_livetv, activity.getString(R.string.live_tv), -1,
                    () -> Launch.open(activity, liveTv));
        }
        if (rows.getChildCount() == 0) {
            Toast.makeText(activity, R.string.no_inputs, Toast.LENGTH_SHORT).show();
            return;
        }

        // Fit the widest row: TVs that report a status on every port (Sony) would otherwise squeeze the names out.
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        popup.setWidth(Math.max(width, Math.min(panel.getMeasuredWidth(), (int) (360 * density))));

        int alignment = activity.getResources().getBoolean(R.bool.rtl_menu_bar) ? Gravity.END : Gravity.START;
        dropDowns.dropIn(popup, panel, button, alignment);
        rows.getChildAt(0).requestFocus();
    }

    /** HDMI ports first in port order, then AV and the rest. */
    private List<TvInputInfo> sortedInputs(TvInputManager tim) {
        List<TvInputInfo> inputs = new ArrayList<>(tim.getTvInputList());
        Collections.sort(inputs, (a, b) -> {
            boolean ha = a.getType() == TvInputInfo.TYPE_HDMI, hb = b.getType() == TvInputInfo.TYPE_HDMI;
            if (ha != hb) return ha ? -1 : 1;
            return String.valueOf(a.loadLabel(activity)).compareToIgnoreCase(String.valueOf(b.loadLabel(activity)));
        });
        return inputs;
    }

    /**
     * The system tuner input Live TV should open, or null. Prefer a hardware tuner: the framework names those
     * ".../HW<n>". System apps such as AirPlay also register software inputs of type TUNER and may sort first
     * (seen on TCL G05). Among tuners of the same kind, skip an analog input when another is present.
     * MediaTek names them AnalogInputService and TunerInputService; alphabetical order
     * would pick the analog one, and Live TV then opens a dead ATV source.
     */
    private static String systemTuner(List<TvInputInfo> inputs) {
        String tunerId = null;
        boolean tunerIsHw = false;
        boolean tunerIsAnalog = false;
        for (TvInputInfo info : inputs) {
            if (info.getType() != TvInputInfo.TYPE_TUNER
                    || (info.getServiceInfo().applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) == 0) continue;
            boolean hw = info.getId().matches(".*/HW\\d+$");
            boolean analog = info.getId().toLowerCase(Locale.ROOT).contains("analog");
            boolean better = tunerId == null
                    || (hw && !tunerIsHw)
                    || (hw == tunerIsHw && tunerIsAnalog && !analog)
                    || (hw == tunerIsHw && analog == tunerIsAnalog
                            && info.getId().compareTo(tunerId) < 0);
            if (better) {
                tunerId = info.getId();
                tunerIsHw = hw;
                tunerIsAnalog = analog;
            }
        }
        return tunerId;
    }

    /** One row per passthrough input the TV's Settings > Inputs does not hide; a line before the first non-HDMI one. */
    private void addPassthroughRows(LinearLayout rows, PopupWindow popup, TvInputManager tim, List<TvInputInfo> inputs) {
        // Some TVs (Sony) report every HDMI port as connected whether or not anything is plugged in,
        // so drop the HDMI status then. A TV with every port really in use loses it too.
        int hdmiPorts = 0, hdmiConnected = 0;
        for (TvInputInfo info : inputs) {
            if (!info.isPassthroughInput() || info.getType() != TvInputInfo.TYPE_HDMI) continue;
            hdmiPorts++;
            if (tim.getInputState(info.getId()) == TvInputManager.INPUT_STATE_CONNECTED) hdmiConnected++;
        }
        boolean hdmiStateBogus = hdmiPorts > 1 && hdmiConnected == hdmiPorts;
        boolean sawNonHdmi = false;
        for (TvInputInfo info : inputs) {
            if (!info.isPassthroughInput() || info.isHidden(activity)) continue;
            boolean hdmi = info.getType() == TvInputInfo.TYPE_HDMI;
            final String id = info.getId();
            int state = hdmi && hdmiStateBogus ? -1 : tim.getInputState(id);
            if (!hdmi && rows.getChildCount() > 0 && !sawNonHdmi) addSeparator(rows);
            if (!hdmi) sawNonHdmi = true;
            addRow(rows, popup, hdmi ? R.drawable.ic_input : R.drawable.ic_av, label(info, hdmi), state,
                    () -> openInput(id));
        }
    }

    /** "HDMI 2", or the name given in Settings > Inputs (e.g. "MacBook Pro") first and the port after it. */
    private String label(TvInputInfo info, boolean hdmi) {
        CharSequence l = info.loadLabel(activity);
        String label = l == null ? info.getId() : l.toString();
        if (hdmi && !label.toUpperCase(Locale.ROOT).contains("HDMI")) label = "HDMI " + label;
        CharSequence custom = info.loadCustomLabel(activity);
        if (custom != null && custom.length() > 0 && !custom.toString().equals(label)) {
            label = custom + " · " + label;
        }
        return label;
    }

    private void addSeparator(LinearLayout rows) {
        View line = new View(activity);
        line.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) density);
        int m = (int) (6 * density), h = (int) (12 * density);
        lp.setMargins(h, m, h, m);
        rows.addView(line, lp);
    }

    private void addRow(LinearLayout rows, PopupWindow popup, int iconRes, String title, int state, Runnable action) {
        View row = dropDowns.addRow(rows, popup, title, action);
        ((ImageView) row.findViewById(R.id.icon)).setImageResource(iconRes);
        TextView status = row.findViewById(R.id.status);
        View dot = row.findViewById(R.id.dot);
        // This TV reports "standby" for every port whether or not something is plugged in, so only
        // definite states are shown.
        if (state == TvInputManager.INPUT_STATE_CONNECTED) {
            status.setText(R.string.connected);
            dot.setVisibility(View.VISIBLE);
        } else if (state == TvInputManager.INPUT_STATE_DISCONNECTED) {
            status.setText(R.string.not_connected);
            dot.setVisibility(View.GONE);
        } else {
            status.setVisibility(View.GONE);
            dot.setVisibility(View.GONE);
        }
    }
}
