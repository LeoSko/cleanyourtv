package com.gathin.sky;

/**
 * The moon's disc as ARGB pixels, the launcher's copy of moonDisc in web/sky/src/bodies.js (FLEET-370). Each
 * pixel is a point of the sphere: Lommel-Seeliger light at the moon's phase, times the albedo of the LRO near
 * side map (assets/moon.jpg, NASA SVS CGI Moon Kit, public domain) turned to the moon's north on screen. The
 * unlit part lets the sky through; earthshine lights it only when the caller asks. Plain Java for the JVM tests.
 */
final class MoonDisc {

    static final String ASSET = "moon.jpg";
    /** The albedo where no map loaded. */
    private static final float FLAT = 0.8f;
    /**
     * Moonlight adds to the sky's light, as in web/sky (FLEET-412): every pixel is this colour at an opacity of
     * the albedo times the sunlight gamma-encoded (1 / 2.2), so no part of the disc is darker than the sky
     * behind it and the unlit part is the sky itself (FLEET-635).
     */
    private static final int MOON_RGB = 244 << 16 | 241 << 8 | 230;

    private MoonDisc() {
    }

    /** Maria reflect about half the light of the highlands: map grey 0 to 255 gives albedo 0.5 to 1. */
    static float[] albedo(int[] argb) {
        float[] out = new float[argb.length];
        for (int i = 0; i < argb.length; i++) out[i] = 0.5f + 0.5f * ((argb[i] >> 16) & 0xFF) / 255f;
        return out;
    }

    /** The side of the square that {@link #pixels} fills for radius {@code r}. */
    static int size(float r) {
        return (int) Math.ceil(2 * r) + 2;
    }

    /**
     * The disc of radius {@code r}, lit fraction {@code lit}, bright limb and celestial north at those screen
     * angles (radians from +x, y down), earthshine 0 to 1 on the dark side; {@code albedo} is a square map
     * (null: flat).
     */
    static int[] pixels(float r, double lit, double limbAngle, double northAngle, double earthshine,
                        float[] albedo) {
        int size = size(r);
        int mapSize = albedo == null ? 0 : (int) Math.round(Math.sqrt(albedo.length));
        double c = size / 2.0;
        int[] out = new int[size * size];
        double cosI = 2 * lit - 1;
        double sinI = Math.sqrt(Math.max(0, 1 - cosI * cosI));
        double sx = Math.cos(limbAngle) * sinI;
        double sy = Math.sin(limbAngle) * sinI;
        // North and west on the sky, on screen: the map's up and right.
        double nx = Math.cos(northAngle);
        double ny = Math.sin(northAngle);
        double wx = -ny;
        double wy = nx;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double dx = (px + 0.5 - c) / r;
                double dy = (py + 0.5 - c) / r;
                double d = Math.hypot(dx, dy);
                double cover = Math.max(0, Math.min(1, (1 - d) * r + 0.5));
                if (cover <= 0) continue;
                double z = Math.sqrt(Math.max(0, 1 - d * d));
                double toSun = dx * sx + dy * sy + z * cosI;
                double light = toSun > 0 ? Math.min(1, 2 * toSun / (toSun + z + 1e-3)) : 0;
                double a = FLAT;
                if (mapSize > 0) {
                    double lon = Math.atan2(dx * wx + dy * wy, z);
                    double lat = Math.asin(Math.max(-1, Math.min(1, dx * nx + dy * ny)));
                    int u = Math.min(mapSize - 1, (int) Math.floor((lon / Math.PI + 0.5) * mapSize));
                    int v = Math.min(mapSize - 1, (int) Math.floor((0.5 - lat / Math.PI) * mapSize));
                    a = albedo[v * mapSize + u];
                }
                double glow = a * Math.max(Math.pow(light, 1 / 2.2), earthshine);
                out[py * size + px] = (int) Math.round(255 * cover * glow) << 24 | MOON_RGB;
            }
        }
        return out;
    }
}
