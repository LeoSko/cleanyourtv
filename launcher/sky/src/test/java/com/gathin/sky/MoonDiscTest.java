package com.gathin.sky;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The moon disc pixels (FLEET-370): phase light, a sky-clear dark side, earthshine, the map turned to north. */
public class MoonDiscTest {

    private static final float R = 20;

    private static int alpha(int[] px, int x, int y) {
        return px[y * MoonDisc.size(R) + x] >>> 24;
    }

    private static int red(int[] px, int x, int y) {
        return (px[y * MoonDisc.size(R) + x] >> 16) & 0xFF;
    }

    @Test
    public void aHalfMoonLightsTheLimbSideAndLetsTheSkyThroughTheOther() {
        int[] px = MoonDisc.pixels(R, 0.5, 0, -Math.PI / 2, 0, null);
        int c = MoonDisc.size(R) / 2;
        assertTrue(alpha(px, c + 10, c) > 200);
        assertEquals(0, alpha(px, c - 10, c));
        assertEquals(0, alpha(px, 0, 0)); // outside the disc
    }

    @Test
    public void earthshineLightsTheDarkSideOnlyWhenAsked() {
        int c = MoonDisc.size(R) / 2;
        int[] dark = MoonDisc.pixels(R, 0.05, 0, -Math.PI / 2, 0, null);
        int[] shine = MoonDisc.pixels(R, 0.05, 0, -Math.PI / 2, 0.08, null);
        assertEquals(0, alpha(dark, c - 10, c));
        assertTrue(alpha(shine, c - 10, c) > 0);
        assertTrue(red(shine, c - 10, c) < 30);
    }

    @Test
    public void theMapTurnsWithTheMoonsNorthOnScreen() {
        // A map dark in its north half: with north up on screen the top of the full moon is the darker.
        int n = 16;
        int[] argb = new int[n * n];
        for (int i = 0; i < argb.length; i++) argb[i] = i < argb.length / 2 ? 0xFF000000 : 0xFFFFFFFF;
        float[] map = MoonDisc.albedo(argb);
        int c = MoonDisc.size(R) / 2;
        int[] up = MoonDisc.pixels(R, 1, 0, -Math.PI / 2, 0, map);
        int[] down = MoonDisc.pixels(R, 1, 0, Math.PI / 2, 0, map);
        assertTrue(red(up, c, c - 10) < red(up, c, c + 10));
        assertTrue(red(down, c, c - 10) > red(down, c, c + 10));
    }
}
