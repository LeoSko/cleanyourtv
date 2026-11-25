package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;

import com.gathin.sky.Palette;

import java.io.File;
import java.util.Base64;

/**
 * What a tile shows: the app's banner (a theme's banners/&lt;package&gt;.png first), or with the theme's
 * tile_art the art drawn in the background's colours (TileArt), and the app colour for the glow behind it.
 */
final class TileImages {
    /** The tiles' colours before Home hears the background's: the last ones, kept over a restart. */
    private static final Palette FIRST = new Palette(0xFFF2EEE6, 0xFF202226);

    /** The frost bitmap's scale over the sample. */
    private static final int FROST = 4;

    private final Context ctx;
    private final File bannerDir;
    private final boolean art;
    private final SharedPreferences preferences;
    private final Typeface font;
    private Palette palette;
    /** The background's sample as a tiny bitmap: drawn stretched under each tile, it is the frost. */
    private Bitmap backdrop;

    TileImages(Context ctx, File bannerDir, boolean art) {
        this.ctx = ctx;
        this.bannerDir = bannerDir;
        this.art = art;
        preferences = ctx.getSharedPreferences("tile_art", Context.MODE_PRIVATE);
        font = art ? ctx.getResources().getFont(R.font.outfit_medium) : null;
        palette = new Palette(preferences.getInt("key", FIRST.key), preferences.getInt("deep", FIRST.deep),
                unpack(preferences.getString("sample", "")));
        backdrop = backdrop(palette);
    }

    /** The tile's banner: the theme's picture, else the app's own; null for an app without a wide one. */
    Drawable banner(PackageManager pm, ResolveInfo ri) {
        Drawable banner = themeBanner(ri.activityInfo.packageName);
        return banner != null ? banner : loadBanner(pm, ri);
    }

    /** The drawn tile for the app {@code pkg} named {@code label}; null when the theme keeps the banners. */
    TileArt art(String pkg, String label) {
        return art ? new TileArt(pkg, label, font, palette, backdrop) : null;
    }


    /** The background's colours for the drawn tiles; false when they look the same as before. */
    boolean setPalette(Palette fresh) {
        if (!art || fresh == null || fresh.near(palette)) return false;
        palette = fresh;
        backdrop = backdrop(fresh);
        preferences.edit().putInt("key", fresh.key).putInt("deep", fresh.deep).putString("sample", pack(fresh.sample))
                .apply();
        return true;
    }

    /** Whether the theme draws the tiles (tile_art). */
    boolean drawn() {
        return art;
    }

    Palette palette() {
        return palette;
    }

    Bitmap backdrop() {
        return backdrop;
    }

    /** The frost: the sample at four times its size, blurred, so the stretch to the screen shows no blocks. */
    private static Bitmap backdrop(Palette p) {
        int w = Palette.SAMPLE_W, h = Palette.SAMPLE_H;
        if (p.sample == null || p.sample.length != w * h) return null;
        Bitmap small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        small.setPixels(p.sample, 0, w, 0, 0, w, h);
        Bitmap big = Bitmap.createScaledBitmap(small, w * FROST, h * FROST, true);
        small.recycle();
        int[] px = new int[w * FROST * h * FROST];
        big.getPixels(px, 0, w * FROST, 0, 0, w * FROST, h * FROST);
        for (int pass = 0; pass < 3; pass++) px = Frost.blur(px, w * FROST, h * FROST, FROST);
        big.setPixels(px, 0, w * FROST, 0, 0, w * FROST, h * FROST);
        return big;
    }

    /** The sample as Base64 of its RGB bytes, for the preferences; empty for none. */
    static String pack(int[] sample) {
        if (sample == null) return "";
        byte[] bytes = new byte[sample.length * 3];
        for (int i = 0; i < sample.length; i++) {
            bytes[3 * i] = (byte) (sample[i] >> 16);
            bytes[3 * i + 1] = (byte) (sample[i] >> 8);
            bytes[3 * i + 2] = (byte) sample[i];
        }
        return Base64.getEncoder().encodeToString(bytes);
    }

    static int[] unpack(String text) {
        if (text.isEmpty()) return null;
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
        int[] sample = new int[bytes.length / 3];
        for (int i = 0; i < sample.length; i++) {
            sample[i] = 0xFF000000 | (bytes[3 * i] & 0xFF) << 16 | (bytes[3 * i + 1] & 0xFF) << 8 | (bytes[3 * i + 2] & 0xFF);
        }
        return sample;
    }

    /** A theme's banners/&lt;package&gt;.png in place of the app's own banner; null when there is none. */
    private Drawable themeBanner(String pkg) {
        if (bannerDir == null) return null;
        File file = new File(bannerDir, pkg + ".png");
        if (!file.isFile()) return null;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath());
        return bitmap != null ? new BitmapDrawable(ctx.getResources(), bitmap) : null;
    }

    private Drawable loadBanner(PackageManager pm, ResolveInfo ri) {
        int id = ri.activityInfo.banner;
        if (id == 0) id = ri.activityInfo.applicationInfo.banner;
        Drawable banner = null;
        if (id != 0) {
            try {
                Resources resources = pm.getResourcesForApplication(ri.activityInfo.applicationInfo);
                // Keep at least xhdpi detail rather than downsampling artwork before the focus zoom.
                int density = Math.max(DisplayMetrics.DENSITY_XHIGH, ctx.getResources().getDisplayMetrics().densityDpi);
                banner = resources.getDrawableForDensity(id, density, null);
            } catch (PackageManager.NameNotFoundException | Resources.NotFoundException ignored) {
            }
        }
        if (banner == null) banner = ri.activityInfo.loadBanner(pm);
        // A square "banner" counts as none: the tile shows the app's icon and name instead of a blur.
        return banner != null && isBannerShaped(banner.getIntrinsicWidth(), banner.getIntrinsicHeight()) ? banner : null;
    }

    /**
     * Some apps declare a small square image as their banner (Rockchip's Media Center ships a 64 px one). Cropped
     * over a 16:9 tile it is a blur. A drawable with no intrinsic size (a colour, a shape) still fills the tile.
     */
    static boolean isBannerShaped(int width, int height) {
        return width <= 0 || height <= 0 || width >= height * 1.4f;
    }

    /** A vivid colour sampled from {@code live}, for the app-colour glow; grey without one. */
    static int vividColor(Drawable live) {
        if (live == null) return 0xFF444444;
        // Draw a private copy: changing the bounds of the drawable an ImageView shows would blank the tile.
        Drawable d = live.getConstantState() != null ? live.getConstantState().newDrawable().mutate() : live;
        Rect saved = new Rect(d.getBounds());
        int n = 12;
        Bitmap bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, n, n);
        d.draw(c);
        d.setBounds(saved);
        int[] px = new int[n * n];
        bmp.getPixels(px, 0, n, 0, 0, n, n);
        bmp.recycle();
        float[] hsv = new float[3];
        int best = 0xFF444444;
        float bestScore = -1f;
        long r = 0, g = 0, b = 0;
        for (int p : px) {
            int pr = (p >> 16) & 0xFF, pg = (p >> 8) & 0xFF, pb = p & 0xFF;
            r += pr;
            g += pg;
            b += pb;
            int max = Math.max(pr, Math.max(pg, pb));
            int min = Math.min(pr, Math.min(pg, pb));
            float sat = max == 0 ? 0f : (max - min) / (float) max;
            float val = max / 255f;
            float score = sat * Math.min(1f, val * 1.4f);   // saturated and not too dark
            if (score > bestScore) {
                bestScore = score;
                best = p;
            }
        }
        if (bestScore < 0.25f) {   // nearly monochrome banner (e.g. white): use its average, lifted
            int avg = Color.rgb((int) (r / (n * n)), (int) (g / (n * n)), (int) (b / (n * n)));
            Color.colorToHSV(avg, hsv);
            hsv[2] = Math.max(hsv[2], 0.55f);
            return Color.HSVToColor(hsv);
        }
        Color.colorToHSV(best, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.1f);
        hsv[2] = Math.max(0.5f, hsv[2]);
        return Color.HSVToColor(hsv);
    }
}
