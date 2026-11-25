package com.gathin.sky;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The tables of docs/live-sky.md: the blend by sun altitude, the screen projection and the weather mapping. */
public class SkyModelTest {

    private static void assertBlend(String from, String to, float t, SkyModel.Blend blend) {
        assertEquals(from, blend.from);
        assertEquals(to, blend.to);
        assertEquals(t, blend.t, 0.001f);
    }

    @Test
    public void blendFollowsTheSunAltitude() {
        assertBlend("day", "day", 0, SkyModel.blend(30, true));
        assertBlend("day", "dawn", 0.5f, SkyModel.blend(5, true));
        assertBlend("day", "dusk", 0.5f, SkyModel.blend(5, false));
        assertBlend("dusk", "blue", 0.5f, SkyModel.blend(-3, false));
        assertBlend("blue", "night", 0.5f, SkyModel.blend(-9, false));
        assertBlend("night", "night", 0, SkyModel.blend(-20, true));
    }

    @Test
    public void nightDarkensThePicture() {
        assertEquals(0, SkyModel.dim(SkyModel.CALM, 10), 1e-6);
        assertEquals(0, SkyModel.dim(SkyModel.CALM, 0), 1e-6);
        assertEquals(SkyModel.NIGHT_DIM / 2, SkyModel.dim(SkyModel.CALM, -4.5), 1e-6);
        assertEquals(SkyModel.NIGHT_DIM, SkyModel.dim(SkyModel.CALM, -18), 1e-6);
        assertEquals(SkyModel.NIGHT_DIM, SkyModel.dim(SkyModel.CALM, -40), 1e-6);
        SkyModel.Effects overcast = new SkyModel.Effects(1, true, 0, 0, 0, false, 0);
        assertEquals(0.3f, SkyModel.dim(overcast, 20), 1e-6);
        assertEquals(1 - 0.7f * (1 - SkyModel.NIGHT_DIM), SkyModel.dim(overcast, -30), 1e-6);
    }

    @Test
    public void southViewPutsEastLeftAndWestRight() {
        float[] crop = SkyModel.crop(16 / 9f, 1920, 1080);
        SkyModel.Projection p = SkyModel.projection(1920, 1080, crop, 0.6f, 180);
        assertEquals(0, p.x(90), 0.01);
        assertEquals(960, p.x(180), 0.01);
        assertEquals(1920, p.x(270), 0.01);
        assertEquals(648, p.y(0), 0.01);
        // Altitude fits 90 degrees between the horizon and the top: the zenith is the top row.
        assertEquals(648 - 10 * 648 / 90f, p.y(10), 0.01);
        assertEquals(0, p.y(90), 0.01);
        assertTrue(p.shows(new Ephemeris.Horizontal(20, 200), 0));
        assertFalse(p.shows(new Ephemeris.Horizontal(-1, 180), 0));
        assertFalse(p.shows(new Ephemeris.Horizontal(20, 10), 0));
    }

    @Test
    public void westViewWrapsAroundNorth() {
        SkyModel.Projection p = new SkyModel.Projection(1920, 1080, 540, 270);
        assertEquals(960, p.x(270), 0.01);
        assertEquals(1920, p.x(0), 0.01);
        assertEquals(1920, p.x(360), 0.01);
        assertEquals(0, p.x(180), 0.01);
    }

    @Test
    public void portraitCropsTheSidesAndScalesByHeight() {
        float[] crop = SkyModel.crop(16 / 9f, 1080, 2400);
        assertEquals(0, crop[1], 1e-6);
        assertEquals(1, crop[3], 1e-6);
        assertEquals(0.5f, (crop[0] + crop[2]) / 2, 1e-6);
        SkyModel.Projection p = SkyModel.projection(1080, 2400, crop, 0.5f, 90);
        assertEquals(1200, p.y(0), 0.01);
        assertEquals(1200 - 2400 / 180f, p.y(1), 0.01);
    }

    @Test
    public void highHorizonStillShowsTheWinterAndSummerNoonSun() {
        SkyModel.Projection p = SkyModel.projection(1920, 1080, SkyModel.crop(16 / 9f, 1920, 1080), 0.33f, 180);
        assertTrue(p.shows(new Ephemeris.Horizontal(32, 180), 0));
        assertTrue(p.shows(new Ephemeris.Horizontal(79, 180), 0));
    }

    @Test
    public void wideSurfaceCropsTopAndBottom() {
        float[] crop = SkyModel.crop(16 / 9f, 2560, 1080);
        assertEquals(0, crop[0], 1e-6);
        assertTrue(crop[1] > 0);
        // The horizon at the picture's middle stays at the surface's middle.
        assertEquals(540, SkyModel.projection(2560, 1080, crop, 0.5f, 180).y(0), 0.01);
    }

    @Test
    public void starsWaitForDarkness() {
        assertTrue(SkyModel.limitingMagnitude(5) < -5);
        assertTrue(SkyModel.limitingMagnitude(-3) > -4.7);   // Venus in the twilight
        assertEquals(4.5, SkyModel.limitingMagnitude(-12), 1e-9);
        assertEquals(4.5, SkyModel.limitingMagnitude(-40), 1e-9);
    }

    private static OpenMeteo.Current weather(int code, int clouds, double mm, double windFrom, double visibility) {
        return new OpenMeteo.Current(18, code, true, clouds, mm, 0, 20, windFrom, visibility);
    }

    @Test
    public void weatherMapping() {
        SkyModel.Effects clear = SkyModel.effects(weather(0, 0, 0, 0, 30000), 180);
        assertEquals(0, clear.clouds, 1e-6);
        assertEquals(0, clear.rainDrops);
        assertEquals(0, clear.snowFlakes);
        assertFalse(clear.storm);
        SkyModel.Effects rain = SkyModel.effects(weather(63, 100, 0, 90, 8000), 180);
        assertTrue(rain.rainDrops > 0);
        assertTrue(rain.overcast);
        assertFalse(rain.storm);
        // An east wind blows west: to the right on a south view, to the left on a north view.
        assertTrue(rain.windDx > 0);
        assertTrue(SkyModel.effects(weather(63, 100, 0, 90, 8000), 0).windDx < 0);
        assertTrue(SkyModel.effects(weather(95, 100, 4, 0, 8000), 180).storm);
        assertTrue(SkyModel.effects(weather(45, 20, 0, 0, 30000), 180).fog > 0);
        assertTrue(SkyModel.effects(weather(1, 20, 0, 0, 400), 180).fog > 0);
        assertTrue(SkyModel.effects(weather(73, 90, 0, 0, 5000), 180).snowFlakes > 0);
    }

    @Test
    public void thinHighCirrusIsNoOvercast() {
        // 2026-11-21: low 35, mid 0, high 100; the airports reported few low clouds.
        int seen = OpenMeteo.seenCover(35, 0, 100);
        assertEquals(51, seen);
        SkyModel.Effects veil = SkyModel.effects(weather(3, seen, 0, 0, 30000), 180);
        assertFalse(veil.overcast);
        assertEquals(100, OpenMeteo.seenCover(100, 0, 0));
        assertEquals(25, OpenMeteo.seenCover(0, 0, 100));
    }

    @Test
    public void precipitationRaisesTheDropCount() {
        assertTrue(SkyModel.rainDrops(61, 5) > SkyModel.rainDrops(61, 0));
        assertEquals(0, SkyModel.rainDrops(3, 2));
    }
}
