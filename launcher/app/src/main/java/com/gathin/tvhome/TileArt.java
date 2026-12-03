package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;

import com.gathin.sky.Palette;

/**
 * A tile drawn by Home instead of the app's banner (theme tile_art, FLEET-501): the theme's crystal icon for the
 * app (icons/&lt;package&gt;.png, made by AI from the app's logo) with no tile behind it, so the background shows
 * around it. The icon is grey; Home maps its light onto the background's colours, and maps it again when they
 * change. An app the theme has no icon for (a new install) gets the same look from its own launcher icon: its plate
 * cut away, the rest cropped and mapped onto the same colours.
 */
final class TileArt extends Drawable {
    /** The icon's height as a share of the tile height. */
    private static final float SIZE = 0.8f;
    /** Below this mean luminance of the picture the key colour darkens, so the icons do not glare at night. */
    private static final float DARK = 0.35f;
    /** The side, in pixels, an app's own icon is drawn at before it is cut out. */
    private static final int ICON = 192;
    /** How far, as an RGB distance, a pixel may be from the plate's colour and still count as plate. */
    private static final int PLATE = 48;

    /** The theme's grey icon: deep to key to near white. */
    static final int THEME = 0;
    /** An app's own icon cut out: deep to key, so a flat light logo does not glare white. */
    static final int OWN = 1;
    /** A logo the home PC drew for this background: its own colours, darkened on a dark picture. */
    static final int DRAWN = 2;

    /** A drawn logo's shadow: its blur radius and its offset down, as shares of the logo's side. */
    private static final float SHADOW_BLUR = 0.06f;
    private static final float SHADOW_DROP = 0.03f;
    private static final int SHADOW = 0xB0000000;

    private final Bitmap source;
    private final int kind;
    /** A drawn logo's soft dark shadow, so it stands out from the picture it was drawn in the style of; else null. */
    private final Bitmap shadow;
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF shadowPlace = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF place = new RectF();
    private Bitmap tinted;
    private int key;
    private int deep;

    TileArt(Bitmap source, Palette palette, int kind) {
        this.source = source;
        this.kind = kind;
        shadow = kind == DRAWN ? shadowOf(source) : null;
        shadowPaint.setColor(SHADOW);
        setPalette(palette);
    }

    /** The colours to draw with from now on. */
    void setPalette(Palette palette) {
        deep = palette.deep;
        key = mix(palette.key, palette.deep, Math.max(0f, DARK - palette.luminance()));
        int w = source.getWidth(), h = source.getHeight();
        int[] px = new int[w * h];
        source.getPixels(px, 0, w, 0, 0, w, h);
        if (tinted == null) tinted = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        float dark = Math.max(0f, DARK - palette.luminance());
        tinted.setPixels(kind == DRAWN ? dim(px, deep, dark) : tint(px, key, deep, kind == THEME), 0, w, 0, 0, w, h);
        invalidateSelf();
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        float side = b.height() * SIZE;
        float scale = Math.min(side / tinted.getHeight(), b.width() * SIZE / tinted.getWidth());
        float w = tinted.getWidth() * scale, h = tinted.getHeight() * scale;
        place.set(b.exactCenterX() - w / 2, b.exactCenterY() - h / 2, b.exactCenterX() + w / 2, b.exactCenterY() + h / 2);
        if (shadow != null) {
            float grow = (shadow.getWidth() - tinted.getWidth()) / 2f * scale, drop = h * SHADOW_DROP;
            shadowPlace.set(place.left - grow, place.top - grow + drop, place.right + grow, place.bottom + grow + drop);
            canvas.drawBitmap(shadow, null, shadowPlace, shadowPaint);
        }
        canvas.drawBitmap(tinted, null, place, paint);
    }

    /** The alpha of {@code logo} blurred, on a canvas grown by the blur on each side. */
    private static Bitmap shadowOf(Bitmap logo) {
        int r = Math.max(1, Math.round(Math.max(logo.getWidth(), logo.getHeight()) * SHADOW_BLUR));
        Bitmap out = Bitmap.createBitmap(logo.getWidth() + 2 * r, logo.getHeight() + 2 * r, Bitmap.Config.ALPHA_8);
        Paint blur = new Paint(Paint.ANTI_ALIAS_FLAG);
        blur.setMaskFilter(new BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL));
        new Canvas(out).drawBitmap(logo.extractAlpha(), r, r, blur);
        return out;
    }

    /**
     * The app's own launcher icon as a grey-ready cut-out: an adaptive icon's foreground, else the whole icon with
     * the plate around the logo cleared, cropped to what is left.
     */
    static Bitmap cutOut(Drawable shown) {
        // A private copy: new bounds on the drawable a view shows would move it there too.
        Drawable icon = shown.getConstantState() != null ? shown.getConstantState().newDrawable().mutate() : shown;
        Drawable front = icon instanceof AdaptiveIconDrawable ? ((AdaptiveIconDrawable) icon).getForeground() : null;
        int[] px = front != null ? render(front, true) : null;
        if (px == null || opaque(px) < px.length / 30) px = clearPlate(render(icon, false), ICON);
        int[] box = box(px, ICON);
        Bitmap all = Bitmap.createBitmap(px, ICON, ICON, Bitmap.Config.ARGB_8888);
        return Bitmap.createBitmap(all, box[0], box[1], box[2] - box[0], box[3] - box[1]);
    }

    /** {@code d} drawn at ICON pixels; an adaptive layer is drawn at 1.5 times so its visible 72 of 108 fill it. */
    private static int[] render(Drawable d, boolean layer) {
        Bitmap bmp = Bitmap.createBitmap(ICON, ICON, Bitmap.Config.ARGB_8888);
        int pad = layer ? ICON / 4 : 0;
        d.setBounds(-pad, -pad, ICON + pad, ICON + pad);
        d.draw(new Canvas(bmp));
        int[] px = new int[ICON * ICON];
        bmp.getPixels(px, 0, ICON, 0, 0, ICON, ICON);
        bmp.recycle();
        return px;
    }

    private static int opaque(int[] px) {
        int n = 0;
        for (int c : px) if ((c >>> 24) > 128) n++;
        return n;
    }

    /**
     * The {@code side}-pixel square icon {@code px} with its plate cleared: the pixels reached from the edge, over
     * transparent ones and ones near the plate's colour. The plate's colour is the first opaque pixel met on rays
     * from the edge to the centre, when most rays meet the same one. A cut that leaves almost nothing keeps the icon.
     */
    static int[] clearPlate(int[] px, int side) {
        int plate = plateColour(px, side);
        if (plate == 0) return px;
        int[] out = px.clone();
        int[] stack = new int[out.length];
        int top = 0;
        for (int i = 0; i < out.length; i++) {
            int x = i % side, y = i / side;
            if ((x == 0 || y == 0 || x == side - 1 || y == side - 1) && near(out[i], plate)) {
                out[i] = 0;
                stack[top++] = i;
            }
        }
        while (top > 0) {
            int i = stack[--top], x = i % side;
            for (int j : new int[]{x > 0 ? i - 1 : -1, x < side - 1 ? i + 1 : -1, i - side, i + side}) {
                if (j >= 0 && j < out.length && out[j] != 0 && near(out[j], plate)) {
                    out[j] = 0;
                    stack[top++] = j;
                }
            }
        }
        return opaque(out) * 20 < opaque(px) ? px : out;
    }

    /** The box {left, top, right, bottom} of the visible pixels of the square {@code px}; all of it when none are. */
    static int[] box(int[] px, int side) {
        int[] box = {side, side, 0, 0};
        for (int i = 0; i < px.length; i++) {
            if ((px[i] >>> 24) <= 16) continue;
            int x = i % side, y = i / side;
            box[0] = Math.min(box[0], x);
            box[1] = Math.min(box[1], y);
            box[2] = Math.max(box[2], x + 1);
            box[3] = Math.max(box[3], y + 1);
        }
        return box[2] > box[0] ? box : new int[]{0, 0, side, side};
    }

    /** The colour 6 of 8 rays from the edge to the centre meet first; 0 when they do not agree. */
    private static int plateColour(int[] px, int side) {
        int[] hits = new int[8];
        int c = side / 2;
        for (int k = 0; k < 8; k++) {
            int dx = new int[]{1, 1, 0, -1, -1, -1, 0, 1}[k], dy = new int[]{0, 1, 1, 1, 0, -1, -1, -1}[k];
            for (int s = c - 1; s > 0 && hits[k] == 0; s--) {
                int p = px[(c - dy * s) * side + (c - dx * s)];
                if ((p >>> 24) >= 200) hits[k] = p | 0xFF000000;
            }
        }
        for (int h : hits) {
            int agree = 0;
            for (int o : hits) if (h != 0 && o != 0 && near(o, h)) agree++;
            if (agree >= 6) return h;
        }
        return 0;
    }

    private static boolean near(int c, int plate) {
        if ((c >>> 24) < 200) return true;
        int dr = ((c >> 16) & 0xFF) - ((plate >> 16) & 0xFF);
        int dg = ((c >> 8) & 0xFF) - ((plate >> 8) & 0xFF);
        int db = (c & 0xFF) - (plate & 0xFF);
        return dr * dr + dg * dg + db * db < PLATE * PLATE;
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
     * range, goes from {@code deep} to {@code key} and, with {@code glare}, in its brightest part on to near
     * white; alpha is kept.
     */
    static int[] tint(int[] px, int key, int deep, boolean glare) {
        int[] count = new int[256];
        int seen = 0;
        for (int c : px) {
            if ((c >>> 24) > 128) {
                count[light(c)]++;
                seen++;
            }
        }
        int lo = level(count, seen * 0.02f), hi = Math.max(lo + 1, level(count, seen * 0.995f));
        boolean flat = hi - lo < 24;
        int white = 0xFFFAFAFA;
        int[] out = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            // A flat one-colour logo has no light range to spread: it takes the key colour.
            float t = flat ? 0.7f : Math.max(0f, Math.min(1f, (light(px[i]) - lo) / (float) (hi - lo)));
            int rgb = !glare ? mix(deep, key, Math.min(1f, t / 0.7f))
                    : t < 0.7f ? mix(deep, key, t / 0.7f) : mix(key, white, (t - 0.7f) / 0.3f);
            out[i] = (px[i] & 0xFF000000) | (rgb & 0xFFFFFF);
        }
        return out;
    }

    /** The ARGB {@code px} moved toward {@code deep} by {@code t}; alpha is kept. */
    static int[] dim(int[] px, int deep, float t) {
        int[] out = new int[px.length];
        for (int i = 0; i < px.length; i++) out[i] = (px[i] & 0xFF000000) | (mix(px[i], deep, t) & 0xFFFFFF);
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
