package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/** Draws the tvOS style lighter band behind the first (dock) row and adds a gap below it. */
public class DockDecoration extends RecyclerView.ItemDecoration {

    /** tile_bg's corner radius, dp. */
    private static final float TILE_RADIUS_DP = 16f;
    /**
     * Gap between the band and a focused (scaled) tile, the same on every side. The grid clips at its edge and
     * insets the end tiles 16dp, so gap plus a tile's 9dp side growth must stay inside that (7dp left the corner
     * half a pixel over the clip).
     */
    private static final float GAP_DP = 6f;

    private final int dockSize;
    private final float density;
    private final float focusScale;
    private final Paint band = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final int bandAlpha;

    /** opacity: the band's, 0 to 100 (config.xml / theme dock_opacity); below 100 the wallpaper shows through. */
    DockDecoration(int dockSize, float density, int opacity, float focusScale) {
        this.dockSize = dockSize;
        this.density = density;
        this.focusScale = focusScale;
        bandAlpha = Math.round(opacity * 2.55f);
        band.setColor((bandAlpha << 24) | 0x141416);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(density);
        edge.setColor(0x1FFFFFFF);
    }

    /** The band and its edge at {@code f} of their opacity, 0 to 1: Ambient lets the live sky through. */
    void setFade(float f) {
        band.setAlpha(Math.round(bandAlpha * f));
        edge.setAlpha(Math.round(0x1F * f));
    }

    @Override
    public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent,
                               @NonNull RecyclerView.State state) {
        int pos = parent.getChildAdapterPosition(view);
        if (pos >= 0 && pos < dockSize) {
            outRect.top = (int) (6 * density);
            outRect.bottom = (int) (12 * density);
        }
    }

    @Override
    public void onDraw(@NonNull Canvas c, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
        boolean any = false;
        float tileW = 0, tileH = 0;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            int pos = parent.getChildAdapterPosition(child);
            if (pos < 0 || pos >= dockSize) continue;
            RecyclerView.ViewHolder vh = parent.getChildViewHolder(child);
            View card = vh instanceof AppAdapter.Holder ? ((AppAdapter.Holder) vh).card : child.findViewById(R.id.card);
            if (card == null) continue;
            float l = child.getLeft() + card.getLeft();
            float t = child.getTop() + card.getTop() + child.getTranslationY();
            float r = l + card.getWidth();
            float b = t + card.getHeight();
            tileW = card.getWidth();
            tileH = card.getHeight();
            if (!any) {
                rect.set(l, t, r, b);
                any = true;
            } else {
                rect.union(l, t, r, b);
            }
        }
        if (!any) return;
        // A focused tile grows by (scale - 1) / 2 of its size on each side: more across than up and down, so
        // the band pads each axis by that growth plus one gap, and its corner stays concentric with the tile's.
        float gap = GAP_DP * density;
        rect.inset(-(gap + (focusScale - 1) * tileW / 2), -(gap + (focusScale - 1) * tileH / 2));
        float radius = TILE_RADIUS_DP * density * focusScale + gap;
        c.drawRoundRect(rect, radius, radius, band);
        c.drawRoundRect(rect, radius, radius, edge);
    }
}
