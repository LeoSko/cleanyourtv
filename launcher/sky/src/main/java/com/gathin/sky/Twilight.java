package com.gathin.sky;

/**
 * The colours of sunrise and sunset (FLEET-331): the horizon glow by the real sun altitude, the Belt of
 * Venus on the far side of the sky, how the weather mutes them, how partial clouds catch them, and the
 * light colour grade the land takes from them. The five pack pictures are fixed anchors; this layer
 * moves between them every minute.
 *
 * Pure maths on the JVM, like SkyModel: SkyFrame draws with the numbers, the tests pin them.
 */
final class Twilight {

    /** The glow at one instant: colour and strength (0 to 1) at the sun, and the anti-twilight band's strength. */
    static final class Glow {
        final int color;
        final float strength;
        final float belt;

        Glow(int color, float strength, float belt) {
            this.color = color;
            this.strength = strength;
            this.belt = belt;
        }
    }

    static final Glow NONE = new Glow(0xFFFFC560, 0, 0);
    /** Belt of Venus pink, over the earth's shadow. */
    static final int BELT = 0xFFE08CAA;
    static final int SHADOW = 0xFF283A6E;
    /** The most the glow tints the land. */
    static final float MAX_GRADE = 0.15f;

    // Sun altitude in degrees and the glow colour there: gold, orange-red, pink-magenta, violet-blue.
    private static final double[] ALTITUDES = {8, 6, 2, -2, -5, -8, -12};
    private static final int[] COLORS = {0xFFFFD27A, 0xFFFFC560, 0xFFFF8A3A, 0xFFFF5428, 0xFFE0508C, 0xFF8A5AB4,
            0xFF4A4A9E};
    private static final int OVERCAST = 0xFFA08470;
    private static final int FOG = 0xFFB4B0AC;

    private Twilight() {
    }

    /** The glow colour at {@code sunAlt} degrees, blended between the anchors. */
    static int color(double sunAlt) {
        if (sunAlt >= ALTITUDES[0]) return COLORS[0];
        for (int i = 1; i < ALTITUDES.length; i++) {
            if (sunAlt >= ALTITUDES[i]) {
                float t = (float) ((ALTITUDES[i - 1] - sunAlt) / (ALTITUDES[i - 1] - ALTITUDES[i]));
                return SkyModel.lerpColor(COLORS[i - 1], COLORS[i], t);
            }
        }
        return COLORS[COLORS.length - 1];
    }

    /** Glow strength: none from +8 up, full from +4 to -3, gone by -12. */
    static float strength(double sunAlt) {
        if (sunAlt >= 8 || sunAlt <= -12) return 0;
        if (sunAlt > 4) return (float) ((8 - sunAlt) / 4);
        if (sunAlt >= -3) return 1;
        return (float) ((sunAlt + 12) / 9);
    }

    /** The Belt of Venus: from sunset (0) to -8 degrees, strongest around -2.5. */
    static float belt(double sunAlt) {
        if (sunAlt >= 0.5 || sunAlt <= -8) return 0;
        if (sunAlt > -2.5) return (float) ((0.5 - sunAlt) / 3);
        return (float) ((sunAlt + 8) / 5.5);
    }

    /** The glow in this weather: overcast mutes it to a grey-orange third, fog flattens it toward grey. */
    static Glow at(double sunAlt, SkyModel.Effects fx) {
        float strength = strength(sunAlt);
        if (strength <= 0) return NONE;
        int color = color(sunAlt);
        float belt = belt(sunAlt);
        if (fx.clouds > 0.85f) {
            color = OVERCAST;
            strength *= 0.3f;
            belt = 0;
        }
        if (fx.fog > 0) {
            color = SkyModel.lerpColor(color, FOG, fx.fog * 0.6f);
            strength *= 1 - fx.fog * 0.5f;
            belt *= 1 - fx.fog;
        }
        return new Glow(color, strength, belt);
    }

    /** How much partial clouds catch the glow: full from 20 to 70 percent cover, none when clear or overcast. */
    static float cloudCatch(float clouds) {
        if (clouds <= 0.1f || clouds >= 0.85f) return 0;
        if (clouds < 0.2f) return (clouds - 0.1f) / 0.1f;
        if (clouds <= 0.7f) return 1;
        return (0.85f - clouds) / 0.15f;
    }

    /** The cloud layer's colour: {@code base} tinted toward the glow as far as the clouds catch it. */
    static int cloudColor(int base, Glow glow, float clouds) {
        return SkyModel.lerpColor(base, glow.color, glow.strength * cloudCatch(clouds) * 0.75f);
    }

    /** Opacity of the land's colour grade, 0 to MAX_GRADE. */
    static float grade(Glow glow) {
        return glow.strength * MAX_GRADE;
    }
}
