package com.gathin.sky;

/**
 * Where the sun and the moon stand in the sky (docs/live-sky.md, sky bodies): the low-precision formulas
 * of the Astronomical Almanac (Meeus, Astronomical Algorithms ch. 25 and 47 in their truncated form),
 * good to about 0.3 degree, which is less than one moon diameter on the screen.
 *
 * Pure maths on the JVM, no Android types and no clock: the caller passes the Julian day. Angles are in
 * degrees. Positions are geocentric and of the date, except where a method says otherwise. Planets.java
 * adds the planets with the same {@link Equatorial} and {@link Horizontal} types.
 */
final class Ephemeris {

    /** Right ascension and declination, degrees; distance in km (0 when not needed). */
    static final class Equatorial {
        final double ra;
        final double dec;
        final double km;

        Equatorial(double ra, double dec, double km) {
            this.ra = ra;
            this.dec = dec;
            this.km = km;
        }
    }

    /** Altitude over the horizon and azimuth from north through east, degrees. */
    static final class Horizontal {
        final double alt;
        final double az;

        Horizontal(double alt, double az) {
            this.alt = alt;
            this.az = az;
        }
    }

    static final double J2000 = 2451545.0;
    private static final double AU_KM = 149_597_870.7;
    private static final double EARTH_RADIUS_KM = 6378.14;

    private Ephemeris() {
    }

    /** Julian day of a Unix time in milliseconds (UT; the minute of delta T does not show on screen). */
    static double julianDay(long epochMillis) {
        return epochMillis / 86_400_000.0 + 2440587.5;
    }

    /** Julian centuries since J2000. */
    static double centuries(double jd) {
        return (jd - J2000) / 36525.0;
    }

    /** Mean obliquity of the ecliptic. */
    static double obliquity(double jd) {
        return 23.439291 - 0.0130042 * centuries(jd);
    }

    /** Local mean sidereal time, degrees 0 to 360, at east longitude {@code lon}. */
    static double siderealTime(double jd, double lon) {
        double t = centuries(jd);
        double gmst = 280.46061837 + 360.98564736629 * (jd - J2000) + 0.000387933 * t * t - t * t * t / 38710000.0;
        return norm(gmst + lon);
    }

    /** The sun, with its distance. */
    static Equatorial sun(double jd) {
        double n = jd - J2000;
        double g = Math.toRadians(357.528 + 0.9856003 * n);
        double lambda = 280.460 + 0.9856474 * n + 1.915 * Math.sin(g) + 0.020 * Math.sin(2 * g);
        double au = 1.00014 - 0.01671 * Math.cos(g) - 0.00014 * Math.cos(2 * g);
        return fromEcliptic(lambda, 0, au * AU_KM, jd);
    }

    /** The moon (geocentric: {@link #topocentric} lowers it by the parallax), with its distance. */
    static Equatorial moon(double jd) {
        double t = centuries(jd);
        double lambda = 218.32 + 481267.881 * t
                + 6.29 * sind(135.0 + 477198.87 * t) - 1.27 * sind(259.3 - 413335.36 * t)
                + 0.66 * sind(235.7 + 890534.22 * t) + 0.21 * sind(269.9 + 954397.74 * t)
                - 0.19 * sind(357.5 + 35999.05 * t) - 0.11 * sind(186.5 + 966404.03 * t);
        double beta = 5.13 * sind(93.3 + 483202.02 * t) + 0.28 * sind(228.2 + 960400.89 * t)
                - 0.28 * sind(318.3 + 6003.15 * t) - 0.17 * sind(217.6 - 407332.21 * t);
        double parallax = 0.9508 + 0.0518 * cosd(135.0 + 477198.87 * t) + 0.0095 * cosd(259.3 - 413335.36 * t)
                + 0.0078 * cosd(235.7 + 890534.22 * t) + 0.0028 * cosd(269.9 + 954397.74 * t);
        return fromEcliptic(lambda, beta, EARTH_RADIUS_KM / sind(parallax), jd);
    }

    /** Ecliptic longitude and latitude of the date to RA/Dec. */
    static Equatorial fromEcliptic(double lambda, double beta, double km, double jd) {
        double e = obliquity(jd);
        double ra = Math.toDegrees(Math.atan2(sind(lambda) * cosd(e) - tand(beta) * sind(e), cosd(lambda)));
        double dec = Math.toDegrees(Math.asin(sind(beta) * cosd(e) + cosd(beta) * sind(e) * sind(lambda)));
        return new Equatorial(norm(ra), dec, km);
    }

    /** RA/Dec to the sky of an observer at {@code lat}, {@code lon} (east positive). */
    static Horizontal horizontal(Equatorial body, double jd, double lat, double lon) {
        double hourAngle = siderealTime(jd, lon) - body.ra;
        double sinAlt = sind(lat) * sind(body.dec) + cosd(lat) * cosd(body.dec) * cosd(hourAngle);
        double alt = Math.toDegrees(Math.asin(sinAlt));
        double az = Math.toDegrees(Math.atan2(-cosd(body.dec) * sind(hourAngle),
                sind(body.dec) * cosd(lat) - cosd(body.dec) * sind(lat) * cosd(hourAngle)));
        return new Horizontal(alt, norm(az));
    }

    /** The moon as seen from the ground: lower than from the earth centre by up to one degree. */
    static Horizontal topocentric(Horizontal geocentric, Equatorial moon) {
        double parallax = Math.toDegrees(Math.asin(EARTH_RADIUS_KM / moon.km));
        return new Horizontal(geocentric.alt - parallax * cosd(geocentric.alt), geocentric.az);
    }

    /** Lit fraction of the moon's disc, 0 (new) to 1 (full); Meeus ch. 48. */
    static double illumination(Equatorial moon, Equatorial sun) {
        double elongation = Math.acos(clamp(sind(sun.dec) * sind(moon.dec)
                + cosd(sun.dec) * cosd(moon.dec) * cosd(sun.ra - moon.ra)));
        double phase = Math.atan2(sun.km * Math.sin(elongation), moon.km - sun.km * Math.cos(elongation));
        return (1 + Math.cos(phase)) / 2;
    }

    /**
     * Where the moon's bright limb points on the screen, in radians from the +x axis with y down (the
     * view looks south, east on the left). Meeus' position angle of the limb, turned by the parallactic
     * angle from the celestial north to the zenith.
     */
    static double brightLimbOnScreen(Equatorial moon, Equatorial sun, double jd, double lat, double lon) {
        double limb = Math.atan2(cosd(sun.dec) * sind(sun.ra - moon.ra),
                sind(sun.dec) * cosd(moon.dec) - cosd(sun.dec) * sind(moon.dec) * cosd(sun.ra - moon.ra));
        return moonOnScreen(limb, moon, jd, lat, lon);
    }

    /**
     * Where a position angle on the moon's disc (radians from the celestial north through east) points on the
     * screen, in radians from the +x axis with y down: turned by the parallactic angle to the zenith.
     */
    static double moonOnScreen(double positionAngle, Equatorial moon, double jd, double lat, double lon) {
        double hourAngle = Math.toRadians(siderealTime(jd, lon) - moon.ra);
        double parallactic = Math.atan2(Math.sin(hourAngle),
                tand(lat) * cosd(moon.dec) - sind(moon.dec) * Math.cos(hourAngle));
        // Counter-clockwise from the zenith toward the east, which is the screen's left.
        double fromZenith = positionAngle - parallactic;
        return Math.atan2(-Math.cos(fromZenith), -Math.sin(fromZenith));
    }

    /**
     * A J2000 position (the star catalog, the planet elements) moved to the equinox of the date: about
     * 0.36 degree in 2026. The first-order formula, fine away from the celestial poles, which a view to
     * the south never shows.
     */
    static Equatorial precess(double ra, double dec, double jd) {
        double years = (jd - J2000) / 365.25;
        double dra = (3.075 + 1.336 * sind(ra) * tand(dec)) * 15.0 / 3600.0 * years;
        double ddec = 20.04 / 3600.0 * cosd(ra) * years;
        return new Equatorial(norm(ra + dra), dec + ddec, 0);
    }

    static double norm(double degrees) {
        double d = degrees % 360.0;
        return d < 0 ? d + 360.0 : d;
    }

    static double sind(double degrees) {
        return Math.sin(Math.toRadians(degrees));
    }

    static double cosd(double degrees) {
        return Math.cos(Math.toRadians(degrees));
    }

    private static double tand(double degrees) {
        return Math.tan(Math.toRadians(degrees));
    }

    private static double clamp(double cos) {
        return Math.max(-1.0, Math.min(1.0, cos));
    }
}
