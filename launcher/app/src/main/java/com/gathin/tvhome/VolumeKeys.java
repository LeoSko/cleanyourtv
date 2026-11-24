package com.gathin.tvhome;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.ViewConfiguration;

/**
 * The remote's volume keys for InputKeyService and HomeKeyService. Android repeats no key that went through an
 * accessibility key filter, so with either service on, a held volume key moved the volume one step only
 * (HOME-144). The service takes the volume keys and repeats them here, at Android's own key-repeat pace.
 */
final class VolumeKeys {
    /** A lost key-up must not run the volume to the end of its range; 0 to 100 takes 100 steps. */
    static final int MAX_STEPS = 120;

    private final AudioManager audio;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int direction;
    private int steps;
    private final Runnable repeat = new Runnable() {
        @Override
        public void run() {
            if (++steps > MAX_STEPS) return;
            adjust();
            handler.postDelayed(this, ViewConfiguration.getKeyRepeatDelay());
        }
    };

    VolumeKeys(Context ctx) {
        audio = ctx.getSystemService(AudioManager.class);
    }

    /** AudioManager direction for a keycode, or 0 for a key that is not volume up or down. */
    static int direction(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) return AudioManager.ADJUST_RAISE;
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return AudioManager.ADJUST_LOWER;
        return 0;
    }

    /** True for volume up and down: the key is handled here and the caller consumes it. */
    boolean onKeyEvent(KeyEvent event) {
        int dir = direction(event.getKeyCode());
        if (dir == 0) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            handler.removeCallbacks(repeat);
            direction = dir;
            steps = 0;
            adjust();
            handler.postDelayed(repeat, ViewConfiguration.getKeyRepeatTimeout());
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            handler.removeCallbacks(repeat);
        }
        return true;
    }

    private void adjust() {
        audio.adjustSuggestedStreamVolume(direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
    }
}
