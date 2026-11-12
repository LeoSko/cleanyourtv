package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;

/**
 * The static part of the live sky, composed once a minute on a worker thread (docs/live-sky.md, cost):
 * the two pack pictures of the blend, the overcast dimming, and the sun, the moon and the planets masked
 * by the sky. It also lists the minute's stars for the renderer's twinkle.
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

    private final SkyBodies bodies;
    private final Bitmap[] buffers = new Bitmap[2];
    private int back;
    private final Bitmap overlay;
    private final RectF full;
    private final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint maskIn = new Paint(Paint.FILTER_BITMAP_FLAG);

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
        maskIn.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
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
        Ephemeris.Horizontal sun = Ephemeris.horizontal(Ephemeris.sun(jd), jd, lat, lon);
        SkyModel.Blend blend = SkyModel.blend(sun.alt, sun.az < 180);
        if (buffers[back] == null) buffers[back] = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Bitmap frame = buffers[back];
        Canvas canvas = new Canvas(frame);
        if (!drawPicture(canvas, blend.from, 255)) return null;
        if (blend.t > 0.01f && !drawPicture(canvas, blend.to, Math.round(blend.t * 255))) return null;
        float dim = fx.overcast ? 0.3f : fx.clouds * 0.15f;
        if (dim > 0) canvas.drawColor(Math.round(dim * 255) << 24);
        drawBodies(canvas, jd, lat, lon, fx);
        bodies.stars(stars, projection, jd, lat, lon, sun.alt, fx, sky);
        back = 1 - back;
        return frame;
    }

    /** One pack picture, centre-cropped to the surface; decoded, drawn and dropped at once. */
    private boolean drawPicture(Canvas canvas, String variant, int alpha) {
        Bitmap picture = DailyWallpaper.decode(pack.file(variant), width, height);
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
        bodies.draw(layer, projection, jd, lat, lon, fx);
        sky.draw(layer, full, maskIn);
        frame.drawBitmap(overlay, null, full, filter);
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
