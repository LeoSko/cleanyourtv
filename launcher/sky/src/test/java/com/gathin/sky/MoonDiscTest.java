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

    @Test
    public void aHalfMoonLightsTheLimbSideAndLetsTheSkyThroughTheOther() {
        int[] px = MoonDisc.pixels(R, 0.5, 0, -Math.PI / 2, 0, null);
        int c = MoonDisc.size(R) / 2;
        assertTrue(alpha(px, c + 10, c) > 150); // opacity tops out at the flat albedo 0.8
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
        assertTrue(alpha(shine, c - 10, c) < 30); // faint: the sky shows through
    }

    @Test
    public void noPixelOfTheDiscIsDarkerThanTheSkyBehindIt() {
        // A 10 % crescent with earthshine over the night sky, and the same disc over twilight and day skies
        // (FLEET-635, the web rule of FLEET-412): moonlight only adds light.
        int[] skies = {0xFF0B1426, 0xFF3A4A7A, 0xFF6FA8DC};
        int[][] discs = {MoonDisc.pixels(R, 0.1, 0.3, -Math.PI / 2, 0.053, null),
                MoonDisc.pixels(R, 0.1, 0.3, -Math.PI / 2, 0, null),
                MoonDisc.pixels(R, 0.73, 0.3, -Math.PI / 2, 0, null)};
        int darker = 0;
        for (int sky : skies) {
            for (int[] disc : discs) darker += darkerThan(sky, disc);
        }
        assertEquals(0, darker);
    }

    /** Pixels of {@code disc} drawn over {@code sky} with a channel below the sky's. */
    private static int darkerThan(int sky, int[] disc) {
        int count = 0;
        for (int p : disc) {
            int a = p >>> 24;
            for (int shift = 0; shift <= 16; shift += 8) {
                int s = (sky >> shift) & 0xFF;
                int m = (p >> shift) & 0xFF;
                if (Math.round(s + (m - s) * a / 255f) < s) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }

    @Test
    public void theMapTurnsWithTheMoonsNorthOnScreen() {
        // A map dark in its north half: with north up on screen the top of the full moon is the fainter.
        int n = 16;
        int[] argb = new int[n * n];
        for (int i = 0; i < argb.length; i++) argb[i] = i < argb.length / 2 ? 0xFF000000 : 0xFFFFFFFF;
        float[] map = MoonDisc.albedo(argb);
        int c = MoonDisc.size(R) / 2;
        int[] up = MoonDisc.pixels(R, 1, 0, -Math.PI / 2, 0, map);
        int[] down = MoonDisc.pixels(R, 1, 0, Math.PI / 2, 0, map);
        assertTrue(alpha(up, c, c - 10) < alpha(up, c, c + 10));
        assertTrue(alpha(down, c, c - 10) > alpha(down, c, c + 10));
    }
}
