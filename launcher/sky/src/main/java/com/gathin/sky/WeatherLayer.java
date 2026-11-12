package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import java.util.Random;

/**
 * The moving part of the live sky, drawn every frame over SkyFrame's static picture (docs/live-sky.md,
 * weather): drifting clouds cut by the sky mask, falling rain streaks or snow flakes, fog weighted by the
 * depth map, and the rare flash of a thunderstorm.
 *
 * Everything is a handful of primitives and three small bitmaps (the 512x256 cloud texture and the two
 * 960x540 masks), so a frame costs little even on the projector's weak GPU.
 */
final class WeatherLayer {
    private static final int MAX_PARTICLES = 800;
    private static final float ONE_PX_SCALE = 1920 / 180f;

    private final Random random = new Random(7);
    private final float[] px = new float[MAX_PARTICLES];
    private final float[] py = new float[MAX_PARTICLES];
    private final float[] speed = new float[MAX_PARTICLES];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF dst = new RectF();
    private Bitmap cloudTexture;
    private SkyModel.Effects fx = SkyModel.CALM;
    private int cloudColor;
    /** The clouds' underside lit near the sun's x in the twilight; null when there is no glow to catch. */
    private Paint cloudGlow;
    private long lastFrame;
    private float cloudOffset;
    private long nextFlash;
    private long flashStart = -1;


    /** New weather or a new minute: particle counts, and cloud colour by daylight and the twilight glow. */
    void set(SkyModel.Effects effects, SkyFrame frame) {
        boolean recount = effects.rainDrops != fx.rainDrops || effects.snowFlakes != fx.snowFlakes;
        fx = effects;
        float day = (float) Math.max(0, Math.min(1, (frame.sun.alt + 8) / 14));
        Twilight.Glow glow = frame.glow;
        cloudColor = Twilight.cloudColor(SkyModel.lerpColor(0xFF262C3A, 0xFFEEF0F4, day), glow, fx.clouds);
        cloudGlow = underside(frame, glow, fx.clouds);
        if (recount) {
            for (int i = 0; i < MAX_PARTICLES; i++) respawn(i, frame, random.nextFloat() * frame.height);
        }
        if (fx.clouds > 0.05f && cloudTexture == null) cloudTexture = clouds();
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
        if (fx.rainDrops > 0) drawRain(canvas, frame, dt, u);
        if (fx.snowFlakes > 0) drawSnow(canvas, frame, dt, u, now);
        if (fx.storm) drawFlash(canvas, now);
    }

    /** The cloud texture tiled across the sky above the horizon, sliding with the wind. */
    private void drawClouds(Canvas canvas, SkyFrame frame, float dt, float u) {
        float band = Math.max(1, Math.min(frame.height, frame.projection.horizonY * 1.05f));
        float tile = frame.width * 0.8f;
        // At least a slow drift: a dead-still cloud reads as part of the picture.
        float drift = fx.windDx == 0 ? 2 * u : fx.windDx * frame.projection.scale;
        cloudOffset = ((cloudOffset + drift * dt) % tile + tile) % tile;
        int saved = canvas.saveLayer(0, 0, frame.width, band, null);
        bitmapPaint.setColor(cloudColor);
        bitmapPaint.setAlpha(Math.round(fx.clouds * 0.85f * 255));
        for (float x = cloudOffset - tile; x < frame.width; x += tile) {
            dst.set(x, 0, x + tile, band);
            canvas.drawBitmap(cloudTexture, null, dst, bitmapPaint);
        }
        bitmapPaint.setAlpha(255);
        if (cloudGlow != null) canvas.drawRect(0, 0, frame.width, band, cloudGlow);
        dst.set(0, 0, frame.width, frame.height);
        frame.sky.keep(canvas, dst);
        canvas.restoreToCount(saved);
    }

    /** A glow-coloured radial light on the clouds only (SRC_ATOP), centred on the sun's x at the horizon. */
    private static Paint underside(SkyFrame frame, Twilight.Glow glow, float clouds) {
        float alpha = glow.strength * Twilight.cloudCatch(clouds) * 0.6f;
        if (alpha <= 0.01f) return null;
        float x = frame.projection.x(frame.sun.az);
        Paint paint = new Paint();
        paint.setShader(new RadialGradient(x, frame.projection.horizonY, 70 * frame.projection.scale,
                SkyModel.withAlpha(glow.color, alpha), glow.color & 0x00FFFFFF, Shader.TileMode.CLAMP));
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
        return paint;
    }

    private void drawRain(Canvas canvas, SkyFrame frame, float dt, float u) {
        float slant = fx.windDx * frame.projection.scale / (1400 * u) + 0.05f;
        float length = 46 * u;
        paint.setColor(0x8CD2DCE8);
        int n = Math.min(fx.rainDrops, MAX_PARTICLES);
        for (int i = 0; i < n; i++) {
            float fall = speed[i] * 1400 * u * dt;
            py[i] += fall;
            px[i] += fall * slant;
            if (py[i] > frame.height || px[i] < -length || px[i] > frame.width + length) respawn(i, frame, -length);
            // Faster drops read as nearer: longer and thicker streaks give the rain some depth.
            float near = length * (0.6f + 0.5f * speed[i]);
            paint.setStrokeWidth((1.2f + speed[i]) * u);
            canvas.drawLine(px[i], py[i], px[i] - near * slant, py[i] - near, paint);
        }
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

    /** A flash every 6 to 20 seconds: a bright stroke and a weaker flicker after it. */
    private void drawFlash(Canvas canvas, long now) {
        if (nextFlash == 0) nextFlash = now + 6000 + random.nextInt(14000);
        if (now >= nextFlash) {
            flashStart = now;
            nextFlash = now + 6000 + random.nextInt(14000);
        }
        long age = now - flashStart;
        if (flashStart < 0 || age > 450) return;
        float strength = age < 120 ? 1 - age / 120f : age > 200 ? 0.5f * (1 - (age - 200) / 250f) : 0;
        if (strength > 0) canvas.drawColor(Math.round(strength * 0.55f * 255) << 24 | 0x00F4F6FF);
    }

    private void respawn(int i, SkyFrame frame, float y) {
        px[i] = random.nextFloat() * frame.width * 1.2f - frame.width * 0.1f;
        py[i] = y;
        speed[i] = 0.7f + random.nextFloat() * 0.6f;
    }

    /** Soft blobs on a 512x256 alpha texture that wraps left to right, so the tiles join without a seam. */
    private Bitmap clouds() {
        Bitmap texture = Bitmap.createBitmap(512, 256, Bitmap.Config.ALPHA_8);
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
