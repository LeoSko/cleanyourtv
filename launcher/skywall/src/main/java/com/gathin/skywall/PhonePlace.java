package com.gathin.skywall;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.util.Log;

import com.gathin.sky.OpenMeteo;
import com.gathin.sky.SkyController;

import java.io.IOException;

/**
 * Where the phone is, for the sky (FLEET-618): once an hour while visible the coarse location, when granted,
 * moves the sun, moon, stars and weather after a big move; the last place stays for the next start.
 */
final class PhonePlace {
    private static final String TAG = "SkyWallpaper";
    private static final long LOCATE_MS = 60 * 60_000L;

    private final Context context;
    private final SkyController controller;
    /** The last place the phone gave, "latitude,longitude". */
    private final SharedPreferences place;
    private long lastLocate;

    PhonePlace(Context context, SkyController controller) {
        this.context = context;
        this.controller = controller;
        place = context.getSharedPreferences("place", Context.MODE_PRIVATE);
        String at = place.getString("at", "");
        try {
            if (!at.isEmpty()) controller.place(OpenMeteo.latLon(at)[0], OpenMeteo.latLon(at)[1]);
        } catch (IOException e) {
            Log.w(TAG, "saved place: " + e);
        }
    }

    /** At most once an hour while visible: the newest location any provider holds, then a fresh coarse one. */
    void locate() {
        long now = System.currentTimeMillis();
        if (now - lastLocate < LOCATE_MS || context.checkSelfPermission(
                Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        lastLocate = now;
        LocationManager locations = context.getSystemService(LocationManager.class);
        try {
            Location best = null;
            for (String provider : locations.getProviders(true)) {
                Location known = locations.getLastKnownLocation(provider);
                if (known != null && (best == null || known.getTime() > best.getTime())) best = known;
            }
            located(best);
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
            for (String provider : locations.getProviders(true)) {
                if (LocationManager.PASSIVE_PROVIDER.equals(provider)) continue;
                locations.getCurrentLocation(provider, null, context.getMainExecutor(), this::located);
                return;
            }
        } catch (SecurityException e) {
            Log.w(TAG, "location: " + e);
        }
    }

    /** A place from the phone: saved for the next start, and the sky's after a big move. */
    private void located(Location at) {
        if (at == null) return;
        place.edit().putString("at", at.getLatitude() + "," + at.getLongitude()).apply();
        controller.place(at.getLatitude(), at.getLongitude());
    }
}
