package com.gathin.tvhome;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.gathin.sky.SkyLight;

/**
 * Home's UI under the live sky (FLEET-331): at night the tiles, the banners and the Continue cards dim to
 * about 73 % with a little less colour, the top bar to 85 %, and the top and bottom shade lighten so the
 * scene shows; by day the shade is lighter than the plain Home's too, so the sky keeps its colour (FLEET-362); on a bright picture the shade behind the text and the dock grows and the text gets a
 * shadow; the focus glass follows the light under it and takes a light tint of the twilight glow. The
 * dock's band, the glass's frosted fill and the focused app's colour wash go (FLEET-334): the sky is the
 * backdrop, the focus keeps its zoom and its outline. Without a live sky ({@link #show} with null)
 * everything returns to the plain look.
 *
 * Each change runs over two seconds. The dimming goes through layer paints (a ColorMatrix on the grid,
 * the Continue row, the top bar and the glass), so no view of its own changes; a full brightness drops
 * the layer again, so the plain Home costs nothing.
 */
final class Ambient {

    /** One look of the UI, every value 0 to 1; NEUTRAL is the plain Home. */
    static final class Look {
        /** Brightness and saturation of the tiles, banners and cards. */
        static final int TILES = 0;
        static final int SATURATION = 1;
        /** Brightness of the top bar: the clock, the text, the pills. */
        static final int TEXT = 2;
        /** Shade alpha at the top, the middle and the bottom. */
        static final int SHADE_TOP = 3;
        static final int SHADE_MIDDLE = 4;
        static final int SHADE_BOTTOM = 5;
        /** Opacity of the focus glass, and how far it is tinted toward {@code tint}. */
        static final int GLASS = 6;
        static final int TINT = 7;
        /** Text shadow strength. */
        static final int SHADOW = 8;
        /** The dock band, the glass fill and the focused app's colour wash: 1 shown, 0 gone. */
        static final int PANELS = 9;
        private static final int SIZE = 10;

        final float[] v;
        final int tint;

        Look(int tint, float... v) {
            this.tint = tint;
            this.v = v;
        }

        Look toward(Look to, float t) {
            float[] mixed = new float[SIZE];
            for (int i = 0; i < SIZE; i++) mixed[i] = v[i] + (to.v[i] - v[i]) * t;
            return new Look(to.v[TINT] > 0 ? to.tint : tint, mixed);
        }

        boolean near(Look o) {
            float sum = 0;
            for (int i = 0; i < SIZE; i++) sum += Math.abs(v[i] - o.v[i]);
            return sum < 0.02f;
        }
    }

    /** DailyWallpaper's shade (0xB3, 0x4D, 0xC0), full tiles, glass and panels, no shadow. */
    static final Look NEUTRAL = new Look(0xFFFFFFFF, 1, 1, 1, 0.70f, 0.30f, 0.753f, 1, 0, 0, 1);
    private static final long FADE_MS = 2000;

    private final View grid;
    private final View topBar;
    private final View continueRow;
    private final GlassView glass;
    private final DockDecoration dock;
    private final View backdrop;
    private final GradientDrawable shade;
    private final TextView[] texts;
    private final float density;
    private final Paint tilesPaint = new Paint();
    private final Paint textPaint = new Paint();
    private final Paint glassPaint = new Paint();
    private Look shown = NEUTRAL;
    private Look target = NEUTRAL;
    private ValueAnimator fade;

    /** {@code continueRow} may be null (no YouTube history); {@code shade} is DailyWallpaper's. */
    Ambient(Activity activity, View shade, View continueRow, float density) {
        RecyclerView list = activity.findViewById(R.id.grid);
        grid = (View) list.getParent();
        dock = dockOf(list);
        topBar = (View) activity.findViewById(R.id.leftBlock).getParent();
        this.continueRow = continueRow;
        glass = activity.findViewById(R.id.glass);
        backdrop = activity.findViewById(R.id.ambient);
        this.shade = (GradientDrawable) shade.getBackground();
        int[] ids = {R.id.greeting, R.id.clock, R.id.ampm, R.id.weather, R.id.date, R.id.shamsiDate, R.id.heroName};
        texts = new TextView[ids.length];
        for (int i = 0; i < ids.length; i++) texts[i] = activity.findViewById(ids[i]);
        this.density = density;
    }

    /** The look for one live sky frame; null (no live sky) is the plain Home. */
    static Look look(SkyLight light) {
        if (light == null) return NEUTRAL;
        // From 2 degrees under the horizon to full night at -6, where the stars come out.
        float night = clamp((float) ((-light.sunAlt - 2) / 4));
        float topGlare = clamp((light.top - 0.45f) / 0.4f);
        float middleGlare = clamp((light.middle - 0.5f) / 0.4f);
        float bottomGlare = clamp((light.bottom - 0.45f) / 0.4f);
        return new Look(light.glowColor,
                1 - 0.27f * night, 1 - 0.15f * night, 1 - 0.15f * night,
                clamp(0.45f - 0.30f * night + 0.20f * topGlare),
                clamp(0.10f - 0.10f * night + 0.10f * middleGlare),
                clamp(0.55f - 0.30f * night + 0.15f * bottomGlare),
                clamp(0.85f - 0.25f * night + 0.15f * middleGlare + 0.15f * (1 - night)),
                light.glowStrength * 0.35f,
                clamp((light.top - 0.3f) / 0.4f),
                0);
    }

    /** Main thread: fades to the look of {@code light} over two seconds. */
    void show(SkyLight light) {
        Look next = look(light);
        if (next.near(target)) return;
        target = next;
        Look from = shown;
        if (fade != null) fade.cancel();
        fade = ValueAnimator.ofFloat(0f, 1f).setDuration(FADE_MS);
        fade.addUpdateListener(a -> apply(from.toward(next, (float) a.getAnimatedValue())));
        fade.start();
    }

    private void apply(Look look) {
        shown = look;
        float[] v = look.v;
        layer(grid, tilesPaint, v[Look.TILES], v[Look.SATURATION]);
        if (continueRow != null) layer(continueRow, tilesPaint, v[Look.TILES], v[Look.SATURATION]);
        layer(topBar, textPaint, v[Look.TEXT], 1);
        glassPaint.setColorFilter(new ColorMatrixColorFilter(glassMatrix(look)));
        glass.setLayerPaint(glassPaint);
        glass.setSlab(v[Look.PANELS]);
        if (dock != null) {
            dock.setFade(v[Look.PANELS]);
            grid.invalidate();
        }
        backdrop.setVisibility(v[Look.PANELS] > 0.5f ? View.VISIBLE : View.INVISIBLE);
        shade.setColors(new int[]{alpha(v[Look.SHADE_TOP]), alpha(v[Look.SHADE_MIDDLE]),
                alpha(v[Look.SHADE_MIDDLE]), alpha(v[Look.SHADE_BOTTOM])});
        float shadow = v[Look.SHADOW];
        for (TextView t : texts) {
            if (t != null) t.setShadowLayer(shadow * 6 * density, 0, shadow * density, alpha(shadow * 0.7f));
        }
    }

    private static DockDecoration dockOf(RecyclerView list) {
        for (int i = 0; i < list.getItemDecorationCount(); i++) {
            if (list.getItemDecorationAt(i) instanceof DockDecoration) return (DockDecoration) list.getItemDecorationAt(i);
        }
        return null;
    }

    /** A hardware layer with a brightness and saturation matrix, or no layer at all when both are full. */
    private static void layer(View view, Paint paint, float brightness, float saturation) {
        if (brightness > 0.995f && saturation > 0.995f) {
            if (view.getLayerType() != View.LAYER_TYPE_NONE) view.setLayerType(View.LAYER_TYPE_NONE, null);
            return;
        }
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(saturation);
        ColorMatrix dim = new ColorMatrix();
        dim.setScale(brightness, brightness, brightness, 1);
        m.postConcat(dim);
        paint.setColorFilter(new ColorMatrixColorFilter(m));
        if (view.getLayerType() == View.LAYER_TYPE_HARDWARE) view.setLayerPaint(paint);
        else view.setLayerType(View.LAYER_TYPE_HARDWARE, paint);
    }

    /** The glass's opacity, and its colours pulled toward the glow by the tint strength. */
    static float[] glassMatrix(Look look) {
        float k = look.v[Look.TINT];
        float keep = 1 - k;
        return new float[]{
                keep, 0, 0, 0, k * ((look.tint >> 16) & 0xFF),
                0, keep, 0, 0, k * ((look.tint >> 8) & 0xFF),
                0, 0, keep, 0, k * (look.tint & 0xFF),
                0, 0, 0, look.v[Look.GLASS], 0};
    }

    /** Black at alpha {@code a}, 0 to 1. */
    private static int alpha(float a) {
        return Math.round(clamp(a) * 255) << 24;
    }

    private static float clamp(float v) {
        return Math.max(0, Math.min(1, v));
    }
}
