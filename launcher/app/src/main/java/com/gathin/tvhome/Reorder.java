package com.gathin.tvhome;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

/**
 * Reorder mode: started by the top-bar button, a long press on a tile, or Edit dock in the Settings menu.
 * The arrows carry a tile, every other tile dims, and the new order is saved when the mode ends.
 */
final class Reorder {
    /** Blue the glass turns while reorder mode is on. */
    private static final int ACCENT = 0xFF6EC1FF;

    private final Activity activity;
    private final RecyclerView grid;
    private final AppAdapter adapter;
    private final TileFocus focus;
    private final GlassView glass;
    private final View button;
    private final Runnable reloadTiles;
    /** The glass accent outside reorder mode. */
    private final int restAccent;
    /** dock_apps as loaded (config.xml or a theme): a saved Order only applies while these are unchanged. */
    private final List<String> dockApps;
    /** fill_dock false: the dock can have empty slots, which reorder mode leaves out and restores afterwards. */
    private final boolean fillDockLeavesSlots;
    private final int columns;
    private final boolean rtl;
    private boolean reordering;
    /** Key of the tile being carried, or null. */
    private String movingKey;
    /** Tile order when the mode started, to save only when something moved. */
    private List<String> orderAtStart;
    /** Reorder started by a long press: OK drops the tile and ends the mode at once. */
    private boolean quickMove;
    /** The OK release that ends a long press must not drop the tile it just picked up. */
    private boolean swallowOkUp;
    /** Edit-dock mode: a reorder session that swaps one chosen app into one dock place. */
    private boolean dockEditing;
    /** Dock place being changed in edit-dock mode, or -1 while the place is still being chosen. */
    private int dockEditSlot = -1;

    Reorder(Activity activity, RecyclerView grid, AppAdapter adapter, TileFocus focus, GlassView glass,
            int restAccent, Config cfg, Runnable reloadTiles) {
        this.activity = activity;
        this.grid = grid;
        this.adapter = adapter;
        this.focus = focus;
        this.glass = glass;
        this.restAccent = restAccent;
        this.reloadTiles = reloadTiles;
        dockApps = cfg.dockApps;
        fillDockLeavesSlots = !cfg.fillDock;
        columns = cfg.columns;
        rtl = activity.getResources().getBoolean(R.bool.rtl_app_grid);
        button = activity.findViewById(R.id.btnReorder);
        button.setOnClickListener(v -> toggle());
        button.setVisibility(cfg.reorderButton ? View.VISIBLE : View.GONE);
        // Tiles that scroll out while one is carried come back from the view cache without a rebind; set their
        // dimming again whenever one attaches, so none stays dim after the drop.
        grid.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View v) {
                v.setAlpha(tileAlpha(grid.getChildAdapterPosition(v)));
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View v) {
            }
        });
    }

    boolean active() {
        return reordering;
    }

    private static boolean isOk(int code) {
        return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    private static boolean isBack(int code) {
        return code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE;
    }

    /**
     * While the mode is on, every key comes here first; false lets the activity handle it as usual.
     * - nothing carried: arrows move focus as usual; OK on a tile picks it up instead of opening the app;
     *   Back ends the mode and saves the order.
     * - a tile carried: arrows move it; Back (or OK) puts it down and the mode stays on for the next one.
     * Other keys (volume, Home) pass through; leaving the launcher ends the mode and saves.
     */
    boolean dispatchKey(KeyEvent event) {
        if (!reordering) return false;
        if (dockEditing) return dispatchDockEdit(event);
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int code = event.getKeyCode();
        boolean ok = isOk(code);
        boolean back = isBack(code);
        if (ok && swallowOkUp) {
            if (!down) swallowOkUp = false;
            return true;
        }
        if (movingKey != null) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (down) moveBy(code);
                    return true;
                default:
                    if (ok || back) {
                        if (!down) {
                            drop();
                            if (quickMove) end();
                        }
                        return true;
                    }
                    return false;
            }
        }
        if (back) {
            if (!down) end();
            return true;
        }
        int pos = focusedTilePosition();
        if (ok && pos >= 0) {
            if (!down) pickUp(pos);
            return true;   // never opens the app while reordering
        }
        return false;   // arrows navigate; OK on a top-bar pill works as usual
    }

    /** Adapter position of the focused tile, or -1 when focus is not on a tile. */
    private int focusedTilePosition() {
        View f = activity.getCurrentFocus();
        if (f == null || f.getId() != R.id.card || !(f.getParent() instanceof View)) return -1;
        return grid.getChildAdapterPosition((View) f.getParent());
    }

    /** The reorder button: turns the mode on (focus goes back to the last tile), or off again. */
    void toggle() {
        if (reordering) {
            end();
            return;
        }
        if (!begin()) return;
        focus.focusTile(Math.max(0, Math.min(focus.lastSlot(), adapter.movableCount() - 1)));
        Toast.makeText(activity, R.string.reorder_hint, Toast.LENGTH_LONG).show();
    }

    /** The start shared by reorder and edit-dock mode. False when there is nothing to move. */
    private boolean begin() {
        if (adapter.movableCount() < 2) return false;
        adapter.setReordering(true);
        if (adapter.hasEmptySlots()) reloadTiles.run();   // every position must hold a tile that can move
        reordering = true;
        orderAtStart = adapter.movableKeys();
        glass.setAccent(ACCENT);
        button.setActivated(true);
        return true;
    }

    /** Long press on a tile picks it up: arrows carry it, also into or out of the dock, and OK puts it down. */
    boolean longPress(int position) {
        if (reordering || position < 0 || position >= adapter.movableCount()) return reordering;
        if (!begin()) return false;
        quickMove = true;
        swallowOkUp = true;
        pickUp(position);
        Toast.makeText(activity, R.string.move_hint, Toast.LENGTH_SHORT).show();
        return true;
    }

    /** Edit dock (Settings menu): focus goes to the first dock place, which OK then chooses. */
    void startDockEdit() {
        end();
        if (!begin()) return;
        dockEditing = true;
        dockEditSlot = -1;
        focus.focusTile(0);
        Toast.makeText(activity, R.string.dock_edit_hint, Toast.LENGTH_LONG).show();
    }

    /**
     * Keys in edit-dock mode. First OK on a dock tile chooses that place (the other dock tiles dim) and focus moves
     * to the grid; then OK on any tile swaps that app into the place, saves the order and ends the mode. Back goes
     * one step back: from choosing the app to choosing the place, and from there out of the mode.
     */
    private boolean dispatchDockEdit(KeyEvent event) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int code = event.getKeyCode();
        if (isBack(code)) {
            if (!down) {
                if (dockEditSlot >= 0) {
                    int slot = dockEditSlot;
                    dockEditSlot = -1;
                    dimOthers();
                    focus.focusTile(slot);
                } else {
                    end();
                }
            }
            return true;
        }
        int pos = focusedTilePosition();
        if (isOk(code) && pos >= 0) {
            if (!down) chooseInDockEdit(pos);
            return true;   // never opens the app while editing
        }
        return false;   // arrows navigate as usual
    }

    private void chooseInDockEdit(int pos) {
        int n = adapter.movableCount();
        if (dockEditSlot < 0) {
            if (pos < Math.min(columns, n)) {
                dockEditSlot = pos;
                dimOthers();
                focus.focusTile(Math.min(columns, n - 1));
                Toast.makeText(activity, R.string.dock_edit_pick_app, Toast.LENGTH_LONG).show();
            }
        } else if (pos < n) {
            swapIntoDock(dockEditSlot, pos);
        }
    }

    /** Puts the app at pos into dock place slot, and the app that was there where the chosen one was; then saves. */
    private void swapIntoDock(int slot, int pos) {
        String slotKey = adapter.keyAt(slot);
        if (pos != slot) {
            keepScroll(() -> {
                adapter.move(pos, slot);
                adapter.move(adapter.positionOf(slotKey), pos);
            });
        }
        end();
        refocusAfterLayout(slot);
    }

    private void pickUp(int pos) {
        if (pos >= adapter.movableCount()) return;   // the "Default home" tile stays put
        movingKey = adapter.keyAt(pos);
        dimOthers();
    }

    /** Puts the carried tile down where it is; the mode stays on. */
    private void drop() {
        movingKey = null;
        dimOthers();
    }

    /** While a tile is carried, every other tile is dimmed so the carried one stands out; otherwise all are full. */
    private void dimOthers() {
        for (int i = 0; i < grid.getChildCount(); i++) {
            View item = grid.getChildAt(i);
            item.setAlpha(tileAlpha(grid.getChildAdapterPosition(item)));
        }
    }

    /** A tile's alpha: dim unless it is the carried one, or, in edit-dock mode, a dock tile other than the chosen place. */
    private float tileAlpha(int pos) {
        if (movingKey != null) {
            return pos != RecyclerView.NO_POSITION && movingKey.equals(adapter.keyAt(pos)) ? 1f : 0.45f;
        }
        if (dockEditSlot >= 0 && pos >= 0 && pos < columns && pos != dockEditSlot) return 0.45f;
        return 1f;
    }

    /** Ends the mode and saves the order if it changed since the mode started. Nothing happens while it is off. */
    void end() {
        if (!reordering) return;
        quickMove = false;
        swallowOkUp = false;
        dockEditing = false;
        dockEditSlot = -1;
        drop();
        reordering = false;
        adapter.setReordering(false);
        glass.setAccent(restAccent);
        button.setActivated(false);
        List<String> keys = adapter.movableKeys();
        List<String> before = orderAtStart;
        orderAtStart = null;
        if (!keys.equals(before)) {
            Order order = new Order(Order.dockKey(dockApps), keys);
            if (Order.save(Order.file(activity), order)) {
                adapter.setSavedOrder(Order.ranks(order, dockApps));
            } else {
                Toast.makeText(activity, R.string.reorder_not_saved, Toast.LENGTH_SHORT).show();
            }
        }
        if (fillDockLeavesSlots) reloadTiles.run();   // the empty dock slots left out while reordering come back
    }

    /**
     * Moves the carried tile one step. Left and Right wrap across rows, like a list; Up and Down move a whole row,
     * and Down into a short last row lands on its last tile. Nothing moves past either end or up into the top bar.
     */
    private void moveBy(int keyCode) {
        int from = adapter.positionOf(movingKey);
        int n = adapter.movableCount();
        if (from < 0 || from >= n) {
            drop();
            return;
        }
        int to;
        // rtl_app_grid (Hebrew) mirrors the grid: position 0 is on the right, so Left moves towards the end.
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) to = rtl ? from + 1 : from - 1;
        else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) to = rtl ? from - 1 : from + 1;
        else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) to = from - columns;
        else if (from + columns < n) to = from + columns;
        else to = from / columns < (n - 1) / columns ? n - 1 : from;
        if (to < 0 || to >= n || to == from) return;
        grid.playSoundEffect(SoundEffectConstants.getContantForFocusDirection(
                keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                        ? View.FOCUS_RIGHT : keyCode == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : View.FOCUS_DOWN));
        keepScroll(() -> adapter.move(from, to));
        refocusAfterLayout(to);
    }

    /**
     * Applies an adapter change without the grid jumping. After a move the layout manager anchors on the focused
     * tile, keeping it at its old place on screen and shifting every other row; pinning the first visible row at its
     * current offset as the next layout's anchor keeps the scroll where it was. onTileFocused still scrolls
     * afterwards if the moved tile itself ends up off screen.
     */
    private void keepScroll(Runnable change) {
        GridLayoutManager lm = (GridLayoutManager) grid.getLayoutManager();
        int first = lm.findFirstVisibleItemPosition();
        View firstView = first != RecyclerView.NO_POSITION ? lm.findViewByPosition(first) : null;
        int offset = firstView != null ? lm.getDecoratedTop(firstView) - grid.getPaddingTop() : 0;
        change.run();
        if (firstView != null) lm.scrollToPositionWithOffset(first, offset);
    }

    /**
     * Once the grid has applied the change, put the glass (and focus, if the move dropped it) on the tile at pos.
     * The grid has a fixed size, so it applies adapter changes on the next animation frame rather than in a layout
     * pass; until then it cannot find the tile by position. Wait frame by frame (at most 10) for that. No focus
     * change fires for a moved tile, so focusTile's already-focused path calls onTileFocused itself.
     */
    private void refocusAfterLayout(int pos) {
        grid.postOnAnimation(new Runnable() {
            int frames;

            @Override
            public void run() {
                if ((grid.hasPendingAdapterUpdates() || grid.isLayoutRequested()) && ++frames < 10) {
                    grid.postOnAnimation(this);
                    return;
                }
                focus.focusTile(pos);
                dimOthers();   // views that came into view or were rebound during the move
            }
        });
    }
}
