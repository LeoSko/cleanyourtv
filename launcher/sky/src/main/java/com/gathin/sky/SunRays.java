package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.util.Log;
import java.util.Locale;

/**
 * The sun's shine (FLEET-361, FLEET-362): god rays and a halo that breathe and sway slowly while the sun is up.
 *
 * Once a minute, on the worker thread, before the sun's glow is drawn, the picture is read at 240x135. The
 * land and the picture's clouds (bright and grey-white, where clear sky is blue) block the sun, and the live
 * clouds (WeatherLayer.cover) block it too. Each pixel walks its line to the sun and keeps the share of the
 * sun's light that gets through, so light shafts come through the gaps and shadow shafts trail behind each
 * cloud. Far air scatters more than near air, so the depth map weights the rays. Each frame then draws the
 * ray map twice, the second copy turned a little about the sun, so the shafts drift.
 */
final class SunRays {
    /** The ray map's grid; WeatherLayer gives the live cloud cover on the same grid. */
    static final int W = 240;
    static final int H = 135;
    private static final int SAMPLES = 40;
    /**
     * The sun as a light: its brightness falls off as 1 / (1 + (d / SOURCE)^2), d in sky units (1 unit = 1 px
     * on a 1080p screen). The shafts fade as 1 / (1 + (d / LENGTH)^2).
     */
    private static final float SOURCE = 150;
    private static final float LENGTH = 220;
    /** Share of the light a full cloud takes per ray-map pixel. */
    private static final float ABSORB = 0.15f;
    private static final float GAIN = 2;
    private static final float HALO = 70;
    /** Ray-map pixels of blur on the shafts' edges, as the sun's disc and the air soften them. */
    private static final int SOFT = 3;
    private static final double ONE_PX_SCALE = 1920 / 180.0;

    /** The ray map on screen: the main thread swaps in each new one. */
    private Bitmap map;
    /** Where the picture lets the sun through, the weight of each pixel (depth, length) and the sun on the grid. */
    private final float[] open;
    private final float[] weight;
    private final float rx;
    private final float ry;
    /** The sun's light radius on the grid, squared. */
    private final float source2;
    private final int color;
    private final float sunX;
    private final float sunY;
    private final RadialGradient haloShader;
    private final float halo;
    private final boolean haloShows;
    /** How open the sky is at the sun, 0 to 1: the halo dims behind a cloud. */
    private volatile float sunOpen = 1;
    private final Paint paint = SkyMask.mode(PorterDuff.Mode.SCREEN);
    private final Rect dst;

    private SunRays(float[] open, float[] weight, float unit, float sunX, float sunY, float halo, int color,
                    boolean haloShows, int width, int height) {
        this.open = open;
        this.weight = weight;
        this.color = color;
        rx = sunX / width * W;
        ry = sunY / height * H;
        source2 = SOURCE * unit * SOURCE * unit;
        this.sunX = sunX;
        this.sunY = sunY;
        this.halo = halo;
        this.haloShows = haloShows;
        haloShader = new RadialGradient(0, 0, halo, new int[]{SkyModel.withAlpha(color, 0.55f),
                SkyModel.withAlpha(color, 0.18f), color & 0x00FFFFFF}, new float[]{0, 0.3f, 1}, Shader.TileMode.CLAMP);
        dst = new Rect(0, 0, width, height);
    }

    /**
     * Worker thread: the shine of a composed {@code frame}, read before the sun's glow is drawn, or null when
     * the sun is down or the sky is overcast. {@code haloShows} is false when the disc itself is behind the
     * land or off the surface.
     */
    static SunRays build(Bitmap frame, SkyFrame f, SkyModel.Effects fx, boolean haloShows) {
        double alt = f.sun.alt;
        if (alt < -1 || fx.overcast) return null;
        float sunX = f.projection.x(f.sun.az);
        float sunY = f.projection.y(alt);
        float rx = sunX / f.width * W;
        float ry = sunY / f.height * H;
        // Partial clouds show the shafts best; a low sun gives longer, warmer ones.
        float strength = (0.5f + 0.3f * Math.min(1, fx.clouds * 2)) * (alt < 20 ? 1 : 0.75f);
        int color = SkyModel.lerpColor(0xFFFFD9A0, 0xFFFFF6E6, (float) Math.max(0, Math.min(1, alt / 25)));
        float unit = (float) (f.projection.scale / ONE_PX_SCALE) * W / f.width;
        float[] weight = new float[W * H];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                float d = (float) Math.hypot(x + 0.5f - rx, y + 0.5f - ry) / (LENGTH * unit);
                weight[y * W + x] = strength * (0.25f + 0.75f * f.fog.at(x + 0.5f, y + 0.5f, W, H)) / (1 + d * d);
            }
        }
        float halo = (float) (HALO * f.projection.scale / ONE_PX_SCALE);
        SunRays shine = new SunRays(open(frame, f.sky), weight, unit, sunX, sunY, halo, color, haloShows,
                f.width, f.height);
        shine.map = shine.occlude(null);
        shine.log(f);
        return shine;
    }

    /**
     * Worker thread: the ray map with the live clouds blocking the light too; {@code cover} is their opacity
     * on the grid (WeatherLayer.cover), null for none. The rays then break and move with the cloud gaps.
     */
    Bitmap occlude(float[] cover) {
        float[] through = open;
        if (cover != null) {
            through = new float[W * H];
            for (int i = 0; i < through.length; i++) through[i] = open[i] * (1 - cover[i]);
        }
        int sx = Math.max(0, Math.min(W - 1, (int) rx));
        int sy = Math.max(0, Math.min(H - 1, (int) ry));
        sunOpen = through[sy * W + sx];
        float[] rays = soften(shafts(through, rx, ry, source2));
        int[] pixels = new int[W * H];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = SkyModel.withAlpha(color, Math.min(1, rays[i] * GAIN * weight[i]));
        }
        return Bitmap.createBitmap(pixels, W, H, Bitmap.Config.ARGB_8888);
    }

    /** The mean of {@code cover} within 10 cells of the sun, for the log. */
    float coverAtSun(float[] cover) {
        float sum = 0;
        int n = 0;
        for (int y = Math.max(0, (int) ry - 10); y < Math.min(H, (int) ry + 10); y++) {
            for (int x = Math.max(0, (int) rx - 10); x < Math.min(W, (int) rx + 10); x++) {
                sum += cover[y * W + x];
                n++;
            }
        }
        return n == 0 ? 0 : sum / n;
    }

    /** Main thread: puts a map from {@link #occlude} on screen. */
    void show(Bitmap next) {
        map = next;
    }

    /** One line a minute: the rays' alpha over far land and over near land, and the sky open at the sun. */
    private void log(SkyFrame f) {
        int[] pixels = new int[W * H];
        map.getPixels(pixels, 0, W, 0, 0, W, H);
        float[] sums = new float[4];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                if (f.sky.at(x + 0.5f, y + 0.5f, W, H) >= 0.5f) continue;
                int band = f.fog.at(x + 0.5f, y + 0.5f, W, H) > 0.6f ? 0 : 2;
                sums[band] += (pixels[y * W + x] >>> 24) / 255f;
                sums[band + 1]++;
            }
        }
        Log.i("SunRays", String.format(Locale.ROOT, "rays at %.0f,%.0f: land alpha far %.3f, near %.3f, open at sun %.2f",
                sunX, sunY, sums[0] / Math.max(1, sums[1]), sums[2] / Math.max(1, sums[3]), sunOpen));
    }

    /** Where the sun's light gets through the picture, 0 to 1: blue sky lets it through, land and clouds do not. */
    private static float[] open(Bitmap frame, SkyMask sky) {
        Bitmap small = Bitmap.createScaledBitmap(frame, W, H, true);
        int[] pixels = new int[W * H];
        small.getPixels(pixels, 0, W, 0, 0, W, H);
        small.recycle();
        float[] open = new float[W * H];
        for (int i = 0; i < open.length; i++) {
            open[i] = sky.at(i % W + 0.5f, i / W + 0.5f, W, H) * (1 - cloud(pixels[i]));
        }
        return open;
    }

    /** How much of a sky pixel is cloud, 0 to 1: bright and grey-white, where clear sky is blue. */
    static float cloud(int c) {
        int r = (c >> 16) & 0xFF;
        int g = (c >> 8) & 0xFF;
        int b = c & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        float sat = max == 0 ? 0 : (max - Math.min(r, Math.min(g, b))) / (float) max;
        float lum = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255;
        float white = clamp((lum - 0.5f) / 0.3f) * clamp(1 - sat / 0.25f);
        // Haze by the horizon is half white; only clear white is cloud.
        return clamp((white - 0.45f) / 0.4f);
    }

    private static float clamp(float v) {
        return Math.max(0, Math.min(1, v));
    }

    /** The share of open sky over the sun's disc in the picture, 0 to 1 (clearAt). */
    float clearAtSun() {
        return clearAt(open, rx, ry);
    }

    /**
     * The mean of open over the 5 x 5 grid pixels round rx, ry: a thick cloud or the land over the sun's disc
     * hides it. 1 with the sun off the grid.
     */
    static float clearAt(float[] open, float rx, float ry) {
        float sum = 0;
        int n = 0;
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int x = (int) Math.floor(rx) + dx;
                int y = (int) Math.floor(ry) + dy;
                if (x < 0 || y < 0 || x >= W || y >= H) continue;
                sum += open[y * W + x];
                n++;
            }
        }
        return n > 0 ? sum / n : 1;
    }

    /**
     * Each pixel walks to the sun. The open sky round the sun gives light, so each gap between clouds sends a
     * shaft outward; land and clouds take light on the way. The result is the light that reaches the pixel
     * against the light with nothing in the way. Off the grid the sky is open.
     */
    static float[] shafts(float[] through, float rx, float ry, float source2) {
        float[] out = new float[W * H];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                float dx = (rx - x) / SAMPLES;
                float dy = (ry - y) / SAMPLES;
                float absorb = ABSORB * (float) Math.hypot(dx, dy);
                float px = x + 0.5f;
                float py = y + 0.5f;
                float left = 1;
                float lit = 0;
                float all = 0;
                for (int i = 0; i < SAMPLES; i++) {
                    int ix = (int) Math.floor(px);
                    int iy = (int) Math.floor(py);
                    if (ix >= 0 && iy >= 0 && ix < W && iy < H) left *= Math.max(0, 1 - absorb * (1 - through[iy * W + ix]));
                    px += dx;
                    py += dy;
                    int jx = (int) Math.floor(px);
                    int jy = (int) Math.floor(py);
                    float s = 1 / (1 + ((px - rx) * (px - rx) + (py - ry) * (py - ry)) / source2);
                    lit += s * left * (jx >= 0 && jy >= 0 && jx < W && jy < H ? through[jy * W + jx] : 1);
                    all += s;
                }
                out[y * W + x] = all > 0 ? lit / all : 0;
            }
        }
        return out;
    }

    /** A box blur of {@link #SOFT} pixels, across then down, twice. */
    private static float[] soften(float[] a) {
        float[] from = a;
        float[] to = new float[W * H];
        for (int pass = 0; pass < 4; pass++) {
            boolean across = pass % 2 == 0;
            for (int y = 0; y < H; y++) {
                for (int x = 0; x < W; x++) {
                    float sum = 0;
                    int n = 0;
                    for (int k = -SOFT; k <= SOFT; k++) {
                        int qx = across ? x + k : x;
                        int qy = across ? y : y + k;
                        if (qx >= 0 && qy >= 0 && qx < W && qy < H) {
                            sum += from[qy * W + qx];
                            n++;
                        }
                    }
                    to[y * W + x] = sum / n;
                }
            }
            float[] swap = from;
            from = to;
            to = swap;
        }
        return from;
    }

    /** Main thread: one frame of the shine at {@code uptime} milliseconds. */
    void draw(Canvas canvas, long uptime) {
        double t = uptime / 1000.0;
        float breath = (float) (0.8 + 0.2 * Math.sin(t * 2 * Math.PI / 7));
        paint.setShader(null);
        paint.setAlpha(Math.round(255 * breath));
        canvas.drawBitmap(map, null, dst, paint);
        canvas.save();
        canvas.rotate((float) (1.2 * Math.sin(t * 2 * Math.PI / 23)), sunX, sunY);
        paint.setAlpha(Math.round(255 * 0.45f * (1.6f - breath)));
        canvas.drawBitmap(map, null, dst, paint);
        canvas.restore();
        if (!haloShows) return;
        canvas.save();
        canvas.translate(sunX, sunY);
        float swell = (float) (1 + 0.12 * Math.sin(t * 2 * Math.PI / 5));
        canvas.scale(swell, swell);
        paint.setShader(haloShader);
        paint.setAlpha(Math.round(255 * breath * (0.3f + 0.7f * sunOpen)));
        canvas.drawCircle(0, 0, halo, paint);
        canvas.restore();
    }
}
