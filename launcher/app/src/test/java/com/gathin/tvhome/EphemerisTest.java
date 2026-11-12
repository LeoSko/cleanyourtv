package com.gathin.tvhome;

import org.junit.Test;

import java.time.Instant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The sun and the moon against published values: timeanddate.com's Limassol table for November 2026
 * (sunrise, sunset and their azimuths, solar noon altitude, the moon phase times) and JPL Horizons
 * (airless azimuth and elevation at Greenwich, site 000, 2026-11-12 18:00 UT).
 */
public class EphemerisTest {
    private static final double LAT = 34.7030;
    private static final double LON = 33.0502;
    private static final double GREENWICH_LAT = 51.4778;
    private static final double GREENWICH_LON = -0.0015;

    static double jd(String utc) {
        return Ephemeris.julianDay(Instant.parse(utc).toEpochMilli());
    }

    private static Ephemeris.Horizontal sunAt(String utc, double lat, double lon) {
        double jd = jd(utc);
        return Ephemeris.horizontal(Ephemeris.sun(jd), jd, lat, lon);
    }

    @Test
    public void sunriseAndSunsetInLimassol() {
        // 06:18 and 16:44 local (UTC+2); timeanddate counts the upper limb with refraction, -0.83 degree.
        Ephemeris.Horizontal rise = sunAt("2026-11-12T04:18:00Z", LAT, LON);
        assertEquals(-0.83, rise.alt, 0.6);
        assertEquals(111, rise.az, 1.0);
        Ephemeris.Horizontal set = sunAt("2026-11-12T14:44:00Z", LAT, LON);
        assertEquals(-0.83, set.alt, 0.6);
        assertEquals(249, set.az, 1.0);
    }

    @Test
    public void solarNoonAltitudeInLimassol() {
        Ephemeris.Horizontal noon = sunAt("2026-11-12T09:31:00Z", LAT, LON);
        assertEquals(37.6, noon.alt, 0.5);
        assertEquals(180, noon.az, 1.5);
    }

    @Test
    public void sunAndMoonMatchHorizons() {
        double jd = jd("2026-11-12T18:00:00Z");
        Ephemeris.Horizontal sun = Ephemeris.horizontal(Ephemeris.sun(jd), jd, GREENWICH_LAT, GREENWICH_LON);
        assertEquals(-16.30, sun.alt, 0.5);
        assertEquals(261.65, sun.az, 0.5);
        Ephemeris.Equatorial moon = Ephemeris.moon(jd);
        Ephemeris.Horizontal m = Ephemeris.topocentric(
                Ephemeris.horizontal(moon, jd, GREENWICH_LAT, GREENWICH_LON), moon);
        assertEquals(-2.76, m.alt, 1.0);
        assertEquals(225.26, m.az, 1.0);
        assertEquals(0.108, Ephemeris.illumination(moon, Ephemeris.sun(jd)), 0.02);
    }

    @Test
    public void fullAndNewMoonOfNovember2026() {
        double full = jd("2026-11-24T14:53:00Z");
        assertTrue(Ephemeris.illumination(Ephemeris.moon(full), Ephemeris.sun(full)) > 0.995);
        double fresh = jd("2026-11-09T07:02:00Z");
        assertTrue(Ephemeris.illumination(Ephemeris.moon(fresh), Ephemeris.sun(fresh)) < 0.01);
    }

    @Test
    public void brightLimbFacesTheSun() {
        // A three-day crescent in the south-west after sunset: the lit side points down and to the right.
        double jd = jd("2026-11-12T15:30:00Z");
        Ephemeris.Equatorial sunEq = Ephemeris.sun(jd);
        Ephemeris.Equatorial moonEq = Ephemeris.moon(jd);
        Ephemeris.Horizontal sun = Ephemeris.horizontal(sunEq, jd, LAT, LON);
        Ephemeris.Horizontal moon = Ephemeris.horizontal(moonEq, jd, LAT, LON);
        assertTrue(moon.alt > 0);
        double dx = (sun.az - moon.az) * Ephemeris.cosd(moon.alt);
        double dy = moon.alt - sun.alt;
        double toward = Math.atan2(dy, dx);
        double limb = Ephemeris.brightLimbOnScreen(moonEq, sunEq, jd, LAT, LON);
        double diff = Math.toDegrees(Math.abs(Math.atan2(Math.sin(limb - toward), Math.cos(limb - toward))));
        assertTrue("limb " + Math.toDegrees(limb) + " sun " + Math.toDegrees(toward), diff < 20);
    }

    @Test
    public void siderealTimeAtJ2000() {
        // Meeus example 12.a convention: GMST at 2000-01-01 12:00 UT is 280.46 degrees.
        assertEquals(280.46, Ephemeris.siderealTime(Ephemeris.J2000, 0), 0.01);
    }
}
