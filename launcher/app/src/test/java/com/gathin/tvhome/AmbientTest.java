package com.gathin.tvhome;

import com.gathin.sky.SkyLight;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** How the live sky's light maps onto Home's UI: dimmer at night, more shade on a bright picture. */
public class AmbientTest {

    private static Ambient.Look look(double sunAlt, float glow, float top, float middle, float bottom) {
        return Ambient.look(new SkyLight(sunAlt, 0xFFFF5428, glow, top, middle, bottom, Float.NaN, Float.NaN));
    }

    @Test
    public void noLiveSkyKeepsThePlainHome() {
        assertSame(Ambient.NEUTRAL, Ambient.look(null));
        float[] v = Ambient.NEUTRAL.v;
        assertEquals(0xB3, Math.round(v[Ambient.Look.SHADE_TOP] * 255));
        assertEquals(0x4D, Math.round(v[Ambient.Look.SHADE_MIDDLE] * 255));
        assertEquals(0xC0, Math.round(v[Ambient.Look.SHADE_BOTTOM] * 255));
        assertEquals(1, v[Ambient.Look.PANELS], 1e-6);
    }

    @Test
    public void nightDimsTilesAndTextAndLightensTheShade() {
        float[] v = look(-40, 0, 0.08f, 0.1f, 0.06f).v;
        assertEquals(0.73f, v[Ambient.Look.TILES], 1e-3);
        assertEquals(0.85f, v[Ambient.Look.SATURATION], 1e-3);
        assertEquals(0.85f, v[Ambient.Look.TEXT], 1e-3);
        assertTrue(v[Ambient.Look.SHADE_TOP] < Ambient.NEUTRAL.v[Ambient.Look.SHADE_TOP] - 0.2f);
        assertTrue(v[Ambient.Look.SHADE_BOTTOM] < Ambient.NEUTRAL.v[Ambient.Look.SHADE_BOTTOM] - 0.2f);
        assertEquals(0, v[Ambient.Look.SHADOW], 1e-6);
        assertEquals(0, v[Ambient.Look.PANELS], 1e-6);
    }

    @Test
    public void dayShadeKeepsTheSkyColour() {
        float[] v = look(30, 0, 0.4f, 0.4f, 0.4f).v;
        assertTrue(v[Ambient.Look.SHADE_TOP] <= 0.25f);
        assertTrue(v[Ambient.Look.SHADE_MIDDLE] <= 0.01f);
        assertTrue(v[Ambient.Look.SHADE_BOTTOM] <= 0.45f);
    }

    @Test
    public void brightDayGrowsTheShadeAndTheShadow() {
        Ambient.Look dark = look(40, 0, 0.3f, 0.3f, 0.3f);
        Ambient.Look bright = look(40, 0, 0.85f, 0.9f, 0.85f);
        assertEquals(1, bright.v[Ambient.Look.TILES], 1e-6);
        assertTrue(bright.v[Ambient.Look.SHADE_TOP] > dark.v[Ambient.Look.SHADE_TOP] + 0.15f);
        assertTrue(bright.v[Ambient.Look.SHADE_BOTTOM] > dark.v[Ambient.Look.SHADE_BOTTOM] + 0.1f);
        assertTrue(bright.v[Ambient.Look.SHADOW] > 0.9f);
        assertEquals(0, dark.v[Ambient.Look.SHADOW], 1e-6);
    }

    @Test
    public void twilightTintsTheGlass() {
        Ambient.Look dusk = look(-1, 1, 0.3f, 0.3f, 0.2f);
        assertEquals(0.35f, dusk.v[Ambient.Look.TINT], 1e-6);
        assertEquals(0xFFFF5428, dusk.tint);
        float[] m = Ambient.glassMatrix(dusk);
        assertTrue(m[4] > m[14]);   // the red offset beats the blue one
        assertEquals(0, look(30, 0, 0.5f, 0.5f, 0.5f).v[Ambient.Look.TINT], 1e-6);
    }

    @Test
    public void fadeRunsBetweenTwoLooks() {
        Ambient.Look night = look(-40, 0, 0.1f, 0.1f, 0.1f);
        Ambient.Look half = Ambient.NEUTRAL.toward(night, 0.5f);
        assertEquals((1 + night.v[Ambient.Look.TILES]) / 2, half.v[Ambient.Look.TILES], 1e-6);
        assertTrue(Ambient.NEUTRAL.toward(night, 1).near(night));
        assertTrue(!Ambient.NEUTRAL.near(night));
    }
}
