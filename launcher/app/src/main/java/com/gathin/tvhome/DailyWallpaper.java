package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.gathin.sky.Bing;
import com.gathin.sky.Bitmaps;
import com.gathin.sky.Palette;
import com.gathin.sky.SkyLight;

import org.json.JSONObject;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Bing's picture of the day behind Home (config.xml daily_wallpaper). The UHD source (3840x2160) is
 * downloaded once a day and decoded at screen size; the last picture shows at once on the next start.
 * When the home PC made a sky pack for the picture (docs/live-sky.md), LiveSky's animated view covers it
 * and the plain picture is dropped from memory until the pack goes away.
 */
final class DailyWallpaper {
    private static final String TAG = "DailyWallpaper";
    private static final long CHECK_MS = 60 * 60_000L;

    private final ImageView image;
    /** Darker at the top and the bottom for the text and the dock; Ambient retunes it under the live sky. */
    final Shade shade;
    private final Consumer<SkyLight> ambient;
    /** Hears the colours of what shows: each live sky frame's, or the plain picture's without a live sky. */
    private Consumer<Palette> colours = palette -> { };
    private boolean live;
    /** Null without a weather_location: the live sky needs the place. */
    private final LiveSky sky;
    private final File file;
    private final SharedPreferences preferences;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final int width;
    private final int height;
    private long lastCheck;
    private boolean checking;

    /**
     * {@code ambient} hears the live sky's light each minute while it covers the picture, and null when it
     * stops (Home's UI follows it, see Ambient).
     */
    DailyWallpaper(Context context, FrameLayout root, Config cfg, Consumer<SkyLight> ambient) {
        this.ambient = ambient;
        file = file(context);
        preferences = preferences(context);
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        width = metrics.widthPixels;
        height = metrics.heightPixels;
        image = fullScreenImage(context);
        root.addView(image, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sky = cfg.weatherLocation.isEmpty() ? null : LiveSky.create(context, root, 1, cfg, width, height, this::onLight);
        // Darker at the top (clock, weather, pills) and the bottom (dock); the middle keeps the picture.
        shade = new Shade(context);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB3000000, 0x4D000000, 0x4D000000, 0xC0000000}));
        shade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(shade, sky != null ? 2 : 1, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // On the main thread, like WallpaperPlayer's first picture: Home's first frame already has it.
        Bitmap cached = decode(file);
        if (cached != null) picture(cached);
        showSky();
    }

    /** A wallpaper picture view: fills the screen, cropped, silent for TalkBack. WallpaperPlayer uses it too. */
    static ImageView fullScreenImage(Context context) {
        ImageView view = new ImageView(context);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    /** The current picture; PhotoDream shows it too. */
    static File file(Context context) {
        return new File(context.getFilesDir(), "daily_wallpaper.jpg");
    }

    /** Called on resume and every minute; looks for a new picture at most once an hour. */
    void update() {
        if (sky != null) sky.controller.update();
        long now = System.currentTimeMillis();
        if (checking || now - lastCheck < CHECK_MS) return;
        lastCheck = now;
        checking = true;
        worker.execute(() -> {
            Bitmap fresh = null;
            boolean failed = false;
            try {
                JSONObject today = Bing.picture(0);
                String day = today.getString("startdate");
                // A new day brings the new picture, also after Next: the owner's pick lasts until then.
                if (!day.equals(preferences.getString("day", "")) || !file.isFile()) {
                    show(today);
                    preferences.edit().putString("day", day).putInt("pick", 0).apply();
                    fresh = decode(file);
                }
            } catch (Exception e) {
                Log.w(TAG, "picture of the day: " + e);
                failed = true;
            }
            Bitmap shown = fresh;
            boolean retry = failed;
            main.post(() -> {
                checking = false;
                if (retry) lastCheck = 0;   // offline at boot: try again on the next minute tick
                if (shown != null) picture(shown);
                showSky();
            });
        });
    }

    /**
     * The launcher menu's Next wallpaper. With the live sky, the bridge moves every screen to the next sky
     * pack (FLEET-332); without it, the next archive picture that differs from the one on screen.
     */
    void next() {
        if (sky != null) {
            sky.controller.next();
            return;
        }
        if (checking) return;
        checking = true;
        worker.execute(() -> {
            Bitmap fresh = null;
            try {
                int pick = preferences.getInt("pick", 0);
                String current = preferences.getString("urlbase", "");
                for (int tries = 0; tries < Bing.CHOICES && fresh == null; tries++) {
                    pick = (pick + 1) % Bing.CHOICES;
                    JSONObject picture = Bing.picture(pick);
                    // Markets share most pictures under different names; compare the picture id, not the URL.
                    if (Bing.id(picture.getString("urlbase")).equals(Bing.id(current))) continue;
                    show(picture);
                    preferences.edit().putInt("pick", pick).apply();
                    fresh = decode(file);
                }
            } catch (Exception e) {
                Log.w(TAG, "next picture: " + e);
            }
            Bitmap shown = fresh;
            main.post(() -> {
                checking = false;
                if (shown != null) picture(shown);
                showSky();
            });
        });
    }

    /** Home resumed: the live sky animates. */
    void start() {
        if (sky != null) sky.start();
    }

    /** Home paused: the live sky stands still. */
    void stop() {
        if (sky != null) sky.stop();
    }

    void close() {
        if (sky != null) sky.close();
        worker.shutdownNow();
    }

    /** The live sky follows the picture on screen. */
    private void showSky() {
        if (sky != null) sky.controller.picture(pictureId(preferences));
    }

    /** The id of the picture on screen, the name of its sky pack; PhotoDream asks too. */
    static String pictureId(SharedPreferences preferences) {
        return Bing.id(preferences.getString("urlbase", ""));
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("daily_wallpaper", Context.MODE_PRIVATE);
    }

    /** A live sky frame ({@code light}) or none (null); Home's UI follows the light. */
    private void onLight(SkyLight light) {
        ambient.accept(light);
        if (light != null && light.palette != null) colours.accept(light.palette);
        if (light != null) shade.sun(light.sunX, light.sunY);
        else shade.sun(Float.NaN, Float.NaN);
        if ((light != null) != live) setLive(light != null);
    }

    /** Home's tiles take the background's colours from now on (theme tile_art, FLEET-501). */
    void onColours(Consumer<Palette> listener) {
        colours = listener;
        Drawable shown = image.getDrawable();
        if (sky == null && shown instanceof BitmapDrawable) colours.accept(Palette.of(((BitmapDrawable) shown).getBitmap()));
    }

    /** Shows the plain picture; without a live sky its colours are the tiles'. */
    private void picture(Bitmap bitmap) {
        image.setImageBitmap(bitmap);
        if (sky == null) colours.accept(Palette.of(bitmap));
    }

    /** The live sky covers the picture (drop it from memory) or went away (decode it again). */
    private void setLive(boolean on) {
        live = on;
        image.setVisibility(live ? View.GONE : View.VISIBLE);
        if (live) {
            image.setImageDrawable(null);
            return;
        }
        if (image.getDrawable() != null) return;
        worker.execute(() -> {
            Bitmap picture = decode(file);
            main.post(() -> {
                if (picture != null && image.getDrawable() == null) picture(picture);
            });
        });
    }

    private void show(JSONObject picture) throws java.io.IOException, org.json.JSONException {
        preferences.edit().putString("urlbase", Bing.download(picture, file)).apply();
    }

    private Bitmap decode(File source) {
        return Bitmaps.decode(source, width, height);
    }

    /**
     * The shade over the picture, with a soft clear hole where the live sky draws the sun: under the dark top
     * of the shade the disc otherwise reads as a grey dot (FLEET-360).
     */
    static final class Shade extends View {
        /** The hole's radius as a share of the width; it fades out slowly, so no ring shows. */
        private static final float HOLE = 0.14f;
        private final Paint hole = new Paint();
        private float sunX = Float.NaN;
        private float sunY = Float.NaN;

        Shade(Context context) {
            super(context);
            // DST_OUT needs the view's own layer, else it would punch through to the window.
            setLayerType(LAYER_TYPE_HARDWARE, null);
            hole.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        }

        /** The sun's place in pixels, NaN when the sky shows no sun. */
        void sun(float x, float y) {
            if (Float.compare(x, sunX) == 0 && Float.compare(y, sunY) == 0) return;
            sunX = x;
            sunY = y;
            reshade();
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            reshade();
        }

        private void reshade() {
            float r = HOLE * getWidth();
            hole.setShader(Float.isNaN(sunX) || r <= 0 ? null : new RadialGradient(sunX, sunY, r,
                    new int[]{0xFF000000, 0xCC000000, 0x80000000, 0x30000000, 0x00000000},
                    new float[]{0, 0.2f, 0.45f, 0.75f, 1}, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (hole.getShader() == null) return;
            canvas.drawCircle(sunX, sunY, HOLE * getWidth(), hole);
        }
    }
}
