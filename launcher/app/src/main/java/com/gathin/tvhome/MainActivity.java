package com.gathin.tvhome;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.Collections;

/**
 * tvOS style home: black, a pinned dock row, an app grid, and one glass highlight that springs between tiles.
 * The activity builds the screen from the parts that own each piece and runs them through its lifecycle.
 */
public class MainActivity extends Activity implements AppAdapter.TileListener {

    /** Sent by QuickSettingsActivity: open Launcher settings from here so Home rebuilds when they close. */
    static final String ACTION_LAUNCHER_SETTINGS = "com.gathin.tvhome.action.LAUNCHER_SETTINGS";
    /** Tiles per row and dock slots (res/values/config.xml, columns). Set in onCreate. */
    static int COLUMNS = 4;
    private static final long MINUTE_MS = 60_000L;

    private AppAdapter adapter;
    private RecyclerView grid;
    private HomeGridLayout layout;
    private FrameLayout root;
    private WallpaperPlayer wallpaperPlayer;
    private DailyWallpaper dailyWallpaper;
    /** Home's UI under the live sky; null without the daily wallpaper. */
    private Ambient ambient;
    /** Optional time-of-day backdrop (config.xml, sky_intensity); 0 keeps it hidden. */
    private SkyView sky;
    private GlassHighlight glass;
    private TopShelf shelf;
    private TileFocus focus;
    private Reorder reorder;
    private TopBar topBar;
    private NetworkPill network;
    private InputsMenu inputs;
    private DropDowns dropDowns;
    private SettingsMenu settings;
    private FestiveSkin skin;
    private ContinueRow continueRow;
    /** config.xml show_stats, overridable by a theme. Null when off: the line is gone and nothing is read. */
    private SystemStats stats;
    /** Module cards (res/values/config.xml, module_cards); null when off. */
    private ModuleCards cards;
    private AppLibraryDialog appLibrary;
    private PackageWatch packages;
    private boolean animations;
    private boolean reducedMotion;
    /** config.xml dock_row: the first row is a separate dock (band, parked low, top shelf) rather than plain grid. */
    private boolean dockRow;
    private float density;
    private boolean resumed;
    /** The grid has been laid out and focused since the last resume; the card prompt waits for this. */
    private boolean tilesReady;
    /** Rebuild the tiles on resume: Home was fully hidden by an app, or Home was pressed. Not after a side panel such as Wi-Fi settings. */
    private boolean rebuildOnResume = true;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            topBar.updateGreeting();
            network.update();
            sky.update();
            wallpaperPlayer.update();
            if (dailyWallpaper != null) dailyWallpaper.update();
            topBar.updateWeather();
            handler.postDelayed(this, MINUTE_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Bridge.start(this);
        setContentView(R.layout.activity_main);
        density = getResources().getDisplayMetrics().density;
        // config.xml, overlaid by config.json from a pushed theme (see Config and tools/theme.sh).
        Config cfg = Config.load(this);
        COLUMNS = cfg.columns;
        animations = cfg.animations;
        reducedMotion = cfg.reducedMotion;
        dockRow = cfg.dockRow;

        root = findViewById(R.id.root);
        root.setBackgroundColor(cfg.backgroundColor);
        wallpaperPlayer = new WallpaperPlayer(this, root, cfg);
        if (cfg.dailyWallpaper) {
            // The first live sky frame comes from a worker, after onCreate has made the ambient.
            dailyWallpaper = new DailyWallpaper(this, root, cfg, light -> {
                if (ambient != null) ambient.show(light);
            });
        }
        sky = findViewById(R.id.sky);
        sky.setIntensity(cfg.skyIntensity);
        skin = new FestiveSkin(this, root, cfg, density);
        GlassView glassView = findViewById(R.id.glass);
        if (skin.active()) glassView.setAccent(skin.accent());
        if (cfg.showStats) stats = new SystemStats(this, findViewById(R.id.stats), handler);

        adapter = new AppAdapter(this, this, COLUMNS, cfg);
        adapter.setSavedOrder(Order.ranks(Order.load(Order.file(this)), cfg.dockApps));
        if (dailyWallpaper != null && cfg.tileArt) dailyWallpaper.onColours(adapter::setPalette);
        grid = findViewById(R.id.grid);
        layout = HomeGridLayout.install(grid, adapter, cfg, findViewById(R.id.heroName), density);
        shelf = new TopShelf(this, adapter, cfg, density);
        glass = new GlassHighlight(glassView, root, grid, adapter, cfg, density);
        createParts(cfg, glassView);
        if (dailyWallpaper != null) {
            View continueBlock = continueRow != null ? continueRow.panel.view() : null;
            ambient = new Ambient(this, dailyWallpaper.shade, continueBlock, density);
        }

        // Hide the glass when focus leaves the tiles.
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((oldF, newF) -> {
            boolean onTile = newF != null && newF.getId() == R.id.card;
            if (!onTile) glass.hide();
        });

        packages = new PackageWatch(this, () -> {
            reloadApps(false);
            if (appLibrary != null) appLibrary.refresh();
        });
        inputs.register(handler);
        network.register();
        // Not after recreate(): the launch intent survives it and would open the settings again.
        if (savedInstanceState == null) openLauncherSettingsIfAsked(getIntent());
    }

    /** The Continue watching row, focus, reorder mode, the top bar, its dropdowns and the Settings menu. */
    private void createParts(Config cfg, GlassView glassView) {
        if (cfg.youtubeHistory) {
            continueRow = new ContinueRow(this, root, new ContinueRow.Exits() {
                @Override public void up() {
                    topBar.firstPill().requestFocus();
                }

                @Override public void down() {
                    focus.focusBelowPanel();
                }

                @Override public void back() {
                    focus.focusLastDockApp();
                }

                @Override public void focused() {
                    shelf.hide();
                }
            });
        }
        TextView btnWifi = findViewById(R.id.btnWifi);
        focus = new TileFocus(this, grid, adapter, this, continueRow, btnWifi, cfg);
        reorder = new Reorder(this, grid, adapter, focus, glassView, skin.accent(), cfg, this::reloadTiles);
        topBar = new TopBar(this, cfg, focus, skin, handler, density);
        network = new NetworkPill(this, btnWifi, cfg, skin.diya(), handler, this::onNetworkUp, density);
        dropDowns = new DropDowns(this, density);
        inputs = new InputsMenu(this, root, dropDowns, cfg, density);
        if (cfg.moduleCards) {
            cards = new ModuleCards(this, root, dropDowns, cfg.hiddenApps, this::reloadTiles, this::restoreFocus, density);
        }
        settings = new SettingsMenu(this, root, dropDowns, cfg, dailyWallpaper, cards, reorder, focus, adapter, density);
    }

    private boolean openLauncherSettingsIfAsked(Intent intent) {
        if (intent == null || !ACTION_LAUNCHER_SETTINGS.equals(intent.getAction())) return false;
        setIntent(new Intent(Intent.ACTION_MAIN));
        settings.openLauncherSettings();
        return true;
    }

    /**
     * Home pressed while Home is already in front: singleTask delivers it here, then onResume runs.
     * Back to the top with the first dock tile focused, like the stock launcher. Back from an app
     * never comes this way, so returning to the app you left from is unchanged (#118).
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (openLauncherSettingsIfAsked(intent)) return;
        if (intent == null || !intent.hasCategory(Intent.CATEGORY_HOME)) return;
        grid.scrollToPosition(0);
        focus.remember(0, adapter.getItemCount() > 0 ? adapter.keyAt(0) : null);
        rebuildOnResume = true;
    }

    @Override
    protected void onStart() {
        super.onStart();
        packages.start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // A festival that started or ended while Home was in the background: rebuild with or without it.
        if (skin.outdated()) {
            recreate();
            return;
        }
        if (cards != null) cards.allowPrompts();
        resumed = true;
        if (rebuildOnResume) {
            tilesReady = false;
            reloadApps(true);
        }
        rebuildOnResume = false;
        topBar.updateGreeting();
        network.update();
        inputs.updateButton();
        if (stats != null) stats.start();
        sky.update();
        wallpaperPlayer.start();
        if (dailyWallpaper != null) {
            dailyWallpaper.start();   // before update(): a resume looks at the sky pack index at once
            dailyWallpaper.update();
        }
        topBar.updateWeather();
        if (continueRow != null) continueRow.start();
        handler.postDelayed(minuteTick, MINUTE_MS);
        skin.resume(handler);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SettingsMenu.LAUNCHER_SETTINGS_REQUEST && resultCode == RESULT_OK) recreate();
    }

    /** Rebuilds the tiles (and the module cards), then puts focus back where it was. */
    private void reloadApps(boolean animate) {
        focus.cancelPendingScroll();
        RecyclerView.ViewHolder footer = grid.findViewHolderForAdapterPosition(adapter.appCount());
        final boolean restoreLibrary = adapter.isLibraryAt(adapter.appCount()) && footer != null
                && footer.itemView.findViewById(R.id.btnLibrary) != null
                && footer.itemView.findViewById(R.id.btnLibrary).hasFocus();
        // Capture the app before rebinding can move focus and overwrite its key.
        final String returnKey = focus.lastKey();
        final int returnSlot = focus.lastSlot();
        final boolean restoreFocus = appLibrary == null && (animate || grid.hasFocus());
        if (restoreFocus) {
            glass.clear();
            shelf.clear();
        }
        reloadTiles();
        if (animate && animations && !reducedMotion) grid.scheduleLayoutAnimation();
        if (restoreFocus) {
            // Keep a focused footer at the end even when the app count changes.
            if (restoreLibrary) grid.post(focus::focusLibrary);
            else restoreFocus();
        } else {
            // A package change must not steal focus from a top button or the Inputs popup.
            int pos = adapter.positionOf(returnKey);
            int slot = Math.max(0, Math.min(pos >= 0 ? pos : returnSlot, adapter.appCount() - 1));
            focus.remember(slot, adapter.keyAt(slot));
            if (pos < 0) shelf.hide();
            // A newly installed app may have brought a card with it.
            tilesReady = true;
            showCardPrompt();
        }
    }

    /** Rebuilds the tiles; the module cards the owner chose to show stand in for their app's tile. */
    private void reloadTiles() {
        reorder.end();   // an app installed or removed while reordering: keep the order so far
        // Read these before reload(): rebinding can move focus to the first tile and overwrite them.
        final String returnKey = focus.lastKey();
        final int returnSlot = focus.lastSlot();
        adapter.reload(cards != null ? cards.reload() : Collections.emptyList());
        focus.remember(returnSlot, returnKey);
    }

    /**
     * Return to the app we left from, or the same slot if that app is gone. Always refocus: after
     * reload() the view that holds focus may no longer show the app it had.
     */
    private void restoreFocus() {
        final boolean returnToLibrary = focus.libraryPending();
        final String returnKey = focus.lastKey();
        final int returnSlot = focus.lastSlot();
        grid.post(() -> {
            int pos = adapter.positionOf(returnKey);
            if (returnToLibrary || focus.libraryPending()) focus.focusLibrary();
            else focus.focusTile(pos >= 0 ? pos : returnSlot);
            tilesReady = true;
            showCardPrompt();
        });
    }

    /** The next module card prompt, once the grid is laid out and focused and reorder mode is off. */
    private void showCardPrompt() {
        if (cards != null && tilesReady && !reorder.active()) cards.prompt();
    }

    private void onNetworkUp() {
        if (!resumed) return;   // onResume fetches anyway when Home comes back
        topBar.retryWeather();
        if (dailyWallpaper != null) dailyWallpaper.update();
        if (continueRow != null) continueRow.start();
    }

    @Override
    protected void onPause() {
        super.onPause();
        reorder.end();   // Home or another app while reordering keeps the order so far
        resumed = false;
        wallpaperPlayer.stop();
        if (dailyWallpaper != null) dailyWallpaper.stop();
        if (continueRow != null) continueRow.stop();
        shelf.pause();
        handler.removeCallbacks(minuteTick);
        if (stats != null) stats.stop();
        skin.pause();
        focus.cancelPendingScroll();
        // Nothing of ours stays on screen over another app.
        if (cards != null) cards.dismissPrompt();
        if (appLibrary != null) appLibrary.close();
        dropDowns.dismiss();
    }

    @Override
    protected void onStop() {
        super.onStop();
        packages.stop();
        rebuildOnResume = true;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            focus.focusLibraryIfPending();
            showCardPrompt();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        wallpaperPlayer.close();
        if (dailyWallpaper != null) dailyWallpaper.close();
        topBar.close();
        if (continueRow != null) continueRow.close();
        inputs.unregister();
        network.unregister();
    }

    /** Reorder mode, while it is on, sees every key before the views do (see Reorder.dispatchKey). */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (settings.handleKey(event)) return true;
        if (reorder.dispatchKey(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        // Home screen: Back goes nowhere.
    }

    @Override
    public void onLibraryRequested() {
        if (appLibrary != null) appLibrary.close();
        dropDowns.dismiss();
        focus.libraryOpening();
        appLibrary = new AppLibraryDialog(this, animations, reducedMotion, adapter::containsPackage, () -> reloadApps(false), () -> {
            appLibrary = null;
            dropDowns.forget();
            focus.libraryClosed();
        });
        dropDowns.track(appLibrary.popup);
        appLibrary.show();
    }

    @Override
    public void onTileFocused(int position, View card) {
        focus.remember(position, adapter.keyAt(position));
        Rect r = glass.moveTo(card);
        View item = (View) card.getParent();
        if (continueRow != null) continueRow.panel.setAside(!dockRow || position >= COLUMNS);
        if (dockRow && position < COLUMNS) {
            // Dock: park it at the bottom of the screen and show the top shelf for this app.
            int dy = layout.parkDock(grid, item);
            shelf.show(position, r.top - dy);
            if (continueRow != null) placeContinue(position, card, dy);
        } else {
            // A plain grid (dock_row false) has no dock to carry the glow, so it follows every tile there.
            if (dockRow) shelf.hide();
            else shelf.glowOnly(position);
            layout.showWithGlass(grid, item);
        }
    }

    /**
     * The Continue watching panel goes in the dock slots after the last dock app, its cards the size of the
     * dock tiles; dy is how far the dock is still to scroll to its parked place.
     */
    private void placeContinue(int position, View card, int dy) {
        RecyclerView.ViewHolder first = grid.findViewHolderForAdapterPosition(0);
        RecyclerView.ViewHolder second = grid.findViewHolderForAdapterPosition(1);
        if (first == null || second == null) return;
        int pitch = second.itemView.getLeft() - first.itemView.getLeft();
        if (pitch <= 0) return;   // a mirrored grid (rtl_app_grid) has no room on the right
        Rect tile = new Rect(0, 0, card.getWidth(), card.getHeight());
        root.offsetDescendantRectToMyCoords(card, tile);
        int apps = Math.min(adapter.appCount(), adapter.dockFilled());
        continueRow.place(tile.left + (apps - position) * pitch, tile.top - dy, card.getWidth(), card.getHeight(), pitch);
    }

    @Override public boolean onTileVerticalKey(int position, int keyCode) {
        return focus.onKey(position, keyCode);
    }

    @Override public boolean onTileLongPressed(int position) {
        return reorder.longPress(position);
    }

    @Override public void onLibraryFocused() {
        focus.libraryFocused();
        glass.hide();
        shelf.hide();
    }

    @Override public void onLibraryUp() {
        focus.libraryUp();
    }
}
