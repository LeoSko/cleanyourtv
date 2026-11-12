package com.gathin.sky;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;

/** Decoding the big pictures (Bing's UHD source, the pack variants) no larger than the screen needs. */
public final class Bitmaps {
    private Bitmaps() {
    }

    /** Decodes at the largest power-of-two step that still covers width x height: UHD becomes 1920x1080. */
    public static Bitmap decode(File source, int width, int height) {
        if (!source.isFile()) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(source.getPath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (bounds.outWidth / (options.inSampleSize * 2) >= width
                && bounds.outHeight / (options.inSampleSize * 2) >= height) {
            options.inSampleSize *= 2;
        }
        return BitmapFactory.decodeFile(source.getPath(), options);
    }
}
