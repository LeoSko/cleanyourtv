package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Rect;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.function.Consumer;

/**
 * Focus in the app grid: the D-pad rules at its edges, moving focus to a tile or to the App library footer
 * (scrolling there first when it is not laid out), and the last focused tile, which outlives the activity.
 */
final class TileFocus {
    // Static so they survive the activity being destroyed while another app is open (low-memory TVs,
    // or Developer options → "Don't keep activities"); they only reset when the process dies.
    private static int lastFocused = 0;
    /** App of the last focused tile, so focus follows it when the app list changes. */
    private static String lastFocusedKey;

    private final Activity activity;
    private final RecyclerView grid;
    private final AppAdapter adapter;
    private final AppAdapter.TileListener tiles;
    private final ContinueRow continueRow;
    /** Takes focus when there is no tile and no library footer. */
    private final View fallback;
    private final int columns;
    private final boolean animations;
    private final boolean rtl;
    private RecyclerView.OnScrollListener pendingFocusScroll;
    /** Focus belongs on the library footer as soon as it can take it (the library dialog just closed). */
    private boolean libraryFocusPending;
    private boolean libraryOpen;

    TileFocus(Activity activity, RecyclerView grid, AppAdapter adapter, AppAdapter.TileListener tiles,
              ContinueRow continueRow, View fallback, Config cfg) {
        this.activity = activity;
        this.grid = grid;
        this.adapter = adapter;
        this.tiles = tiles;
        this.continueRow = continueRow;
        this.fallback = fallback;
        columns = cfg.columns;
        animations = cfg.animations;
        rtl = activity.getResources().getBoolean(R.bool.rtl_app_grid);
    }

    int lastSlot() {
        return lastFocused;
    }

    String lastKey() {
        return lastFocusedKey;
    }

    void remember(int slot, String key) {
        lastFocused = slot;
        lastFocusedKey = key;
    }

    /** D-pad on a tile; true when handled here (see AppAdapter.TileListener.onTileVerticalKey). */
    boolean onKey(int position, int keyCode) {
        int count = adapter.appCount();
        int target;
        // Horizontal: swallow the key at a row's ends so focus never wraps to the next row or
        // escapes up into the top bar. Mid-row moves fall through to the default focus search.
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            boolean forward = rtl ? keyCode == KeyEvent.KEYCODE_DPAD_LEFT : keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (forward && position == adapter.focusablePosition(count - 1) && adapter.isLibraryAt(count)) {
                focusLibrary();
                return true;
            }
            // In the dock, the last app is the row's end: the empty slots after it take no focus.
            int rowCount = position < columns ? Math.min(count, adapter.dockFilled()) : count;
            // On past it, to the Continue watching arrow in those slots.
            if (forward && position < columns && position == rowCount - 1
                    && continueRow != null && continueRow.panel.focusable()) {
                grid.playSoundEffect(keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                        ? SoundEffectConstants.NAVIGATION_LEFT : SoundEffectConstants.NAVIGATION_RIGHT);
                continueRow.panel.focus();
                return true;
            }
            return GridNavigation.atHorizontalEdge(position, rowCount, columns,
                    rtl, keyCode == KeyEvent.KEYCODE_DPAD_LEFT);
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (position < columns) return false;   // dock row: on to the top bar
            target = position - columns;
        } else {
            int lastRowStart = ((count - 1) / columns) * columns;
            if (position >= lastRowStart) {
                if (adapter.isLibraryAt(count)) focusLibrary();
                return true;
            }
            target = Math.min(position + columns, count - 1);
        }
        focusTile(target);
        // The default focus search clicks for Left/Right; Up/Down are handled here, so click for them too.
        grid.playSoundEffect(keyCode == KeyEvent.KEYCODE_DPAD_UP
                ? SoundEffectConstants.NAVIGATION_UP : SoundEffectConstants.NAVIGATION_DOWN);
        return true;
    }

    /** Up from the library footer: the last row, in the column focus last had. */
    void libraryUp() {
        if (adapter.appCount() == 0) { fallback.requestFocus(); return; }
        int lastRow = ((adapter.appCount() - 1) / columns) * columns;
        focusTile(Math.min(lastRow + lastFocused % columns, adapter.appCount() - 1));
    }

    /** Down from the top bar: back to the dock tile Up came from, not wherever the focus finder lands. */
    void focusDock() {
        focusTile(lastFocused % columns);
    }

    /** Left from the Continue watching arrow: the last dock app. */
    void focusLastDockApp() {
        focusTile(Math.min(adapter.appCount(), adapter.dockFilled()) - 1);
    }

    /** Down from the Continue watching panel: the grid row under the dock, below the panel's first slot. */
    void focusBelowPanel() {
        focusTile(columns + Math.min(adapter.dockFilled(), columns - 1));
    }

    boolean libraryPending() {
        return libraryFocusPending;
    }

    void libraryFocused() {
        libraryFocusPending = false;
    }

    void libraryOpening() {
        libraryFocusPending = false;
        libraryOpen = true;
    }

    /** The library dialog closed: focus goes back to its footer once Home has the window again. */
    void libraryClosed() {
        libraryOpen = false;
        libraryFocusPending = true;
        grid.post(() -> {
            if (libraryFocusPending && !libraryOpen && activity.hasWindowFocus() && !activity.isFinishing()) focusLibrary();
        });
    }

    void focusLibraryIfPending() {
        if (libraryFocusPending && !libraryOpen) focusLibrary();
    }

    void focusLibrary() {
        cancelPendingScroll();
        int position = adapter.appCount();
        if (!adapter.isLibraryAt(position)) return;
        RecyclerView.ViewHolder holder = grid.findViewHolderForAdapterPosition(position);
        if (holder != null) {
            View button = holder.itemView.findViewById(R.id.btnLibrary);
            Rect visible = new Rect();
            if (button.getGlobalVisibleRect(visible) && visible.height() >= button.getHeight()) {
                if (button.requestFocus()) libraryFocusPending = false;
                return;
            }
        }
        if (!animations) {
            grid.scrollToPosition(position);
            grid.post(() -> {
                if (libraryOpen || !activity.hasWindowFocus()) return;
                RecyclerView.ViewHolder footer = grid.findViewHolderForAdapterPosition(adapter.appCount());
                if (footer != null && adapter.isLibraryAt(adapter.appCount())
                        && footer.itemView.findViewById(R.id.btnLibrary).requestFocus()) libraryFocusPending = false;
            });
            return;
        }
        scrollThenFocus(position, rv -> {
            RecyclerView.ViewHolder footer = rv.findViewHolderForAdapterPosition(position);
            if (footer != null && footer.itemView.findViewById(R.id.btnLibrary).requestFocus())
                libraryFocusPending = false;
        });
    }

    void cancelPendingScroll() {
        if (pendingFocusScroll != null) {
            grid.removeOnScrollListener(pendingFocusScroll);
            pendingFocusScroll = null;
            grid.stopScroll();
        }
    }

    void focusTile(int position) {
        libraryFocusPending = false;
        cancelPendingScroll();
        if (adapter.appCount() == 0) {
            if (adapter.isLibraryAt(0)) focusLibrary();
            else fallback.requestFocus();
            return;
        }
        final int pos = adapter.focusablePosition(Math.max(0, Math.min(position, adapter.appCount() - 1)));
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(pos);
        if (vh != null) {
            View card = vh.itemView.findViewById(R.id.card);
            // Already focused (e.g. back from an app): no focus change fires, so restore the glass by hand.
            if (card.isFocused()) tiles.onTileFocused(pos, card);
            else card.requestFocus();
            return;
        }
        // Not laid out yet: scroll there, then focus once the scroll settles.
        if (!animations) {
            grid.scrollToPosition(pos);
            grid.post(() -> {
                RecyclerView.ViewHolder h = grid.findViewHolderForAdapterPosition(pos);
                if (h != null) h.itemView.findViewById(R.id.card).requestFocus();
            });
            return;
        }
        scrollThenFocus(pos, rv -> {
            RecyclerView.ViewHolder h = rv.findViewHolderForAdapterPosition(pos);
            View target = h != null ? h.itemView.findViewById(R.id.card) : rv.getChildAt(0);
            if (target != null) target.requestFocus();
        });
    }

    /** Smooth-scrolls to position and runs settled once that scroll comes to rest, unless a newer one replaced it. */
    private void scrollThenFocus(int position, Consumer<RecyclerView> settled) {
        pendingFocusScroll = new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int state) {
                if (state != RecyclerView.SCROLL_STATE_IDLE) return;
                rv.removeOnScrollListener(this);
                if (pendingFocusScroll != this) return;
                pendingFocusScroll = null;
                settled.accept(rv);
            }
        };
        grid.addOnScrollListener(pendingFocusScroll);
        grid.smoothScrollToPosition(position);
    }
}
