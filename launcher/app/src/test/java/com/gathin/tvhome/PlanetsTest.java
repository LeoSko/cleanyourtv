package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * The planets against JPL Horizons for 2026-11-12 18:00 UT: geocentric ICRF RA/Dec (the model is of the
 * date, 0.36 degree of precession away, inside the tolerance), the apparent magnitude, and Saturn's airless
 * azimuth and elevation at Greenwich (site 000).
 */
public class PlanetsTest {
    private static final double JD = EphemerisTest.jd("2026-11-12T18:00:00Z");
    // RA, Dec, magnitude per planet in Planets.NAMES order.
    private static final double[][] HORIZONS = {
            {213.12, -11.30, 0.57},
            {200.09, -10.58, -4.75},
            {146.87, 15.30, 0.76},
            {147.73, 13.81, -2.07},
            {8.62, 0.83, 0.52},
    };

    @Test
    public void positionsAndMagnitudesMatchHorizons() {
        Planets.Position[] planets = Planets.at(JD);
        for (int i = 0; i < planets.length; i++) {
            String name = planets[i].name;
            assertEquals(name + " RA", HORIZONS[i][0], planets[i].place.ra, 1.0);
            assertEquals(name + " Dec", HORIZONS[i][1], planets[i].place.dec, 1.0);
            // Saturn's rings, nearly edge-on in 2026, add up to a few tenths the formula leaves out.
            assertEquals(name + " magnitude", HORIZONS[i][2], planets[i].magnitude, 0.4);
        }
    }

    @Test
    public void saturnInTheGreenwichSky() {
        Ephemeris.Horizontal saturn = Ephemeris.horizontal(Planets.at(JD)[4].place, JD, 51.4778, -0.0015);
        assertEquals(25.94, saturn.alt, 1.0);
        assertEquals(125.47, saturn.az, 1.0);
    }
}
