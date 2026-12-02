package com.gathin.skywall;

import android.Manifest;
import android.app.WallpaperColors;
import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.SurfaceHolder;

import com.gathin.sky.Bing;
import com.gathin.sky.Bitmaps;
import com.gathin.sky.Net;
import com.gathin.sky.OpenMeteo;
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
 * The wallpaper reports its colors (FLEET-573): the status bar and the notification shade take light or
 * dark icons from the top of the sky on screen, and the system theme (Material You) its colors from the
 * whole picture. Without them HyperOS took the sky for a light one and drew black icons on a night sky.
 *
 * For tests a debug build takes the weather from a broadcast until code -1 (FLEET-577):
 * {@code am broadcast -a com.gathin.skywall.SKY_DEBUG --ei code 63 --ei clouds 80}
 *
 * The sky follows the phone (FLEET-618): once an hour while visible the coarse location, when granted, moves the
 * sun, moon, stars and weather after a big move; the last place stays for the next start. With "Download new
 * wallpaper only via Wi-Fi" (Settings, on by default) no picture or pack downloads on mobile data.
 *
 * The sky moves with the home screen (FLEET-573): it stands slightly enlarged at rest, shrinks to the screen's size
 * as the launcher zooms out (the shade, the app drawer, the overview), and slides gently between home screen pages
 * inside that margin, so no edge ever shows. Android has no public call for the system's wallpaper dimming, so the
 * sky does not dim itself. On the lock screen alone the sky stays still and has no Xiaomi band.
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
        private static final long LOCATE_MS = 60 * 60_000L;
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
                locate();
                drawFrame();
                updateColors();
                main.postDelayed(this, MINUTE_MS);
            }
        };
        private final File file = new File(getFilesDir(), "picture.jpg");
        private final SharedPreferences preferences = getSharedPreferences("picture", Context.MODE_PRIVATE);
        /** The last place the phone gave, "latitude,longitude". */
        private final SharedPreferences place = getSharedPreferences("place", Context.MODE_PRIVATE);
        private SkyController controller;
        private Bitmap plain;
        private int width;
        private int height;
        private boolean visible;
        private boolean live;
        private boolean checking;
        private long lastCheck;
        private long lastLocate;
        private long lastTap;
        private WallpaperColors colors;
        private final BroadcastReceiver debug = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                controller.override(0, intent.getIntExtra("code", -1), intent.getIntExtra("clouds", -1));
            }
        };
        /** A new picture: the theme may take its colors. Between pictures only the icons' shade can change. */
        private boolean newPicture = true;
        /** The share of the screen's height, from the top, under the status bar and the shade's header. */
        private static final float TOP = 0.12f;
        /**
         * A light band under the status bar, on Xiaomi phones only. HyperOS 4 draws black status bar icons over
         * any live wallpaper, whatever its colors say, so the icons need a light ground (FLEET-573). The colors
         * leave the band out: elsewhere a light top turns all the home screen's text black.
         */
        private final Paint bar = Build.MANUFACTURER.equalsIgnoreCase("Xiaomi") ? new Paint() : null;
        /** The status bar's height in pixels; the band fades out below it. */
        private int barHeight;
        /** The frame for the colors is drawn at this share of the surface size. */
        private static final float SAMPLE = 1 / 8f;
        /** The sky's extra size at rest: the margin for the zoom-out and the page parallax. */
        private static final float REST = 0.05f;
        /** The launcher's zoom-out, 0 at rest to 1 fully zoomed out (Android 11+). */
        private float zoom;
        /** The home screen's page, 0 at the left to 1 at the right; 0.5 without pages. */
        private float pageX = 0.5f;

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            controller = SkyController.create(SkyWallpaper.this, new File(getFilesDir(), "sky"),
                    getString(R.string.weather_api), getString(R.string.sky_location),
                    getResources().getInteger(R.integer.sky_facing), getString(R.string.bridge_url),
                    getString(R.string.bridge_token), this::onFrame);
            if (controller != null) {
                controller.downloads(() -> Settings.downloadsAllowed(SkyWallpaper.this));
                String at = place.getString("at", "");
                try {
                    if (!at.isEmpty()) controller.place(OpenMeteo.latLon(at)[0], OpenMeteo.latLon(at)[1]);
                } catch (IOException e) {
                    Log.w(TAG, "saved place: " + e);
                }
                controller.picture(Bing.id(preferences.getString("urlbase", "")));
            }
            if (controller != null && (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                IntentFilter filter = new IntentFilter("com.gathin.skywall.SKY_DEBUG");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(debug, filter, Context.RECEIVER_EXPORTED);
                } else {
                    registerReceiver(debug, filter);
                }
            }
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int surfaceWidth, int surfaceHeight) {
            super.onSurfaceChanged(holder, format, surfaceWidth, surfaceHeight);
            width = surfaceWidth;
            height = surfaceHeight;
            int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
            barHeight = id != 0 ? getResources().getDimensionPixelSize(id) : Math.round(height * 0.04f);
            if (bar != null) bar.setShader(new LinearGradient(0, 0, 0, barHeight * 1.6f, new int[] {0xE6FFFFFF, 0xCCFFFFFF, 0x00FFFFFF},
                    new float[] {0, 0.62f, 1}, Shader.TileMode.CLAMP));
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
            if (controller != null && (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                unregisterReceiver(debug);
            }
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

        @Override
        public void onZoomChanged(float zoomOut) {
            if (zoomOut == zoom) return;
            zoom = zoomOut;
            redraw();
        }

        @Override
        public void onOffsetsChanged(float xOffset, float yOffset, float xOffsetStep, float yOffsetStep,
                                     int xPixelOffset, int yPixelOffset) {
            float x = xOffsetStep > 0 ? xOffset : 0.5f;
            if (x == pageX) return;
            pageX = x;
            redraw();
        }

        @Override
        public void onWallpaperFlagsChanged(int which) {
            redraw();
        }

        /** One frame soon: a burst of zoom or page steps draws once. */
        private void redraw() {
            main.removeCallbacks(frame);
            main.post(frame);
        }

        /** The lock screen alone (Android 14+): one engine for both screens also has the home screen's flag. */
        private boolean lockOnly() {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                    && (getWallpaperFlags() & WallpaperManager.FLAG_SYSTEM) == 0;
        }

        private void onFrame(boolean on) {
            if (on && !live) newPicture = true;
            live = on;
            drawFrame();
            updateColors();
        }

        @Override
        public WallpaperColors onComputeColors() {
            return colors;
        }

        /**
         * The colors of the frame on screen. The system hears of them on a new picture or when the icons' shade
         * flips (sunset, a cloud over the top): a new theme color recolors every app, so not once a minute.
         */
        private void updateColors() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1 || width == 0 || (!live && plain == null)) return;
            int w = Math.max(1, Math.round(width * SAMPLE));
            int h = Math.max(1, Math.round(height * SAMPLE));
            Bitmap sample = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(sample);
            canvas.scale(SAMPLE, SAMPLE);
            if (live) controller.renderer().draw(canvas, SystemClock.uptimeMillis());
            else drawPlain(canvas);
            Bitmap top = Bitmap.createBitmap(sample, 0, 0, w, Math.max(1, Math.round(h * TOP)));
            WallpaperColors topColors = WallpaperColors.fromBitmap(top);
            WallpaperColors next = topColors;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                WallpaperColors whole = WallpaperColors.fromBitmap(sample);
                next = new WallpaperColors(whole.getPrimaryColor(), whole.getSecondaryColor(),
                        whole.getTertiaryColor(), clear(topColors.getColorHints()));
            }
            top.recycle();
            sample.recycle();
            if (colors != null && !newPicture && hints(colors) == hints(next)) return;
            if (colors != null && !newPicture) {
                next = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? new WallpaperColors(colors.getPrimaryColor(),
                        colors.getSecondaryColor(), colors.getTertiaryColor(), next.getColorHints()) : next;
            }
            newPicture = false;
            colors = next;
            notifyColorsChanged();
            if (!isPreview()) report(hints(next), lockOnly() ? WallpaperManager.FLAG_LOCK : WallpaperManager.FLAG_SYSTEM);
        }

        /**
         * The hints sent and, 5 s later, the hints the system keeps for the home screen, as a query on the
         * bridge's picture request: nginx logs it, so a phone that still draws dark icons shows where the
         * colors stop (FLEET-573). The bridge ignores the extra fields.
         */
        private void report(int sent, int which) {
            main.postDelayed(() -> worker.execute(() -> {
                WallpaperColors kept = WallpaperManager.getInstance(SkyWallpaper.this)
                        .getWallpaperColors(which);
                String url = getString(R.string.bridge_url) + "/api/tv/device/sky/current?token="
                        + getString(R.string.bridge_token) + "&from=skywall&v=" + BuildConfig.VERSION_NAME
                        + "&sdk=" + Build.VERSION.SDK_INT + "&sent=" + sent
                        + "&kept=" + (kept == null ? "none" : String.valueOf(hints(kept)))
                        + "&primary=" + (kept == null ? "none" : Integer.toHexString(kept.getPrimaryColor().toArgb()));
                try {
                    Net.get(url);
                } catch (IOException e) {
                    Log.w(TAG, "colors report: " + e);
                }
            }), 5_000);
        }

        /**
         * One clear answer for the icons: dark text on a light top, else a dark theme. A mid-grey top gave
         * neither, and HyperOS 4 then drew black icons on the night sky (FLEET-573).
         */
        private int clear(int hints) {
            int keep = hints & ~(WallpaperColors.HINT_SUPPORTS_DARK_TEXT | WallpaperColors.HINT_SUPPORTS_DARK_THEME);
            return keep | ((hints & WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0
                    ? WallpaperColors.HINT_SUPPORTS_DARK_TEXT : WallpaperColors.HINT_SUPPORTS_DARK_THEME);
        }

        private int hints(WallpaperColors c) {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? c.getColorHints() : 0;
        }

        /** One frame: the live sky when its frame is ready, else the plain picture; then the next one if it moves. */
        private void drawFrame() {
            main.removeCallbacks(frame);
            if (!visible || width == 0) return;
            SurfaceHolder holder = getSurfaceHolder();
            Canvas canvas = holder.lockHardwareCanvas();
            if (canvas == null) return;
            try {
                boolean lock = lockOnly();
                int saved = canvas.save();
                if (!lock) {
                    float scale = 1 + REST * (1 - zoom);
                    canvas.translate((0.5f - pageX) * (scale - 1) * width, 0);
                    canvas.scale(scale, scale, width / 2f, height / 2f);
                }
                if (live) controller.renderer().draw(canvas, SystemClock.uptimeMillis());
                else drawPlain(canvas);
                canvas.restoreToCount(saved);
                if (!lock) drawBar(canvas);
            } finally {
                holder.unlockCanvasAndPost(canvas);
            }
            long delay = live ? controller.renderer().frameDelay() : 0;
            if (delay > 0) main.postDelayed(frame, delay);
        }

        private void drawBar(Canvas canvas) {
            if (bar != null) canvas.drawRect(0, 0, width, barHeight * 1.6f, bar);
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
                    newPicture = true;
                    drawFrame();
                    updateColors();
                });
            });
        }

        /** At most once an hour while visible: a new day brings a new picture, and its pack. */
        private void checkPicture() {
            long now = System.currentTimeMillis();
            if (checking || now - lastCheck < CHECK_MS || !Settings.downloadsAllowed(SkyWallpaper.this)) return;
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

        /** At most once an hour while visible: the newest location any provider holds, then a fresh coarse one. */
        private void locate() {
            long now = System.currentTimeMillis();
            if (controller == null || now - lastLocate < LOCATE_MS || checkSelfPermission(
                    Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
            lastLocate = now;
            LocationManager locations = getSystemService(LocationManager.class);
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
                    locations.getCurrentLocation(provider, null, getMainExecutor(), this::located);
                    return;
                }
            } catch (SecurityException e) {
                Log.w(TAG, "location: " + e);
            }
        }

        /** A place from the phone: saved for the next start, and the sky's after a big move. */
        private void located(Location at) {
            if (at == null || controller == null) return;
            place.edit().putString("at", at.getLatitude() + "," + at.getLongitude()).apply();
            controller.place(at.getLatitude(), at.getLongitude());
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
