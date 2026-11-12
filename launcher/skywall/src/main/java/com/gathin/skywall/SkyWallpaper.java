package com.gathin.skywall;

import android.app.WallpaperManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.SurfaceHolder;

import com.gathin.sky.Bing;
import com.gathin.sky.Bitmaps;
import com.gathin.sky.SkyController;
import com.gathin.sky.SkyModel;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The live sky as a phone live wallpaper (FLEET-333, docs/live-sky.md): Bing's picture of the day, the
 * same one the TV launcher shows (entry 0, en-US), and when the home PC made a sky pack for it, the
 * live sky over it with the real sun, moon, planets, stars and weather. Without a pack it is the plain
 * picture, centre-cropped to the screen, with no sky bodies.
 *
 * A double tap on an empty part of the home screen is Next background: every screen (the projector, the
 * PCs) moves to the next picture with it (FLEET-332).
 *
 * Nothing runs while the wallpaper is hidden: the minute tick, the frames and the downloads all stop
 * in {@link Engine#onVisibilityChanged} and catch up when it shows again.
 */
public class SkyWallpaper extends WallpaperService {

    @Override
    public Engine onCreateEngine() {
        return new SkyEngine();
    }

    private final class SkyEngine extends Engine {
        private static final String TAG = "SkyWallpaper";
        private static final long MINUTE_MS = 60_000L;
        private static final long CHECK_MS = 60 * 60_000L;
        private static final long DOUBLE_TAP_MS = 400;

        private final Handler main = new Handler(Looper.getMainLooper());
        private final ExecutorService worker = Executors.newSingleThreadExecutor();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Runnable frame = this::drawFrame;
        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (controller != null) controller.update();
                checkPicture();
                drawFrame();
                main.postDelayed(this, MINUTE_MS);
            }
        };
        private final File file = new File(getFilesDir(), "picture.jpg");
        private final SharedPreferences preferences = getSharedPreferences("picture", Context.MODE_PRIVATE);
        private SkyController controller;
        private Bitmap plain;
        private int width;
        private int height;
        private boolean visible;
        private boolean live;
        private boolean checking;
        private long lastCheck;
        private long lastTap;

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            controller = SkyController.create(SkyWallpaper.this, new File(getFilesDir(), "sky"),
                    getString(R.string.weather_api), getString(R.string.sky_location),
                    getResources().getInteger(R.integer.sky_facing), getString(R.string.bridge_url),
                    getString(R.string.bridge_token), this::onFrame);
            if (controller != null) controller.picture(Bing.id(preferences.getString("urlbase", "")));
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int surfaceWidth, int surfaceHeight) {
            super.onSurfaceChanged(holder, format, surfaceWidth, surfaceHeight);
            width = surfaceWidth;
            height = surfaceHeight;
            if (controller != null) controller.setSize(width, height);
            loadPlain();
        }

        @Override
        public void onVisibilityChanged(boolean shown) {
            visible = shown;
            main.removeCallbacks(tick);
            main.removeCallbacks(frame);
            if (!shown) return;
            if (controller != null) controller.resume();
            tick.run();
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            visible = false;
            main.removeCallbacks(tick);
            main.removeCallbacks(frame);
            super.onSurfaceDestroyed(holder);
        }

        @Override
        public void onDestroy() {
            main.removeCallbacksAndMessages(null);
            worker.shutdownNow();
            if (controller != null) controller.close();
            super.onDestroy();
        }

        @Override
        public Bundle onCommand(String action, int x, int y, int z, Bundle extras,
                                           boolean resultRequested) {
            if (WallpaperManager.COMMAND_TAP.equals(action) && controller != null) {
                long now = SystemClock.uptimeMillis();
                if (now - lastTap < DOUBLE_TAP_MS) {
                    controller.next();
                    now = 0;
                }
                lastTap = now;
            }
            return super.onCommand(action, x, y, z, extras, resultRequested);
        }

        private void onFrame(boolean on) {
            live = on;
            drawFrame();
        }

        /** One frame: the live sky when its frame is ready, else the plain picture; then the next one if it moves. */
        private void drawFrame() {
            main.removeCallbacks(frame);
            if (!visible || width == 0) return;
            SurfaceHolder holder = getSurfaceHolder();
            Canvas canvas = holder.lockHardwareCanvas();
            if (canvas == null) return;
            try {
                if (live) controller.renderer().draw(canvas, SystemClock.uptimeMillis());
                else drawPlain(canvas);
            } finally {
                holder.unlockCanvasAndPost(canvas);
            }
            long delay = live ? controller.renderer().frameDelay() : 0;
            if (delay > 0) main.postDelayed(frame, delay);
        }

        private void drawPlain(Canvas canvas) {
            canvas.drawColor(0xFF000000);
            if (plain == null) return;
            float[] crop = SkyModel.crop(plain.getWidth() / (float) plain.getHeight(), width, height);
            Rect src = new Rect(Math.round(crop[0] * plain.getWidth()), Math.round(crop[1] * plain.getHeight()),
                    Math.round(crop[2] * plain.getWidth()), Math.round(crop[3] * plain.getHeight()));
            canvas.drawBitmap(plain, src, new RectF(0, 0, width, height), paint);
        }

        /** The plain picture at the surface size, decoded off the main thread. */
        private void loadPlain() {
            int w = width;
            int h = height;
            worker.execute(() -> {
                Bitmap decoded = Bitmaps.decode(file, w, h);
                main.post(() -> {
                    plain = decoded;
                    drawFrame();
                });
            });
        }

        /** At most once an hour while visible: a new day brings a new picture, and its pack. */
        private void checkPicture() {
            long now = System.currentTimeMillis();
            if (checking || now - lastCheck < CHECK_MS) return;
            lastCheck = now;
            checking = true;
            worker.execute(() -> {
                String urlbase = null;
                try {
                    JSONObject today = Bing.picture(0);
                    String day = today.getString("startdate");
                    if (!day.equals(preferences.getString("day", "")) || !file.isFile()) {
                        urlbase = Bing.download(today, file);
                        preferences.edit().putString("day", day).putString("urlbase", urlbase).apply();
                    }
                } catch (IOException | JSONException e) {
                    Log.w(TAG, "picture of the day: " + e);
                }
                String fresh = urlbase;
                main.post(() -> pictureChecked(fresh));
            });
        }

        private void pictureChecked(String urlbase) {
            checking = false;
            if (urlbase == null) {
                // Offline or the same day: look again on the next tick only after a failure.
                if (!file.isFile()) lastCheck = 0;
                return;
            }
            if (controller != null) controller.picture(Bing.id(urlbase));
            loadPlain();
        }
    }
}
