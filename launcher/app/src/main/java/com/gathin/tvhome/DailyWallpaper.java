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
 */
final class DailyWallpaper {
    private static final String TAG = "DailyWallpaper";
    private static final String ARCHIVE = "https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=en-US";
    private static final long CHECK_MS = 60 * 60_000L;

    private final ImageView image;
    private final File file;
    private final SharedPreferences preferences;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final int width;
    private final int height;
    private long lastCheck;
    private boolean checking;

    DailyWallpaper(Context context, FrameLayout root) {
        file = new File(context.getFilesDir(), "daily_wallpaper.jpg");
        preferences = context.getSharedPreferences("daily_wallpaper", Context.MODE_PRIVATE);
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        width = metrics.widthPixels;
        height = metrics.heightPixels;
        image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(image, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Darker at the top (clock, weather, pills) and the bottom (dock); the middle keeps the picture.
        View shade = new View(context);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB3000000, 0x4D000000, 0x4D000000, 0xC0000000}));
        shade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(shade, 1, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // On the main thread, like WallpaperPlayer's first picture: Home's first frame already has it.
        Bitmap cached = decode(file);
        if (cached != null) image.setImageBitmap(cached);
    }

    /** Called on resume and every minute; looks for a new picture at most once an hour. */
    void update() {
        long now = System.currentTimeMillis();
        if (checking || now - lastCheck < CHECK_MS) return;
        lastCheck = now;
        checking = true;
        worker.execute(() -> {
            Bitmap fresh = null;
            boolean failed = false;
            try {
                JSONObject picture = new JSONObject(Net.get(ARCHIVE)).getJSONArray("images").getJSONObject(0);
                String day = picture.getString("startdate");
                if (!day.equals(preferences.getString("day", "")) || !file.isFile()) {
                    Net.download("https://www.bing.com" + picture.getString("urlbase") + "_UHD.jpg", file);
                    preferences.edit().putString("day", day).apply();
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
            });
        });
    }

    void close() {
        worker.shutdownNow();
    }

    /** Decodes at the largest power-of-two step that still covers the screen: UHD becomes 1920x1080. */
    private Bitmap decode(File source) {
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
