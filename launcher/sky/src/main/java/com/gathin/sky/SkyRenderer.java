package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The live sky on any Canvas (docs/live-sky.md): composes SkyFrame's layers on a worker once a minute,
 * then every frame draws them through the camera's drift and the flow of the picture's clouds (SkyMotion),
 * with the twinkling stars, WeatherLayer and the sun's rays. It knows nothing of the
 * launcher: a View on Home or a WallpaperService engine hosts it, calls {@link #draw} and asks
 * {@link #frameDelay} when to draw again.
 *
 * Threading: {@link #show} and {@link #draw} run on the main thread; the frames and the decoding stay on
 * the worker until a finished frame is handed over.
 */
public final class SkyRenderer {
    private static final String TAG = "SkyRenderer";
    private static final long GLASS_RAIN_MS = 16;

    /** What the next composition shows: one pack on one surface at one instant and place, in one weather. */
    private static final class Request {
        final SkyPack pack;
        final int width;
        final int height;
        final long millis;
        final OpenMeteo.Current weather;
        /** Latitude and longitude; never changed after the request is made. */
        final double[] place;

        Request(SkyPack pack, int width, int height, long millis, OpenMeteo.Current weather, double[] place) {
            this.pack = pack;
            this.width = width;
            this.height = height;
            this.millis = millis;
            this.weather = weather;
            this.place = place;
        }
    }

    private final StarCatalog catalog;
    private final SkyBodies bodies;
    private final double facing;
    private final Runnable onFrame;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WeatherLayer weather = new WeatherLayer();
    /** RainGlass, made at the first rain on a canvas that can draw it; whether the last frame used it. */
    private RainGlass rainGlass;
    private boolean glassRain;
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Worker side: the frame being composed into. */
    private SkyFrame working;
    /** Main side: the frame on screen and the index of its composition on screen, -1 before the first. */
    private SkyFrame shownFrame;
    private int shown = -1;
    /** The way the wind carries the picture's clouds, +1 or -1. */
    private float flowDir = 1;
    private SkyBodies.Stars stars;
    private SunRays rays;
    /** How often the rays follow the drifting clouds, in milliseconds. */
    private static final long RAYS_MS = 1000;
    private long raysAt;
    private long raysLogged;
    private boolean raysBusy;
    private boolean busy;
    private Request pending;

    /** {@code onFrame} runs on the main thread when a new frame is ready to draw. */
    SkyRenderer(StarCatalog catalog, float[] moonAlbedo, double facing, Runnable onFrame) {
        this.catalog = catalog;
        this.bodies = new SkyBodies(catalog, moonAlbedo);
        this.facing = facing;
        this.onFrame = onFrame;
    }

    /**
     * Composes {@code pack} at {@code millis} for the sky over {@code place} (latitude, longitude); while one
     * composition runs, only the newest request waits.
     */
    void show(SkyPack pack, int width, int height, long millis, OpenMeteo.Current current, double[] place) {
        if (width <= 0 || height <= 0) return;
        Request request = new Request(pack, width, height, millis, current, place);
        if (busy) {
            pending = request;
            return;
        }
        busy = true;
        worker.execute(() -> compose(request));
    }

    /** Worker thread. */
    private void compose(Request r) {
        SkyFrame old = null;
        if (working == null || working.pack != r.pack || working.width != r.width || working.height != r.height) {
            old = working;
            working = SkyFrame.create(r.pack, r.width, r.height, bodies, facing);
        }
        SkyModel.Effects fx = r.weather == null ? SkyModel.CALM : SkyModel.effects(r.weather, facing);
        SkyBodies.Stars list = new SkyBodies.Stars(catalog.size());
        SkyFrame frame = working;
        int index = frame == null ? -1 : frame.compose(r.millis, r.place[0], r.place[1], fx, list);
        // One line a minute: what the frame shows can be checked over logcat against the clock.
        if (index >= 0) {
            Log.i(TAG, String.format(java.util.Locale.ROOT, "frame %s rev %d at %d: sun %.1f/%.0f, %s, glow %.2f, clouds %.2f",
                    r.pack.dir.getName(), r.pack.rev, r.millis, frame.sun.alt, frame.sun.az, frame.blend, frame.glow.strength, fx.clouds));
        }
        SkyFrame retired = old;
        SunRays shine = frame == null ? null : frame.rays;
        main.post(() -> handOver(frame, index, list, fx, shine, retired));
    }

    /** Main thread: the finished frame goes on screen, the frame it replaces is freed. */
    private void handOver(SkyFrame frame, int index, SkyBodies.Stars list, SkyModel.Effects fx,
                          SunRays shine, SkyFrame retired) {
        busy = false;
        if (index >= 0) {
            shownFrame = frame;
            shown = index;
            stars = list;
            rays = shine;
            flowDir = fx.windDx < 0 ? -1 : 1;
            weather.set(fx, frame, frame.picture(index));
        }
        if (retired != null) {
            if (retired == shownFrame) shownFrame = null;
            retired.recycle();
        }
        onFrame.run();
        if (pending != null) {
            Request next = pending;
            pending = null;
            show(next.pack, next.width, next.height, next.millis, next.weather, next.place);
        }
    }

    /** A frame is ready: the host can hide its plain wallpaper. */
    public boolean ready() {
        return shown >= 0 && shownFrame != null;
    }

    /** Main thread; {@code uptime} in milliseconds drives the animation. */
    public void draw(Canvas canvas, long uptime) {
        if (!ready()) return;
        glassRain = weather.rain() > 0 && RainGlass.usable(canvas);
        if (!glassRain) {
            drawScene(canvas, uptime, true);
            return;
        }
        if (rainGlass == null) rainGlass = new RainGlass();
        drawScene(rainGlass.begin(shownFrame.width, shownFrame.height), uptime, false);
        rainGlass.end(canvas, uptime, weather.rain(), weather.slant(shownFrame), WeatherLayer.unit(shownFrame),
                weather.rainLight());
    }

    private void drawScene(Canvas canvas, long uptime, boolean withRain) {
        shownFrame.draw(canvas, shown, stars, starPaint, uptime, flowDir);
        weather.draw(canvas, shownFrame, uptime, withRain);
        if (rays == null) return;
        rays.draw(canvas, uptime);
        if (!raysBusy && uptime - raysAt >= RAYS_MS) followClouds(uptime);
    }

    /** Main thread: the rays of the frame on screen get the clouds where they drifted to, off the main thread. */
    private void followClouds(long uptime) {
        raysAt = uptime;
        float[] cover = weather.cover(shownFrame, SunRays.W, SunRays.H);
        if (cover == null || worker.isShutdown()) return;
        raysBusy = true;
        SunRays shine = rays;
        boolean report = uptime - raysLogged >= 60_000;
        if (report) raysLogged = uptime;
        worker.execute(() -> {
            Bitmap map = shine.occlude(cover);
            if (report) Log.i(TAG, String.format(java.util.Locale.ROOT, "rays follow clouds: cover %.2f at the sun",
                    shine.coverAtSun(cover)));
            main.post(() -> {
                raysBusy = false;
                shine.show(map);
            });
        });
    }

    /** The light of the frame on screen, or null before the first one. */
    public SkyLight light() {
        return ready() ? shownFrame.light : null;
    }

    /** Milliseconds until the next frame should be drawn; 0 before the first frame. The picture never stands still. */
    public long frameDelay() {
        if (!ready()) return 0;
        // The GPU rain is one pass: its drops run at the screen's rate, not the CPU rain's 25 a second.
        return glassRain ? GLASS_RAIN_MS : weather.frameDelay();
    }

    void close() {
        worker.shutdownNow();
    }
}
