package com.gathin.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.ViewGroup;

import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * The live sky wallpaper on Home (FLEET-331, docs/live-sky.md): when a sky pack exists for the picture of
 * the day, a LiveSkyView takes the place of DailyWallpaper's picture. This class keeps the pack in
 * filesDir/sky/ up to date from the projector bridge (hourly), reads the weather for it (every 10
 * minutes), and recomposes the frame every minute.
 *
 * For tests on the projector a broadcast, registered at runtime only while Home is resumed and not
 * exported, overrides the time, the weather code and the cloud cover until "clear":
 * {@code am broadcast -a com.gathin.tvhome.SKY_DEBUG --es time 2026-11-12T19:30 --ei code 63 --ei clouds 40}
 */
final class LiveSky {
    static final String ACTION_DEBUG = "com.gathin.tvhome.SKY_DEBUG";
    private static final String TAG = "LiveSky";
    private static final long WEATHER_MS = 10 * 60_000L;
    private static final long PACK_MS = 60 * 60_000L;
    /** The reading the debug broadcast edits when no real one came in yet. */
    private static final Weather.Current MILD = new Weather.Current(18, 0, true, 0, 0, 0, 0, 0, 50_000);

    private final Context app;
    private final LiveSkyView view;
    private final SkyRenderer renderer;
    private final File root;
    private final String location;
    private final String api;
    private final int width;
    private final int height;
    private final Consumer<Boolean> onLive;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BroadcastReceiver debug = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            applyDebug(intent);
        }
    };
    private String id = "";
    private SkyPack pack;
    private Weather.Current weather;
    private long weatherAt;
    private long packAt;
    private boolean weatherLoading;
    private boolean syncing;
    private boolean live;
    private boolean registered;
    private long debugTime;
    private int debugCode = -1;
    private int debugClouds = -1;

    private LiveSky(Context context, ViewGroup parent, int index, StarCatalog stars, double[] at, Config cfg,
                    int width, int height, Consumer<Boolean> onLive) {
        app = context.getApplicationContext();
        root = new File(app.getFilesDir(), "sky");
        location = cfg.weatherLocation;
        api = cfg.weatherApi;
        this.width = width;
        this.height = height;
        this.onLive = onLive;
        view = new LiveSkyView(context);
        view.setVisibility(ViewGroup.GONE);
        renderer = new SkyRenderer(stars, at[0], at[1], cfg.skyFacing, this::frameReady);
        view.setRenderer(renderer);
        parent.addView(view, index, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /**
     * Adds the sky view, sized {@code width} x {@code height}, to {@code parent} at {@code index};
     * {@code onLive} hears when it covers the plain picture and when it stops. Null without a usable
     * weather_location or star asset.
     */
    static LiveSky create(Context context, ViewGroup parent, int index, Config cfg, int width, int height,
                          Consumer<Boolean> onLive) {
        try (InputStream in = context.getAssets().open(StarCatalog.ASSET)) {
            StarCatalog stars = StarCatalog.read(in);
            double[] at = Weather.latLon(cfg.weatherLocation);
            return new LiveSky(context, parent, index, stars, at, cfg, width, height, onLive);
        } catch (IOException e) {
            Log.w(TAG, "off: " + e);
            return null;
        }
    }

    /** The picture of the day changed to {@code pictureId}: its pack, if there is one, takes over. */
    void picture(String pictureId) {
        if (pictureId.equals(id)) return;
        id = pictureId;
        pack = null;
        setLive(false);
        packAt = 0;
        update();
    }

    /** On resume and every minute: a new frame, and the weather and the pack when they are due. */
    void update() {
        long now = System.currentTimeMillis();
        if (pack != null && !weatherLoading && now - weatherAt >= WEATHER_MS) fetchWeather();
        if (!syncing && !id.isEmpty() && now - packAt >= PACK_MS) syncPack(now);
        compose();
    }

    /** Home resumed: animation and the debug broadcast on. */
    void start() {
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
        worker.shutdownNow();
        renderer.close();
    }

    private void compose() {
        if (pack == null) return;
        long millis = debugTime > 0 ? debugTime : System.currentTimeMillis();
        renderer.show(pack, width, height, millis, shownWeather());
    }

    private Weather.Current shownWeather() {
        if (debugCode < 0 && debugClouds < 0) return weather;
        Weather.Current base = weather != null ? weather : MILD;
        return base.with(debugCode >= 0 ? debugCode : base.code, debugClouds >= 0 ? debugClouds : base.cloudCover);
    }

    private void frameReady() {
        setLive(pack != null && renderer.ready());
        view.invalidate();
    }

    private void setLive(boolean on) {
        if (on == live) return;
        live = on;
        view.setVisibility(on ? ViewGroup.VISIBLE : ViewGroup.GONE);
        onLive.accept(on);
    }

    private void fetchWeather() {
        weatherLoading = true;
        worker.execute(() -> {
            Weather.Current fresh = null;
            try {
                fresh = Weather.current(api, location);
            } catch (IOException | JSONException e) {
                Log.w(TAG, "weather: " + e);
            }
            Weather.Current result = fresh;
            main.post(() -> {
                weatherLoading = false;
                // A failed read (offline at boot) tries again on the next minute tick.
                weatherAt = result != null ? System.currentTimeMillis() : 0;
                if (result == null) return;
                weather = result;
                compose();
            });
        });
    }

    /** The pack on disk first, then the bridge for a newer one; a missing server route stays quiet. */
    private void syncPack(long now) {
        syncing = true;
        packAt = now;
        String pictureId = id;
        String base = app.getString(R.string.bridge_url).trim();
        String token = app.getString(R.string.bridge_token).trim();
        worker.execute(() -> {
            postPack(pictureId, SkyPack.load(root, pictureId));
            if (base.isEmpty() || token.isEmpty()) return;
            try {
                if (!root.isDirectory() && !root.mkdirs()) throw new IOException("mkdir failed: " + root);
                if (SkyPack.sync(root, pictureId, base, token)) postPack(pictureId, SkyPack.load(root, pictureId));
            } catch (IOException | JSONException e) {
                Log.d(TAG, "pack " + pictureId + ": " + e);
            }
        });
        worker.execute(() -> main.post(() -> syncing = false));
    }

    private void postPack(String pictureId, SkyPack loaded) {
        main.post(() -> {
            if (!pictureId.equals(id) || loaded == null) return;
            // The hourly look at the disk finds the same copy: keep the frame and its decoded masks.
            if (pack != null && pack.rev == loaded.rev) return;
            pack = loaded;
            compose();
        });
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
        Log.i(TAG, "debug: time=" + debugTime + " code=" + debugCode + " clouds=" + debugClouds + " pack=" + (pack != null));
        compose();
    }
}
