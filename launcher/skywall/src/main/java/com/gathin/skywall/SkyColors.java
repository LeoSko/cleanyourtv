package com.gathin.skywall;

import android.annotation.TargetApi;
import android.app.WallpaperColors;
import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.util.Log;

import com.gathin.sky.Net;

import java.io.IOException;
import java.util.concurrent.Executor;

/**
 * The wallpaper's colors for the system (FLEET-573): the status bar and the notification shade take light or
 * dark icons from the top of the sky on screen, and the system theme (Material You) its colors from the whole
 * picture. The system hears of them on a new picture or when the icons' shade flips (sunset, a cloud over the
 * top): a new theme color recolors every app, so not once a minute.
 */
@TargetApi(Build.VERSION_CODES.O_MR1)
final class SkyColors {
    private static final String TAG = "SkyWallpaper";
    /** The share of the screen's height, from the top, under the status bar and the shade's header. */
    private static final float TOP = 0.12f;

    private final Context context;
    private final Handler main;
    private final Executor worker;
    private WallpaperColors colors;

    SkyColors(Context context, Handler main, Executor worker) {
        this.context = context;
        this.main = main;
        this.worker = worker;
    }

    /** The colors last sent, or null before the first frame. */
    WallpaperColors current() {
        return colors;
    }

    /**
     * The colors of {@code sample}, a small copy of the frame on screen: true when the system should hear of
     * them. Between pictures only the icons' shade can change.
     */
    boolean update(Bitmap sample, boolean newPicture) {
        Bitmap top = Bitmap.createBitmap(sample, 0, 0, sample.getWidth(), Math.max(1, Math.round(sample.getHeight() * TOP)));
        WallpaperColors topColors = WallpaperColors.fromBitmap(top);
        WallpaperColors next = topColors;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            WallpaperColors whole = WallpaperColors.fromBitmap(sample);
            next = new WallpaperColors(whole.getPrimaryColor(), whole.getSecondaryColor(),
                    whole.getTertiaryColor(), clear(topColors.getColorHints()));
        }
        top.recycle();
        if (colors != null && !newPicture && hints(colors) == hints(next)) return false;
        if (colors != null && !newPicture) {
            next = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? new WallpaperColors(colors.getPrimaryColor(),
                    colors.getSecondaryColor(), colors.getTertiaryColor(), next.getColorHints()) : next;
        }
        colors = next;
        return true;
    }

    /**
     * The hints sent and, 5 s later, the hints the system keeps for {@code which} screen (a WallpaperManager
     * flag), as a query on the bridge's picture request: nginx logs it, so a phone that still draws dark icons
     * shows where the colors stop. The bridge ignores the extra fields.
     */
    void report(int which) {
        int sent = hints(colors);
        main.postDelayed(() -> worker.execute(() -> {
            WallpaperColors kept = WallpaperManager.getInstance(context).getWallpaperColors(which);
            String url = context.getString(R.string.bridge_url) + "/api/tv/device/sky/current?token="
                    + context.getString(R.string.bridge_token) + "&from=skywall&v=" + BuildConfig.VERSION_NAME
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
     * neither, and HyperOS 4 then drew black icons on the night sky.
     */
    private static int clear(int hints) {
        int keep = hints & ~(WallpaperColors.HINT_SUPPORTS_DARK_TEXT | WallpaperColors.HINT_SUPPORTS_DARK_THEME);
        return keep | ((hints & WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0
                ? WallpaperColors.HINT_SUPPORTS_DARK_TEXT : WallpaperColors.HINT_SUPPORTS_DARK_THEME);
    }

    private static int hints(WallpaperColors c) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? c.getColorHints() : 0;
    }
}
