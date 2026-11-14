package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.Log;
import java.util.Locale;

/**
 * The sun's shine (FLEET-361): god rays and a halo that breathe and sway slowly while the sun is up.
 *
 * Once a minute, on the worker thread, the rays come from the composed frame at 240x135: the bright sky
 * (the sun's disc, lit clouds) is the light, the land in front of it blocks it, and each pixel gathers the
 * light on its line to the sun (light scattering as a radial blur, GPU Gems 3 ch. 13). Far air scatters
 * more than near air, so the depth map weights the rays: they show over the far hills and the sky, and
 * fade over the near buildings. Each frame then draws the ray map twice, the second copy turned a little
 * about the sun, so the shafts drift.
 */
final class SunRays {
    /** The ray map's grid; WeatherLayer gives the live cloud cover on the same grid. */
    static final int W = 240;
    static final int H = 135;
    private static final int SAMPLES = 40;
    /** How far toward the sun each pixel looks, as a share of the way. */
    private static final float REACH = 0.85f;
    private static final float DECAY = 0.96f;
    /** Luminance from which the sky gives light. */
    private static final float BRIGHT = 0.55f;
    private static final double ONE_PX_SCALE = 1920 / 180.0;

    /** The ray map on screen: the main thread swaps in each new one. */
    private Bitmap map;
    /** The bright sky's light, the weight of each pixel (shafts, strength, depth) and the sun on the grid. */
    private final float[] light;
    private final float[] weight;
    private final float rx;
    private final float ry;
    private final int color;
    private final float sunX;
    private final float sunY;
    private final float halo;
    private final RadialGradient haloShader;
    private final boolean haloShows;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final RectF dst;

    private SunRays(float[] light, float[] weight, float sunX, float sunY, float halo, int color,
                    boolean haloShows, int width, int height) {
        this.light = light;
        this.weight = weight;
        this.color = color;
        rx = sunX / width * W;
        ry = sunY / height * H;
        this.sunX = sunX;
        this.sunY = sunY;
        this.halo = halo;
        this.haloShows = haloShows;
        haloShader = new RadialGradient(0, 0, halo, new int[]{SkyModel.withAlpha(color, 0.55f),
                SkyModel.withAlpha(color, 0.18f), color & 0x00FFFFFF}, new float[]{0, 0.3f, 1}, Shader.TileMode.CLAMP);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
        dst = new RectF(0, 0, width, height);
    }

    /**
     * Worker thread: the shine of a composed {@code frame}, or null when the sun is down or the sky is
     * overcast. {@code haloShows} is false when the disc itself is behind the land or off the surface.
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
        int seed = f.pack.dir.getName().hashCode();
        float[] weight = new float[W * H];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                float far = f.fog.at(x + 0.5f, y + 0.5f, W, H);
                weight[y * W + x] = shafts(Math.atan2(y - ry, x - rx), seed) * strength * (0.25f + 0.75f * far);
            }
        }
        float halo = (float) (150 * f.projection.scale / ONE_PX_SCALE);
        SunRays shine = new SunRays(light(frame, f.sky), weight, sunX, sunY, halo, color, haloShows, f.width, f.height);
        shine.map = shine.occlude(null);
        shine.log(f);
        return shine;
    }

    /**
     * Worker thread: the ray map with the live clouds blocking the light; {@code cover} is their opacity on
     * the grid (WeatherLayer.cover), null for none. The rays then break and move with the cloud gaps.
     */
    Bitmap occlude(float[] cover) {
        float[] open = light;
        if (cover != null) {
            open = new float[W * H];
            for (int i = 0; i < open.length; i++) open[i] = light[i] * (1 - cover[i]);
        }
        float[] rays = gather(open, rx, ry);
        int[] pixels = new int[W * H];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = SkyModel.withAlpha(color, Math.min(1, rays[i] * 1.6f) * weight[i]);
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

    /** One line a minute: the rays' alpha over far land and over near land, so the depth weight shows. */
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
        Log.i("SunRays", String.format(Locale.ROOT, "rays at %.0f,%.0f: land alpha far %.3f, near %.3f",
                sunX, sunY, sums[0] / Math.max(1, sums[1]), sums[2] / Math.max(1, sums[3])));
    }

    /**
     * Shafts and gaps around the sun, 0.15 to 1, by the angle from it: three waves with phases fixed by
     * {@code seed}, so a picture keeps its shafts and the turning copy in {@link #draw} makes them drift.
     */
    static float shafts(double angle, int seed) {
        double n = Math.sin(angle * 7 + (seed & 0xFF)) * 0.5 + Math.sin(angle * 13 + (seed >> 8 & 0xFF)) * 0.3
                + Math.sin(angle * 29 + (seed >> 16 & 0xFF)) * 0.2;
        return (float) Math.max(0.15, Math.min(1, 0.45 + 0.8 * n));
    }

    /** The light at each ray-map pixel: bright sky only, 0 to 1. */
    private static float[] light(Bitmap frame, SkyMask sky) {
        Bitmap small = Bitmap.createScaledBitmap(frame, W, H, true);
        int[] pixels = new int[W * H];
        small.getPixels(pixels, 0, W, 0, 0, W, H);
        small.recycle();
        float[] light = new float[W * H];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                int c = pixels[y * W + x];
                float lum = (0.2126f * ((c >> 16) & 0xFF) + 0.7152f * ((c >> 8) & 0xFF) + 0.0722f * (c & 0xFF)) / 255;
                float over = Math.max(0, (lum - BRIGHT) / (1 - BRIGHT));
                light[y * W + x] = over * over * sky.at(x + 0.5f, y + 0.5f, W, H);
            }
        }
        return light;
    }

    /** Each pixel sums the light on its way to the sun at {@code sx}, {@code sy} (ray-map pixels). */
    private static float[] gather(float[] light, float sx, float sy) {
        float[] out = new float[W * H];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                float dx = (sx - x) * REACH / SAMPLES;
                float dy = (sy - y) * REACH / SAMPLES;
                float px = x;
                float py = y;
                float weight = 1;
                float sum = 0;
                for (int i = 0; i < SAMPLES; i++) {
                    px += dx;
                    py += dy;
                    int ix = (int) px;
                    int iy = (int) py;
                    if (ix >= 0 && iy >= 0 && ix < W && iy < H) sum += light[iy * W + ix] * weight;
                    weight *= DECAY;
                }
                out[y * W + x] = sum * 4f / SAMPLES;
            }
        }
        return out;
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
        paint.setAlpha(Math.round(255 * breath));
        canvas.drawCircle(0, 0, halo, paint);
        canvas.restore();
    }
}
