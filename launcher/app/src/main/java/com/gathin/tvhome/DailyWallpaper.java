package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import org.json.JSONObject;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Bing's picture of the day behind Home (config.xml daily_wallpaper). The UHD source (3840x2160) is
 * downloaded once a day and decoded at screen size; the last picture shows at once on the next start.
 * When the home PC made a sky pack for the picture (docs/live-sky.md), LiveSky's animated view covers it
 * and the plain picture is dropped from memory until the pack goes away.
 */
final class DailyWallpaper {
    private static final String TAG = "DailyWallpaper";
    private static final String ARCHIVE = "https://www.bing.com/HPImageArchive.aspx?format=js&n=1";
    /** Bing keeps 8 days per market; Next walks them, then the next market, for a few dozen different pictures. */
    private static final String[] MARKETS = {"en-US", "en-GB", "de-DE", "fr-FR", "ja-JP", "en-AU", "it-IT", "es-ES"};
    private static final int DAYS = 8;
    private static final long CHECK_MS = 60 * 60_000L;

    private final ImageView image;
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

    DailyWallpaper(Context context, FrameLayout root, Config cfg) {
        file = file(context);
        preferences = context.getSharedPreferences("daily_wallpaper", Context.MODE_PRIVATE);
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        width = metrics.widthPixels;
        height = metrics.heightPixels;
        image = fullScreenImage(context);
        root.addView(image, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sky = cfg.weatherLocation.isEmpty() ? null : LiveSky.create(context, root, 1, cfg, width, height, this::onLive);
        // Darker at the top (clock, weather, pills) and the bottom (dock); the middle keeps the picture.
        View shade = new View(context);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB3000000, 0x4D000000, 0x4D000000, 0xC0000000}));
        shade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(shade, sky != null ? 2 : 1, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // On the main thread, like WallpaperPlayer's first picture: Home's first frame already has it.
        Bitmap cached = decode(file);
        if (cached != null) image.setImageBitmap(cached);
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
        if (sky != null) sky.update();
        long now = System.currentTimeMillis();
        if (checking || now - lastCheck < CHECK_MS) return;
        lastCheck = now;
        checking = true;
        worker.execute(() -> {
            Bitmap fresh = null;
            boolean failed = false;
            try {
                JSONObject today = picture(0);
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
                if (shown != null) image.setImageBitmap(shown);
                showSky();
            });
        });
    }

    /** The launcher menu's Next wallpaper: the next archive picture that differs from the one on screen. */
    void next() {
        if (checking) return;
        checking = true;
        worker.execute(() -> {
            Bitmap fresh = null;
            try {
                int pick = preferences.getInt("pick", 0);
                String current = preferences.getString("urlbase", "");
                for (int tries = 0; tries < MARKETS.length * DAYS && fresh == null; tries++) {
                    pick = (pick + 1) % (MARKETS.length * DAYS);
                    JSONObject picture = picture(pick);
                    // Markets share most pictures under different names; compare the picture id, not the URL.
                    if (id(picture.getString("urlbase")).equals(id(current))) continue;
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
                if (shown != null) image.setImageBitmap(shown);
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
        if (sky != null) sky.picture(id(preferences.getString("urlbase", "")));
    }

    /** The live sky covers the picture (drop it from memory) or went away (decode it again). */
    private void onLive(boolean live) {
        image.setVisibility(live ? View.GONE : View.VISIBLE);
        if (live) {
            image.setImageDrawable(null);
            return;
        }
        if (image.getDrawable() != null) return;
        worker.execute(() -> {
            Bitmap picture = decode(file);
            main.post(() -> {
                if (picture != null && image.getDrawable() == null) image.setImageBitmap(picture);
            });
        });
    }

    /** Archive entry number pick: day pick % 8 of market pick / 8. */
    private static JSONObject picture(int pick) throws java.io.IOException, org.json.JSONException {
        String url = ARCHIVE + "&idx=" + (pick % DAYS) + "&mkt=" + MARKETS[pick / DAYS % MARKETS.length];
        return new JSONObject(Net.get(url)).getJSONArray("images").getJSONObject(0);
    }

    private void show(JSONObject picture) throws java.io.IOException, org.json.JSONException {
        String urlbase = picture.getString("urlbase");
        Net.download("https://www.bing.com" + urlbase + "_UHD.jpg", file);
        preferences.edit().putString("urlbase", urlbase).apply();
    }

    /** "/th?id=OHR.BrownSloth_EN-US6816754257" to "BrownSloth". */
    static String id(String urlbase) {
        int dot = urlbase.indexOf("OHR.");
        String name = dot >= 0 ? urlbase.substring(dot + 4) : urlbase;
        int cut = name.indexOf('_');
        return cut >= 0 ? name.substring(0, cut) : name;
    }

    private Bitmap decode(File source) {
        return decode(source, width, height);
    }

    /** Decodes at the largest power-of-two step that still covers width x height: UHD becomes 1920x1080. */
    static Bitmap decode(File source, int width, int height) {
        if (!source.isFile()) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(source.getPath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (bounds.outWidth / (options.inSampleSize * 2) >= width
                && bounds.outHeight / (options.inSampleSize * 2) >= height) {
            options.inSampleSize *= 2;
        }
        return BitmapFactory.decodeFile(source.getPath(), options);
    }
}
