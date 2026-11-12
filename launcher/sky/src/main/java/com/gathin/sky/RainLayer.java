package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ComposeShader;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Shader;

import java.util.Random;

/**
 * Falling rain built from the cues of real-time rain rendering (Tatarchuk, "Artist-Directable Real-Time
 * Rain Rendering in City Environments", SIGGRAPH 2006; Garg and Nayar, "Photorealistic Rendering of Rain
 * Streaks", 2006):
 * <ul>
 * <li>far rain: two sheets of fine streaks at different scales and speeds, a tiled texture each, seen
 * through the inverted depth map, so it hangs over the distance and the sky and not on the near land;</li>
 * <li>mid and near rain: tapered streak sprites, faster, longer and wider the nearer they are; the near ones
 * are blurred as if out of focus, and their length covers one frame's fall, as a camera's exposure does;</li>
 * <li>streak brightness from the scene light, and a white lift in a lightning flash;</li>
 * <li>splashes where drops hit the land, larger near the viewer;</li>
 * <li>a grey wet wash over the picture.</li>
 * </ul>
 * The wind slants everything with one canvas skew. All sizes are in u, one pixel of a 1920-wide surface.
 */
final class RainLayer {
    private static final int STREAKS = 700;
    private static final int SPLASHES = 70;
    private static final int TILE = 256;
    private static final long SPLASH_MS = 280;
    /** Mid and near streaks: speed in u per second, sprite length and width in u, blur, alpha. */
    private static final float[][] BANDS = {{1300, 64, 3, 0.65f, 0.8f}, {2300, 140, 11, 3f, 0.55f}};
    /** The share of the streaks in the near band. */
    private static final float NEAR_SHARE = 0.18f;
    /** Far sheets: tile scale and speed in u per second. */
    private static final float[][] SHEETS = {{1f, 650}, {1.8f, 1000}};

    private final Random random = new Random(3);
    private final float[] dropX = new float[STREAKS];
    private final float[] dropY = new float[STREAKS];
    private final float[] dropAlpha = new float[STREAKS];
    private final float[] splashX = new float[SPLASHES];
    private final float[] splashY = new float[SPLASHES];
    private final float[] splashSize = new float[SPLASHES];
    private final long[] splashBorn = new long[SPLASHES];
    private final Paint sprite = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint sheet = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint splash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final Bitmap[] streaks = new Bitmap[BANDS.length];
    private BitmapShader[] sheetShaders;
    private ComposeShader[] masked;
    private SkyFrame maskedFor;
    private float spriteScale;
    private float intensity;
    private int color;

    /** New weather or a new minute: {@code drops} is SkyModel's streak count, {@code day} the daylight 0 to 1. */
    void set(int drops, float day) {
        intensity = Math.min(1, drops / 650f);
        // Rain shows the light around it: pale grey against an overcast day, a dim blue glint at night.
        color = SkyModel.lerpColor(0xFF7D8BA0, 0xFFE2E8F0, day);
        PorterDuffColorFilter tint = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
        sprite.setColorFilter(tint);
        sheet.setColorFilter(tint);
        splash.setColor(color);
    }

    void draw(Canvas canvas, SkyFrame frame, long now, float u, float slant, float flash) {
        if (intensity <= 0) return;
        if (spriteScale != u) build(u);
        float lift = 1 + flash * 1.5f;
        canvas.drawColor(Math.round(intensity * 0.16f * 255) << 24 | 0x003A4250);
        drawSheets(canvas, frame, now, u, slant, lift);
        drawSplashes(canvas, frame, now, u, lift);
        drawStreaks(canvas, frame, now, u, slant, lift);
    }

    /** The far rain: each sheet one rectangle, its texture scrolled and skewed, cut by the depth map. */
    private void drawSheets(Canvas canvas, SkyFrame frame, long now, float u, float slant, float lift) {
        if (maskedFor != frame) mask(frame);
        double seconds = (now % 3_600_000L) / 1000.0;
        for (int i = 0; i < SHEETS.length; i++) {
            float scale = SHEETS[i][0] * u;
            float fall = (float) ((seconds * SHEETS[i][1] * u) % (TILE * scale));
            matrix.setScale(scale, scale);
            matrix.postTranslate(i * 97 * u, fall);
            matrix.postSkew(slant, 0);
            sheetShaders[i].setLocalMatrix(matrix);
            sheet.setShader(masked[i]);
            sheet.setAlpha(Math.round(Math.min(1, (0.35f + 0.65f * intensity) * 0.8f * lift) * 255));
            canvas.drawRect(0, 0, frame.width, frame.height, sheet);
        }
        sheet.setShader(null);
    }

    private void mask(SkyFrame frame) {
        masked = new ComposeShader[SHEETS.length];
        for (int i = 0; i < SHEETS.length; i++) {
            masked[i] = new ComposeShader(frame.fog.shader(frame.width, frame.height), sheetShaders[i],
                    PorterDuff.Mode.SRC_IN);
        }
        maskedFor = frame;
    }

    /** Mid and near streaks in a skewed canvas; each falls on its own phase, so no state moves per frame. */
    private void drawStreaks(Canvas canvas, SkyFrame frame, long now, float u, float slant, float lift) {
        int n = Math.round(STREAKS * intensity);
        int near = Math.round(n * NEAR_SHARE);
        float lo = Math.min(0, -slant * frame.height);
        float span = frame.width + Math.abs(slant) * frame.height;
        double seconds = (now % 3_600_000L) / 1000.0;
        canvas.save();
        canvas.skew(slant, 0);
        for (int i = 0; i < n; i++) {
            int band = i < near ? 1 : 0;
            Bitmap bitmap = streaks[band];
            float length = bitmap.getHeight();
            float fallSpan = frame.height + length;
            float y = (float) ((dropY[i] * fallSpan + seconds * BANDS[band][0] * u) % fallSpan) - length;
            sprite.setAlpha(Math.round(Math.min(1, dropAlpha[i] * BANDS[band][4] * lift) * 255));
            canvas.drawBitmap(bitmap, lo + dropX[i] * span, y, sprite);
        }
        canvas.restore();
    }

    /** Short crowns where drops land: a flattened ring that widens and fades, and two droplets thrown out. */
    private void drawSplashes(Canvas canvas, SkyFrame frame, long now, float u, float lift) {
        int n = Math.round(SPLASHES * intensity);
        for (int i = 0; i < n; i++) {
            long age = now - splashBorn[i];
            if (age >= SPLASH_MS || age < 0) {
                land(i, frame, now - random.nextInt((int) SPLASH_MS), u);
                continue;
            }
            float p = age / (float) SPLASH_MS;
            float size = splashSize[i];
            float w = size * (0.35f + 0.65f * p);
            int alpha = Math.round(Math.min(1, (1 - p) * 0.75f * lift) * 255);
            splash.setAlpha(alpha);
            splash.setStyle(Paint.Style.STROKE);
            splash.setStrokeWidth(Math.max(1, size * 0.12f));
            canvas.drawOval(splashX[i] - w, splashY[i] - w * 0.28f, splashX[i] + w, splashY[i] + w * 0.28f, splash);
            splash.setStyle(Paint.Style.FILL);
            float hop = size * 1.6f * p * (1 - p) * 4;
            float spread = size * 0.9f * p;
            float r = Math.max(0.8f * u, size * 0.1f);
            canvas.drawCircle(splashX[i] - spread, splashY[i] - hop, r, splash);
            canvas.drawCircle(splashX[i] + spread * 0.8f, splashY[i] - hop * 0.8f, r, splash);
        }
    }

    /** A new splash on the land below the horizon; nearer ground (by the depth map) splashes bigger. */
    private void land(int i, SkyFrame frame, long born, float u) {
        float top = Math.max(0, Math.min(frame.height - 1, frame.projection.horizonY));
        for (int tries = 0; tries < 6; tries++) {
            float x = random.nextFloat() * frame.width;
            float y = top + random.nextFloat() * (frame.height - top);
            if (frame.sky.at(x, y, frame.width, frame.height) > 0.3f) continue;
            float near = 1 - frame.fog.at(x, y, frame.width, frame.height);
            splashX[i] = x;
            splashY[i] = y;
            splashSize[i] = (2.5f + 13 * near * near) * u;
            splashBorn[i] = born;
            return;
        }
        splashBorn[i] = born;
        splashSize[i] = 0;
    }

    /** Sprites and sheet tiles for this surface size, and each streak's place and strength. */
    private void build(float u) {
        spriteScale = u;
        for (int b = 0; b < BANDS.length; b++) {
            if (streaks[b] != null) streaks[b].recycle();
            streaks[b] = streak(Math.max(2, Math.round(BANDS[b][2] * u)), Math.round(BANDS[b][1] * u), BANDS[b][3] * u);
        }
        for (int i = 0; i < STREAKS; i++) {
            dropX[i] = random.nextFloat();
            dropY[i] = random.nextFloat();
            dropAlpha[i] = 0.55f + random.nextFloat() * 0.45f;
        }
        sheetShaders = new BitmapShader[SHEETS.length];
        for (int i = 0; i < SHEETS.length; i++) {
            sheetShaders[i] = new BitmapShader(tile(new Random(20 + i)), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }
        maskedFor = null;
    }

    /** A TILE-square texture of fine streaks that wraps on all sides. */
    private static Bitmap tile(Random r) {
        Bitmap one = streak(2, 22, 0.45f);
        Bitmap tile = Bitmap.createBitmap(TILE, TILE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(tile);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        for (int i = 0; i < 150; i++) {
            float x = r.nextFloat() * TILE;
            float y = r.nextFloat() * TILE;
            paint.setAlpha(60 + r.nextInt(150));
            for (int dx = -TILE; dx <= TILE; dx += TILE) {
                for (int dy = -TILE; dy <= TILE; dy += TILE) canvas.drawBitmap(one, x + dx, y + dy, paint);
            }
        }
        one.recycle();
        return tile;
    }

    /**
     * A white streak {@code w} by {@code length} pixels: a Gaussian across with {@code sigma}, faint at the
     * tail (top) and full at the head (bottom), as a drop's light smears over the exposure.
     */
    private static Bitmap streak(int w, int length, float sigma) {
        int[] pixels = new int[w * length];
        float centre = (w - 1) / 2f;
        float s = Math.max(0.35f, sigma);
        for (int y = 0; y < length; y++) {
            float along = (y + 0.5f) / length;
            float head = along > 0.92f ? (1 - along) / 0.08f : 1;
            float a = (float) Math.pow(along, 1.6) * head;
            for (int x = 0; x < w; x++) {
                float d = (x - centre) / s;
                int alpha = Math.round(255 * a * (float) Math.exp(-d * d * 0.5f));
                pixels[y * w + x] = alpha << 24 | 0x00FFFFFF;
            }
        }
        return Bitmap.createBitmap(pixels, w, length, Bitmap.Config.ARGB_8888);
    }
}
