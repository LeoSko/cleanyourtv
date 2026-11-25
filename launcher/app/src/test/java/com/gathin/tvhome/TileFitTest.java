package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** TileSize.tileWidthPx with rows_below_dock: the dock, its title and the rows must fit the grid's height. */
public class TileFitTest {

    private static final float D = 2f;              // 1080p TV: 2 px per dp
    private static final int INNER = 1696;          // grid width minus padding at 1920 px
    private static final int GRID_H = 846;          // grid height under the top bar

    private static int height(int tileW, int rows, boolean title) {
        int itemH = TileSize.itemHeightPx(TileSize.tileHeightPx(tileW), D);
        return itemH * (rows + 1) + Math.round((TileSize.DOCK_EXTRA_DP + TileSize.BOTTOM_ROOM_DP
                + (title ? TileSize.TITLE_ROOM_DP : 0)) * D);
    }

    @Test
    public void noRowsBelowDockKeepsTheWidthOnlySize() {
        int widthOnly = TileSize.tileWidthPx(INNER, 4, D);
        assertEquals(widthOnly, TileSize.tileWidthPx(INNER, GRID_H, 4, 0, true, true, D));
        assertEquals(widthOnly, TileSize.tileWidthPx(INNER, 0, 4, 3, true, true, D));   // not laid out yet
    }

    @Test
    public void dockTitleAndRowsFitTheHeightUnlessThatMeansTinyTiles() {
        int floor = Math.round(TileSize.tileWidthPx(INNER, 4, D) * TileSize.MIN_HEIGHT_FIT);
        for (int rows = 1; rows <= 3; rows++) {
            for (boolean title : new boolean[]{true, false}) {
                int w = TileSize.tileWidthPx(INNER, GRID_H, 4, rows, title, true, D);
                assertTrue("rows " + rows + " title " + title + " below the floor", w >= floor);
                if (w > floor) assertTrue("rows " + rows + " title " + title, height(w, rows, title) <= GRID_H + 2);
            }
        }
    }

    @Test
    public void oneRowUnderATitledDockFits() {
        int w = TileSize.tileWidthPx(INNER, GRID_H, 4, 1, true, true, D);
        assertTrue(w < TileSize.tileWidthPx(INNER, 4, D));
        assertTrue(height(w, 1, true) <= GRID_H + 2);
    }

    @Test
    public void moreRowsStopAtTheFloorInsteadOfShrinkingTheTiles() {
        // Two or three rows under a titled dock would need tiles under half their size: they stop at 85% and
        // the extra rows run off the bottom instead.
        int floor = Math.round(TileSize.tileWidthPx(INNER, 4, D) * TileSize.MIN_HEIGHT_FIT);
        assertEquals(floor, TileSize.tileWidthPx(INNER, GRID_H, 4, 2, true, true, D));
        assertEquals(floor, TileSize.tileWidthPx(INNER, GRID_H, 4, 3, true, true, D));
    }

    @Test
    public void plainGridFitsFourRowsAtSixColumns() {
        // dock_row false, rows_below_dock 3: the first row and 3 more under a 12dp top margin.
        int w = TileSize.tileWidthPx(INNER, GRID_H, 6, 3, true, false, D);
        int itemH = TileSize.itemHeightPx(TileSize.tileHeightPx(w), false, D);
        int needed = itemH * 4 + Math.round((TileSize.TOP_ROOM_DP + TileSize.COMPACT_BOTTOM_ROOM_DP) * D);
        assertTrue(needed + " > " + GRID_H, needed <= GRID_H + 2);
        // With the compact spacing the width limit decides, not the height: no extra whitespace between tiles.
        assertEquals(TileSize.tileWidthPx(INNER, 6, D), w);
    }

    @Test
    public void droppingTheTitleGivesBiggerTiles() {
        assertTrue(TileSize.tileWidthPx(INNER, GRID_H, 4, 1, false, true, D)
                > TileSize.tileWidthPx(INNER, GRID_H, 4, 1, true, true, D));
    }
}
