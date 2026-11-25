package com.gathin.tvhome;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The outline of an app icon that a drawn tile shows (FLEET-501). */
public class TileArtTest {
    private static final int N = TileArt.SIZE;

    private static int[] icon(int ground) {
        int[] px = new int[N * N];
        java.util.Arrays.fill(px, ground);
        return px;
    }

    private static int at(byte[] mark, int x, int y) {
        return mark[y * N + x] & 0xFF;
    }

    @Test
    public void aRedPlayButtonOnWhiteKeepsItsWhiteTriangleAsAHole() {
        int[] px = icon(0xFFFFFFFF);
        for (int y = 30; y < 66; y++) for (int x = 20; x < 76; x++) px[y * N + x] = 0xFFFF0000;
        for (int y = 38; y < 58; y++) for (int x = 42; x < 42 + (10 - Math.abs(y - 48)); x++) px[y * N + x] = 0xFFFFFFFF;
        byte[] mark = TileArt.outline(px);
        assertNotNull(mark);
        // The red body fills the square's width once fitted; the triangle's middle stays clear.
        assertTrue(at(mark, 8, N / 2) > 200);
        assertTrue(at(mark, N / 2 - 2, N / 2) < 60);
    }

    @Test
    public void aShapeOnTransparencyIsItsOwnOutline() {
        int[] px = icon(0);
        for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) {
            if ((x - 48) * (x - 48) + (y - 48) * (y - 48) < 30 * 30) px[y * N + x] = 0xFF2080FF;
        }
        byte[] mark = TileArt.outline(px);
        assertNotNull(mark);
        assertTrue(at(mark, N / 2, N / 2) > 200);
        assertTrue(at(mark, 2, 2) == 0);
    }

    @Test
    public void aFullSquareOrASpeckGivesTheMonogram() {
        assertNull(TileArt.outline(icon(0xFF3366AA)));
        int[] speck = icon(0);
        speck[48 * N + 48] = 0xFF000000;
        assertNull(TileArt.outline(speck));
    }
}
