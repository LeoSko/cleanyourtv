package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The drawn tiles' marks and colours (FLEET-501). */
public class TileArtTest {
    @Test
    public void theProjectorsAppsHaveMarksAndOthersGetTheMonogram() {
        for (String pkg : new String[]{"org.smarttube.beta", "org.xbmc.kodi", "com.spotify.tv.android",
                "com.stremio.one", "com.kinopub", "com.android.tv.settings", "com.gathin.tvhome"}) {
            assertTrue(pkg, Glyphs.has(pkg));
        }
        assertFalse(Glyphs.has("com.example.unknown"));
    }

    @Test
    public void mixMovesTowardTheSecondColour() {
        assertEquals(0xFF000000, TileArt.mix(0xFF000000, 0xFFFFFFFF, 0f));
        assertEquals(0xFF808080, TileArt.mix(0xFF000000, 0xFFFFFFFF, 0.5f));
        assertEquals(0xFFFFFFFF, TileArt.mix(0xFF000000, 0xFFFFFFFF, 1f));
    }

    @Test
    public void theFrostSampleSurvivesTheRestart() {
        int[] sample = {0xFF102030, 0xFFFFFFFF, 0xFF8CC63F};
        org.junit.Assert.assertArrayEquals(sample, TileImages.unpack(TileImages.pack(sample)));
        org.junit.Assert.assertNull(TileImages.unpack(""));
    }

    @Test
    public void theFrostBlurKeepsAFlatPictureAndSoftensAnEdge() {
        int[] flat = new int[16];
        java.util.Arrays.fill(flat, 0xFF406080);
        org.junit.Assert.assertArrayEquals(flat, Frost.blur(flat, 4, 4, 1));
        int[] edge = {0xFF000000, 0xFF000000, 0xFFFFFFFF, 0xFFFFFFFF};
        int[] soft = Frost.blur(edge, 4, 1, 1);
        assertTrue((soft[1] & 0xFF) > 0 && (soft[2] & 0xFF) < 255);
    }
}
