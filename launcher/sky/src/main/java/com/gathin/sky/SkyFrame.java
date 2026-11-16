package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * The static part of the live sky, composed once a minute on a worker thread (docs/live-sky.md, cost):
 * the two pack pictures of the blend with the twilight's colour grade on the land, the overcast
 * dimming, and the horizon glow, the sun, the moon and the planets masked by the sky. It also lists the minute's stars for the renderer's twinkle.
 *
 * Memory stays small on the projector: two frame buffers (one on screen, one being composed), at most one
 * pack picture decoded at a time on top of them, the masks at the pack's 960x540, and a half-size layer
 * for the bodies.
 */
final class SkyFrame {
    final SkyPack pack;
    final int width;
    final int height;
    final float[] crop;
    final SkyModel.Projection projection;
    /** The sky mask: bodies, stars and clouds only show where it is white. */
    final SkyMask sky;
    /** The inverted depth map: the fog is densest far away. */
    final SkyMask fog;
    /** The sun and the twilight glow of the last composed minute; WeatherLayer colours the clouds by them. */
    Ephemeris.Horizontal sun;
    Twilight.Glow glow = Twilight.NONE;
    /** The pack pictures of the last composed minute. */
    SkyModel.Blend blend;
    /** The same minute as the interface sees it; SkyRenderer hands it to the host. */
    SkyLight light;
    /** The sun's shine of the same minute, null while the sun is down or under overcast. */
    SunRays rays;

    private final SkyBodies bodies;
    private final Bitmap[] buffers = new Bitmap[2];
    private int back;
    private final Bitmap overlay;
    private final RectF full;
    private final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private SkyFrame(SkyPack pack, int width, int height, float[] crop, SkyMask sky, SkyMask fog,
                     SkyBodies bodies, double facing) {
        this.pack = pack;
        this.width = width;
        this.height = height;
        this.crop = crop;
        this.sky = sky;
        this.fog = fog;
        this.bodies = bodies;
        projection = SkyModel.projection(width, height, crop, pack.horizon, facing);
        overlay = Bitmap.createBitmap(Math.max(1, width / 2), Math.max(1, height / 2), Bitmap.Config.ARGB_8888);
        full = new RectF(0, 0, width, height);
    }

    /** The frame of {@code pack} for a surface; null when its masks do not decode. */
    static SkyFrame create(SkyPack pack, int width, int height, SkyBodies bodies, double facing) {
        float[] crop = SkyModel.crop(16 / 9f, width, height);
        SkyMask sky = SkyMask.load(pack.file(SkyPack.SKY), false, crop);
        SkyMask fog = SkyMask.load(pack.file(SkyPack.DEPTH), true, crop);
        if (sky == null || fog == null) {
            if (sky != null) sky.recycle();
            if (fog != null) fog.recycle();
            return null;
        }
        return new SkyFrame(pack, width, height, crop, sky, fog, bodies, facing);
    }

    /**
     * Blocking, off the main thread. Composes the frame at {@code millis} into the buffer not on screen
     * and returns it, or null when a picture does not decode. Fills {@code stars} for the same minute.
     */
    Bitmap compose(long millis, double lat, double lon, SkyModel.Effects fx, SkyBodies.Stars stars) {
        double jd = Ephemeris.julianDay(millis);
        sun = Ephemeris.horizontal(Ephemeris.sun(jd), jd, lat, lon);
        glow = Twilight.at(sun.alt, fx);
        blend = SkyModel.blend(sun.alt, sun.az < 180);
        if (buffers[back] == null) buffers[back] = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Bitmap frame = buffers[back];
        Canvas canvas = new Canvas(frame);
        if (!drawPicture(canvas, blend.from, 255)) return null;
        if (blend.t > 0.01f && !drawPicture(canvas, blend.to, Math.round(blend.t * 255))) return null;
        drawGrade(canvas);
        float dim = SkyModel.dim(fx, sun.alt);
        if (dim > 0) canvas.drawColor(Math.round(dim * 255) << 24);
        float sunX = projection.x(sun.az);
        float sunY = projection.y(sun.alt);
        boolean sunShows = sun.alt > -1 && !fx.overcast && sunX >= 0 && sunX < width && sunY >= 0
                && sky.at(sunX, sunY, width, height) > 0.5f;
        // The rays read the picture's clouds before the sun's glow whitens the sky round it.
        rays = SunRays.build(frame, this, fx, sunShows);
        drawBodies(canvas, jd, lat, lon, fx);
        bodies.stars(stars, projection, jd, lat, lon, sun.alt, fx, sky);
        light = SkyLight.measure(frame, sun.alt, glow, sunShows ? sunX : Float.NaN, sunShows ? sunY : Float.NaN);
        back = 1 - back;
        return frame;
    }

    /** One pack picture, centre-cropped to the surface; decoded, drawn and dropped at once. */
    private boolean drawPicture(Canvas canvas, String variant, int alpha) {
        Bitmap picture = Bitmaps.decode(pack.file(variant), width, height);
        if (picture == null) return false;
        Rect src = new Rect(Math.round(crop[0] * picture.getWidth()), Math.round(crop[1] * picture.getHeight()),
                Math.round(crop[2] * picture.getWidth()), Math.round(crop[3] * picture.getHeight()));
        filter.setAlpha(alpha);
        canvas.drawBitmap(picture, src, full, filter);
        filter.setAlpha(255);
        picture.recycle();
        return true;
    }

    /** The bodies on the half-size layer, cut by the sky mask, then stretched over the frame. */
    private void drawBodies(Canvas frame, double jd, double lat, double lon, SkyModel.Effects fx) {
        overlay.eraseColor(0);
        Canvas layer = new Canvas(overlay);
        layer.scale(overlay.getWidth() / (float) width, overlay.getHeight() / (float) height);
        drawGlow(layer);
        bodies.draw(layer, projection, jd, lat, lon, fx, rays == null ? 1 : rays.clearAtSun());
        sky.keep(layer, full);
        frame.drawBitmap(overlay, null, full, filter);
    }

    /** The land takes a light tint of the glow: between two pack anchors the picture still moves each minute. */
    private void drawGrade(Canvas canvas) {
        float grade = Twilight.grade(glow);
        if (grade <= 0.005f) return;
        int saved = canvas.saveLayer(0, 0, width, height, null);
        canvas.drawColor(SkyModel.withAlpha(glow.color, grade));
        sky.remove(canvas, full);
        canvas.restoreToCount(saved);
    }

    /**
     * The horizon glow, an ellipse on the horizon row centred on the sun's x (also when that x is off the
     * surface), and after sunset or before sunrise the Belt of Venus over the earth's shadow on the far side.
     */
    private void drawGlow(Canvas layer) {
        if (glow.strength <= 0) return;
        float s = projection.scale;
        float y = projection.horizonY;
        float x = projection.x(sun.az);
        ellipse(layer, new RectF(x - 80 * s, y - 24 * s, x + 80 * s, y + 24 * s), glow.color, glow.strength * 0.85f);
        if (glow.belt <= 0) return;
        float far = projection.x(sun.az + 180);
        ellipse(layer, new RectF(far - 100 * s, y - 6 * s, far + 100 * s, y + 6 * s), Twilight.SHADOW, glow.belt * 0.5f);
        float belt = y - 9 * s;
        ellipse(layer, new RectF(far - 110 * s, belt - 8 * s, far + 110 * s, belt + 8 * s), Twilight.BELT,
                glow.belt * 0.4f);
    }

    /** A soft elliptical radial gradient filling {@code oval}: {@code alpha} at the centre, nothing at the rim. */
    private void ellipse(Canvas canvas, RectF oval, int color, float alpha) {
        float rx = oval.width() / 2;
        canvas.save();
        canvas.translate(oval.centerX(), oval.centerY());
        canvas.scale(1, oval.height() / oval.width());
        glowPaint.setShader(new RadialGradient(0, 0, rx, new int[]{SkyModel.withAlpha(color, alpha),
                SkyModel.withAlpha(color, alpha * 0.35f), color & 0x00FFFFFF}, new float[]{0, 0.45f, 1},
                Shader.TileMode.CLAMP));
        canvas.drawCircle(0, 0, rx, glowPaint);
        canvas.restore();
    }

    void recycle() {
        sky.recycle();
        fog.recycle();
        overlay.recycle();
        for (Bitmap b : buffers) {
            if (b != null) b.recycle();
        }
    }
}
