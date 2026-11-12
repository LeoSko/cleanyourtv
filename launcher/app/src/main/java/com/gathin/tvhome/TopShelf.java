package com.gathin.tvhome;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

/**
 * The top shelf over the dock: the focused dock app's name above the row and the ambient glow in its colour
 * behind the screen. With dock_row false only the glow shows, and it follows every tile.
 */
final class TopShelf {
    private final Activity activity;
    private final AppAdapter adapter;
    private final TextView name;
    private final View ambient;
    private final boolean animations;
    private final boolean advancedEffects;
    private final boolean reducedMotion;
    private final float density;
    private int ambientColor = -1;
    private ValueAnimator ambientAnimator;
    private boolean shown;

    TopShelf(Activity activity, AppAdapter adapter, Config cfg, float density) {
        this.activity = activity;
        this.adapter = adapter;
        this.density = density;
        animations = cfg.animations;
        advancedEffects = cfg.animations && cfg.advancedEffects;
        reducedMotion = cfg.reducedMotion;
        ambient = activity.findViewById(R.id.ambient);
        // The glow is one bitmap, so its alpha can be applied while drawing it. Otherwise every frame of
        // a fade renders it into a full-screen offscreen buffer first.
        ambient.forceHasOverlappingRendering(false);
        name = activity.findViewById(R.id.heroName);
        // dock_title false: the name above the dock never shows; the glow still follows the dock.
        if (!cfg.dockTitle) name.setVisibility(View.GONE);
    }

    /** Shows the dock app at position, its name resting just above the dock top (root coordinates). */
    void show(int position, float dockTopInRoot) {
        String label = adapter.labelAt(position);
        int color = adapter.ambientColorAt(position);
        float y = dockTopInRoot - 14 * density - 26 * density - name.getHeight();
        if (!animations || reducedMotion) {
            snap(label, color, y);
            return;
        }
        if (!shown) {
            stopAmbientAnimation();
            name.animate().cancel();
            ambient.animate().cancel();
            name.setText(label);
            name.setY(y);
            name.setTranslationX(0f);
            name.animate().alpha(1f).setDuration(260).start();
            setAmbient(color);
            ambient.animate().alpha(1f).setDuration(600).start();
            shown = true;
        } else if (!label.contentEquals(name.getText())) {
            slideTo(label, color, y);
        } else {
            name.setY(y);
        }
    }

    /**
     * Snaps the shelf instead of sliding and fading it: each of those frames repaints the
     * full-screen panel, and this path exists for the GPUs that cannot afford it.
     */
    private void snap(String label, int color, float y) {
        name.animate().cancel();
        ambient.animate().cancel();
        name.setText(label);
        name.setY(y);
        name.setTranslationX(0f);
        name.setAlpha(1f);
        setAmbient(color);
        if (!animations) {
            ambient.setAlpha(1f);
            shown = true;
        } else if (!shown) {
            ambient.setAlpha(0f);
            ambient.animate().alpha(1f).setDuration(160).start();
            shown = true;
        }
    }

    /** Another dock app: the name slides out and back in, and the glow changes colour. */
    private void slideTo(String label, int color, float y) {
        if (advancedEffects) name.animate().cancel();
        name.animate().alpha(0f).translationX(-12 * density).setDuration(120).withEndAction(() -> {
            name.setText(label);
            name.setY(y);
            name.setTranslationX(12 * density);
            name.animate().alpha(1f).translationX(0f).setDuration(200).start();
        }).start();
        if (advancedEffects) {
            transitionAmbient(color);
        } else if (color != ambientColor) {
            dipAndSwap(color, 200);
        }
    }

    /** Fades the glow down, swaps its colour and fades it back up. */
    private void dipAndSwap(int color, long dipMs) {
        ambient.animate().alpha(0.35f).setDuration(dipMs).withEndAction(() -> {
            setAmbient(color);
            ambient.animate().alpha(1f).setDuration(500).start();
        }).start();
    }

    /**
     * The glow is a small bitmap stretched over the screen: one texture. A full-screen radial
     * GradientDrawable is drawn on the CPU on Android 10, and a half-second fade then redraws
     * 1920×1080 every frame, at a few frames per second. It is painted once in white and tinted with the app's colour,
     * so changing apps neither repaints it on the CPU (about 11 ms) nor uploads it again.
     */
    private void setAmbient(int color) {
        if (color == ambientColor && ambient.getBackground() != null) return;
        ambientColor = color;
        BitmapDrawable glow = (BitmapDrawable) ambient.getBackground();
        if (glow == null) {
            int w = 480;
            int h = 270;
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setShader(new RadialGradient(
                    w * 0.32f, h * 0.42f, w * 0.62f,
                    new int[]{0x5CFFFFFF, 0x26FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.45f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            glow = new BitmapDrawable(activity.getResources(), bmp);
            glow.setGravity(Gravity.FILL);
            ambient.setBackground(glow);
        }
        // The default tint mode, SRC_IN, keeps the mask's alpha and takes the colour from the tint.
        glow.setTint(0xFF000000 | color);
    }

    private void transitionAmbient(int color) {
        // A rapid focus change continues from the colour actually displayed on screen.
        stopAmbientAnimation();
        ambient.animate().cancel();
        if (color == ambientColor) {
            ambient.animate().alpha(1f).setDuration(180).start();
            return;
        }
        ambient.animate().alpha(1f).setDuration(180).start();
        ambientAnimator = ValueAnimator.ofObject(new ArgbEvaluator(), ambientColor, color);
        ambientAnimator.setDuration(360);
        ambientAnimator.addUpdateListener(animation -> setAmbient((int) animation.getAnimatedValue()));
        ambientAnimator.start();
    }

    private void stopAmbientAnimation() {
        if (ambientAnimator != null) {
            ambientAnimator.cancel();
            ambientAnimator = null;
        }
    }

    /**
     * dock_row false: the glow behind the grid takes the focused tile's colour; the big name above the dock does not
     * show (every tile has its name underneath).
     */
    void glowOnly(int position) {
        int color = adapter.ambientColorAt(position);
        stopAmbientAnimation();
        name.animate().cancel();
        ambient.animate().cancel();
        name.setAlpha(0f);
        shown = false;
        if (!animations || reducedMotion) {
            setAmbient(color);
            ambient.setAlpha(1f);
            return;
        }
        if (color == ambientColor && ambient.getBackground() != null) {
            ambient.animate().alpha(1f).setDuration(300).start();
            return;
        }
        // The same dip-and-swap as the dock's top shelf.
        dipAndSwap(color, ambient.getAlpha() > 0.35f ? 200 : 0);
    }

    void hide() {
        if (!shown) return;
        stopAmbientAnimation();
        name.animate().cancel();
        ambient.animate().cancel();
        shown = false;
        if (animations) {
            name.animate().alpha(0f).setDuration(reducedMotion ? 100 : 160).start();
            ambient.animate().alpha(0f).setDuration(reducedMotion ? 140 : 300).start();
        } else {
            name.setAlpha(0f);
            ambient.setAlpha(0f);
        }
    }

    /** Hidden at once, without a fade: the tiles are about to be rebuilt and focus restored. */
    void clear() {
        shown = false;
        name.setAlpha(0f);
        ambient.setAlpha(0f);
    }

    /** Home is leaving the screen: no animation keeps running. */
    void pause() {
        stopAmbientAnimation();
        name.animate().cancel();
        ambient.animate().cancel();
    }
}
