package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The moving part of the live sky, drawn every frame over SkyFrame's static picture (docs/live-sky.md,
 * weather): drifting clouds cut by the sky mask, rain (RainLayer, with GlassDrops on the glass) or snow
 * flakes, fog weighted by the depth map, and the rare flash of a thunderstorm.
 *
 * Everything is a handful of primitives and three small bitmaps (the 512x256 cloud texture and the two
 * 960x540 masks), so a frame costs little even on the projector's weak GPU.
 */
final class WeatherLayer {
    private static final int MAX_PARTICLES = 350;
    private static final float ONE_PX_SCALE = 1920 / 180f;
    /** The cloud layer's opacity per unit of cover: more turns the blue gaps grey (FLEET-362). */
    private static final float CLOUD_OPACITY = 0.6f;
    private static final int TEXTURE_W = 512;
    private static final int TEXTURE_H = 256;

    private final Random random = new Random(7);
    private final RainLayer rain = new RainLayer();
    private final GlassDrops glass = new GlassDrops();
    private final float[] px = new float[MAX_PARTICLES];
    private final float[] py = new float[MAX_PARTICLES];
    private final float[] speed = new float[MAX_PARTICLES];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF dst = new RectF();
    private Bitmap cloudTexture;
    /** The texture's alpha, row by row, for {@link #cover}. */
    private byte[] cloudAlpha;
    private SkyModel.Effects fx = SkyModel.CALM;
    private int cloudColor;
    /**
     * Light on the clouds only: the underside lit near the sun's x in the twilight, and by day the clouds
     * thinned over the sun's disc with a bright rim around it.
     */
    private final List<Paint> cloudLights = new ArrayList<>();
    private long lastFrame;
    private float cloudOffset;
    private long nextFlash;
    private long flashStart = -1;


    /**
     * New weather or a new minute: particle counts, cloud and rain colour by daylight and the twilight
     * glow, and {@code picture}, the frame's composed scene, for the drops on the glass.
     */
    void set(SkyModel.Effects effects, SkyFrame frame, Bitmap picture) {
        boolean recount = effects.snowFlakes != fx.snowFlakes;
        fx = effects;
        float day = (float) Math.max(0, Math.min(1, (frame.sun.alt + 8) / 14));
        rain.set(effects.rainDrops, day);
        glass.set(picture, Math.min(1, effects.rainDrops / 650f));
        Twilight.Glow glow = frame.glow;
        cloudColor = Twilight.cloudColor(SkyModel.lerpColor(0xFF262C3A, 0xFFEEF0F4, day), glow, fx.clouds);
        lightClouds(frame, glow);
        if (recount) {
            for (int i = 0; i < MAX_PARTICLES; i++) respawn(i, frame, random.nextFloat() * frame.height);
        }
        if (fx.clouds > 0.05f && cloudTexture == null) {
            cloudTexture = clouds();
            cloudAlpha = new byte[TEXTURE_W * TEXTURE_H];
            cloudTexture.copyPixelsToBuffer(ByteBuffer.wrap(cloudAlpha));
        }
    }

    /** Draws one frame at {@code now} (uptime milliseconds). */
    void draw(Canvas canvas, SkyFrame frame, long now) {
        float dt = lastFrame == 0 ? 0 : Math.min(0.25f, (now - lastFrame) / 1000f);
        lastFrame = now;
        float u = frame.projection.scale / ONE_PX_SCALE;
        dst.set(0, 0, frame.width, frame.height);
        if (fx.fog > 0) {
            // A slow breath keeps a thick fog from looking like a printed overlay.
            float breath = 0.9f + 0.1f * (float) Math.sin(now / 7000.0);
            bitmapPaint.setColor(0xFFC8CDD2);
            bitmapPaint.setAlpha(Math.round(Math.min(1, fx.fog) * 210 * breath));
            frame.fog.draw(canvas, dst, bitmapPaint);
            bitmapPaint.setAlpha(255);
        }
        if (fx.clouds > 0.05f) drawClouds(canvas, frame, dt, u);
        float flash = fx.storm ? flash(now) : 0;
        if (fx.rainDrops > 0) {
            float slant = fx.windDx * frame.projection.scale / (1400 * u) + 0.05f;
            rain.draw(canvas, frame, now, u, slant, flash);
            glass.draw(canvas, frame.width, frame.height, now, dt, u);
        }
        if (fx.snowFlakes > 0) drawSnow(canvas, frame, dt, u, now);
        if (flash > 0) canvas.drawColor(Math.round(flash * 0.55f * 255) << 24 | 0x00F4F6FF);
    }

    /** The bottom of the cloud band: a little under the horizon. */
    private static float band(SkyFrame frame) {
        return Math.max(1, Math.min(frame.height, frame.projection.horizonY * 1.05f));
    }

    /**
     * The live clouds' opacity, 0 to 1, at each cell of a {@code w} x {@code h} grid over the frame, where
     * they are now in their drift; null without clouds. SunRays lets the sun's light through the gaps.
     */
    float[] cover(SkyFrame frame, int w, int h) {
        if (fx.clouds <= 0.05f || cloudAlpha == null) return null;
        float band = band(frame);
        float tile = frame.width * 0.8f;
        float opacity = fx.clouds * CLOUD_OPACITY;
        float[] out = new float[w * h];
        for (int y = 0; y < h; y++) {
            float sy = (y + 0.5f) * frame.height / h;
            if (sy >= band) break;
            int v = Math.min(TEXTURE_H - 1, (int) (sy / band * TEXTURE_H));
            for (int x = 0; x < w; x++) {
                float t = (((x + 0.5f) * frame.width / w - cloudOffset) % tile + tile) % tile;
                int u = Math.min(TEXTURE_W - 1, (int) (t / tile * TEXTURE_W));
                out[y * w + x] = (cloudAlpha[v * TEXTURE_W + u] & 0xFF) / 255f * opacity;
            }
        }
        return out;
    }

    /** The cloud texture tiled across the sky above the horizon, sliding with the wind. */
    private void drawClouds(Canvas canvas, SkyFrame frame, float dt, float u) {
        float band = band(frame);
        float tile = frame.width * 0.8f;
        // At least a slow drift: a dead-still cloud reads as part of the picture.
        float drift = fx.windDx == 0 ? 2 * u : fx.windDx * frame.projection.scale;
        cloudOffset = ((cloudOffset + drift * dt) % tile + tile) % tile;
        int saved = canvas.saveLayer(0, 0, frame.width, band, null);
        bitmapPaint.setColor(cloudColor);
        bitmapPaint.setAlpha(Math.round(fx.clouds * CLOUD_OPACITY * 255));
        for (float x = cloudOffset - tile; x < frame.width; x += tile) {
            dst.set(x, 0, x + tile, band);
            canvas.drawBitmap(cloudTexture, null, dst, bitmapPaint);
        }
        bitmapPaint.setAlpha(255);
        for (Paint light : cloudLights) canvas.drawRect(0, 0, frame.width, band, light);
        dst.set(0, 0, frame.width, frame.height);
        frame.sky.keep(canvas, dst);
        canvas.restoreToCount(saved);
    }

    /** The lights on the clouds for this minute: see {@link #cloudLights}. */
    private void lightClouds(SkyFrame frame, Twilight.Glow glow) {
        cloudLights.clear();
        float alpha = glow.strength * Twilight.cloudCatch(fx.clouds) * 0.6f;
        SkyModel.Projection p = frame.projection;
        float sunX = p.x(frame.sun.az);
        if (alpha > 0.01f) {
            cloudLights.add(light(sunX, p.horizonY, 70 * p.scale, glow.color, alpha, PorterDuff.Mode.SRC_ATOP));
        }
        if (frame.sun.alt > -1 && !fx.overcast) {
            float u = p.scale / ONE_PX_SCALE;
            float sunY = p.y(frame.sun.alt);
            cloudLights.add(light(sunX, sunY, 170 * u, 0xFFFFF6E0, 0.7f, PorterDuff.Mode.SRC_ATOP));
            cloudLights.add(light(sunX, sunY, 45 * u, 0xFF000000, 0.9f, PorterDuff.Mode.DST_OUT));
        }
    }

    /** A radial light of {@code color} fading out at {@code r}, put on the clouds with {@code mode}. */
    private static Paint light(float x, float y, float r, int color, float alpha, PorterDuff.Mode mode) {
        Paint paint = new Paint();
        paint.setShader(new RadialGradient(x, y, r, SkyModel.withAlpha(color, alpha), color & 0x00FFFFFF,
                Shader.TileMode.CLAMP));
        paint.setXfermode(new PorterDuffXfermode(mode));
        return paint;
    }

    private void drawSnow(Canvas canvas, SkyFrame frame, float dt, float u, long now) {
        paint.setColor(0xD0FFFFFF);
        float wind = fx.windDx * frame.projection.scale * 0.5f;
        int n = Math.min(fx.snowFlakes, MAX_PARTICLES);
        for (int i = 0; i < n; i++) {
            py[i] += speed[i] * 90 * u * dt;
            px[i] += (wind + (float) Math.sin(now / 900.0 + i) * 18 * u) * dt;
            if (py[i] > frame.height || px[i] < -10 || px[i] > frame.width + 10) respawn(i, frame, -5);
            canvas.drawCircle(px[i], py[i], (1.2f + speed[i]) * u, paint);
        }
    }

    /** A flash every 6 to 20 seconds, a bright stroke and a weaker flicker after it: its strength 0 to 1. */
    private float flash(long now) {
        if (nextFlash == 0) nextFlash = now + 6000 + random.nextInt(14000);
        if (now >= nextFlash) {
            flashStart = now;
            nextFlash = now + 6000 + random.nextInt(14000);
        }
        long age = now - flashStart;
        if (flashStart < 0 || age > 450) return 0;
        return age < 120 ? 1 - age / 120f : age > 200 ? 0.5f * (1 - (age - 200) / 250f) : 0;
    }

    private void respawn(int i, SkyFrame frame, float y) {
        px[i] = random.nextFloat() * frame.width * 1.2f - frame.width * 0.1f;
        py[i] = y;
        speed[i] = 0.7f + random.nextFloat() * 0.6f;
    }

    /** Soft blobs on a 512x256 alpha texture that wraps left to right, so the tiles join without a seam. */
    private Bitmap clouds() {
        Bitmap texture = Bitmap.createBitmap(TEXTURE_W, TEXTURE_H, Bitmap.Config.ALPHA_8);
        Canvas canvas = new Canvas(texture);
        Paint blob = new Paint(Paint.ANTI_ALIAS_FLAG);
        Random r = new Random(11);
        for (int i = 0; i < 46; i++) {
            float x = r.nextFloat() * 512;
            float y = 40 + r.nextFloat() * 170;
            float radius = 30 + r.nextFloat() * 70;
            int alpha = 60 + r.nextInt(90);
            for (float shift = -512; shift <= 512; shift += 512) {
                blob.setShader(new RadialGradient(x + shift, y, radius, alpha << 24, 0, Shader.TileMode.CLAMP));
                canvas.drawCircle(x + shift, y, radius, blob);
            }
        }
        return texture;
    }

    /** Frames should come this often, in milliseconds; 0 when nothing moves. */
    long frameDelay(boolean twinkle) {
        if (fx.animated()) return 40;
        return twinkle ? 250 : 0;
    }
}
