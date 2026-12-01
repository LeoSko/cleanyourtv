package com.gathin.skywall;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * The wallpaper's settings (FLEET-618): "Download new wallpaper only via Wi-Fi", on by default. Opening them asks for
 * the coarse location, so the sky follows the phone.
 */
public final class Settings extends Activity {
    static final String FILE = "settings";
    static final String WIFI_ONLY = "wifi_only";

    /** New pictures and packs may download now: the setting is off, or the phone is on Wi-Fi or Ethernet. */
    static boolean downloadsAllowed(Context context) {
        if (!context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(WIFI_ONLY, true)) return true;
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        return caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
    }

    /** Asks for the coarse location once, when it is not granted yet. */
    static void askLocation(Activity activity) {
        if (activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[] {Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        SharedPreferences settings = getSharedPreferences(FILE, MODE_PRIVATE);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(pad, pad, pad, pad);
        Switch wifi = new Switch(this);
        wifi.setText(R.string.wifi_only);
        wifi.setChecked(settings.getBoolean(WIFI_ONLY, true));
        wifi.setOnCheckedChangeListener((view, on) -> settings.edit().putBoolean(WIFI_ONLY, on).apply());
        TextView note = new TextView(this);
        note.setText(R.string.wifi_only_note);
        note.setPadding(0, pad / 2, 0, 0);
        layout.addView(wifi);
        layout.addView(note);
        setContentView(layout);
        askLocation(this);
    }
}
