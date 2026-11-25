package com.gathin.tvhome;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.FloatPropertyCompat;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.recyclerview.widget.RecyclerView;

/**
 * The glass highlight: one slab, sized and rounded like the zoomed tile, that springs from tile to tile and
 * stays glued to its tile while the grid scrolls.
 */
final class GlassHighlight {
    /** GlassView's glow inset around the slab, in dp. */
    static final float PAD_DP = 6f;

    private final GlassView glass;
    private final FrameLayout root;
    private final RecyclerView grid;
    private final AppAdapter adapter;
    private final boolean animations;
    private final boolean advancedEffects;
    private final boolean reducedMotion;
    private final float density;
    private final SpringAnimation springX;
    private final SpringAnimation springY;
    // How far the grid has scrolled the glass. springY works without it, in grid content space, so a
    // scroll moves the glass in lockstep with its tile instead of becoming a moving spring target.
    private float scrollShift;
    private boolean shown;

    GlassHighlight(GlassView glass, FrameLayout root, RecyclerView grid, AppAdapter adapter, Config cfg, float density) {
        this.glass = glass;
        this.root = root;
        this.grid = grid;
        this.adapter = adapter;
        this.density = density;
        animations = cfg.animations;
        advancedEffects = cfg.animations && cfg.advancedEffects;
        reducedMotion = cfg.reducedMotion;
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (!shown) return;
                scrollShift -= dy;
                glass.setTranslationY(glass.getTranslationY() - dy);
            }
        });
        grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> grid.post(this::resnap));
        // Liquid feel: soft springs on the highlight's position.
        springX = new SpringAnimation(glass, DynamicAnimation.TRANSLATION_X);
        springY = new SpringAnimation(glass, new FloatPropertyCompat<View>("glassContentY") {
            @Override
            public float getValue(View v) {
                return v.getTranslationY() - scrollShift;
            }

            @Override
            public void setValue(View v, float value) {
                v.setTranslationY(value + scrollShift);
            }
        });
        for (SpringAnimation s : new SpringAnimation[]{springX, springY}) {
            if (reducedMotion) {
                // Stiff and almost critically damped: settles in a few frames instead of oscillating,
                // and stops once the highlight is within 1.5 px of its tile.
                s.setSpring(new SpringForce().setStiffness(1400f).setDampingRatio(0.95f));
                s.setMinimumVisibleChange(1.5f);
            } else {
                s.setSpring(new SpringForce().setStiffness(advancedEffects ? 320f : 260f)
                        .setDampingRatio(advancedEffects ? 0.76f : 0.58f));
            }
        }
    }

    /** Moves the glass over a focused tile's card and returns the tile's rect in root coordinates. */
    Rect moveTo(View card) {
        Rect r = tileRect(card);
        float pad = PAD_DP * density;
        float scale = adapter.focusScale();
        float w = card.getWidth() * scale + 2 * pad;
        float h = card.getHeight() * scale + 2 * pad;
        float x = r.exactCenterX() - w / 2f;
        float y = glassY(r, h);

        ViewGroup.LayoutParams lp = glass.getLayoutParams();
        if (lp.width != (int) w || lp.height != (int) h) {
            lp.width = (int) w;
            lp.height = (int) h;
            glass.setLayoutParams(lp);
            // GlassView draws its slab inset by pad, i.e. exactly over the zoomed tile: same corners as the tile.
            glass.setRadius(TileSize.cornerRadius(card.getWidth(), density) * scale);
        }
        if (!shown) {
            springX.cancel();
            springY.cancel();
            glass.setTranslationX(x);
            glass.setTranslationY(y);
            if (animations) glass.animate().alpha(1f).setDuration(reducedMotion ? 100 : 180).start();
            else glass.setAlpha(1f);
            shown = true;
        } else if (!animations) {
            springX.cancel();
            springY.cancel();
            glass.setTranslationX(x);
            glass.setTranslationY(y);
        } else {
            springX.animateToFinalPosition(x);
            springY.animateToFinalPosition(y - scrollShift);
        }
        return r;
    }

    /** Tile rect in root coordinates, using layout positions (ignores the scale animation). */
    private Rect tileRect(View card) {
        Rect r = new Rect(0, 0, card.getWidth(), card.getHeight());
        root.offsetDescendantRectToMyCoords(card, r);
        return r;
    }

    private float glassY(Rect tile, float glassHeight) {
        return tile.exactCenterY() - glassHeight / 2f - (advancedEffects ? 4f * density : 0f);
    }

    /**
     * Puts a resting highlight back over its tile after the grid moved without a scroll event: at boot the
     * display mode and the banners settle after the first focus, and the dock lands lower than it was.
     */
    private void resnap() {
        if (!shown || springX.isRunning() || springY.isRunning()) return;
        View focused = grid.getFocusedChild();
        View card = focused != null ? focused.findViewById(R.id.card) : null;
        if (card == null || !card.hasFocus() && !card.isFocused()) return;
        Rect r = tileRect(card);
        float x = r.exactCenterX() - glass.getWidth() / 2f;
        float y = glassY(r, glass.getHeight());
        if (Math.abs(x - glass.getTranslationX()) < 1 && Math.abs(y - glass.getTranslationY()) < 1) return;
        glass.setTranslationX(x);
        glass.setTranslationY(y);
    }

    void hide() {
        if (!shown) return;
        shown = false;
        glass.animate().cancel();
        if (animations) glass.animate().alpha(0f).setDuration(160).start();
        else glass.setAlpha(0f);
    }

    /** Gone at once, also out of a fade still running: the tiles are about to be rebuilt and focus restored. */
    void clear() {
        glass.animate().cancel();
        glass.setAlpha(0f);
        shown = false;
    }
}
