package com.gathin.tvhome;

import android.graphics.Outline;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

/** One app tile's views, its rounded outline, and its motion when it takes or loses the focus. */
final class TileHolder extends RecyclerView.ViewHolder {
    final View card;
    final ImageView banner;
    final ImageView icon;
    final TextView label;
    final TextView name;
    final boolean animations;
    final boolean advancedEffects;
    final boolean reducedMotion;

    TileHolder(View v, AppAdapter.TileListener listener, boolean animations, boolean advancedEffects,
           boolean reducedMotion) {
        super(v);
        card = v.findViewById(R.id.card);
        banner = v.findViewById(R.id.banner);
        icon = v.findViewById(R.id.icon);
        label = v.findViewById(R.id.label);
        name = v.findViewById(R.id.name);
        this.animations = animations;
        this.advancedEffects = advancedEffects;
        this.reducedMotion = reducedMotion;

        final float density = v.getResources().getDisplayMetrics().density;
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                // 16dp at the design width, scaled down with the tile so small tiles keep the same shape.
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), TileSize.cornerRadius(view.getWidth(), density));
            }
        });
        card.setClipToOutline(true);

        card.setOnKeyListener((view, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode != KeyEvent.KEYCODE_DPAD_UP && keyCode != KeyEvent.KEYCODE_DPAD_DOWN
                    && keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            int pos = getBindingAdapterPosition();
            return listener != null && pos != RecyclerView.NO_POSITION && listener.onTileVerticalKey(pos, keyCode);
        });

        card.setOnFocusChangeListener((view, focused) -> {
            view.animate().cancel();
            banner.animate().cancel();
            name.animate().cancel();
            float scale = !animations ? 1f : advancedEffects ? 1.12f : 1.10f;
            float s = focused ? scale : 1f;
            if (!animations) {
                view.setScaleX(1f);
                view.setScaleY(1f);
                view.setTranslationY(0f);
                view.setTranslationZ(0f);
                banner.setScaleX(1f);
                banner.setScaleY(1f);
                name.setAlpha(focused ? 1f : 0f);
                name.setTranslationY(0f);
            } else if (reducedMotion) {
                view.animate().scaleX(s).scaleY(s)
                        .translationY(focused && advancedEffects ? -4f * density : 0f)
                        .translationZ(focused && advancedEffects ? 8f * density : 0f)
                        .setDuration(focused ? 120 : 80)
                        .setInterpolator(new DecelerateInterpolator())
                        .withLayer().start();
                name.animate().alpha(focused ? 1f : 0f).setDuration(100).start();
                // Same place as the full motion's slide ends: the layout's -6dp is only its starting point, and
                // left there the name overlaps the zoomed tile.
                // Only on focus: snapping it back to -6dp while it fades out would jump it up over the tile.
                if (focused) name.setTranslationY(density * 4f);
            } else {
                view.animate().scaleX(s).scaleY(s)
                        .translationY(focused && advancedEffects ? -4f * density : 0f)
                        .translationZ(focused && advancedEffects ? 8f * density : 0f)
                        .setDuration(advancedEffects ? (focused ? 220 : 170) : (focused ? 260 : 180))
                        .setInterpolator(new OvershootInterpolator(focused ? (advancedEffects ? 0.7f : 1.6f) : 0f))
                        .withLayer().start();
                if (advancedEffects) {
                    banner.animate().scaleX(focused ? 1.035f : 1f).scaleY(focused ? 1.035f : 1f)
                            .setDuration(280).start();
                }
                name.animate().alpha(focused ? 1f : 0f)
                        .translationY(focused ? density * 4f : -density * 6f)
                        .setDuration(220).start();
            }
            int pos = getBindingAdapterPosition();
            if (focused && listener != null && pos != RecyclerView.NO_POSITION) {
                listener.onTileFocused(pos, view);
            }
        });
    }

    /** A free dock slot: keeps its place in the row and the band, but shows nothing and takes no focus. */
    void showEmpty() {
        card.setVisibility(View.INVISIBLE);
        card.setFocusable(false);
        name.setVisibility(View.INVISIBLE);
        banner.setImageDrawable(null);
        icon.setImageDrawable(null);
        card.setOnClickListener(null);
        card.setOnLongClickListener(null);
    }

    /** Shows {@code e}: its drawn art, its banner, or its icon and label; {@code named} shows its name under it. */
    void show(TileEntry e, boolean named, float focusScale) {
        card.setVisibility(View.VISIBLE);
        card.setFocusable(true);
        name.setText(e.name);
        name.setVisibility(named ? View.VISIBLE : View.INVISIBLE);   // the dock has no labels
        boolean focused = card.isFocused();   // a rebind after reload() can hit the focused tile
        name.setAlpha(focused ? 1f : 0f);
        card.setScaleX(focused && animations ? focusScale : 1f);
        card.setScaleY(focused && animations ? focusScale : 1f);
        card.setTranslationY(focused && advancedEffects ? -4f * card.getResources().getDisplayMetrics().density : 0f);
        card.setTranslationZ(focused && advancedEffects ? 8f * card.getResources().getDisplayMetrics().density : 0f);
        banner.setScaleX(focused && advancedEffects ? 1.035f : 1f);
        banner.setScaleY(focused && advancedEffects ? 1.035f : 1f);
        // Drawn art is glass: the card's own dark fill must not show through it.
        card.setBackgroundResource(e.art != null ? 0 : R.drawable.tile_bg);
        if (e.art != null || e.banner != null) {
            banner.setImageDrawable(e.art != null ? e.art : e.banner);
            banner.setVisibility(View.VISIBLE);
            icon.setVisibility(View.GONE);
            label.setVisibility(View.GONE);
        } else {
            banner.setImageDrawable(null);
            banner.setVisibility(View.GONE);
            icon.setImageDrawable(e.icon);
            icon.setVisibility(View.VISIBLE);
            label.setText(e.label);
            label.setVisibility(View.VISIBLE);
        }
    }
}
