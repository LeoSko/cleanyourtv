package com.gathin.sky;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The picture's clouds block the sun's rays, blue sky does not (FLEET-362); colours from the Hong Kong pack. */
public class SunRaysTest {

    private static float cloud(int r, int g, int b) {
        return SunRays.cloud(0xFF000000 | r << 16 | g << 8 | b);
    }

    @Test
    public void whiteCloudsBlockAndBlueSkyLetsTheSunThrough() {
        assertTrue("white cloud blocks", cloud(230, 236, 239) > 0.8f);
        assertTrue("faintly blue cloud blocks most", cloud(218, 221, 226) > 0.8f);
        assertEquals(0, cloud(54, 159, 216), 0.01f);
        assertEquals(0, cloud(119, 184, 226), 0.01f);
        assertTrue("grey cloud base blocks less", cloud(150, 155, 165) < 0.3f);
        assertTrue("haze by the horizon lets the sun through", cloud(183, 194, 204) < 0.3f);
    }

    @Test
    public void aGapSendsAShaftAndACloudCastsAShadow() {
        // Open sky with a cloud bank left of the sun and a gap in it: the sun at the grid's centre.
        float[] open = new float[SunRays.W * SunRays.H];
        java.util.Arrays.fill(open, 1);
        for (int y = 40; y < 95; y++) {
            for (int x = 70; x < 100; x++) open[y * SunRays.W + x] = (y >= 64 && y < 71) ? 1 : 0;
        }
        float[] rays = SunRays.shafts(open, 120, 67.5f, 20 * 20);
        float shaft = rays[67 * SunRays.W + 40];
        float shadow = rays[50 * SunRays.W + 40];
        float clear = rays[67 * SunRays.W + 200];
        assertTrue("past the gap the light gets through: " + shaft, shaft > 0.8f);
        assertTrue("behind the cloud it is dark: " + shadow, shadow < 0.3f);
        assertTrue("open sky on the other side is lit: " + clear, clear > 0.9f);
    }

    @Test
    public void aThickCloudOverTheSunHidesItsDisc() {
        float[] open = new float[SunRays.W * SunRays.H];
        java.util.Arrays.fill(open, 1);
        for (int y = 50; y < 80; y++) {
            for (int x = 100; x < 140; x++) open[y * SunRays.W + x] = 0;
        }
        assertEquals("sun inside the cloud", 0, SunRays.clearAt(open, 120, 65), 0.01f);
        assertEquals("sun in clear sky", 1, SunRays.clearAt(open, 200, 30), 0.01f);
        float edge = SunRays.clearAt(open, 100, 65);
        assertTrue("sun on the cloud's edge is half hidden: " + edge, edge > 0.2f && edge < 0.6f);
        assertEquals("sun off the grid", 1, SunRays.clearAt(open, -50, -50), 0.01f);
    }
}
