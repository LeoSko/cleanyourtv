package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.animation.AnimationUtils;
import android.view.animation.LayoutAnimationController;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * The app grid's layout: mirrored for rtl_app_grid, the library footer across a whole row, the dock row parked
 * low on the screen with rows_below_dock rows under it, and scrolls that bring a grid tile just on screen.
 */
final class HomeGridLayout extends GridLayoutManager {
    private final boolean rtl;
    private final boolean dockRow;
    private final boolean jumpScroll;
    private final boolean reducedMotion;
    private final int columns;
    private final float density;

    private HomeGridLayout(Context context, Config cfg, AppAdapter adapter, float density) {
        super(context, cfg.columns);
        this.density = density;
        columns = cfg.columns;
        dockRow = cfg.dockRow;
        reducedMotion = cfg.reducedMotion;
        jumpScroll = cfg.reducedMotion || !cfg.animations;
        // Mirror only the app grid; the header and other locales keep their own layouts.
        rtl = context.getResources().getBoolean(R.bool.rtl_app_grid);
        setSpanSizeLookup(new SpanSizeLookup() {
            @Override public int getSpanSize(int position) { return adapter.isLibraryAt(position) ? columns : 1; }
        });
    }

    /** Lays the grid out with this layout, its entry animation and the dock band, and shows adapter's tiles in it. */
    static HomeGridLayout install(RecyclerView grid, AppAdapter adapter, Config cfg, View shelfTitle, float density) {
        Context context = grid.getContext();
        HomeGridLayout layout = new HomeGridLayout(context, cfg, adapter, density);
        grid.setLayoutManager(layout);
        grid.setHasFixedSize(true);
        grid.setItemAnimator(null);
        if (cfg.animations) {
            int enterAnim = cfg.reducedMotion ? R.anim.tile_enter_reduced : R.anim.tile_enter;
            float enterDelay = cfg.reducedMotion ? 0f : 0.06f;
            grid.setLayoutAnimation(new LayoutAnimationController(
                    AnimationUtils.loadAnimation(context, enterAnim), enterDelay));
        }
        // After the adapter: the band's padding follows its focus scale.
        if (cfg.dockRow) grid.addItemDecoration(new DockDecoration(cfg.columns, density, cfg.dockOpacity, adapter.focusScale()));
        grid.setAdapter(adapter);
        padForDock(grid, cfg, shelfTitle, density);
        return layout;
    }

    /**
     * tvOS layout: push the dock row towards the bottom of the screen, leaving room for
     * rows_below_dock grid rows under it; the rest of the grid stays below until you press Down.
     */
    private static void padForDock(RecyclerView grid, Config cfg, View shelfTitle, float density) {
        int rowsBelowDock = cfg.rowsBelowDock;
        grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int h = b - t;
            // Item height follows the tile size, which follows the columns and the rows that must fit (AppAdapter.tileWidthPx).
            int inner = (r - l) - grid.getPaddingLeft() - grid.getPaddingRight();
            int tileW = AppAdapter.tileWidthPx(inner, h, cfg.columns, rowsBelowDock, cfg.dockTitle, cfg.dockRow, density);
            int itemH = AppAdapter.itemHeightPx(AppAdapter.tileHeightPx(tileW), density);
            int dockRow = itemH + (int) (AppAdapter.DOCK_EXTRA_DP * density);   // item height plus DockDecoration offsets
            int gridRows = itemH * rowsBelowDock;
            // Keep the hero below the header when the library is enabled on a short screen,
            // even when the theme requests an extra visible row below the dock.
            int shelfClearance = cfg.appLibrary ? shelfTitle.getMeasuredHeight() + (int) (40 * density) : 0;
            int want = Math.max(shelfClearance, h - dockRow - gridRows - (int) (AppAdapter.BOTTOM_ROOM_DP * density));
            // Where the rows cannot fit even at the smallest tile (3 rows with the title on), the title keeps its
            // room above the dock and the last rows run off the bottom instead of the title drawing over the clock.
            if (cfg.dockRow && cfg.dockTitle && rowsBelowDock > 0) want = Math.max(want, (int) (AppAdapter.TITLE_ROOM_DP * density));
            // No dock to push down: the grid starts at the top, with room for the first row's zoom and glass.
            if (!cfg.dockRow) want = (int) (AppAdapter.TOP_ROOM_DP * density);
            if (grid.getPaddingTop() != want) {
                grid.setPadding(grid.getPaddingLeft(), want, grid.getPaddingRight(), grid.getPaddingBottom());
            }
        });
    }

    /**
     * Parks the dock row on the grid's top padding line when the focused dock tile item is off it, and returns
     * how far the grid scrolls (0 when it stays put).
     */
    int parkDock(RecyclerView grid, View item) {
        int decoratedTop = item.getTop() - (int) (6 * density);
        int dy = decoratedTop - grid.getPaddingTop();
        // Scroll only when the row is actually off (more than 8dp), so a 1px mismatch does not start a scroll
        // on every dock move; reduced motion does it in one jump so it does not fight the highlight.
        if (Math.abs(dy) <= (int) (8 * density)) return 0;
        if (jumpScroll) grid.scrollBy(0, dy);
        else grid.smoothScrollBy(0, dy);
        return dy;
    }

    /** Scrolls a focused grid tile item just enough that the whole glass around it, not only the tile, is visible. */
    void showWithGlass(RecyclerView grid, View item) {
        float pad = GlassHighlight.PAD_DP * density;
        Rect want = new Rect(0, -(int) pad * 2, item.getWidth(), item.getHeight() + (int) pad);
        grid.requestChildRectangleOnScreen(item, want, reducedMotion);
    }

    @Override
    protected boolean isLayoutRTL() {
        return rtl;
    }

    /**
     * Every "bring this tile on screen" scroll lands here, both RecyclerView's own on focus and
     * onTileFocused's. The stock version treats the grid's top padding as the visible top, but that
     * padding only pushes the dock down the screen: grid rows scroll up into it. With the stock rule,
     * Up into a row above the padding dragged that row down to the padding line, cut it off at the
     * bottom of the screen and could scroll the focused tile out entirely, dropping focus into the
     * top bar. Grid tiles scroll just enough to show the rect between the grid's top edge and its
     * bottom; dock tiles are left to onTileFocused, which parks the dock row on the padding line.
     */
    @Override
    public boolean requestChildRectangleOnScreen(@NonNull RecyclerView parent, @NonNull View child,
                                                 @NonNull Rect rect, boolean immediate,
                                                 boolean focusedChildVisible) {
        if (dockRow && getPosition(child) < columns) return false;
        int top = child.getTop() + rect.top;
        int bottom = top + rect.height();
        // A row already fully on screen stays put, even inside the bottom padding (the last row
        // rows_below_dock leaves visible ends there). A row that has to scroll in still stops at the
        // padding line, clear of the screen edge.
        int limitBottom = getHeight() - getPaddingBottom();
        int dy;
        if (top < 0) dy = top;
        else if (bottom <= getHeight()) dy = 0;
        else dy = Math.min(top, bottom - limitBottom);
        if (dy == 0) return false;
        if (immediate || jumpScroll) parent.scrollBy(0, dy);
        else parent.smoothScrollBy(0, dy);
        return true;
    }
}
