package com.gathin.sky;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The colours Home's drawn tiles take from the background (FLEET-501). */
public class PaletteTest {
    private static float[] hsv(int c) {
        float[] out = new float[3];
        Palette.hsv((c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF, out);
        return out;
    }

    @Test
    public void aGreenFernOnBlackGivesABrightGreenMarkOnADarkTile() {
        int[] px = new int[48 * 27];
        for (int i = 0; i < px.length; i++) px[i] = i % 3 == 0 ? 0xFF8CC63F : 0xFF0A0C08;
        Palette p = Palette.of(px);
        float[] key = hsv(p.key), deep = hsv(p.deep);
        assertTrue("key hue " + key[0], key[0] > 70 && key[0] < 110);
        assertTrue(key[2] > 0.9f);
        assertTrue(deep[2] < 0.2f);
    }

    @Test
    public void aGreyPictureGivesAWarmWhite() {
        int[] px = new int[48 * 27];
        java.util.Arrays.fill(px, 0xFF808080);
        float[] key = hsv(Palette.of(px).key);
        assertTrue(key[1] < 0.2f && key[2] > 0.9f);
    }

    @Test
    public void hsvAndRgbRoundTrip() {
        for (int c : new int[]{0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFF8CC63F, 0xFF123456, 0xFFFFFFFF}) {
            float[] v = hsv(c);
            assertEquals(Integer.toHexString(c), c, Palette.rgb(v[0], v[1], v[2]));
        }
    }

    @Test
    public void nearIgnoresSmallSteps() {
        Palette a = new Palette(0xFF80C040, 0xFF202020);
        assertTrue(a.near(new Palette(0xFF84C244, 0xFF222020)));
        assertTrue(!a.near(new Palette(0xFFC08040, 0xFF202020)));
    }
}
