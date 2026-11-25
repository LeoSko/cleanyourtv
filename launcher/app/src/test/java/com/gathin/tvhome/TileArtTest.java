package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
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
}
