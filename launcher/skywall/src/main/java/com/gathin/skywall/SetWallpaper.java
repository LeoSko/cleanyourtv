package com.gathin.skywall;

import android.app.Activity;
import android.app.WallpaperManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;

/**
 * The app icon: opens the system preview of the live sky with its "Set wallpaper" button, since some
 * phones hide the live wallpaper list. Falls back to that list where the direct preview is missing.
 */
public final class SetWallpaper extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent preview = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, new ComponentName(this, SkyWallpaper.class));
        try {
            startActivity(preview);
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER));
        }
        finish();
    }
}
