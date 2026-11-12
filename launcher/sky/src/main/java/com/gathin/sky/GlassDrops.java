package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;

import java.util.Random;

/**
 * Water drops on the glass between the viewer and the scene, after Lucas Bebber's RainEffect (Codrops,
 * "Rain &amp; Water Effect Experiments", 2015): each drop is a small lens that shows a wider patch of the
 * scene behind it upside down and out of focus, with a dark rim and a bright spot. Small drops gather and
 * evaporate; a big drop sometimes runs down in jerks and leaves small drops on its path.
 *
 * The lens image is a shader over an eighth-size copy of the picture, so the blur costs nothing per frame.
 */
final class GlassDrops {
    private static final int MAX = 64;
    private static final int SHRINK = 8;
    /** A drop shows a patch of the scene this many times its own size. */
    private static final float FIELD = 3f;
    private static final float RUN_RADIUS = 16;

    private final Random random = new Random(5);
    private final float[] x = new float[MAX];
    private final float[] y = new float[MAX];
    private final float[] radius = new float[MAX];
    private final float[] speed = new float[MAX];
    private final long[] born = new long[MAX];
    private final long[] dies = new long[MAX];
    private final Paint lens = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint shade = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix matrix = new Matrix();
    private final RectF oval = new RectF();
    private Bitmap small;
    private BitmapShader shader;
    private Bitmap rim;
    private float intensity;

    /** New weather or a new minute: the picture behind the glass and the rain strength 0 to 1. */
    void set(Bitmap picture, float rain) {
        intensity = rain;
        if (rain <= 0 || picture == null) return;
        Bitmap old = small;
        small = Bitmap.createScaledBitmap(picture, Math.max(1, picture.getWidth() / SHRINK),
                Math.max(1, picture.getHeight() / SHRINK), true);
        shader = new BitmapShader(small, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        lens.setShader(shader);
        if (old != null) old.recycle();
        if (rim == null) rim = rim(96);
    }

    void draw(Canvas canvas, int width, int height, long now, float dt, float u) {
        if (intensity <= 0 || shader == null) return;
        int n = Math.round(MAX * (0.35f + 0.65f * intensity));
        for (int i = 0; i < n; i++) {
            if (now >= dies[i] || y[i] - radius[i] > height) {
                spawn(i, width, height, now, u);
                continue;
            }
            float r = radius[i] * Math.min(1, (now - born[i]) / 600f);
            if (r <= 0.5f) continue;
            if (radius[i] >= RUN_RADIUS * u) run(i, dt, now, u);
            drawDrop(canvas, x[i], y[i], r);
        }
    }

    /** A running drop: speeds up and stops at random, as the glass holds and lets go, and sheds small drops. */
    private void run(int i, float dt, long now, float u) {
        if (random.nextFloat() < dt * 0.8f) speed[i] = speed[i] > 0 ? 0 : (60 + random.nextFloat() * 220) * u;
        if (speed[i] <= 0) return;
        y[i] += speed[i] * dt;
        x[i] += (random.nextFloat() - 0.5f) * 0.6f * u;
        if (random.nextFloat() < dt * 6) {
            int j = random.nextInt(MAX);
            if (radius[j] < RUN_RADIUS * u) {
                x[j] = x[i] + (random.nextFloat() - 0.5f) * radius[i] * 0.5f;
                y[j] = y[i] - radius[i] * 1.3f;
                radius[j] = (2 + random.nextFloat() * 4) * u;
                speed[j] = 0;
                born[j] = now - 600;
                dies[j] = now + 4000 + random.nextInt(8000);
            }
        }
    }

    private void drawDrop(Canvas canvas, float cx, float cy, float r) {
        // The lens: a canvas point at offset d from the centre shows the scene at -d * FIELD, so upside down.
        float k = SHRINK / FIELD;
        matrix.setScale(-k, -k);
        matrix.postTranslate(cx * (1 + 1 / FIELD), cy * (1 + 1 / FIELD));
        shader.setLocalMatrix(matrix);
        oval.set(cx - r, cy - r * 1.02f, cx + r, cy + r * 1.12f);
        canvas.drawOval(oval, lens);
        canvas.drawBitmap(rim, null, oval, shade);
    }

    /** Most drops are small; one in eight is big enough to run. */
    private void spawn(int i, int width, int height, long now, float u) {
        boolean big = random.nextInt(8) == 0;
        x[i] = random.nextFloat() * width;
        y[i] = random.nextFloat() * height * (big ? 0.6f : 1);
        radius[i] = (big ? RUN_RADIUS + random.nextFloat() * 12 : 3 + random.nextFloat() * random.nextFloat() * 11) * u;
        speed[i] = 0;
        born[i] = now + random.nextInt(4000);
        dies[i] = born[i] + 6000 + random.nextInt(14000);
    }

    /**
     * The drop's own light on a {@code size}-square sprite: a dark rim where the glass bends light away, a
     * thin bright edge at the bottom where it gathers, and a highlight up and to the left.
     */
    private static Bitmap rim(int size) {
        int[] pixels = new int[size * size];
        float c = (size - 1) / 2f;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                float dx = (px - c) / c;
                float dy = (py - c) / c;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                if (d > 1) continue;
                float edge = smooth(0.62f, 1f, d);
                float dark = edge * 0.32f * (1 - Math.max(0, dy) * 0.7f);
                float bottom = smooth(0.72f, 0.96f, d) * Math.max(0, dy) * 0.7f;
                float hx = dx + 0.38f;
                float hy = dy + 0.42f;
                float spot = (float) Math.exp(-(hx * hx + hy * hy) / 0.03f) * 0.95f;
                float white = Math.min(1, bottom + spot);
                float a = Math.min(1, dark + white);
                int v = a <= 0 ? 0 : Math.round(255 * white / a);
                pixels[py * size + px] = Math.round(a * 255) << 24 | v << 16 | v << 8 | v;
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }

    private static float smooth(float from, float to, float v) {
        float t = Math.max(0, Math.min(1, (v - from) / (to - from)));
        return t * t * (3 - 2 * t);
    }
}
