package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.view.View;

import com.gathin.sky.Palette;

import java.util.Locale;

/**
 * A tile drawn by Home instead of the app's banner (theme tile_art, FLEET-501): frosted glass, the background
 * under the tile stretched from its tiny sample so it blurs, darkened by the background's deep colour as far as
 * the picture is bright, and in its middle the app's line mark (Glyphs) in a light colour with one
 * part in the background's key colour. An app without a mark shows its initial in a ring.
 */
final class TileArt extends Drawable {
    /** The mark's square as a share of the tile height. */
    private static final float MARK = 0.54f;
    /** Stroke width on the mark's 24-unit square. */
    private static final float STROKE = 1.6f;

    private final String pkg;
    private final String label;
    private final Typeface font;
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accent = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix frostMatrix = new Matrix();
    private final int[] at = new int[2];
    private Palette palette;
    private Bitmap backdrop;
    /** The glass, its sheen and the glow behind the mark, for the current bounds and palette. */
    private Shader glass, sheen, glow;

    TileArt(String pkg, String label, Typeface font, Palette palette, Bitmap backdrop) {
        this.pkg = pkg;
        this.label = label;
        this.font = font;
        this.palette = palette;
        this.backdrop = backdrop;
        fillPaint.setFilterBitmap(true);
        for (Paint p : new Paint[]{line, accent}) {
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(STROKE);
        }
        line.setStyle(Paint.Style.STROKE);
        accent.setStyle(Paint.Style.FILL_AND_STROKE);
    }

    /** The colours to draw with from now on. */
    void setPalette(Palette palette, Bitmap backdrop) {
        this.palette = palette;
        this.backdrop = backdrop;
        prepare();
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        prepare();
    }

    private void prepare() {
        Rect b = getBounds();
        int key = palette.key;
        int tint = mix(palette.deep, key, 0.22f);
        // Over the frost the tint darkens more on a bright picture, so the light marks keep their contrast.
        int alpha = backdrop == null ? 0xB0 : Math.round(255 * (0.22f + 0.5f * palette.luminance()));
        glass = new LinearGradient(b.left, b.top, b.left, b.bottom,
                (mix(tint, 0xFFFFFFFF, 0.12f) & 0xFFFFFF) | (Math.max(0, alpha - 0x18) << 24),
                (tint & 0xFFFFFF) | (alpha << 24), Shader.TileMode.CLAMP);
        sheen = new LinearGradient(b.left, b.top, b.left + b.width() * 0.6f, b.top + b.height() * 0.8f,
                0x26FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
        glow = new RadialGradient(b.exactCenterX(), b.exactCenterY(), Math.max(1f, b.height() * MARK),
                (key & 0xFFFFFF) | 0x38000000, key & 0xFFFFFF, Shader.TileMode.CLAMP);
        line.setColor(mix(key, 0xFFFFFFFF, 0.78f));
        accent.setColor(mix(key, 0xFFFFFFFF, 0.12f));
    }

    @Override
    public void draw(Canvas canvas) {
        if (glass == null) prepare();
        Rect b = getBounds();
        frost(canvas, b);
        fillPaint.setShader(glass);
        canvas.drawRect(b, fillPaint);
        fillPaint.setShader(sheen);
        canvas.drawRect(b, fillPaint);
        fillPaint.setShader(glow);
        float side = b.height() * MARK;
        canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), side, fillPaint);
        fillPaint.setShader(null);
        canvas.save();
        canvas.translate(b.exactCenterX() - side / 2, b.exactCenterY() - side / 2);
        canvas.scale(side / 24f, side / 24f);
        if (!Glyphs.draw(canvas, pkg, line, accent)) monogram(canvas);
        canvas.restore();
    }

    /** The background under the tile, from the tiny sample stretched to the screen: bilinear, so blurred. */
    private void frost(Canvas canvas, Rect b) {
        if (backdrop == null || !(getCallback() instanceof View)) return;
        View view = (View) getCallback();
        view.getLocationOnScreen(at);
        DisplayMetrics screen = view.getResources().getDisplayMetrics();
        frostMatrix.setScale(screen.widthPixels / (float) backdrop.getWidth(), screen.heightPixels / (float) backdrop.getHeight());
        frostMatrix.postTranslate(b.left - at[0], b.top - at[1]);
        canvas.save();
        canvas.clipRect(b);
        canvas.drawBitmap(backdrop, frostMatrix, fillPaint);
        canvas.restore();
    }

    /** The name's first letter in a ring, for an app Glyphs has no mark for. */
    private void monogram(Canvas c) {
        c.drawCircle(12, 12, 10, line);
        accent.setTypeface(font);
        accent.setTextAlign(Paint.Align.CENTER);
        accent.setTextSize(11);
        accent.setStyle(Paint.Style.FILL);
        String letter = label.isEmpty() ? "?"
                : label.substring(0, label.offsetByCodePoints(0, 1)).toUpperCase(Locale.getDefault());
        c.drawText(letter, 12, 12 - (accent.descent() + accent.ascent()) / 2, accent);
        accent.setStyle(Paint.Style.FILL_AND_STROKE);
    }

    @Override
    public void setAlpha(int alpha) {
        fillPaint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        fillPaint.setColorFilter(filter);
        line.setColorFilter(filter);
        accent.setColorFilter(filter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    /** {@code a} moved toward {@code b} by {@code t}, opaque. */
    static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return 0xFF000000 | r << 16 | g << 8 | bl;
    }
}
