package com.gathin.sky;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/**
 * Keeps one live sky up to date for a host (the TV launcher's Home, the phone wallpaper): the picture
 * every screen shows, from the bridge (every 30 seconds; Next on any screen moves all, FLEET-332), its sky
 * pack (every 5 minutes), the weather (every 10 minutes while a pack is there)
 * and a new frame from SkyRenderer every minute. The host gives the surface size, says which picture
 * is on screen, calls {@link #update} once a minute while it is visible, and draws {@link #renderer}. A host
 * that moves gives its place ({@link #place}); a host on a metered network can hold the downloads of packs
 * ({@link #downloads}, FLEET-618).
 *
 * All calls on the main thread; the network and the decoding run on a worker.
 */
public final class SkyController {

    /** The host hears about every new frame; {@code live} is false while no pack frame is ready. */
    public interface Listener {
        void onFrame(boolean live);
    }

    private static final String TAG = "SkyController";
    private static final long WEATHER_MS = 10 * 60_000L;
    /** index.json is a few bytes: a new pack shows within minutes of its upload. */
    private static final long PACK_MS = 5 * 60_000L;
    /** The shared picture: Next on another screen shows here within this time. */
    private static final long CURRENT_MS = 30_000L;
    /** On a resume, a look at the index older than this one is repeated at once. */
    private static final long RESUME_PACK_MS = 60_000L;
    /**
     * The last picture the bridge named, in root: a new Home (it is created again on a return from some apps)
     * starts from it, not from the host's picture of the day, which may have no pack yet. Without it the plain
     * Home and the focused app's colour showed until the bridge answered (FLEET-488).
     */
    private static final String SHARED_FILE = "shared.txt";
    /** The reading a weather override edits when no real one came in yet. */
    private static final OpenMeteo.Current MILD = new OpenMeteo.Current(18, 0, true, 0, 0, 0, 0, 0, 50_000);
    /** A move shorter than this, in km, keeps the sky's place: the sun moves under 0.1 degree, the weather is the same. */
    static final double MOVE_KM = 10;

    private final SkyRenderer renderer;
    private final File root;
    private final String api;
    /** The place of the sky and the weather: "latitude,longitude" and its two numbers. */
    private String location;
    private double lat;
    private double lon;
    private BooleanSupplier downloads = () -> true;
    private final String bridge;
    private final String token;
    private final Listener listener;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private int width;
    private int height;
    private String id = "";
    private SkyPack pack;
    private OpenMeteo.Current weather;
    private long weatherAt;
    private long packAt;
    private boolean weatherLoading;
    private boolean syncing;
    /** The bridge named the picture: the host's own pick no longer applies. */
    private boolean shared;
    /** For tests: the pack shown instead of the shared one; empty for none. */
    private String pinned = "";
    private boolean asking;
    private long currentAt;
    private long fixedTime;
    private int fixedCode = -1;
    private int fixedClouds = -1;

    private SkyController(StarCatalog stars, float[] moon, double[] at, double facing, File root, String api, String location,
                          String bridge, String token, Listener listener) {
        this.root = root;
        this.api = api;
        this.location = location;
        this.bridge = bridge;
        this.token = token;
        this.listener = listener;
        lat = at[0];
        lon = at[1];
        renderer = new SkyRenderer(stars, moon, facing, this::frameReady);
        String last = lastShared(root);
        if (!last.isEmpty()) {
            id = last;
            shared = true;
        }
    }

    /** The picture the bridge named last, if its pack is on disk; empty for none. */
    static String lastShared(File root) {
        try {
            String last = new String(Files.readAllBytes(new File(root, SHARED_FILE).toPath()),
                    StandardCharsets.UTF_8).trim();
            return !last.isEmpty() && new File(root, last).isDirectory() ? last : "";
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * A controller with packs in {@code root}, the weather from {@code api} at {@code location}
     * ("latitude,longitude"), a view toward {@code facing} degrees, and the bridge at {@code bridge} with
     * {@code token} (either empty: no downloads). Null without a usable location or star asset.
     */
    public static SkyController create(Context context, File root, String api, String location, double facing,
                                       String bridge, String token, Listener listener) {
        try (InputStream in = context.getAssets().open(StarCatalog.ASSET)) {
            StarCatalog stars = StarCatalog.read(in);
            return new SkyController(stars, moonAlbedo(context), OpenMeteo.latLon(location), facing, root, api, location,
                    bridge.trim(), token.trim(), listener);
        } catch (IOException e) {
            Log.w(TAG, "off: " + e);
            return null;
        }
    }

    /** The moon map's albedo (MoonDisc.albedo), or null when the asset does not decode: a flat disc then. */
    private static float[] moonAlbedo(Context context) {
        try (InputStream in = context.getAssets().open(MoonDisc.ASSET)) {
            Bitmap map = BitmapFactory.decodeStream(in);
            if (map == null) return null;
            int[] argb = new int[map.getWidth() * map.getHeight()];
            map.getPixels(argb, 0, map.getWidth(), 0, 0, map.getWidth(), map.getHeight());
            map.recycle();
            return MoonDisc.albedo(argb);
        } catch (IOException e) {
            Log.w(TAG, "flat moon: " + e);
            return null;
        }
    }

    public SkyRenderer renderer() {
        return renderer;
    }

    /** The surface to draw for; a new size recomposes at once. */
    public void setSize(int surfaceWidth, int surfaceHeight) {
        if (surfaceWidth == width && surfaceHeight == height) return;
        width = surfaceWidth;
        height = surfaceHeight;
        compose();
    }

    /**
     * The host's picture is now {@code pictureId}: its pack, if there is one, takes over. Once the bridge
     * names the shared picture, that one wins and the host's pick is ignored.
     */
    public void picture(String pictureId) {
        if (!shared && pinned.isEmpty()) show(pictureId);
    }

    /**
     * The host is now at {@code latitude}, {@code longitude}: after a move of {@link #MOVE_KM} or more the sun,
     * moon, stars and weather are for the new place.
     */
    public void place(double latitude, double longitude) {
        if (!far(lat, lon, latitude, longitude)) return;
        lat = latitude;
        lon = longitude;
        location = latitude + "," + longitude;
        weatherAt = 0;
        Log.i(TAG, "place: " + location);
        compose();
    }

    /** The two places are {@link #MOVE_KM} or more apart, on a sphere of the earth's mean radius. */
    static boolean far(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1);
        double p2 = Math.toRadians(lat2);
        double dp = p2 - p1;
        double dl = Math.toRadians(lon2 - lon1);
        double h = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * 6371 * Math.asin(Math.sqrt(Math.min(1, h))) >= MOVE_KM;
    }

    /**
     * Packs download only while {@code allowed} says so; until then the packs on disk show, and a picture with
     * no pack on disk keeps the frame of the one before.
     */
    public void downloads(BooleanSupplier allowed) {
        downloads = allowed;
    }

    /** Next background on this screen: the bridge steps every screen to the next sky pack. */
    public void next() {
        askBridge(System.currentTimeMillis(), true);
    }

    /**
     * The frame of the old picture stays on screen until the new pack is loaded, so Home keeps its look
     * (dim tiles at night) instead of dropping to the plain picture for the load (FLEET-334).
     */
    private void show(String pictureId) {
        if (pictureId.equals(id)) return;
        id = pictureId;
        packAt = 0;
        update();
    }

    /** Once a minute while visible: a new frame, and the weather and the pack when they are due. */
    public void update() {
        long now = System.currentTimeMillis();
        if (weatherDue(now)) fetchWeather();
        if (now - currentAt >= CURRENT_MS) askBridge(now, false);
        if (!syncing && !id.isEmpty() && now - packAt >= PACK_MS) syncPack(now);
        compose();
    }

    /**
     * The host shows again (Home resumed, the wallpaper visible): the next {@link #update} looks at the pack
     * index at once unless it did within the last minute; the weather is due anyway after 10 minutes.
     */
    public void resume() {
        if (System.currentTimeMillis() - packAt > RESUME_PACK_MS) packAt = 0;
        currentAt = 0;
    }

    /**
     * For tests: a fixed time (Unix ms), weather code and cloud cover; 0 and -1 keep the real values.
     * Stays until the next call.
     */
    public void override(long millis, int code, int clouds) {
        fixedTime = millis;
        fixedCode = code;
        fixedClouds = clouds;
        Log.i(TAG, "override: time=" + millis + " code=" + code + " clouds=" + clouds + " pack=" + (pack != null));
        compose();
    }

    /** For tests: shows {@code pictureId}'s pack instead of the shared one; empty goes back to the shared one. */
    public void pin(String pictureId) {
        pinned = pictureId;
        Log.i(TAG, "pin: pack=" + (pictureId.isEmpty() ? "shared" : pictureId));
        if (pictureId.isEmpty()) askBridge(System.currentTimeMillis(), false);
        else show(pictureId);
    }

    public void close() {
        worker.shutdownNow();
        renderer.close();
    }

    private boolean weatherDue(long now) {
        return pack != null && !weatherLoading && now - weatherAt >= WEATHER_MS;
    }

    private void compose() {
        if (pack == null) return;
        long millis = fixedTime > 0 ? fixedTime : System.currentTimeMillis();
        renderer.show(pack, width, height, millis, shownWeather(), lat, lon);
    }

    private OpenMeteo.Current shownWeather() {
        if (fixedCode < 0 && fixedClouds < 0) return weather;
        OpenMeteo.Current base = weather != null ? weather : MILD;
        return base.with(fixedCode >= 0 ? fixedCode : base.code, fixedClouds >= 0 ? fixedClouds : base.cloudCover);
    }

    private void frameReady() {
        listener.onFrame(pack != null && renderer.ready());
    }

    private void fetchWeather() {
        weatherLoading = true;
        String place = location;
        worker.execute(() -> {
            OpenMeteo.Current fresh = null;
            try {
                fresh = OpenMeteo.current(api, place);
            } catch (IOException | JSONException e) {
                Log.w(TAG, "weather: " + e);
            }
            OpenMeteo.Current result = fresh;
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

    /** The shared picture from the bridge, or with {@code next} the step to the next one; quiet when offline. */
    private void askBridge(long now, boolean next) {
        if (asking || bridge.isEmpty() || token.isEmpty()) return;
        asking = true;
        currentAt = now;
        worker.execute(() -> {
            String named = "";
            try {
                String url = bridge + "/api/tv/device/sky/" + (next ? "next" : "current") + "?token=" + token;
                String body = next ? Net.post(url, "application/json", "{}", null) : Net.get(url);
                named = new JSONObject(body).optString("id", "");
                if (!named.isEmpty() && !"null".equals(named) && root.isDirectory()) {
                    Files.write(new File(root, SHARED_FILE).toPath(), named.getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException | JSONException e) {
                Log.d(TAG, "shared picture: " + e);
            }
            String result = named;
            main.post(() -> {
                asking = false;
                if (result.isEmpty() || "null".equals(result) || !pinned.isEmpty()) return;
                shared = true;
                show(result);
            });
        });
    }

    /** The pack on disk first, then the bridge for a newer one; a missing server route stays quiet. */
    private void syncPack(long now) {
        syncing = true;
        packAt = now;
        String pictureId = id;
        boolean fetch = downloads.getAsBoolean();
        worker.execute(() -> {
            SkyPack found = SkyPack.load(root, pictureId);
            postPack(pictureId, found);
            if (fetch && !bridge.isEmpty() && !token.isEmpty()) {
                try {
                    if (!root.isDirectory() && !root.mkdirs()) throw new IOException("mkdir failed: " + root);
                    if (SkyPack.sync(root, pictureId, bridge, token)) {
                        found = SkyPack.load(root, pictureId);
                        postPack(pictureId, found);
                    }
                } catch (IOException | JSONException e) {
                    Log.d(TAG, "pack " + pictureId + ": " + e);
                }
            }
            if (found == null && fetch) main.post(() -> noPack(pictureId));
        });
        worker.execute(() -> main.post(() -> syncing = false));
    }

    /** The picture on screen has no pack: the old picture's frame goes, the plain picture shows. */
    private void noPack(String pictureId) {
        if (!pictureId.equals(id) || pack == null || !replaces(pack, pictureId)) return;
        pack = null;
        listener.onFrame(false);
    }

    /** {@code current} is not the pack of {@code pictureId}: a frame of an earlier picture. */
    static boolean replaces(SkyPack current, String pictureId) {
        return !current.dir.getName().equals(pictureId);
    }

    private void postPack(String pictureId, SkyPack loaded) {
        main.post(() -> {
            if (!pictureId.equals(id) || loaded == null) return;
            // The hourly look at the disk finds the same copy: keep the frame and its decoded masks.
            if (pack != null && !replaces(pack, pictureId) && pack.rev == loaded.rev) return;
            pack = loaded;
            // The first pack of a picture brings its weather at once, not on the next tick.
            if (weatherDue(System.currentTimeMillis())) fetchWeather();
            compose();
        });
    }
}
