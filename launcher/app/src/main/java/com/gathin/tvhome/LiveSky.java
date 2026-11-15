package com.gathin.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.util.Log;
import android.view.ViewGroup;

import com.gathin.sky.SkyController;
import com.gathin.sky.SkyLight;

import java.io.File;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.function.Consumer;

/**
 * The live sky wallpaper on Home (FLEET-331, docs/live-sky.md): when a sky pack exists for the picture of
 * the day, a LiveSkyView takes the place of DailyWallpaper's picture. SkyController keeps the pack in
 * filesDir/sky/ up to date from the projector bridge and recomposes the frame every minute; this class
 * puts it on Home or on the screensaver (PhotoDream) and runs it with their lifecycle.
 *
 * For tests on the projector a broadcast, registered at runtime only while Home is resumed and not
 * exported, overrides the time, the weather code and the cloud cover until "clear":
 * {@code am broadcast -a com.gathin.tvhome.SKY_DEBUG --es time 2026-11-12T19:30 --ei code 63 --ei clouds 40}
 */
final class LiveSky {
    static final String ACTION_DEBUG = "com.gathin.tvhome.SKY_DEBUG";
    private static final String TAG = "LiveSky";

    private final Context app;
    /** The view on screen; PhotoDream slows its frame rate. */
    final LiveSkyView view;
    /** The picture, the pack, the weather and the frames; DailyWallpaper tells it which picture shows. */
    final SkyController controller;
    private final Consumer<SkyLight> onLight;
    private final BroadcastReceiver debug = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            applyDebug(intent);
        }
    };
    private boolean live;
    private boolean registered;
    private long debugTime;
    private int debugCode = -1;
    private int debugClouds = -1;

    private LiveSky(Context context, ViewGroup parent, int index, Config cfg, int width, int height,
                    Consumer<SkyLight> onLight) {
        app = context.getApplicationContext();
        this.onLight = onLight;
        view = new LiveSkyView(context);
        view.setVisibility(ViewGroup.GONE);
        controller = SkyController.create(app, new File(app.getFilesDir(), "sky"), cfg.weatherApi,
                cfg.weatherLocation, cfg.skyFacing, app.getString(R.string.bridge_url),
                app.getString(R.string.bridge_token), this::frameReady);
        if (controller == null) return;
        view.setRenderer(controller.renderer());
        controller.setSize(width, height);
        parent.addView(view, index, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /**
     * Adds the sky view, sized {@code width} x {@code height}, to {@code parent} at {@code index};
     * {@code onLight} hears the light of every frame that covers the plain picture, and null when the
     * live sky stops covering it. Null without a usable
     * weather_location or star asset.
     */
    static LiveSky create(Context context, ViewGroup parent, int index, Config cfg, int width, int height,
                          Consumer<SkyLight> onLight) {
        LiveSky sky = new LiveSky(context, parent, index, cfg, width, height, onLight);
        return sky.controller != null ? sky : null;
    }

    /** Home resumed: animation and the debug broadcast on. */
    void start() {
        controller.resume();
        view.setRunning(true);
        if (registered) return;
        IntentFilter filter = new IntentFilter(ACTION_DEBUG);
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(debug, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            app.registerReceiver(debug, filter);
        }
        registered = true;
    }

    /** Home paused: nothing animates and nothing listens. */
    void stop() {
        view.setRunning(false);
        if (!registered) return;
        app.unregisterReceiver(debug);
        registered = false;
    }

    void close() {
        stop();
        controller.close();
    }

    private void frameReady(boolean on) {
        view.invalidate();
        if (on != live) {
            live = on;
            view.setVisibility(on ? ViewGroup.VISIBLE : ViewGroup.GONE);
        }
        onLight.accept(on ? controller.renderer().light() : null);
    }

    private void applyDebug(Intent intent) {
        if (intent.getBooleanExtra("clear", false)) {
            debugTime = 0;
            debugCode = -1;
            debugClouds = -1;
        }
        String time = intent.getStringExtra("time");
        if (time != null) {
            try {
                debugTime = LocalDateTime.parse(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            } catch (DateTimeParseException e) {
                Log.w(TAG, "debug time: " + e.getMessage());
            }
        }
        debugCode = intent.getIntExtra("code", debugCode);
        debugClouds = intent.getIntExtra("clouds", debugClouds);
        controller.override(debugTime, debugCode, debugClouds);
        String pack = intent.getStringExtra("pack");
        if (pack != null || intent.getBooleanExtra("clear", false)) controller.pin(pack == null ? "" : pack);
    }
}
