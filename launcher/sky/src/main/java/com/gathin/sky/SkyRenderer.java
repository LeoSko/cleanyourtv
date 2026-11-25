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
 * The live sky on any Canvas (docs/live-sky.md): composes SkyFrame's static picture on a worker once a
 * minute, then draws it with the twinkling stars and WeatherLayer every frame. It knows nothing of the
 * launcher: a View on Home or a WallpaperService engine hosts it, calls {@link #draw} and asks
 * {@link #frameDelay} when to draw again.
 *
 * Threading: {@link #show} and {@link #draw} run on the main thread; the frames and the decoding stay on
 * the worker until a finished frame is handed over.
 */
public final class SkyRenderer {
    private static final String TAG = "SkyRenderer";

    /** What the next composition shows: one pack on one surface at one instant, in one weather. */
    private static final class Request {
        final SkyPack pack;
        final int width;
        final int height;
        final long millis;
        final OpenMeteo.Current weather;

        Request(SkyPack pack, int width, int height, long millis, OpenMeteo.Current weather) {
            this.pack = pack;
            this.width = width;
            this.height = height;
            this.millis = millis;
            this.weather = weather;
        }
    }

    private final StarCatalog catalog;
    private final SkyBodies bodies;
    private final double lat;
    private final double lon;
    private final double facing;
    private final Runnable onFrame;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WeatherLayer weather = new WeatherLayer();
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint picturePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    /** Worker side: the frame being composed into. */
    private SkyFrame working;
    /** Main side: the frame on screen and its picture. */
    private SkyFrame shownFrame;
    private Bitmap shown;
    private SkyBodies.Stars stars;
    private SunRays rays;
    private static final long SHINE_FRAME_MS = 66;
    /** How often the rays follow the drifting clouds, in milliseconds. */
    private static final long RAYS_MS = 1000;
    private long raysAt;
    private long raysLogged;
    private boolean raysBusy;
    private boolean busy;
    private Request pending;

    /** {@code onFrame} runs on the main thread when a new frame is ready to draw. */
    SkyRenderer(StarCatalog catalog, float[] moonAlbedo, double lat, double lon, double facing, Runnable onFrame) {
        this.catalog = catalog;
        this.bodies = new SkyBodies(catalog, moonAlbedo);
        this.lat = lat;
        this.lon = lon;
        this.facing = facing;
        this.onFrame = onFrame;
    }

    /** Composes {@code pack} at {@code millis}; while one composition runs, only the newest request waits. */
    void show(SkyPack pack, int width, int height, long millis, OpenMeteo.Current current) {
        if (width <= 0 || height <= 0) return;
        Request request = new Request(pack, width, height, millis, current);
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
        Bitmap picture = frame == null ? null : frame.compose(r.millis, lat, lon, fx, list);
        // One line a minute: what the frame shows can be checked over logcat against the clock.
        if (picture != null) {
            Log.i(TAG, String.format(java.util.Locale.ROOT, "frame %s rev %d at %d: sun %.1f/%.0f, %s, glow %.2f, clouds %.2f",
                    r.pack.dir.getName(), r.pack.rev, r.millis, frame.sun.alt, frame.sun.az, frame.blend, frame.glow.strength, fx.clouds));
        }
        SkyFrame retired = old;
        SunRays shine = frame == null ? null : frame.rays;
        main.post(() -> handOver(frame, picture, list, fx, shine, retired));
    }

    /** Main thread: the finished frame goes on screen, the frame it replaces is freed. */
    private void handOver(SkyFrame frame, Bitmap picture, SkyBodies.Stars list, SkyModel.Effects fx,
                          SunRays shine, SkyFrame retired) {
        busy = false;
        if (picture != null) {
            shownFrame = frame;
            shown = picture;
            stars = list;
            rays = shine;
            weather.set(fx, frame, picture);
        }
        if (retired != null) {
            if (retired == shownFrame) shownFrame = null;
            retired.recycle();
        }
        onFrame.run();
        if (pending != null) {
            Request next = pending;
            pending = null;
            show(next.pack, next.width, next.height, next.millis, next.weather);
        }
    }

    /** A frame is ready: the host can hide its plain wallpaper. */
    public boolean ready() {
        return shown != null && shownFrame != null;
    }

    /** Main thread; {@code uptime} in milliseconds drives the animation. */
    public void draw(Canvas canvas, long uptime) {
        if (!ready()) return;
        canvas.drawBitmap(shown, 0, 0, picturePaint);
        stars.draw(canvas, starPaint, uptime);
        weather.draw(canvas, shownFrame, uptime);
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

    /** Milliseconds until the next frame should be drawn; 0 when the picture stands still. */
    public long frameDelay() {
        if (!ready()) return 0;
        long delay = weather.frameDelay(stars.count > 0);
        // The shine moves slowly: 15 frames a second are enough.
        return rays == null ? delay : delay == 0 ? SHINE_FRAME_MS : Math.min(delay, SHINE_FRAME_MS);
    }

    void close() {
        worker.shutdownNow();
    }
}
