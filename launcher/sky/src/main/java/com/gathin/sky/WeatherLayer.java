package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The weather of the live sky, drawn every frame over SkyFrame's picture (docs/live-sky.md, weather): two
 * layers of drifting clouds cut by the sky mask that the camera moves, rain (RainLayer, with GlassDrops on the glass) or snow
 * flakes, fog weighted by the depth map, and the rare flash of a thunderstorm.
 *
 * Everything is a handful of primitives and three small bitmaps (the 512x256 cloud texture and the two
 * 960x540 masks), so a frame costs little even on the projector's weak GPU.
 */
final class WeatherLayer {
    private static final int MAX_PARTICLES = 350;
    private static final float ONE_PX_SCALE = 1920 / 180f;
    /** The cloud layers' opacity per unit of cover: more turns the blue gaps grey (FLEET-362). */
    private static final float CLOUD_OPACITY = 0.6f * 0.55f;
    private static final int TEXTURE_W = 512;
    private static final int TEXTURE_H = 256;

    /** One layer of the cloud texture (docs/live-sky.md, weather clouds): its rows, tile and speed. */
    private static final class Clouds {
        /** Its top and bottom row and its tile width, as shares of the horizon row and of the width. */
        final float top;
        final float bottom;
        final float tile;
        /** Its share of the wind drift. */
        final float speed;
        /** Where its tiles are in their drift, 0 to the tile width in pixels. */
        float offset;

        Clouds(float top, float bottom, float tile, float speed) {
            this.top = top;
            this.bottom = bottom;
            this.tile = tile;
            this.speed = speed;
        }
    }

    private final Random random = new Random(7);
    /** The daylight of the minute, 0 at night to 1 by day. */
    private float day;
    private final RainLayer rain = new RainLayer();
    private final GlassDrops glass = new GlassDrops();
    private final float[] px = new float[MAX_PARTICLES];
    private final float[] py = new float[MAX_PARTICLES];
    private final float[] speed = new float[MAX_PARTICLES];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF dst = new RectF();
    private Bitmap cloudTexture;
    /** The texture repeated across the width, one pattern per layer rather than copies side by side. */
    private BitmapShader cloudShader;
    private final Matrix cloudMatrix = new Matrix();
    private final float[] cloudTransform = new float[4];
    /** The texture's alpha, row by row, for {@link #cover}. */
    private byte[] cloudAlpha;
    private SkyModel.Effects fx = SkyModel.CALM;
    /**
     * The clouds' colour of the minute over the texture's alpha. A colour filter, not the paint colour: before
     * Android 9 the hardware renderer is not Skia, and its rule for an alpha-only bitmap shader is not documented.
     */
    private PorterDuffColorFilter cloudTint;
    /**
     * Light on the clouds only: the underside lit near the sun's x in the twilight, and by day the clouds
     * thinned over the sun's disc with a bright rim around it.
     */
    private final List<Paint> cloudLights = new ArrayList<>();
    /** Far and low, slow; near and high, fast: the two move apart, so the sky has depth. */
    private final Clouds[] layers = {new Clouds(0.35f, 1.05f, 0.45f, 0.45f), new Clouds(0, 0.8f, 1.1f, 1.5f)};
    private long lastFrame;
    private long nextFlash;
    private long flashStart = -1;


    /**
     * New weather or a new minute: particle counts, cloud and rain colour by daylight and the twilight
     * glow, and {@code picture}, the frame's composed scene, for the drops on the glass.
     */
    void set(SkyModel.Effects effects, SkyFrame frame, Bitmap picture) {
        boolean recount = effects.snowFlakes != fx.snowFlakes;
        fx = effects;
        day = (float) Math.max(0, Math.min(1, (frame.sun.alt + 8) / 14));
        rain.set(effects.rainDrops, day);
        glass.set(picture, Math.min(1, effects.rainDrops / 650f));
        Twilight.Glow glow = frame.glow;
        int cloudColor = Twilight.cloudColor(SkyModel.lerpColor(0xFF262C3A, 0xFFEEF0F4, day), glow, fx.clouds);
        cloudTint = new PorterDuffColorFilter(cloudColor | 0xFF000000, PorterDuff.Mode.SRC_IN);
        lightClouds(frame, glow);
        if (recount) {
            for (int i = 0; i < MAX_PARTICLES; i++) respawn(i, frame, random.nextFloat() * frame.height);
        }
        if (fx.clouds > 0.05f && cloudTexture == null) {
            cloudTexture = clouds();
            cloudAlpha = new byte[TEXTURE_W * TEXTURE_H];
            cloudTexture.copyPixelsToBuffer(ByteBuffer.wrap(cloudAlpha));
            cloudShader = new BitmapShader(cloudTexture, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP);
        }
    }

    /**
     * Draws one frame at {@code now} (uptime milliseconds); without {@code withRain} the rain is left to
     * RainGlass, which draws it over the whole frame.
     */
    void draw(Canvas canvas, SkyFrame frame, long now, boolean withRain) {
        float dt = lastFrame == 0 ? 0 : Math.min(SkyMotion.MAX_STEP_MS / 1000f, (now - lastFrame) / 1000f);
        lastFrame = now;
        float u = unit(frame);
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
        if (fx.rainDrops > 0 && withRain) {
            rain.draw(canvas, frame, now, u, slant(frame), flash);
            glass.draw(canvas, frame.width, frame.height, now, dt, u);
        }
        if (fx.snowFlakes > 0) drawSnow(canvas, frame, dt, u, now);
        if (flash > 0) canvas.drawColor(Math.round(flash * 0.55f * 255) << 24 | 0x00F4F6FF);
    }

    /** The rain's strength, 0 to 1; 0 without rain. */
    float rain() {
        return Math.min(1, fx.rainDrops / 650f);
    }

    /** The rain's light, 0 at night to 1 by day. */
    float rainLight() {
        return day;
    }

    /** The wind's slant of the rain, its x per y. */
    float slant(SkyFrame frame) {
        return fx.windDx * frame.projection.scale / (1400 * unit(frame)) + 0.05f;
    }

    /** Pixels per u, one pixel of a 1920-wide surface. */
    static float unit(SkyFrame frame) {
        return frame.projection.scale / ONE_PX_SCALE;
    }

    /** The bottom of the cloud band: a little under the horizon, where the far layer ends. */
    private static float band(SkyFrame frame) {
        return Math.max(1, Math.min(frame.height, frame.projection.horizonY * 1.05f));
    }

    /**
     * The live clouds' opacity, 0 to 1, at each cell of a {@code w} x {@code h} grid over the frame, both
     * layers where they are now in their drift; null without clouds. SunRays lets the sun's light through
     * the gaps.
     */
    float[] cover(SkyFrame frame, int w, int h) {
        if (fx.clouds <= 0.05f || cloudAlpha == null) return null;
        float opacity = fx.clouds * CLOUD_OPACITY;
        float horizon = frame.projection.horizonY;
        float[] out = new float[w * h];
        for (int y = 0; y < h; y++) {
            float sy = (y + 0.5f) * frame.height / h;
            for (int x = 0; x < w; x++) {
                float sx = (x + 0.5f) * frame.width / w;
                float clear = 1;
                for (Clouds layer : layers) clear *= 1 - opacity * alpha(layer, sx, sy, frame.width, horizon);
                out[y * w + x] = 1 - clear;
            }
        }
        return out;
    }

    /** The texture's alpha, 0 to 1, of {@code layer} at surface point x, y where its drift has it now. */
    private float alpha(Clouds layer, float x, float y, int width, float horizon) {
        float top = layer.top * horizon;
        float bottom = layer.bottom * horizon;
        if (y < top || y >= bottom) return 0;
        float tile = layer.tile * width;
        float t = ((x - layer.offset) % tile + tile) % tile;
        int u = Math.min(TEXTURE_W - 1, (int) (t / tile * TEXTURE_W));
        int v = Math.min(TEXTURE_H - 1, (int) ((y - top) / (bottom - top) * TEXTURE_H));
        return (cloudAlpha[v * TEXTURE_W + u] & 0xFF) / 255f;
    }

    /**
     * The local matrix of the cloud texture in {@code out}: scale x and y, then the translation x and y. The
     * texture's columns span one tile that starts at the drift {@code offset}, as in {@link #alpha}, and its rows
     * span the layer's rows from {@code top} to {@code bottom}.
     */
    static void cloudTransform(float tile, float top, float bottom, float offset, float[] out) {
        out[0] = tile / TEXTURE_W;
        out[1] = (bottom - top) / TEXTURE_H;
        out[2] = offset;
        out[3] = top;
    }

    /**
     * The two layers of the cloud texture repeated across the sky, each sliding with the wind at its own speed.
     * One repeating pattern, not copies side by side: on the GPU the join of two copies at a fractional x showed
     * as a thin line that slid with the wind (FLEET-402, FLEET-403).
     */
    private void drawClouds(Canvas canvas, SkyFrame frame, float dt, float u) {
        float band = band(frame);
        float horizon = frame.projection.horizonY;
        // At least a slow drift: a dead-still cloud reads as part of the picture.
        float drift = fx.windDx == 0 ? 2 * u : fx.windDx * frame.projection.scale;
        int saved = canvas.saveLayer(0, 0, frame.width, band, null);
        bitmapPaint.setAlpha(Math.round(fx.clouds * CLOUD_OPACITY * 255));
        bitmapPaint.setColorFilter(cloudTint);
        bitmapPaint.setShader(cloudShader);
        for (Clouds layer : layers) {
            float tile = layer.tile * frame.width;
            layer.offset = ((layer.offset + drift * layer.speed * dt) % tile + tile) % tile;
            float top = layer.top * horizon;
            float bottom = layer.bottom * horizon;
            cloudTransform(tile, top, bottom, layer.offset, cloudTransform);
            cloudMatrix.setScale(cloudTransform[0], cloudTransform[1]);
            cloudMatrix.postTranslate(cloudTransform[2], cloudTransform[3]);
            cloudShader.setLocalMatrix(cloudMatrix);
            canvas.drawRect(0, top, frame.width, bottom, bitmapPaint);
        }
        bitmapPaint.setShader(null);
        bitmapPaint.setColorFilter(null);
        bitmapPaint.setAlpha(255);
        for (Paint light : cloudLights) canvas.drawRect(0, 0, frame.width, band, light);
        frame.keepSky(canvas);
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
        // The layers end mid-sky: their top and bottom rows fade out, so no straight edge shows.
        Paint fade = new Paint();
        fade.setShader(new LinearGradient(0, 0, 0, TEXTURE_H, new int[]{0, 0xFF000000, 0xFF000000, 0},
                new float[]{0, 0.25f, 0.75f, 1}, Shader.TileMode.CLAMP));
        fade.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        canvas.drawRect(0, 0, TEXTURE_W, TEXTURE_H, fade);
        return texture;
    }

    /** Frames should come this often, in milliseconds: 15 a second, 25 while rain or snow falls. */
    long frameDelay() {
        return fx.rainDrops > 0 || fx.snowFlakes > 0 || fx.storm ? 40 : 66;
    }
}
