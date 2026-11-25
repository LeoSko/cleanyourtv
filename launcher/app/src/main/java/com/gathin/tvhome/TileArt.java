package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import com.gathin.sky.Palette;

import java.util.Locale;

/**
 * A tile drawn by Home instead of the app's banner (theme tile_art, FLEET-501): a dark glass in the
 * background's deep colour, the outline of the app's icon in the background's key colour, and the app's name
 * beside it. The mark keeps the logo's shape, so the app stays recognizable; its colours are the picture's.
 * An icon whose outline says nothing (a full square, a speck) gives the name's first letter in a ring.
 */
final class TileArt extends Drawable {
    /** Side of the square the icon is measured on. */
    static final int SIZE = 96;
    /** A mark covering less or more of its square than this is no outline: the monogram stands in. */
    private static final float MIN_COVER = 0.06f, MAX_COVER = 0.72f;

    private final Bitmap mark;
    private final String label;
    private final Typeface font;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Rect src = new Rect(0, 0, SIZE, SIZE);
    private final RectF dst = new RectF();
    private Palette palette;
    /** The fill, the glow and the mark's gradient for the current bounds and palette; built off the draw path. */
    private Shader fill, glow, ink;

    /** {@code mark} is an ALPHA_8 outline of SIZE x SIZE, or null for the monogram. */
    TileArt(Bitmap mark, String label, Typeface font, Palette palette) {
        this.mark = mark;
        this.label = label;
        this.font = font;
        this.palette = palette;
    }

    /** The colours to draw with from now on; the caller invalidates the view. */
    void setPalette(Palette palette) {
        this.palette = palette;
        prepare();
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        prepare();
    }

    private void prepare() {
        Rect b = getBounds();
        float h = b.height(), side = h * 0.56f;
        float cx = b.left + h * 0.16f + side / 2, cy = b.top + h / 2f;
        int deep = palette.deep, key = palette.key;
        fill = new LinearGradient(b.left, b.top, b.right, b.bottom, mix(deep, 0xFFFFFFFF, 0.10f),
                mix(deep, 0xFF000000, 0.25f), Shader.TileMode.CLAMP);
        glow = new RadialGradient(cx, cy, Math.max(1f, side * 1.1f), key & 0x55FFFFFF, key & 0x00FFFFFF,
                Shader.TileMode.CLAMP);
        ink = new LinearGradient(0, cy - side / 2, 0, cy + side / 2, mix(key, 0xFFFFFFFF, 0.45f), key,
                Shader.TileMode.CLAMP);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        float h = b.height();
        if (fill == null) prepare();
        paint.setShader(fill);
        canvas.drawRect(b, paint);
        float side = h * 0.56f;
        float cx = b.left + h * 0.16f + side / 2, cy = b.top + h / 2f;
        paint.setShader(glow);
        canvas.drawCircle(cx, cy, side * 1.1f, paint);
        paint.setShader(ink);
        dst.set(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2);
        if (mark != null) {
            canvas.drawBitmap(mark, src, dst, paint);
        } else {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(side * 0.07f);
            canvas.drawCircle(cx, cy, side * 0.46f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(font);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(side * 0.52f);
            String letter = label.isEmpty() ? "?" : label.substring(0, label.offsetByCodePoints(0, 1)).toUpperCase(Locale.getDefault());
            canvas.drawText(letter, cx, cy - (paint.descent() + paint.ascent()) / 2, paint);
        }
        paint.setShader(null);
        drawLabel(canvas, cx + side / 2 + h * 0.12f, b.right - h * 0.14f, cy, h, mix(palette.key, 0xFFFFFFFF, 0.8f));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, h * 0.012f));
        paint.setColor(0x33FFFFFF);
        canvas.drawLine(b.left, b.top + 0.5f, b.right, b.top + 0.5f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF000000);
    }

    /** The name between {@code left} and {@code right}: as large as fits down to a floor, then cut with an ellipsis. */
    private void drawLabel(Canvas canvas, float left, float right, float cy, float h, int color) {
        float room = right - left;
        if (room <= 0) return;
        paint.setTypeface(font);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(color);
        float size = h * 0.24f;
        paint.setTextSize(size);
        while (paint.measureText(label) > room && size > h * 0.15f) {
            size -= h * 0.01f;
            paint.setTextSize(size);
        }
        String text = label;
        while (text.length() > 1 && paint.measureText(text + "…") > room) text = text.substring(0, text.length() - 1);
        if (!text.equals(label)) text = text.trim() + "…";
        canvas.drawText(text, left, cy - (paint.descent() + paint.ascent()) / 2, paint);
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
        return PixelFormat.OPAQUE;
    }

    /** {@code a} moved toward {@code b} by {@code t}, opaque. */
    static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return 0xFF000000 | r << 16 | g << 8 | bl;
    }

    /**
     * The outline of an icon drawn on SIZE x SIZE ARGB {@code pixels}, as SIZE x SIZE alpha bytes fitted to the
     * square; null when the outline says nothing (see MIN_COVER, MAX_COVER).
     * Ground: the icon's plain background colour when its edge has one, else transparency. Every pixel far from
     * the ground is the mark; inside a dark mark a much lighter part (a white play triangle) is cut out.
     */
    static byte[] outline(int[] pixels) {
        int n = SIZE;
        int ground = ground(pixels);
        float[] body = new float[n * n];
        double dr = 0, dg = 0, db = 0, dw = 0;
        for (int i = 0; i < n * n; i++) {
            int c = pixels[i];
            float a = ((c >>> 24) & 0xFF) / 255f;
            float v = ground == 0 ? a : a * clamp((distance(c, ground) - 30) / 60f);
            body[i] = v;
            if (v > 0.5f) {
                dr += v * ((c >> 16) & 0xFF);
                dg += v * ((c >> 8) & 0xFF);
                db += v * (c & 0xFF);
                dw += v;
            }
        }
        if (dw == 0) return null;
        float markLum = luminance((int) (dr / dw), (int) (dg / dw), (int) (db / dw));
        float cover = 0;
        int minX = n, minY = n, maxX = -1, maxY = -1;
        for (int i = 0; i < n * n; i++) {
            int c = pixels[i];
            float lighter = luminance((c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF) - markLum;
            float hole = markLum < 0.6f ? clamp((lighter - 0.3f) / 0.2f) : 0;
            body[i] *= 1 - hole;
            cover += body[i];
            if (body[i] > 0.1f) {
                int x = i % n, y = i / n;
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
            }
        }
        cover /= n * n;
        if (cover < MIN_COVER || cover > MAX_COVER || maxX < minX) return null;
        return fit(body, minX, minY, maxX, maxY);
    }

    /** The mark's box scaled to fill the square, centred, keeping its proportions. */
    private static byte[] fit(float[] body, int minX, int minY, int maxX, int maxY) {
        int n = SIZE;
        float bw = maxX - minX + 1, bh = maxY - minY + 1;
        float scale = Math.min(n / bw, n / bh);
        float ox = (n - bw * scale) / 2, oy = (n - bh * scale) / 2;
        byte[] out = new byte[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int sx = (int) (minX + (x - ox) / scale), sy = (int) (minY + (y - oy) / scale);
                if (sx < minX || sx > maxX || sy < minY || sy > maxY) continue;
                out[y * n + x] = (byte) Math.round(body[sy * n + sx] * 255);
            }
        }
        return out;
    }

    /**
     * The icon's background colour: the usual colour of its opaque edge pixels when most of them agree; 0
     * (transparency) when the edge is mostly clear or has no one colour.
     */
    static int ground(int[] pixels) {
        int n = SIZE;
        int[] edge = new int[4 * n];
        int count = 0, clear = 0;
        int inset = 2;
        for (int i = inset; i < n - inset; i++) {
            int[] at = {inset * n + i, (n - 1 - inset) * n + i, i * n + inset, i * n + n - 1 - inset};
            for (int p : at) {
                int c = pixels[p];
                if (((c >>> 24) & 0xFF) < 128) clear++;
                else edge[count++] = c;
            }
        }
        if (count < clear) return 0;
        int best = 0, bestVotes = -1;
        for (int i = 0; i < count; i += 3) {
            int votes = 0;
            for (int j = 0; j < count; j++) if (distance(edge[i], edge[j]) < 40) votes++;
            if (votes > bestVotes) {
                bestVotes = votes;
                best = edge[i];
            }
        }
        return bestVotes >= count * 0.6f ? best | 0xFF000000 : 0;
    }

    private static float distance(int a, int b) {
        int dr = ((a >> 16) & 0xFF) - ((b >> 16) & 0xFF);
        int dg = ((a >> 8) & 0xFF) - ((b >> 8) & 0xFF);
        int db = (a & 0xFF) - (b & 0xFF);
        return (float) Math.sqrt(dr * dr + dg * dg + db * db);
    }

    private static float luminance(int r, int g, int b) {
        return (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f;
    }

    private static float clamp(float v) {
        return Math.max(0, Math.min(1, v));
    }
}
