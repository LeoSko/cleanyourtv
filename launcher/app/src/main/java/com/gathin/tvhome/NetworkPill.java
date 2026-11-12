package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;

/**
 * The network pill: the Wi-Fi name (or Ethernet, or Offline) with a VPN badge, kept up to date by network
 * callbacks. OK opens the configured VPN app or Wi-Fi settings; a long press always opens Wi-Fi settings.
 */
final class NetworkPill {
    private final Activity activity;
    private final TextView pill;
    private final Handler handler;
    private final Runnable onNetworkUp;
    private final String vpnApp;
    private final boolean networkName;
    private final float density;
    /** The festive skin's diya, whose flame shows the signal; null without the skin. */
    private final DiyaDrawable diya;
    /** Refreshes the pill when the connection changes: at boot Wi-Fi often connects after Home is shown. */
    private final ConnectivityManager.NetworkCallback networkCallback = newCallback();
    /** Listens for any VPN coming up or going down, even one this app's traffic is excluded from. */
    private final ConnectivityManager.NetworkCallback vpnCallback = newCallback();

    NetworkPill(Activity activity, TextView pill, Config cfg, DiyaDrawable diya, Handler handler, Runnable onNetworkUp,
                float density) {
        this.activity = activity;
        this.pill = pill;
        this.diya = diya;
        this.handler = handler;
        this.onNetworkUp = onNetworkUp;
        this.density = density;
        vpnApp = cfg.vpnApp;
        networkName = cfg.networkName;
        pill.setOnClickListener(v -> openPill());
        pill.setOnLongClickListener(v -> {
            Launch.open(activity, Launch.systemIntent(activity, Settings.ACTION_WIFI_SETTINGS));
            return true;
        });
        if (!cfg.networkButton) pill.setVisibility(View.GONE);
    }

    private ConnectivityManager.NetworkCallback newCallback() {
        return new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                handler.post(NetworkPill.this::update);
                // At boot Home starts before the network: fetch what failed as soon as it is up.
                handler.post(onNetworkUp);
            }

            @Override
            public void onLost(@NonNull Network network) {
                handler.post(NetworkPill.this::update);
            }
        };
    }

    void register() {
        ConnectivityManager cm = activity.getSystemService(ConnectivityManager.class);
        if (cm == null) return;
        cm.registerDefaultNetworkCallback(networkCallback);
        cm.registerNetworkCallback(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build(), vpnCallback);
    }

    void unregister() {
        ConnectivityManager cm = activity.getSystemService(ConnectivityManager.class);
        if (cm == null) return;
        cm.unregisterNetworkCallback(networkCallback);
        cm.unregisterNetworkCallback(vpnCallback);
    }

    /** The pill opens the VPN app when one is configured and installed, otherwise Wi-Fi settings. */
    private void openPill() {
        Intent i = vpnApp.isEmpty() ? null : activity.getPackageManager().getLeanbackLaunchIntentForPackage(vpnApp);
        if (i == null && !vpnApp.isEmpty()) i = activity.getPackageManager().getLaunchIntentForPackage(vpnApp);
        Launch.open(activity, i != null ? i : Launch.systemIntent(activity, Settings.ACTION_WIFI_SETTINGS));
    }

    /** Shows the Wi-Fi network name on the pill when it can be read, otherwise the connection type. */
    void update() {
        String text = activity.getString(R.string.wifi);
        boolean vpn = false, online = false;
        int icon = R.drawable.ic_wifi;
        // The diya's flame: 0 is out (offline), 1 to 4 follow the Wi-Fi signal, Ethernet burns steady at 4.
        int flame = 0;
        boolean steady = false;
        try {
            ConnectivityManager cm = (ConnectivityManager) activity.getSystemService(Context.CONNECTIVITY_SERVICE);
            boolean wifi = false, ethernet = false;
            // All networks, not just the active one: with a VPN up the active network is the VPN itself.
            for (Network net : cm != null ? cm.getAllNetworks() : new Network[0]) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                if (caps == null) continue;
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    vpn = true;
                    continue;
                }
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                online = true;
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) ethernet = true;
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true;
            }
            if (!online) {
                text = activity.getString(R.string.offline);
                vpn = false;
            } else if (ethernet) {
                text = activity.getString(R.string.ethernet);
                icon = R.drawable.ic_ethernet;
                flame = 4;
                steady = true;
            } else if (wifi) {
                WifiManager wm = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                WifiInfo info = wm != null ? wm.getConnectionInfo() : null;
                String ssid = info != null ? info.getSSID() : null;
                flame = info != null ? Math.max(1, Math.min(4, WifiManager.calculateSignalLevel(info.getRssi(), 5))) : 3;
                if (ssid != null) {
                    ssid = ssid.replace("\"", "").trim();
                    if (networkName && !ssid.isEmpty() && !ssid.contains("unknown") && !ssid.equals("0x")) text = ssid;
                }
            }
        } catch (Exception ignored) {
        }
        setLabel(text, vpn, online);
        if (diya != null) {
            if (online && flame == 0) flame = 3;   // online some other way (cellular, USB tethering)
            diya.setSteady(steady);
            diya.setFlame(flame);
        } else {
            pill.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        }
    }

    private void setLabel(String text, boolean vpn, boolean online) {
        // With a VPN app configured, a VPN that is down matters too: show a red "VPN off" capsule then.
        boolean vpnDown = !vpn && online && !vpnApp.isEmpty();
        if (!vpn && !vpnDown) {
            pill.setText(text);
            return;
        }
        // Network name, then the green lock-and-VPN (or red "VPN off") capsule drawn in place of the word.
        String badge = activity.getString(vpn ? R.string.vpn : R.string.vpn_off);
        VpnBadge span = new VpnBadge(vpn ? activity.getDrawable(R.drawable.ic_lock) : null, density);
        // The pill has a maximum width and ellipsizes at the end, which would cut the badge off after
        // a long network name, so shorten the name to whatever room the badge leaves. The total paddings
        // include the Wi-Fi icon.
        TextPaint paint = pill.getPaint();
        float room = pill.getMaxWidth() - pill.getTotalPaddingStart() - pill.getTotalPaddingEnd()
                - span.getSize(paint, badge, 0, badge.length(), null) - paint.measureText(" ") - 2 * density;
        String name = TextUtils.ellipsize(text, paint, Math.max(0, room), TextUtils.TruncateAt.END).toString();
        SpannableString label = new SpannableString(name + " " + badge);
        label.setSpan(span, name.length() + 1, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        pill.setText(label);
    }
}
