package com.gathin.tvhome;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.view.KeyEvent;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * Remote buttons that only the stock launcher answered, for InputKeyService and HomeKeyService: app_keys
 * (config.xml or a theme) maps a keycode to the app it opens, as "190:com.google.android.youtube.tv" or
 * "KEYCODE_BUTTON_3:com.google.android.youtube.tv". The target can also be a Kodi folder, "kodi:" plus its path
 * (FLEET-143: the projector remote's Netflix button opens kino.pub in Kodi). One map for both services;
 * whichever filters the key first consumes it.
 */
final class RemoteKeys {
    private RemoteKeys() { }

    /** keycode -> package, with key names resolved by Android. */
    static Map<Integer, String> parseAppKeys(String[] entries) {
        return parseAppKeys(Arrays.asList(entries), KeyEvent::keyCodeFromString);
    }

    static Map<Integer, String> parseAppKeys(Iterable<String> entries) {
        return parseAppKeys(entries, KeyEvent::keyCodeFromString);
    }

    /**
     * keycode -> package. The key is a number or a KEYCODE_ name (resolved by {@code names}; 0, KEYCODE_UNKNOWN,
     * means it isn't one). Entries without a colon, with an unknown key or with no package are skipped; for a
     * keycode listed twice the last entry wins.
     */
    static Map<Integer, String> parseAppKeys(Iterable<String> entries, ToIntFunction<String> names) {
        Map<Integer, String> keys = new HashMap<>();
        for (String entry : entries) {
            if (entry == null) continue;
            String[] parts = entry.split(":", 2);
            if (parts.length != 2 || parts[1].trim().isEmpty()) continue;
            String key = parts[0].trim();
            int code;
            if (key.matches("[0-9]{1,6}")) {
                code = Integer.parseInt(key);
            } else if (key.matches("KEYCODE_[A-Z0-9_]+")) {
                code = names.applyAsInt(key);   // keyCodeFromString takes digits only from API 29, names always
            } else {
                continue;
            }
            if (code > 0) keys.put(code, parts[1].trim());
        }
        return keys;
    }

    /** A target that opens a Kodi folder instead of an app: "kodi:plugin://video.kino.pub/". */
    static final String KODI = "kodi:";

    /** Opens a remote button's target: a Kodi folder, or an app (its TV entry if it has one, else its phone entry). */
    static void launch(Context ctx, String target) {
        if (target.startsWith(KODI)) {
            try {
                Kodi.open(ctx, Kodi.windowCall(target.substring(KODI.length()), false));
            } catch (org.json.JSONException e) {
                Log.w("RemoteKeys", "kodi target " + target + ": " + e);
            }
            return;
        }
        Intent open = ctx.getPackageManager().getLeanbackLaunchIntentForPackage(target);
        if (open == null) open = ctx.getPackageManager().getLaunchIntentForPackage(target);
        if (open == null) return;
        try {
            ctx.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException ignored) {
        }
    }
}
