package com.gathin.tvhome;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import com.gathin.sky.Bitmaps;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Screensaver: Home's picture of the day (daily_wallpaper) full screen with a slow pan and zoom, and the clock,
 * date and weather (weather_location) in the corner. Without a downloaded picture it is the clock on black.
 */
public class PhotoDream extends DreamService {
    private static final String TAG = "PhotoDream";
    private static final long PAN_MS = 90_000L;
    private static final long WEATHER_MS = 30 * 60_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ObjectAnimator pan;
    private TextView weather;
    private String location = "";
    private String api = "";

    private final Runnable weatherTick = new Runnable() {
        @Override
        public void run() {
            loadWeather();
            handler.postDelayed(this, WEATHER_MS);
        }
    };

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);   // any key wakes the TV back to where it was
        setFullscreen(true);
        setContentView(R.layout.dream_photo);
        findViewById(R.id.dreamShade).setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0x00000000, 0x33000000, 0x99000000}));
        weather = findViewById(R.id.dreamWeather);
        Config cfg = Config.load(this);
        location = cfg.weatherLocation;
        api = cfg.weatherApi;
        ImageView photo = findViewById(R.id.dreamPhoto);
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        Bitmap bitmap = Bitmaps.decode(DailyWallpaper.file(this), metrics.widthPixels, metrics.heightPixels);
        if (bitmap == null) return;
        photo.setImageBitmap(bitmap);
        // Zoom in a little and drift sideways, then back: enough to look alive, too slow to notice as motion.
        float shift = metrics.widthPixels * 0.03f;
        pan = ObjectAnimator.ofPropertyValuesHolder(photo,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1.06f, 1.12f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.06f, 1.12f),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_X, -shift, shift));
        pan.setDuration(PAN_MS);
        pan.setInterpolator(new LinearInterpolator());
        pan.setRepeatMode(ValueAnimator.REVERSE);
        pan.setRepeatCount(ValueAnimator.INFINITE);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        if (pan != null) pan.start();
        if (!location.isEmpty()) handler.post(weatherTick);
    }

    @Override
    public void onDreamingStopped() {
        stop();
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        stop();
        worker.shutdownNow();
        super.onDetachedFromWindow();
    }

    private void stop() {
        handler.removeCallbacks(weatherTick);
        if (pan != null) pan.cancel();
    }

    private void loadWeather() {
        worker.execute(() -> {
            String line = null;
            try {
                line = Weather.fetch(api, location);
            } catch (Exception e) {
                Log.w(TAG, "weather: " + e);
            }
            String shown = line;
            if (shown == null) return;
            handler.post(() -> {
                weather.setText(shown);
                weather.setVisibility(View.VISIBLE);
            });
        });
    }
}
