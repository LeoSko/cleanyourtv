package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import androidx.core.content.res.ResourcesCompat;

import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Continue watching (config.xml youtube_history, FLEET-341): a panel that slides out on the dock row, in the
 * slots after the last dock app. Closed, only a small arrow shows there, no titles or pictures; Right from
 * the last dock app reaches the arrow, Right or OK on it slides the panel out, and Left or Back from its
 * first card slides it shut onto the arrow again. Every return to Home finds it closed (ContinuePanel). It
 * holds what is half watched in every app, the last watched first:
 * YouTube history (SmartTube), Kodi's library, kino.pub's "I'm watching" and Stremio titles played through
 * Jacktook. OK opens a card in its app at its resume point; a long press opens a menu that can also remove
 * it for good. Until YouTube is signed in, the first card holds the google.com/device code. What Kodi gave
 * last is kept, so the Kodi, kino.pub and Stremio cards stay while Kodi is not running.
 */
final class ContinueRow {
    private static final String TAG = "ContinueRow";
    private static final int MAX_CARDS = 20;
    private static final long REFRESH_MS = 60_000L;
    /** Card keys removed with the long-press menu. */
    private static final String HIDDEN = "hidden";

    /** Where focus goes when it leaves the panel. */
    interface Exits {
        void up();

        void down();

        /** Left from the arrow: the last dock app. */
        void back();

        void focused();
    }

    private final Context context;
    private final YouTube youtube;
    private final ContinueFeeds feeds;
    private final SharedPreferences prefs;
    private final Exits exits;
    private final float density;
    /** The arrow and the strip of cards on the dock row. */
    final ContinuePanel panel;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ContinueCards cardViews;
    private final Runnable poll = this::pollSignIn;
    private List<Watching> items = Collections.emptyList();
    private PopupWindow actions;
    private YouTube.SignIn signIn;
    private boolean visible;
    private boolean loading;
    private long fetched;
    private int lastFocused;
    /** A dock tile's size and the gap between tiles, from place(); 0 until the dock is laid out. */
    private int cardWidth, cardHeight, gap;

    ContinueRow(Context context, FrameLayout root, Exits exits) {
        this.context = context;
        this.exits = exits;
        density = context.getResources().getDisplayMetrics().density;
        youtube = new YouTube(context);
        prefs = context.getSharedPreferences("continue_row", Context.MODE_PRIVATE);
        feeds = new ContinueFeeds(context, youtube, prefs);
        cardViews = new ContinueCards(context, worker, main);
        panel = new ContinuePanel(context, root, cardViews, exits);
    }

    /**
     * Puts the panel on the dock row: its first card at left, top (root coordinates of the first slot after
     * the dock apps, the dock parked), every card a tileWidth by tileHeight tile, pitch apart.
     */
    void place(int left, int top, int tileWidth, int tileHeight, int pitch) {
        boolean resized = tileWidth != cardWidth || tileHeight != cardHeight || pitch - tileWidth != gap;
        cardWidth = tileWidth;
        cardHeight = tileHeight;
        gap = pitch - tileWidth;
        panel.place(left, top, tileHeight, pitch);
        if (resized) render();
    }

    void start() {
        visible = true;
        if (!youtube.signedIn()) {
            if (signIn == null || System.currentTimeMillis() > signIn.expiresAt) beginSignIn();
            else main.postDelayed(poll, signIn.intervalMs);
        }
        if (!loading && System.currentTimeMillis() - fetched > REFRESH_MS) load();
    }

    /** Home is left: the panel is shut when it comes back. */
    void stop() {
        visible = false;
        panel.shut();
        main.removeCallbacks(poll);
        if (actions != null) actions.dismiss();
    }

    void close() {
        stop();
        worker.shutdownNow();
    }

    private void load() {
        loading = true;
        Set<String> hidden = hidden();
        List<Watching> before = items;
        worker.execute(() -> {
            List<Watching> all = feeds.read(hidden, before, System.currentTimeMillis());
            main.post(() -> {
                loading = false;
                fetched = System.currentTimeMillis();
                Set<String> hiddenNow = hidden();   // a card removed while this read ran stays out
                all.removeIf(card -> hiddenNow.contains(card.key));
                items = Watching.merge(all, MAX_CARDS);
                render();
                if (!youtube.signedIn() && signIn == null && visible) beginSignIn();   // the refresh token was revoked
            });
        });
    }

    private void beginSignIn() {
        worker.execute(() -> {
            YouTube.SignIn started = null;
            try {
                started = youtube.startSignIn();
            } catch (IOException | JSONException e) {
                Log.w(TAG, "sign-in: " + e);
            }
            YouTube.SignIn shown = started;
            main.post(() -> {
                signIn = shown;
                if (shown == null) return;
                render();
                if (visible) main.postDelayed(poll, shown.intervalMs);
            });
        });
    }

    private void pollSignIn() {
        YouTube.SignIn pending = signIn;
        if (pending == null || !visible) return;
        if (System.currentTimeMillis() > pending.expiresAt) {
            beginSignIn();
            return;
        }
        worker.execute(() -> {
            boolean done = false;
            try {
                done = youtube.finishSignIn(pending);
            } catch (IOException | JSONException e) {
                Log.w(TAG, "sign-in poll: " + e);
            }
            boolean signedIn = done;
            main.post(() -> {
                if (signedIn) {
                    signIn = null;
                    load();
                } else if (visible) {
                    main.postDelayed(poll, pending.intervalMs);
                }
            });
        });
    }

    /** Rebuilds the cards: the sign-in card first while YouTube is signed out, then items. */
    private void render() {
        if (cardWidth == 0) return;   // place() has not run: the dock is not laid out yet
        boolean hadFocus = panel.cards.hasFocus();
        panel.cards.removeAllViews();
        int count = items.size() + (signIn != null ? 1 : 0);
        if (signIn != null) add(signInCard(signIn), ViewGroup.LayoutParams.WRAP_CONTENT, count);
        cardViews.begin();
        for (Watching item : items) {
            View card = cardViews.card(item, cardWidth, cardHeight);
            card.setOnClickListener(v -> open(item));
            card.setOnLongClickListener(v -> {
                showActions(item, v);
                return true;
            });
            add(card, cardWidth, count);
        }
        cardViews.finish();
        panel.shown(hadFocus);
        if (count > 0 && hadFocus && panel.isOpen()) panel.cards.getChildAt(Math.min(lastFocused, count - 1)).requestFocus();
    }

    private void add(View card, int width, int count) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, cardHeight);
        lp.rightMargin = gap;
        int index = panel.cards.getChildCount();
        panel.cards.addView(card, lp);
        setUpFocus(card, index, count);
    }

    private View signInCard(YouTube.SignIn s) {
        TextView card = new TextView(context);
        card.setText(context.getString(R.string.youtube_sign_in, s.verificationUrl, s.userCode));
        card.setTextColor(0xFFFFFFFF);
        card.setTextSize(13f);
        card.setLineSpacing(dp(3), 1f);
        card.setTypeface(ResourcesCompat.getFont(context, R.font.outfit_regular));
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), 0, dp(16), 0);
        card.setBackground(cardViews.rounded(0x99141416, 10));
        card.setOnClickListener(v -> beginSignIn());
        return card;
    }

    private void setUpFocus(View card, int index, int count) {
        card.setFocusable(true);
        card.setOnKeyListener((v, keyCode, event) -> {
            // Back shuts the panel on its release, as the activity would act on it.
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.getAction() == KeyEvent.ACTION_UP) panel.slideIn(true);
                return true;
            }
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            // Every move is made here, with the click the dock and grid make: HorizontalScrollView would move
            // focus on Left/Right itself, silently. The panel's right end does not move and stays silent.
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                v.playSoundEffect(SoundEffectConstants.NAVIGATION_LEFT);
                if (index > 0) panel.cards.getChildAt(index - 1).requestFocus();
                else panel.slideIn(true);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (index < count - 1) {
                    v.playSoundEffect(SoundEffectConstants.NAVIGATION_RIGHT);
                    panel.cards.getChildAt(index + 1).requestFocus();
                }
                return true;
            }
            return panel.leave(v, keyCode);
        });
        View.OnFocusChangeListener inner = card.getOnFocusChangeListener();
        card.setOnFocusChangeListener((v, focused) -> {
            if (inner != null) inner.onFocusChange(v, focused);
            if (focused) {
                lastFocused = index;
                exits.focused();
                panel.keepClear(v);
            }
        });
    }

    private void open(Watching item) {
        if (item.video != null) YouTube.open(context, item.video);
        else Kodi.open(context, item.open);
        fetched = 0;   // back on Home, read again: this one moved on
    }

    /** The long-press menu under the card: Play, or remove the card from the panel. */
    private void showActions(Watching item, View card) {
        if (actions != null) actions.dismiss();
        View panel = LayoutInflater.from(context).inflate(R.layout.popup_inputs, null);
        LinearLayout rows = panel.findViewById(R.id.rows);
        PopupWindow menu = new PopupWindow(panel, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, true);
        actions = menu;
        menu.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        menu.setAnimationStyle(0);
        menu.setOnDismissListener(() -> {
            if (actions == menu) actions = null;
            if (card.isAttachedToWindow()) card.requestFocus();
        });
        int[] labels = {R.string.continue_play, R.string.continue_hide};
        Runnable[] choices = {() -> open(item), () -> hide(item)};
        for (int i = 0; i < labels.length; i++) {
            Runnable choice = choices[i];
            // An Inputs menu row with its title only.
            View row = LayoutInflater.from(context).inflate(R.layout.item_input, rows, false);
            ((TextView) row.findViewById(R.id.title)).setText(labels[i]);
            for (int part : new int[]{R.id.icon, R.id.dot, R.id.status}) row.findViewById(part).setVisibility(View.GONE);
            row.setFocusableInTouchMode(true);
            row.setOnClickListener(v -> {
                menu.dismiss();
                choice.run();
            });
            rows.addView(row);
        }
        menu.showAsDropDown(card, 0, dp(8));
        rows.getChildAt(0).requestFocus();
    }

    /** Keeps the card out of the panel from now on and takes it out at once. */
    private void hide(Watching item) {
        Set<String> hidden = hidden();
        hidden.add(item.key);
        prefs.edit().putStringSet(HIDDEN, hidden).apply();
        List<Watching> rest = new ArrayList<>(items);
        rest.remove(item);
        items = rest;
        render();
        fetched = 0;   // a video from further back in the history can take the free place
        if (visible && !loading) load();
    }

    /** A copy: the set SharedPreferences returns must not be changed. */
    private Set<String> hidden() {
        return new HashSet<>(prefs.getStringSet(HIDDEN, Collections.emptySet()));
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
