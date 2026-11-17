package com.gathin.sky;

/**
 * The rules of docs/live-sky.md as plain numbers: which pack pictures blend at a sun altitude, where an
 * azimuth and an altitude land on a surface of any size, how faint a body can be and still show, and what
 * the current weather turns into on screen.
 *
 * Pure maths on the JVM, no Android types, so the launcher and a live wallpaper share it and the tests
 * pin the contract's tables.
 */
public final class SkyModel {

    /** Two pack pictures and how far the blend has gone from the first to the second, 0 to 1. */
    static final class Blend {
        final String from;
        final String to;
        final float t;

        Blend(String from, String to, float t) {
            this.from = from;
            this.to = to;
            this.t = t;
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.ROOT, "%s->%s %.2f", from, to, t);
        }
    }

    /** Where the sky sits on one surface: the size, the horizon row and the compass direction of the view. */
    static final class Projection {
        final int width;
        final int height;
        /** Screen row of the horizon, pixels from the top. */
        final float horizonY;
        final double facing;
        /** Pixels per degree of azimuth: W/180 in landscape, H/180 in portrait. */
        final float scale;
        /** Pixels per degree of altitude: as {@code scale}, but no more than fits the zenith above the horizon. */
        final float lift;

        Projection(int width, int height, float horizonY, double facing) {
            this.width = width;
            this.height = height;
            this.horizonY = horizonY;
            this.facing = facing;
            this.scale = Math.max(width, height) / 180f;
            this.lift = Math.min(scale, horizonY / 90f);
        }

        float x(double azimuth) {
            return (float) (width / 2.0 + wrap180(azimuth - facing) * scale);
        }

        float y(double altitude) {
            return (float) (horizonY - altitude * lift);
        }

        /** The body is over the horizon and inside the surface, with {@code margin} pixels to spare. */
        boolean shows(Ephemeris.Horizontal body, float margin) {
            if (body.alt < 0) return false;
            float x = x(body.az);
            float y = y(body.alt);
            return x >= -margin && x <= width + margin && y >= -margin && y <= height + margin;
        }
    }

    /** The weather as the renderer draws it. */
    static final class Effects {
        /** Cloud layer opacity, 0 to 1. */
        final float clouds;
        /** Overcast: stars and bodies hidden, the picture dimmed. */
        final boolean overcast;
        final int rainDrops;
        final int snowFlakes;
        /** Fog strength on the far parts of the picture, 0 to 1. */
        final float fog;
        final boolean storm;
        /** Screen x speed of the wind in degrees of sky per second; positive moves right (west on a south view). */
        final float windDx;

        Effects(float clouds, boolean overcast, int rainDrops, int snowFlakes, float fog, boolean storm, float windDx) {
            this.clouds = clouds;
            this.overcast = overcast;
            this.rainDrops = rainDrops;
            this.snowFlakes = snowFlakes;
            this.fog = fog;
            this.storm = storm;
            this.windDx = windDx;
        }

        /** Something moves: the frame rate stays up. */
        boolean animated() {
            return clouds > 0.05f || rainDrops > 0 || snowFlakes > 0 || fog > 0 || storm;
        }
    }

    static final Effects CALM = new Effects(0, false, 0, 0, 0, false, 0);
    static final String DAY = "day";
    static final String BLUE = "blue";
    static final String NIGHT = "night";

    private SkyModel() {
    }

    /** The blend table: {@code sunAlt} in degrees, {@code morning} before solar noon (dawn, else dusk). */
    static Blend blend(double sunAlt, boolean morning) {
        String warm = morning ? "dawn" : "dusk";
        if (sunAlt > 10) return new Blend(DAY, DAY, 0);
        if (sunAlt > 0) return new Blend(DAY, warm, (float) ((10 - sunAlt) / 10));
        if (sunAlt > -6) return new Blend(warm, BLUE, (float) (-sunAlt / 6));
        if (sunAlt > -12) return new Blend(BLUE, NIGHT, (float) ((-6 - sunAlt) / 6));
        return new Blend(NIGHT, NIGHT, 0);
    }

    /** Full night darkens the picture by this share: a night photo is brighter than the eye's night. */
    static final float NIGHT_DIM = 0.7f;

    /**
     * The black veil over the picture, 0 to 1: an overcast sky dulls it, and the dark darkens it from sunset (0
     * degrees) to astronomical night (-18). The light outside falls fastest just after sunset, so the veil follows
     * the square root: at -4.5 degrees it is already half of the night's. The sun and the stars draw over it.
     */
    static float dim(Effects fx, double sunAlt) {
        float weather = fx.overcast ? 0.3f : 0;
        float night = NIGHT_DIM * (float) Math.sqrt(Math.max(0, Math.min(1, -sunAlt / 18)));
        return 1 - (1 - weather) * (1 - night);
    }

    /** The faintest magnitude that shows at a sun altitude: none in daylight, 4.5 at full night. */
    static double limitingMagnitude(double sunAlt) {
        if (sunAlt > -2) return -6;
        return Math.min(4.5, -4 + (-2 - sunAlt) * 0.85);
    }

    /**
     * The centre crop of a picture with aspect {@code imageAspect} (width / height) that fills a
     * {@code width} x {@code height} surface: {left, top, right, bottom} as fractions of the picture.
     * Portrait cuts the sides, a surface wider than the picture cuts the top and the bottom.
     */
    public static float[] crop(float imageAspect, int width, int height) {
        float surface = width / (float) height;
        if (surface < imageAspect) {
            float keep = surface / imageAspect;
            return new float[]{(1 - keep) / 2, 0, (1 + keep) / 2, 1};
        }
        float keep = imageAspect / surface;
        return new float[]{0, (1 - keep) / 2, 1, (1 + keep) / 2};
    }

    /** The projection of a pack with {@code horizon} (fraction of the picture height) on a cropped surface. */
    static Projection projection(int width, int height, float[] crop, float horizon, double facing) {
        float horizonY = (horizon - crop[1]) / (crop[3] - crop[1]) * height;
        return new Projection(width, height, horizonY, facing);
    }

    /** -180 to 180. */
    static double wrap180(double degrees) {
        double d = Ephemeris.norm(degrees + 180) - 180;
        return d == -180 ? 180 : d;
    }

    /** The weather mapping of docs/live-sky.md for a view toward {@code facing} degrees. */
    static Effects effects(OpenMeteo.Current w, double facing) {
        int code = w.code;
        boolean storm = code >= 95;
        boolean fog = code == 45 || code == 48 || w.visibility < 1000;
        float clouds = Math.max(0, Math.min(100, w.cloudCover)) / 100f;
        // The wind blows toward windFrom + 180; its part across the view moves the layer sideways.
        float windDx = (float) (w.windKmh / 3.6 * 0.15 * Ephemeris.sind(w.windFrom + 180 - facing));
        float fogStrength = fog ? (w.visibility < 1000 ? (float) Math.max(0.4, 1 - w.visibility / 1000.0) : 0.6f) : 0;
        return new Effects(clouds, clouds >= 0.9f || code == 3, rainDrops(code, w.precipitation),
                snowFlakes(code, w.snowfall), fogStrength, storm, windDx);
    }

    /** Streak count: the larger of the code's own strength and the measured rate (mm per hour). */
    static int rainDrops(int code, double mm) {
        int base;
        if (code >= 51 && code <= 57) base = 120 + (code - 51) * 30;
        else if (code >= 61 && code <= 67) base = code == 61 || code == 66 ? 220 : code == 63 ? 400 : 650;
        else if (code >= 80 && code <= 82) base = 260 + (code - 80) * 200;
        else if (code >= 95) base = 650;
        else return 0;
        return (int) Math.min(800, Math.max(base, mm * 120));
    }

    /** Flake count from the code and the measured snowfall (cm per hour). */
    static int snowFlakes(int code, double cm) {
        int base;
        if (code >= 71 && code <= 75) base = 80 + (code - 71) * 45;
        else if (code == 77) base = 60;
        else if (code == 85 || code == 86) base = code == 85 ? 120 : 240;
        else return 0;
        return (int) Math.min(350, Math.max(base, cm * 120));
    }

    /** Blends two ARGB colours channel by channel; {@code t} is 0 to 1. */
    public static int lerpColor(int from, int to, float t) {
        float f = Math.max(0f, Math.min(1f, t));
        int a = Math.round(((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * f);
        int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * f);
        int g = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * f);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * f);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** {@code color} with its alpha replaced by {@code alpha}, 0 to 1. */
    static int withAlpha(int color, float alpha) {
        int a = Math.round(Math.max(0, Math.min(1, alpha)) * 255);
        return (a << 24) | (color & 0x00FFFFFF);
    }
}
