package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * One 8-bit gray map of a sky pack (sky.png or depth.png, 960x540) as an alpha bitmap, plus the bytes for
 * reading single points: the sky mask hides the bodies, the stars and the clouds behind the land, and the
 * inverted depth map weights the fog toward the far parts of the picture.
 *
 * Kept at the pack's 960x540: a quarter of the screen's pixels, stretched with filtering, is enough for
 * soft edges. The crop maps it onto any surface the same way as the pictures.
 */
final class SkyMask {
    private static final Paint KEEP = mode(PorterDuff.Mode.DST_IN);
    private static final Paint REMOVE = mode(PorterDuff.Mode.DST_OUT);

    final Bitmap bitmap;
    private final byte[] values;
    private final int width;
    private final int height;
    private final float[] crop;
    private final Rect source;

    private SkyMask(Bitmap bitmap, byte[] values, int width, int height, float[] crop) {
        this.bitmap = bitmap;
        this.values = values;
        this.width = width;
        this.height = height;
        this.crop = crop;
        source = new Rect(Math.round(crop[0] * width), Math.round(crop[1] * height),
                Math.round(crop[2] * width), Math.round(crop[3] * height));
    }

    /** The gray PNG as alpha; {@code invert} turns 255 into 0. Null when the file does not decode. */
    static SkyMask load(File png, boolean invert, float[] crop) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap gray = BitmapFactory.decodeFile(png.getPath(), options);
        if (gray == null) return null;
        int w = gray.getWidth();
        int h = gray.getHeight();
        int[] pixels = new int[w * h];
        gray.getPixels(pixels, 0, w, 0, 0, w, h);
        gray.recycle();
        byte[] values = new byte[w * h];
        for (int i = 0; i < pixels.length; i++) {
            int v = (pixels[i] >> 16) & 0xFF;
            values[i] = (byte) (invert ? 255 - v : v);
        }
        Bitmap alpha = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8);
        // Skia pads alpha rows to 4 bytes; the pack's 960 needs none, an odd width would scramble the copy.
        if (alpha.getRowBytes() != w) {
            alpha.recycle();
            return null;
        }
        alpha.copyPixelsFromBuffer(ByteBuffer.wrap(values));
        return new SkyMask(alpha, values, w, h, crop);
    }

    /** The value, 0 to 1, under surface point x, y of a {@code surfaceW} x {@code surfaceH} surface. */
    float at(float x, float y, int surfaceW, int surfaceH) {
        int u = column(x, surfaceW);
        int v = row(y, surfaceH);
        if (u < 0 || v < 0 || u >= width || v >= height) return 0;
        return (values[v * width + u] & 0xFF) / 255f;
    }

    /** The map column under surface x. */
    private int column(float x, int surfaceW) {
        return (int) ((crop[0] + x / surfaceW * (crop[2] - crop[0])) * width);
    }

    /** The map row under surface y. */
    private int row(float y, int surfaceH) {
        return (int) ((crop[1] + y / surfaceH * (crop[3] - crop[1])) * height);
    }

    /**
     * The mean, 0 to 1, of the map pixels within {@code radius} of surface point x, y: the map blurred a
     * little. Points on the surface's edge read the map's edge.
     */
    float mean(float x, float y, int surfaceW, int surfaceH, int radius) {
        int u = column(x, surfaceW);
        int v = row(y, surfaceH);
        int sum = 0;
        int n = 0;
        for (int dv = -radius; dv <= radius; dv++) {
            int line = Math.max(0, Math.min(height - 1, v + dv)) * width;
            for (int du = -radius; du <= radius; du++) {
                sum += values[line +Math.max(0, Math.min(width - 1, u + du))] & 0xFF;
                n++;
            }
        }
        return sum / (255f * n);
    }

    /**
     * The map's part on the surface as an ARGB bitmap (the gray in alpha), for a mesh draw: drawBitmapMesh
     * takes no source rect.
     */
    Bitmap surfaceCopy() {
        Bitmap copy = Bitmap.createBitmap(source.width(), source.height(), Bitmap.Config.ARGB_8888);
        new Canvas(copy).drawBitmap(bitmap, source, new Rect(0, 0, source.width(), source.height()), null);
        return copy;
    }

    /** Stretches the map over {@code dst}; with an Xfermode in {@code paint} it masks what is under it. */
    void draw(Canvas canvas, RectF dst, Paint paint) {
        canvas.drawBitmap(bitmap, source, dst, paint);
    }

    /** The map as a shader stretched over a {@code surfaceW} x {@code surfaceH} surface, for ComposeShader masks. */
    Shader shader(int surfaceW, int surfaceH) {
        BitmapShader shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix matrix = new Matrix();
        matrix.setTranslate(-source.left, -source.top);
        matrix.postScale(surfaceW / (float) source.width(), surfaceH / (float) source.height());
        shader.setLocalMatrix(matrix);
        return shader;
    }

    /** Keeps what is under the white of the map, clears the rest (DST_IN). */
    void keep(Canvas canvas, RectF dst) {
        draw(canvas, dst, KEEP);
    }

    /** Clears what is under the white of the map, keeps the rest (DST_OUT). */
    void remove(Canvas canvas, RectF dst) {
        draw(canvas, dst, REMOVE);
    }

    /** A bitmap paint that draws with {@code mode}; SunRays draws its shine with one too. */
    static Paint mode(PorterDuff.Mode mode) {
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setXfermode(new PorterDuffXfermode(mode));
        return paint;
    }

    void recycle() {
        bitmap.recycle();
    }
}
