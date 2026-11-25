package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import com.gathin.sky.Palette;

import java.util.Locale;

/**
 * A tile drawn by Home instead of the app's banner (theme tile_art, FLEET-501): the theme's crystal icon for the
 * app (icons/&lt;package&gt;.png, made by AI from the app's logo) with no tile behind it, so the background shows
 * around it. The icon is grey; Home maps its light onto the background's colours, and maps it again when they
 * change. An app without an icon shows its initial in a ring in the same colours.
 */
final class TileArt extends Drawable {
    /** The icon's height as a share of the tile height. */
    private static final float SIZE = 0.8f;
    /** Below this mean luminance of the picture the key colour darkens, so the icons do not glare at night. */
    private static final float DARK = 0.35f;

    private final Bitmap source;
    private final String label;
    private final Typeface font;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF place = new RectF();
    private Bitmap tinted;
    private int key;
    private int deep;

    TileArt(Bitmap source, String label, Typeface font, Palette palette) {
        this.source = source;
        this.label = label;
        this.font = font;
        setPalette(palette);
    }

    /** The colours to draw with from now on. */
    void setPalette(Palette palette) {
        deep = palette.deep;
        key = mix(palette.key, palette.deep, Math.max(0f, DARK - palette.luminance()));
        if (source != null) {
            int w = source.getWidth(), h = source.getHeight();
            int[] px = new int[w * h];
            source.getPixels(px, 0, w, 0, 0, w, h);
            if (tinted == null) tinted = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            tinted.setPixels(tint(px, key, deep), 0, w, 0, 0, w, h);
        }
        invalidateSelf();
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        float side = b.height() * SIZE;
        if (tinted == null) {
            monogram(canvas, b.exactCenterX(), b.exactCenterY(), side / 2);
            return;
        }
        float scale = Math.min(side / tinted.getHeight(), b.width() * SIZE / tinted.getWidth());
        float w = tinted.getWidth() * scale, h = tinted.getHeight() * scale;
        place.set(b.exactCenterX() - w / 2, b.exactCenterY() - h / 2, b.exactCenterX() + w / 2, b.exactCenterY() + h / 2);
        canvas.drawBitmap(tinted, null, place, paint);
    }

    /** The name's first letter in a ring, for an app the theme has no icon for. */
    private void monogram(Canvas c, float x, float y, float r) {
        int alpha = paint.getAlpha();
        paint.setColor(key);
        paint.setAlpha(alpha);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(r * 0.12f);
        c.drawCircle(x, y, r * 0.9f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(font);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(r);
        String letter = label.isEmpty() ? "?"
                : label.substring(0, label.offsetByCodePoints(0, 1)).toUpperCase(Locale.getDefault());
        c.drawText(letter, x, y - (paint.descent() + paint.ascent()) / 2, paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    /**
     * A gradient map of the ARGB {@code px}: each pixel's light, stretched over the icon's own dark-to-light
     * range, goes from {@code deep} to {@code key} and in its brightest part on to near white; alpha is kept.
     */
    static int[] tint(int[] px, int key, int deep) {
        int[] count = new int[256];
        int seen = 0;
        for (int c : px) {
            if ((c >>> 24) > 128) {
                count[light(c)]++;
                seen++;
            }
        }
        int lo = level(count, seen * 0.02f), hi = Math.max(lo + 1, level(count, seen * 0.995f));
        int white = 0xFFFAFAFA;
        int[] out = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            float t = Math.max(0f, Math.min(1f, (light(px[i]) - lo) / (float) (hi - lo)));
            int rgb = t < 0.7f ? mix(deep, key, t / 0.7f) : mix(key, white, (t - 0.7f) / 0.3f);
            out[i] = (px[i] & 0xFF000000) | (rgb & 0xFFFFFF);
        }
        return out;
    }

    /** The light level (0-255) below which {@code share} of the counted pixels lie. */
    private static int level(int[] count, float share) {
        int sum = 0;
        for (int v = 0; v < 256; v++) {
            sum += count[v];
            if (sum >= share) return v;
        }
        return 255;
    }

    private static int light(int c) {
        return (54 * ((c >> 16) & 0xFF) + 183 * ((c >> 8) & 0xFF) + 19 * (c & 0xFF)) >> 8;
    }

    /** {@code a} moved toward {@code b} by {@code t}, opaque. */
    static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return 0xFF000000 | r << 16 | g << 8 | bl;
    }
}
