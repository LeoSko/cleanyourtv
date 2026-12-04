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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.gathin.sky.Bitmaps;
import com.gathin.sky.SkyLight;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Screensaver: Home's picture of the day (daily_wallpaper) full screen with a slow pan and zoom, and the clock,
 * date and weather (weather_location) in the corner. Without a downloaded picture it is the clock on black.
 *
 * When the picture has a sky pack, Home's live sky (LiveSky) takes its place (FLEET-335): the frame changes
 * once a minute, the stars and the weather move at most ten times a second, and only while the dream shows.
 */
public class PhotoDream extends DreamService {
    private static final String TAG = "PhotoDream";
    private static final long PAN_MS = 90_000L;
    private static final long WEATHER_MS = 30 * 60_000L;
    private static final long MINUTE_MS = 60_000L;
    private static final long FRAME_MS = 100;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ObjectAnimator pan;
    private ImageView photo;
    /** Null without a weather_location or a star asset. */
    private LiveSky sky;
    private boolean dreaming;
    private TextView weather;
    private String location = "";
    private String api = "";

    private final Runnable weatherTick = this::loadWeather;

    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            sky.controller.update();
            handler.postDelayed(this, MINUTE_MS);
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
        photo = findViewById(R.id.dreamPhoto);
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        if (!location.isEmpty()) {
            sky = LiveSky.create(this, (FrameLayout) photo.getParent(), 1, cfg, metrics.widthPixels,
                    metrics.heightPixels, this::onLight);
        }
        if (sky != null) {
            sky.view.setMinFrameMs(FRAME_MS);
            sky.controller.picture(DailyWallpaper.pictureId(DailyWallpaper.preferences(this)));
        }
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
        dreaming = true;
        if (pan != null && photo.getVisibility() == View.VISIBLE) pan.start();
        if (!location.isEmpty()) handler.post(weatherTick);
        if (sky != null) {
            sky.start();
            handler.post(minuteTick);
        }
    }

    /** A live sky frame covers the picture (light), or the sky went away (null): the picture and its pan return. */
    private void onLight(SkyLight light) {
        boolean live = light != null;
        photo.setVisibility(live ? View.GONE : View.VISIBLE);
        if (pan == null) return;
        // The pan's animator would tick every frame behind the sky.
        if (live) pan.cancel();
        else if (dreaming && !pan.isStarted()) pan.start();
    }

    @Override
    public void onDreamingStopped() {
        stop();
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        stop();
        if (sky != null) sky.close();
        worker.shutdownNow();
        super.onDetachedFromWindow();
    }

    private void stop() {
        dreaming = false;
        handler.removeCallbacks(weatherTick);
        handler.removeCallbacks(minuteTick);
        if (sky != null) sky.stop();
        if (pan != null) pan.cancel();
    }

    /** Fetches the weather line, then again in 30 minutes, or in one after a failure (no network yet), like Home. */
    private void loadWeather() {
        worker.execute(() -> {
            String line = null;
            try {
                line = Weather.fetch(api, location);
            } catch (Exception e) {
                Log.w(TAG, "weather: " + e);
            }
            String shown = line;
            handler.post(() -> {
                if (!dreaming) return;
                handler.postDelayed(weatherTick, shown == null ? MINUTE_MS : WEATHER_MS);
                if (shown == null) return;
                weather.setText(shown);
                weather.setVisibility(View.VISIBLE);
            });
        });
    }
}
