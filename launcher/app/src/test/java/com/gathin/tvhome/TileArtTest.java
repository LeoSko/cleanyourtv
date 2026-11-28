package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The drawn tiles' icons and colours (FLEET-501). */
public class TileArtTest {
    @Test
    public void mixMovesTowardTheSecondColour() {
        assertEquals(0xFF000000, TileArt.mix(0xFF000000, 0xFFFFFFFF, 0f));
        assertEquals(0xFF808080, TileArt.mix(0xFF000000, 0xFFFFFFFF, 0.5f));
        assertEquals(0xFFFFFFFF, TileArt.mix(0xFF000000, 0xFFFFFFFF, 1f));
    }

    @Test
    public void theTintMapsTheIconsLightOntoThePaletteAndKeepsAlpha() {
        int key = 0xFF8CC63F, deep = 0xFF102008;
        int[] px = {0xFF000000, 0xFF808080, 0xFFFFFFFF, 0x00FFFFFF, 0x80404040};
        int[] out = TileArt.tint(px, key, deep);
        assertEquals(deep, out[0]);
        assertEquals(0xFFFAFAFA, out[2]);
        assertEquals(0, out[3] >>> 24);
        assertEquals(0x80, out[4] >>> 24);
        int g = (out[1] >> 8) & 0xFF;
        assertTrue("mid grey lands between deep and white: " + Integer.toHexString(out[1]), g > 0x20 && g < 0xFA);
    }

    @Test
    public void aFlatOneColourLogoTakesTheKeyColour() {
        int key = 0xFF8CC63F, deep = 0xFF102008;
        int[] out = TileArt.tint(new int[]{0xFFFFFFFF, 0xFFFFFFFF, 0x00000000}, key, deep);
        assertEquals(key, out[0]);
        assertEquals(0, out[2] >>> 24);
    }

    /** A 20 px icon: a round blue plate on transparent corners with a white 6 px logo in the middle. */
    private static int[] roundPlate() {
        int side = 20;
        int[] px = new int[side * side];
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                float dx = x - 9.5f, dy = y - 9.5f;
                if (dx * dx + dy * dy < 100) px[y * side + x] = 0xFF2050C0;
                if (x >= 7 && x < 13 && y >= 7 && y < 13) px[y * side + x] = 0xFFFFFFFF;
            }
        }
        return px;
    }

    @Test
    public void thePlateGoesAndTheLogoStays() {
        int[] out = TileArt.clearPlate(roundPlate(), 20);
        assertEquals(0, out[10 * 20 + 3]);
        assertEquals(0xFFFFFFFF, out[10 * 20 + 10]);
        assertArrayEquals(new int[]{7, 7, 13, 13}, TileArt.box(out, 20));
    }

    @Test
    public void aLogoWithNoPlateIsKept() {
        int side = 20;
        int[] px = new int[side * side];
        for (int i = 0; i < px.length; i++) if (i % side >= 5 && i % side < 15) px[i] = 0xFFFFFFFF;
        assertArrayEquals(px, TileArt.clearPlate(px, side));
    }
}
