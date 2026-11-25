package com.gathin.sky;

import android.graphics.Bitmap;

/**
 * How the composed sky looks to the interface drawn over it, once per minute frame: the sun altitude,
 * the twilight glow, and the mean luminance of three bands of the picture (the top bar, the middle
 * rows, the dock at the bottom). The launcher's Home dims, shades and tints its UI by it.
 */
public final class SkyLight {
    /** Band edges as fractions of the height: top bar above TOP, dock below BOTTOM. */
    static final float TOP = 0.2f;
    static final float BOTTOM = 0.7f;
    private static final int SAMPLE_W = Palette.SAMPLE_W;
    private static final int SAMPLE_H = Palette.SAMPLE_H;

    public final double sunAlt;
    public final int glowColor;
    public final float glowStrength;
    /** Mean luminance, 0 (black) to 1 (white), of the top, middle and bottom bands. */
    public final float top;
    public final float middle;
    public final float bottom;
    /** Where the sun's disc shows on the surface, in pixels; NaN when it does not show. */
    public final float sunX;
    public final float sunY;
    /** The frame's colours for Home's tiles; null in tests that build a light by hand. */
    public final Palette palette;

    public SkyLight(double sunAlt, int glowColor, float glowStrength, float top, float middle, float bottom,
                    float sunX, float sunY) {
        this(sunAlt, glowColor, glowStrength, top, middle, bottom, sunX, sunY, null);
    }

    SkyLight(double sunAlt, int glowColor, float glowStrength, float top, float middle, float bottom,
             float sunX, float sunY, Palette palette) {
        this.sunAlt = sunAlt;
        this.glowColor = glowColor;
        this.glowStrength = glowStrength;
        this.top = top;
        this.middle = middle;
        this.bottom = bottom;
        this.sunX = sunX;
        this.sunY = sunY;
        this.palette = palette;
    }

    /** Worker thread: measures {@code frame} on a 48x27 copy, never the full frame. */
    static SkyLight measure(Bitmap frame, double sunAlt, Twilight.Glow glow, float sunX, float sunY) {
        Bitmap small = Bitmap.createScaledBitmap(frame, SAMPLE_W, SAMPLE_H, true);
        int[] pixels = new int[SAMPLE_W * SAMPLE_H];
        small.getPixels(pixels, 0, SAMPLE_W, 0, 0, SAMPLE_W, SAMPLE_H);
        small.recycle();
        int topRows = Math.round(SAMPLE_H * TOP);
        int bottomRow = Math.round(SAMPLE_H * BOTTOM);
        return new SkyLight(sunAlt, glow.color, glow.strength, band(pixels, 0, topRows),
                band(pixels, topRows, bottomRow), band(pixels, bottomRow, SAMPLE_H), sunX, sunY, Palette.of(pixels));
    }

    /** Mean Rec. 709 luminance of rows {@code from} to {@code to} (exclusive). */
    static float band(int[] pixels, int from, int to) {
        double sum = 0;
        for (int i = from * SAMPLE_W; i < to * SAMPLE_W; i++) {
            int c = pixels[i];
            sum += 0.2126 * ((c >> 16) & 0xFF) + 0.7152 * ((c >> 8) & 0xFF) + 0.0722 * (c & 0xFF);
        }
        int n = (to - from) * SAMPLE_W;
        return n == 0 ? 0 : (float) (sum / n / 255);
    }
}
