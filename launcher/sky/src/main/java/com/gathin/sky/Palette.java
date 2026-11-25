package com.gathin.sky;

import android.graphics.Bitmap;

/**
 * The two colours of a picture that Home's tiles take (FLEET-501): {@code key}, the picture's most vivid
 * hue made bright, for the app's mark on the tile; {@code deep}, the picture's overall hue made dark, for
 * the tile itself. A grey picture gives a soft warm white and a neutral dark.
 */
public final class Palette {
    /** Pixels of the sample a palette is taken from: the same 48x27 copy SkyLight measures. */
    public static final int SAMPLE_W = 48;
    public static final int SAMPLE_H = 27;
    private static final int BINS = 12;
    /** Below this mean vividness a picture counts as grey. */
    private static final float GREY = 0.04f;

    public final int key;
    public final int deep;
    /** The SAMPLE_W x SAMPLE_H picture it was taken from, for the tiles' frosted glass; null when not known. */
    public final int[] sample;

    public Palette(int key, int deep) {
        this(key, deep, null);
    }

    public Palette(int key, int deep, int[] sample) {
        this.key = key;
        this.deep = deep;
        this.sample = sample;
    }

    /** Mean luminance of the sample, 0 to 1; 0.5 without one. */
    public float luminance() {
        if (sample == null || sample.length == 0) return 0.5f;
        double sum = 0;
        for (int c : sample) sum += 0.2126 * ((c >> 16) & 0xFF) + 0.7152 * ((c >> 8) & 0xFF) + 0.0722 * (c & 0xFF);
        return (float) (sum / sample.length / 255);
    }

    /** The palette of {@code picture}, measured on a small copy. */
    public static Palette of(Bitmap picture) {
        Bitmap small = Bitmap.createScaledBitmap(picture, SAMPLE_W, SAMPLE_H, true);
        int[] pixels = new int[SAMPLE_W * SAMPLE_H];
        small.getPixels(pixels, 0, SAMPLE_W, 0, 0, SAMPLE_W, SAMPLE_H);
        if (small != picture) small.recycle();
        return of(pixels);
    }

    /** The palette of these ARGB pixels. */
    public static Palette of(int[] pixels) {
        float[] weight = new float[BINS];
        double[][] sum = new double[BINS][3];
        double r = 0, g = 0, b = 0, vivid = 0;
        float[] hsv = new float[3];
        for (int c : pixels) {
            int pr = (c >> 16) & 0xFF, pg = (c >> 8) & 0xFF, pb = c & 0xFF;
            r += pr;
            g += pg;
            b += pb;
            hsv(pr, pg, pb, hsv);
            if (hsv[2] < 0.12f) continue;
            float w = hsv[1] * (float) Math.pow(hsv[2], 0.8);
            int bin = Math.min(BINS - 1, (int) (hsv[0] / 360f * BINS));
            weight[bin] += w;
            sum[bin][0] += w * pr;
            sum[bin][1] += w * pg;
            sum[bin][2] += w * pb;
            vivid += w;
        }
        int n = Math.max(1, pixels.length);
        hsv((int) (r / n), (int) (g / n), (int) (b / n), hsv);
        float baseHue = hsv[0];
        float baseSat = hsv[1];
        int best = 0;
        for (int i = 1; i < BINS; i++) if (weight[i] > weight[best]) best = i;
        if (vivid / n < GREY || weight[best] <= 0) {
            return new Palette(rgb(40f, 0.12f, 0.95f),
                    rgb(baseHue, Math.min(baseSat, 0.15f), 0.13f), pixels);
        }
        double w = weight[best];
        hsv((int) (sum[best][0] / w), (int) (sum[best][1] / w), (int) (sum[best][2] / w), hsv);
        int key = rgb(hsv[0], clamp(hsv[1], 0.35f, 0.75f), 0.95f);
        int deep = rgb(baseHue, clamp(baseSat * 1.3f, 0.2f, 0.55f), 0.15f);
        return new Palette(key, deep, pixels);
    }

    /** Whether {@code other} looks the same: each colour, and the picture, within a few steps per channel. */
    public boolean near(Palette other) {
        return other != null && close(key, other.key) && close(deep, other.deep) && sameSample(sample, other.sample);
    }

    private static boolean sameSample(int[] a, int[] b) {
        if (a == null || b == null) return a == b;
        if (a.length != b.length) return false;
        long diff = 0;
        for (int i = 0; i < a.length; i++) diff += Math.abs((a[i] & 0xFF) - (b[i] & 0xFF)) + Math.abs(((a[i] >> 8) & 0xFF) - ((b[i] >> 8) & 0xFF));
        return diff / (2.0 * a.length) < 8;
    }

    private static boolean close(int a, int c) {
        return Math.abs(((a >> 16) & 0xFF) - ((c >> 16) & 0xFF)) < 12
                && Math.abs(((a >> 8) & 0xFF) - ((c >> 8) & 0xFF)) < 12
                && Math.abs((a & 0xFF) - (c & 0xFF)) < 12;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Hue (0-360), saturation and value (0-1) of an RGB colour into {@code out}; plain Java, for the JVM tests. */
    public static void hsv(int r, int g, int b, float[] out) {
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        float d = max - min;
        float h = 0;
        if (d > 0) {
            if (max == r) h = 60 * (((g - b) / d) % 6);
            else if (max == g) h = 60 * ((b - r) / d + 2);
            else h = 60 * ((r - g) / d + 4);
        }
        out[0] = h < 0 ? h + 360 : h;
        out[1] = max == 0 ? 0 : d / max;
        out[2] = max / 255f;
    }

    /** The opaque ARGB colour of hue {@code h} (0-360), saturation {@code s} and value {@code v} (0-1). */
    public static int rgb(float h, float s, float v) {
        float c = v * s, x = c * (1 - Math.abs((h / 60f) % 2 - 1)), m = v - c;
        float r, g, b;
        int sector = (int) (((h % 360) + 360) % 360 / 60);
        switch (sector) {
            case 0: r = c; g = x; b = 0; break;
            case 1: r = x; g = c; b = 0; break;
            case 2: r = 0; g = c; b = x; break;
            case 3: r = 0; g = x; b = c; break;
            case 4: r = x; g = 0; b = c; break;
            default: r = c; g = 0; b = x; break;
        }
        return 0xFF000000 | Math.round((r + m) * 255) << 16 | Math.round((g + m) * 255) << 8 | Math.round((b + m) * 255);
    }
}
