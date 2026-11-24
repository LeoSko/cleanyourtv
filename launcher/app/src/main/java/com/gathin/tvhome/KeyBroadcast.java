package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;

import java.util.Map;

/**
 * Remote buttons from the TV's own key broadcast (remote_broadcast) instead of the accessibility key filter,
 * for InputKeyService and HomeKeyService. With a broadcast set, each service stops filtering keys, so Android
 * repeats held keys again (HOME-144), and the first service to connect handles settings_key_keycodes and
 * app_keys from the broadcast for the whole process.
 */
final class KeyBroadcast {
    private static boolean registered;

    private KeyBroadcast() { }

    /** True when the config names a broadcast: this service then filters no keys. */
    static boolean start(AccessibilityService service, Config config) {
        String action = config.remoteBroadcast;
        if (action.isEmpty()) return false;
        AccessibilityServiceInfo info = service.getServiceInfo();
        if (info != null) {
            info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            service.setServiceInfo(info);
        }
        if (registered) return true;
        registered = true;
        Context app = service.getApplicationContext();
        Map<Integer, String> appKeys = RemoteKeys.parseAppKeys(config.appKeys);
        int[] settingsKeys = config.settingsKeycodes;
        boolean panel = config.settingsKeyPanel;
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                int code = intent.getIntExtra("keycode", 0);
                String target = appKeys.get(code);
                if (target != null) {
                    RemoteKeys.launch(app, target);
                    return;
                }
                for (int key : settingsKeys) {
                    if (key == code) HomeKeyService.openSettings(app, panel);
                }
            }
        };
        IntentFilter filter = new IntentFilter(action);
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        else app.registerReceiver(receiver, filter);
        return true;
    }
}
