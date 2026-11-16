package com.gathin.sky;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * The sun, the moon, the planets and the stars at their real places for one instant (docs/live-sky.md,
 * sky bodies). The sun, the moon and the planets go into the minute's static frame, which SkyFrame masks
 * by the sky; the stars come back as a list the renderer twinkles every frame, each already weighted by
 * the sky mask under it, so the twinkle needs no mask pass.
 *
 * Sizes are in "1080p pixels" scaled by the projection, so a phone draws the same sky as the projector.
 */
final class SkyBodies {

    /** Stars visible this minute: position, radius, colour with alpha, twinkle phase. */
    static final class Stars {
        final float[] x;
        final float[] y;
        final float[] radius;
        final int[] color;
        final float[] phase;
        int count;

        Stars(int capacity) {
            x = new float[capacity];
            y = new float[capacity];
            radius = new float[capacity];
            color = new int[capacity];
            phase = new float[capacity];
        }

        /** A slow twinkle: each star breathes between 70 and 100 percent at its own pace. */
        void draw(Canvas canvas, Paint paint, long millis) {
            float t = millis / 1000f;
            for (int i = 0; i < count; i++) {
                float twinkle = 0.85f + 0.15f * (float) Math.sin(t * (1.3f + phase[i] * 0.4f) + phase[i] * 6.3f);
                int alpha = Math.round((color[i] >>> 24) * twinkle);
                paint.setColor((alpha << 24) | (color[i] & 0x00FFFFFF));
                canvas.drawCircle(x[i], y[i], radius[i], paint);
            }
        }
    }

    private static final double ONE_PX_SCALE = 1920 / 180.0;
    /** How much partial clouds dim the sun: it stays a bright disc, and WeatherLayer thins the clouds over it. */
    private static final float SUN_CLOUD_DIM = 0.3f;
    /** The sun's core, u: the real disc is 0.27 degrees (2.9 u); its glare makes it look a little larger. */
    private static final float SUN_CORE = 4;
    /** The bright haze round the core, u. */
    private static final float SUN_GLARE = 40;
    private static final int[] PLANET_COLORS = {0xFFFFF4E0, 0xFFFFFFF0, 0xFFFFC09A, 0xFFFFF0D8, 0xFFFFE8B8};

    private final StarCatalog catalog;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();

    SkyBodies(StarCatalog catalog) {
        this.catalog = catalog;
    }

    /**
     * Sun, moon and planets in surface coordinates; the caller masks them by the sky. sunClear is the open sky
     * over the sun in the picture (SunRays.clearAtSun).
     */
    void draw(Canvas canvas, SkyModel.Projection p, double jd, double lat, double lon, SkyModel.Effects fx,
              float sunClear) {
        if (fx.overcast) return;
        float through = 1 - fx.clouds * 0.7f;
        Ephemeris.Equatorial sunEq = Ephemeris.sun(jd);
        Ephemeris.Horizontal sun = Ephemeris.horizontal(sunEq, jd, lat, lon);
        float u = (float) (p.scale / ONE_PX_SCALE);
        if (sun.alt > -1) drawSun(canvas, p, sun, u, 1 - fx.clouds * SUN_CLOUD_DIM, sunClear);
        drawMoon(canvas, p, sunEq, sun.alt, jd, lat, lon, u, through);
        double limit = SkyModel.limitingMagnitude(sun.alt);
        Planets.Position[] planets = Planets.at(jd);
        for (int i = 0; i < planets.length; i++) {
            Ephemeris.Horizontal at = Ephemeris.horizontal(planets[i].place, jd, lat, lon);
            float alpha = visibility(limit, planets[i].magnitude) * through;
            if (alpha <= 0 || !p.shows(at, 0)) continue;
            paint.setShader(null);
            paint.setColor(SkyModel.withAlpha(PLANET_COLORS[i], alpha));
            canvas.drawCircle(p.x(at.az), p.y(at.alt), pointRadius(planets[i].magnitude) * u, paint);
        }
    }

    /** Behind a thick cloud (clear near 0) the core and the glare fade out; a soft brightening stays. */
    private void drawSun(Canvas canvas, SkyModel.Projection p, Ephemeris.Horizontal sun, float u, float through,
                         float clear) {
        float x = p.x(sun.az);
        float y = p.y(sun.alt);
        float glow = 160 * u;
        if (x < -glow || x > p.width + glow || y > p.height + glow) return;
        float seen = through * Math.max(0, Math.min(1, (clear - 0.3f) / 0.5f));
        float lit = through * (0.4f + 0.6f * seen);
        // Warmer and redder as it nears the horizon.
        int color = SkyModel.lerpColor(0xFFFF8A3C, 0xFFFFF2C8, (float) Math.max(0, Math.min(1, sun.alt / 12)));
        radial(canvas, x, y, glow, color, new float[]{0, 0.9f * lit, 0.2f, 0.35f * lit, 1, 0});
        if (seen <= 0) return;
        int white = SkyModel.lerpColor(color, 0xFFFFFFFF, 0.8f);
        radial(canvas, x, y, SUN_GLARE * u, white, new float[]{0, 0.85f * seen, 0.15f, 0.45f * seen, 1, 0});
        radial(canvas, x, y, SUN_CORE * 1.6f * u, white, new float[]{0, seen, 0.6f, seen, 1, 0});
        paint.setShader(null);
    }

    /** A disc of color fading out from x, y; stops holds pairs of position (0 to 1) and alpha. */
    private void radial(Canvas canvas, float x, float y, float r, int color, float[] stops) {
        int[] colors = new int[stops.length / 2];
        float[] positions = new float[stops.length / 2];
        for (int i = 0; i < colors.length; i++) {
            positions[i] = stops[2 * i];
            colors[i] = SkyModel.withAlpha(color, stops[2 * i + 1]);
        }
        paint.setShader(new RadialGradient(x, y, r, colors, positions, Shader.TileMode.CLAMP));
        canvas.drawCircle(x, y, r, paint);
    }

    private void drawMoon(Canvas canvas, SkyModel.Projection p, Ephemeris.Equatorial sunEq, double sunAlt,
                          double jd, double lat, double lon, float u, float through) {
        Ephemeris.Equatorial moonEq = Ephemeris.moon(jd);
        Ephemeris.Horizontal moon = Ephemeris.topocentric(Ephemeris.horizontal(moonEq, jd, lat, lon), moonEq);
        float r = 10 * u;
        if (!p.shows(moon, r)) return;
        // A pale disc in the daylight, full strength once the sun is down.
        float alpha = (sunAlt > 0 ? 0.55f : 1f) * through;
        float x = p.x(moon.az);
        float y = p.y(moon.alt);
        double lit = Ephemeris.illumination(moonEq, sunEq);
        paint.setShader(new RadialGradient(x, y, r * 5, SkyModel.withAlpha(0xFFDDE4F0, (float) (0.35 * lit * alpha)),
                0x00DDE4F0, Shader.TileMode.CLAMP));
        canvas.drawCircle(x, y, r * 5, paint);
        paint.setShader(null);
        paint.setColor(SkyModel.withAlpha(0xFF3A4050, 0.5f * alpha));   // earthshine on the dark side
        canvas.drawCircle(x, y, r, paint);
        canvas.save();
        canvas.translate(x, y);
        canvas.rotate((float) Math.toDegrees(Ephemeris.brightLimbOnScreen(moonEq, sunEq, jd, lat, lon)));
        paint.setColor(SkyModel.withAlpha(0xFFF4F1E6, alpha));
        canvas.drawPath(litPart(r, (float) lit), paint);
        canvas.restore();
    }

    /**
     * The lit part of a disc of radius {@code r} with the bright limb toward +x: the limb's half circle,
     * closed by the terminator, a half ellipse whose width runs from r (new) through 0 (half) to -r (full).
     */
    private Path litPart(float r, float lit) {
        float e = 1 - 2 * lit;
        path.reset();
        oval.set(-r, -r, r, r);
        path.arcTo(oval, -90, 180);
        float w = Math.max(0.01f, Math.abs(e) * r);
        oval.set(-w, -r, w, r);
        path.arcTo(oval, 90, e > 0 ? -180 : 180);
        path.close();
        return path;
    }

    /** The stars above the land this minute, into {@code out}. */
    void stars(Stars out, SkyModel.Projection p, double jd, double lat, double lon, double sunAlt,
               SkyModel.Effects fx, SkyMask sky) {
        out.count = 0;
        double limit = SkyModel.limitingMagnitude(sunAlt);
        if (sunAlt > -6 || fx.overcast) return;
        float through = 1 - fx.clouds * 0.85f;
        float u = (float) (p.scale / ONE_PX_SCALE);
        for (int i = 0; i < catalog.size() && out.count < out.x.length; i++) {
            float alpha = visibility(limit, catalog.magnitude[i]) * through;
            if (alpha <= 0) continue;
            Ephemeris.Horizontal at = Ephemeris.horizontal(
                    Ephemeris.precess(catalog.ra[i], catalog.dec[i], jd), jd, lat, lon);
            if (!p.shows(at, 0)) continue;
            float x = p.x(at.az);
            float y = p.y(at.alt);
            alpha *= sky.at(x, y, p.width, p.height);
            if (alpha < 0.05f) continue;
            int n = out.count++;
            out.x[n] = x;
            out.y[n] = y;
            out.radius[n] = pointRadius(catalog.magnitude[i]) * u * 0.8f;
            out.color[n] = SkyModel.withAlpha(StarCatalog.tint(catalog.colorIndex[i]), alpha);
            out.phase[n] = (i * 0.618034f) % 1f;
        }
    }

    /** 0 at the limiting magnitude, 1 a magnitude and a half brighter. */
    private static float visibility(double limit, double magnitude) {
        return (float) Math.max(0, Math.min(1, (limit - magnitude) / 1.5));
    }

    /** 1080p pixels: Sirius about 3, a magnitude 4 star under 1. */
    private static float pointRadius(double magnitude) {
        return (float) Math.max(0.7, 2.4 - 0.4 * magnitude);
    }
}
