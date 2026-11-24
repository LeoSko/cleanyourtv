package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;

import android.media.AudioManager;
import android.view.KeyEvent;

import org.junit.Test;

public class VolumeKeysTest {
    @Test
    public void volumeKeysMapToTheirDirection() {
        assertEquals(AudioManager.ADJUST_RAISE, VolumeKeys.direction(KeyEvent.KEYCODE_VOLUME_UP));
        assertEquals(AudioManager.ADJUST_LOWER, VolumeKeys.direction(KeyEvent.KEYCODE_VOLUME_DOWN));
    }

    @Test
    public void otherKeysPassThrough() {
        assertEquals(0, VolumeKeys.direction(KeyEvent.KEYCODE_VOLUME_MUTE));
        assertEquals(0, VolumeKeys.direction(KeyEvent.KEYCODE_DPAD_DOWN));
    }
}
