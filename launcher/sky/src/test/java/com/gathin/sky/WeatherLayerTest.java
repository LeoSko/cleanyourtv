package com.gathin.sky;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** The clouds' repeating pattern lands where the cover of the sun's rays expects them (FLEET-403). */
public class WeatherLayerTest {
    private static final float TILE = 864;
    private static final float TOP = 120;
    private static final float BOTTOM = 400;
    private static final float OFFSET = 333.7f;

    /** The texture column at surface x, wrapped as the REPEAT shader wraps it. */
    private static float column(float[] m, float x) {
        float u = (x - m[2]) / m[0];
        return ((u % 512) + 512) % 512;
    }

    @Test
    public void oneTileStartsAtTheDriftAndSpansTheTexture() {
        float[] m = new float[4];
        WeatherLayer.cloudTransform(TILE, TOP, BOTTOM, OFFSET, m);
        assertEquals("drift start is column 0", 0, (OFFSET - m[2]) / m[0], 1e-3f);
        assertEquals("one tile later is column 512", 512, (OFFSET + TILE - m[2]) / m[0], 1e-3f);
        assertEquals("top row", 0, (TOP - m[3]) / m[1], 1e-3f);
        assertEquals("bottom row", 256, (BOTTOM - m[3]) / m[1], 1e-3f);
    }

    @Test
    public void columnsMatchTheCoverLeftOfTheDriftToo() {
        float[] m = new float[4];
        WeatherLayer.cloudTransform(TILE, TOP, BOTTOM, OFFSET, m);
        for (float x : new float[]{0, 100.5f, OFFSET - 1, OFFSET + 1, OFFSET + TILE + 0.25f, 1919}) {
            float t = ((x - OFFSET) % TILE + TILE) % TILE;
            assertEquals("x " + x, t / TILE * 512, column(m, x), 1e-2f);
        }
    }
}
