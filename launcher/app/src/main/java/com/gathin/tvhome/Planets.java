package com.gathin.tvhome;

/**
 * Mercury to Saturn for the live sky: JPL's "Approximate Positions of the Planets" (E. M. Standish),
 * table 1, Keplerian elements valid 1800 to 2050 and good to a few arcminutes for these five planets.
 * The magnitude is the Astronomical Almanac formula from Meeus ch. 41, without Saturn's rings.
 *
 * Pure maths on the JVM, like Ephemeris: the caller passes the Julian day.
 */
final class Planets {

    static final String[] NAMES = {"Mercury", "Venus", "Mars", "Jupiter", "Saturn"};

    /** One planet at one instant. */
    static final class Position {
        final String name;
        final Ephemeris.Equatorial place;
        final double magnitude;

        Position(String name, Ephemeris.Equatorial place, double magnitude) {
            this.name = name;
            this.place = place;
            this.magnitude = magnitude;
        }
    }

    // a (au), e, I, L, long. perihelion, long. node (degrees), then their rates per century. Row 2 is
    // the Earth-Moon barycentre, which stands in for the observer.
    private static final double[][] ELEMENTS = {
            {0.38709927, 0.20563593, 7.00497902, 252.25032350, 77.45779628, 48.33076593,
                    0.00000037, 0.00001906, -0.00594749, 149472.67411175, 0.16047689, -0.12534081},
            {0.72333566, 0.00677672, 3.39467605, 181.97909950, 131.60246718, 76.67984255,
                    0.00000390, -0.00004107, -0.00078890, 58517.81538729, 0.00268329, -0.27769418},
            {1.00000261, 0.01671123, -0.00001531, 100.46457166, 102.93768193, 0.0,
                    0.00000562, -0.00004392, -0.01294668, 35999.37244981, 0.32327364, 0.0},
            {1.52371034, 0.09339410, 1.84969142, -4.55343205, -23.94362959, 49.55953891,
                    0.00001847, 0.00007882, -0.00813131, 19140.30268499, 0.44441088, -0.29257343},
            {5.20288700, 0.04838624, 1.30439695, 34.39644051, 14.72847983, 100.47390909,
                    -0.00011607, -0.00013253, -0.00183714, 3034.74612775, 0.21252668, 0.20469106},
            {9.53667594, 0.05386179, 2.48599187, 49.95424423, 92.59887831, 113.66242448,
                    -0.00125060, -0.00050991, 0.00193609, 1222.49362201, -0.41897216, -0.28867794},
    };
    private static final int EARTH = 2;
    /** Rows of ELEMENTS in NAMES order. */
    private static final int[] ROWS = {0, 1, 3, 4, 5};
    // Magnitude at 1 au from the sun and the earth, then the phase-angle terms i, i^2, i^3 (Meeus 41).
    private static final double[][] MAGNITUDE = {
            {-0.42, 0.0380, -0.000273, 0.000002},
            {-4.40, 0.0009, 0.000239, -0.00000065},
            {-1.52, 0.016, 0, 0},
            {-9.40, 0.005, 0, 0},
            {-8.88, 0.044, 0, 0},
    };
    private static final double AU_KM = 149_597_870.7;
    /** General precession in longitude, degrees per century: J2000 elements to the equinox of the date. */
    private static final double PRECESSION = 1.396971;

    private Planets() {
    }

    /** All five planets, in NAMES order. */
    static Position[] at(double jd) {
        double t = Ephemeris.centuries(jd);
        double[] earth = heliocentric(ELEMENTS[EARTH], t);
        Position[] out = new Position[NAMES.length];
        for (int i = 0; i < NAMES.length; i++) out[i] = position(i, heliocentric(ELEMENTS[ROWS[i]], t), earth, jd);
        return out;
    }

    private static Position position(int index, double[] planet, double[] earth, double jd) {
        double x = planet[0] - earth[0];
        double y = planet[1] - earth[1];
        double z = planet[2] - earth[2];
        double delta = Math.sqrt(x * x + y * y + z * z);
        double lambda = Math.toDegrees(Math.atan2(y, x)) + PRECESSION * Ephemeris.centuries(jd);
        double beta = Math.toDegrees(Math.asin(z / delta));
        double r = length(planet);
        double sunEarth = length(earth);
        double phase = Math.toDegrees(Math.acos((r * r + delta * delta - sunEarth * sunEarth) / (2 * r * delta)));
        double[] m = MAGNITUDE[index];
        double magnitude = m[0] + 5 * Math.log10(r * delta) + m[1] * phase + m[2] * phase * phase
                + m[3] * phase * phase * phase;
        return new Position(NAMES[index], Ephemeris.fromEcliptic(lambda, beta, delta * AU_KM, jd), magnitude);
    }

    /** Heliocentric ecliptic x, y, z (au, J2000) from one row of elements at {@code t} centuries. */
    private static double[] heliocentric(double[] el, double t) {
        double a = el[0] + el[6] * t;
        double e = el[1] + el[7] * t;
        double inc = Math.toRadians(el[2] + el[8] * t);
        double longitude = el[3] + el[9] * t;
        double perihelion = el[4] + el[10] * t;
        double node = el[5] + el[11] * t;
        double anomaly = eccentricAnomaly(Ephemeris.norm(longitude - perihelion + 180) - 180, e);
        double xp = a * (Math.cos(anomaly) - e);
        double yp = a * Math.sqrt(1 - e * e) * Math.sin(anomaly);
        double w = Math.toRadians(perihelion - node);
        double o = Math.toRadians(node);
        double cw = Math.cos(w), sw = Math.sin(w), co = Math.cos(o), so = Math.sin(o), ci = Math.cos(inc);
        return new double[]{
                (cw * co - sw * so * ci) * xp + (-sw * co - cw * so * ci) * yp,
                (cw * so + sw * co * ci) * xp + (-sw * so + cw * co * ci) * yp,
                sw * Math.sin(inc) * xp + cw * Math.sin(inc) * yp};
    }

    /** Kepler's equation by Newton's method, radians out; a handful of steps for e under 0.21. */
    private static double eccentricAnomaly(double meanDegrees, double e) {
        double m = Math.toRadians(meanDegrees);
        double anomaly = m + e * Math.sin(m);
        for (int i = 0; i < 8; i++) anomaly -= (anomaly - e * Math.sin(anomaly) - m) / (1 - e * Math.cos(anomaly));
        return anomaly;
    }

    private static double length(double[] v) {
        return Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
    }
}
