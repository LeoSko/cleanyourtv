package com.gathin.tvhome;

import android.content.ComponentName;
import android.graphics.drawable.Drawable;

/** One tile on Home: an app, a module card standing in for one, the "Default home" shortcut or a free dock slot. */
final class TileEntry {
    static final int APP = 0, HOME_SETTINGS = 1, CARD = 2, EMPTY = 3;

    final int kind;
    final String label;
    final ComponentName component;
    final String pkg;
    final Drawable banner;
    final Drawable icon;
    /** Text under the tile when it is focused in the grid: the label, plus the caption for a card. */
    final String name;
    /** Ambient glow colour; 0 until sampled from the banner, or the card's accent from the start. */
    int ambient;
    /** The drawn tile (theme tile_art) shown instead of the banner; null without it. */
    TileArt art;

    TileEntry(String label, ComponentName component, Drawable banner, Drawable icon) {
        this(APP, label, component, banner, icon, null, 0);
    }

    TileEntry(int kind, String label, ComponentName component, Drawable banner, Drawable icon, String caption, int accent) {
        this.kind = kind;
        this.label = label;
        this.component = component;
        this.pkg = component.getPackageName();
        this.banner = banner;
        this.icon = icon;
        this.name = caption == null ? label : label + " \u00B7 " + caption;
        this.ambient = accent;
    }
}
