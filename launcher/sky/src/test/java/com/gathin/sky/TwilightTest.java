package com.gathin.sky;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The twilight glow by sun altitude, the Belt of Venus, the weather's muting and the clouds catching it. */
public class TwilightTest {

    private static int r(int c) {
        return (c >> 16) & 0xFF;
    }

    private static int g(int c) {
        return (c >> 8) & 0xFF;
    }

    private static int b(int c) {
        return c & 0xFF;
    }

    private static SkyModel.Effects sky(float clouds, float fog) {
        return new SkyModel.Effects(clouds, clouds >= 0.9f, 0, 0, fog, false, 0);
    }

    @Test
    public void colourRunsFromGoldThroughRedAndPinkToViolet() {
        int gold = Twilight.color(4);
        assertTrue(r(gold) > g(gold) && g(gold) > b(gold) && g(gold) > 150);
        int red = Twilight.color(0);
        assertTrue(r(red) > 240 && g(red) < 130 && b(red) < 70);
        int pink = Twilight.color(-4);
        assertTrue(r(pink) > 200 && b(pink) > 100 && b(pink) > g(pink));
        int violet = Twilight.color(-10);
        assertTrue(b(violet) > r(violet) && b(violet) > g(violet));
    }

    @Test
    public void strengthPeaksAtTheHorizonAndFadesOut() {
        assertEquals(0, Twilight.strength(10), 1e-6);
        assertEquals(0.5f, Twilight.strength(6), 1e-6);
        assertEquals(1, Twilight.strength(0), 1e-6);
        assertEquals(1, Twilight.strength(-3), 1e-6);
        assertTrue(Twilight.strength(-8) > 0 && Twilight.strength(-8) < 1);
        assertEquals(0, Twilight.strength(-12), 1e-6);
        assertEquals(0, Twilight.strength(-30), 1e-6);
    }

    @Test
    public void beltOfVenusOnlyAfterSunset() {
        assertEquals(0, Twilight.belt(3), 1e-6);
        assertEquals(1, Twilight.belt(-2.5), 1e-6);
        assertEquals(0, Twilight.belt(-9), 1e-6);
    }

    @Test
    public void overcastMutesAndFogFlattens() {
        Twilight.Glow clear = Twilight.at(0, sky(0, 0));
        Twilight.Glow overcast = Twilight.at(0, sky(0.95f, 0));
        assertEquals(0.3f * clear.strength, overcast.strength, 1e-6);
        assertEquals(0, overcast.belt, 1e-6);
        assertTrue(Math.abs(r(overcast.color) - b(overcast.color)) < 60);
        Twilight.Glow fog = Twilight.at(0, sky(0, 1));
        assertTrue(fog.strength < clear.strength);
        assertTrue(Math.abs(r(fog.color) - b(fog.color)) < Math.abs(r(clear.color) - b(clear.color)));
        assertEquals(0, Twilight.at(20, sky(0, 0)).strength, 1e-6);
    }

    @Test
    public void partialCloudsCatchTheGlow() {
        assertEquals(0, Twilight.cloudCatch(0), 1e-6);
        assertEquals(1, Twilight.cloudCatch(0.45f), 1e-6);
        assertEquals(0, Twilight.cloudCatch(0.9f), 1e-6);
        Twilight.Glow glow = Twilight.at(0, sky(0.5f, 0));
        int white = 0xFFEEF0F4;
        assertEquals(white, Twilight.cloudColor(white, glow, 0));
        int lit = Twilight.cloudColor(white, glow, 0.5f);
        assertTrue(b(lit) < b(white) - 80);   // pulled toward the orange-red glow
        assertEquals(white, Twilight.cloudColor(white, Twilight.at(30, sky(0.5f, 0)), 0.5f));
    }

    @Test
    public void landGradeStaysLight() {
        assertEquals(Twilight.MAX_GRADE, Twilight.grade(Twilight.at(0, sky(0, 0))), 1e-6);
        assertEquals(0, Twilight.grade(Twilight.at(30, sky(0, 0))), 1e-6);
    }
}
