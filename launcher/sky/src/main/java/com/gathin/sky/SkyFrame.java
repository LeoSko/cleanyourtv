package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * The live sky's picture, composed once a minute on a worker thread (docs/live-sky.md, cost) and drawn
 * every frame through SkyMotion (Motion). A composition has three layers: the picture (the two pack
 * pictures of the blend, the twilight's colour grade on the land, the overcast dimming), the same picture
 * cut to the sky for the flow of its clouds, and the horizon glow, the sun, the moon and the planets on a
 * half-size layer. It also lists the minute's stars for the renderer's twinkle. The bodies and the stars
 * stay out of the picture: the camera and the flow move the picture, the sky (depth 0) stays put, and the
 * sky mask moved with the land hides them behind the hills.
 *
 * Memory on the projector: each layer twice (one on screen, one being composed), the sky-only one only
 * down to the horizon; at most one pack picture decoded at a time on top of them; the masks at the pack's
 * 960x540 and one ARGB copy of the sky mask for the mesh.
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
    /** Open sky far from land (SkyMask.open): only there the picture's clouds flow. */
    private final SkyMask open;
    /** The camera and the flow of the picture's clouds; main thread only. */
    final SkyMotion motion;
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
    /** Per composition, double-buffered: the picture, its sky only (rows 0 to the horizon), the bodies. */
    private final Bitmap[] pictures = new Bitmap[2];
    private final Bitmap[] skies = new Bitmap[2];
    private final Bitmap[] overlays = new Bitmap[2];
    private int back;
    /** The sky mask at the surface crop, drawn through the camera mesh. */
    private final Bitmap skyMesh;
    /** The lowest row the sky can reach once the camera moves the land: the sky layer stops there. */
    private final float skyBottom;
    private final RectF full;
    /** Worker side. */
    private final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Main side. */
    private final Paint screen = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint keepSky = SkyMask.mode(PorterDuff.Mode.DST_IN);

    private SkyFrame(SkyPack pack, int width, int height, float[] crop, SkyMask sky, SkyMask open, SkyMask fog,
                     SkyBodies bodies, double facing) {
        this.pack = pack;
        this.width = width;
        this.height = height;
        this.crop = crop;
        this.sky = sky;
        this.open = open;
        this.fog = fog;
        this.bodies = bodies;
        projection = SkyModel.projection(width, height, crop, pack.horizon, facing);
        full = new RectF(0, 0, width, height);
        // The fog map is the inverted depth: its least value is the nearest depth.
        motion = new SkyMotion(width, height, projection.horizonY,
                (x, y, rx, ry) -> 1 - fog.least(x, y, width, height, rx, ry));
        skyMesh = sky.surfaceCopy();
        skyBottom = skyBottom(sky, width, height);
    }

    /** The frame of {@code pack} for a surface; null when its masks do not decode. */
    static SkyFrame create(SkyPack pack, int width, int height, SkyBodies bodies, double facing) {
        float[] crop = SkyModel.crop(16 / 9f, width, height);
        SkyMask sky = SkyMask.load(pack.file(SkyPack.SKY), false, crop);
        SkyMask fog = SkyMask.load(pack.file(SkyPack.DEPTH), true, crop);
        SkyMask open = sky == null ? null : sky.flow(pack.file("day.jpg"));
        if (open == null || fog == null) {
            for (SkyMask mask : new SkyMask[]{sky, open, fog}) {
                if (mask != null) mask.recycle();
            }
            return null;
        }
        return new SkyFrame(pack, width, height, crop, sky, open, fog, bodies, facing);
    }

    /** The lowest sky row plus the camera's reach: near land shifts and zooms by up to 2 % of the width. */
    private static float skyBottom(SkyMask sky, int width, int height) {
        int step = Math.max(1, width / 240);
        for (int y = height - 1; y >= 0; y -= step) {
            for (int x = 0; x < width; x += step) {
                if (sky.at(x, y, width, height) > 0) return Math.min(height, y + step + 0.02f * width);
            }
        }
        return 0;
    }

    /**
     * Blocking, off the main thread. Composes the frame at {@code millis} into the buffers not on screen
     * and returns their index for {@link #draw}, or -1 when a picture does not decode. Fills {@code stars}
     * for the same minute.
     */
    int compose(long millis, double lat, double lon, SkyModel.Effects fx, SkyBodies.Stars stars) {
        double jd = Ephemeris.julianDay(millis);
        sun = Ephemeris.horizontal(Ephemeris.sun(jd), jd, lat, lon);
        glow = Twilight.at(sun.alt, fx);
        blend = SkyModel.blend(sun.alt, sun.az < 180);
        Bitmap frame = buffer(pictures, width, height);
        Canvas canvas = new Canvas(frame);
        if (!drawPicture(canvas, blend.from, 255)) return -1;
        if (blend.t > 0.01f && !drawPicture(canvas, blend.to, Math.round(blend.t * 255))) return -1;
        drawGrade(canvas);
        float dim = SkyModel.dim(fx, sun.alt);
        if (dim > 0) canvas.drawColor(Math.round(dim * 255) << 24);
        float sunX = projection.x(sun.az);
        float sunY = projection.y(sun.alt);
        boolean sunShows = sun.alt > -1 && !fx.overcast && sunX >= 0 && sunX < width && sunY >= 0
                && sky.at(sunX, sunY, width, height) > 0.5f;
        // The rays read the picture's clouds before the sun's glow whitens the sky round it.
        rays = SunRays.build(frame, this, fx, sunShows);
        Bitmap skyOnly = buffer(skies, width, motion.flowHeight);
        skyOnly.eraseColor(0);
        Canvas skyCanvas = new Canvas(skyOnly);
        skyCanvas.drawBitmap(frame, 0, 0, null);
        open.keep(skyCanvas, full);
        drawBodies(buffer(overlays, Math.max(1, width / 2), Math.max(1, height / 2)), jd, lat, lon, fx);
        bodies.stars(stars, projection, jd, lat, lon, sun.alt, fx, sky);
        light = SkyLight.measure(frame, sun.alt, glow, sunShows ? sunX : Float.NaN, sunShows ? sunY : Float.NaN);
        int composed = back;
        back = 1 - back;
        return composed;
    }

    /** The buffer of {@code set} being composed, made at {@code w} x {@code h} on first use. */
    private Bitmap buffer(Bitmap[] set, int w, int h) {
        if (set[back] == null) set[back] = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        return set[back];
    }

    /** The picture of composition {@code index}, for the drops on the glass. */
    Bitmap picture(int index) {
        return pictures[index];
    }

    /**
     * Main thread, every frame: the picture of composition {@code index} through the camera, its sky
     * flowing in two phases, and the bodies and {@code stars} over it, all cut by the moved sky mask.
     * {@code dir} is the way the wind carries the clouds, +1 or -1.
     */
    void draw(Canvas canvas, int index, SkyBodies.Stars stars, Paint starPaint, long uptime, float dir) {
        motion.update(uptime, dir);
        screen.setAlpha(255);
        canvas.drawBitmapMesh(pictures[index], motion.cols, motion.rows, motion.camera, 0, null, 0, screen);
        if (skyBottom <= 0) return;
        int saved = canvas.saveLayer(0, 0, width, skyBottom, null);
        // Phase A fills the sky, phase B goes over it at its weight: together w_A A + w_B B.
        canvas.drawBitmapMesh(skies[index], motion.cols, motion.rows, motion.flowA, 0, null, 0, screen);
        screen.setAlpha(Math.round(motion.weightB * 255));
        canvas.drawBitmapMesh(skies[index], motion.cols, motion.rows, motion.flowB, 0, null, 0, screen);
        screen.setAlpha(255);
        canvas.drawBitmap(overlays[index], null, full, screen);
        stars.draw(canvas, starPaint, uptime);
        keepSky(canvas);
        canvas.restoreToCount(saved);
    }

    /** Keeps what is under the sky, the mask moved with the land by the last {@link #draw} (DST_IN). */
    void keepSky(Canvas canvas) {
        canvas.drawBitmapMesh(skyMesh, motion.cols, motion.rows, motion.camera, 0, null, 0, keepSky);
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

    /** The bodies on the half-size {@code overlay}; each frame cuts them by the moved sky mask. */
    private void drawBodies(Bitmap overlay, double jd, double lat, double lon, SkyModel.Effects fx) {
        overlay.eraseColor(0);
        Canvas layer = new Canvas(overlay);
        layer.scale(overlay.getWidth() / (float) width, overlay.getHeight() / (float) height);
        drawGlow(layer);
        bodies.draw(layer, projection, jd, lat, lon, fx, rays == null ? 1 : rays.clearAtSun());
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
        open.recycle();
        fog.recycle();
        skyMesh.recycle();
        for (Bitmap[] set : new Bitmap[][]{pictures, skies, overlays}) {
            for (Bitmap b : set) {
                if (b != null) b.recycle();
            }
        }
    }
}
