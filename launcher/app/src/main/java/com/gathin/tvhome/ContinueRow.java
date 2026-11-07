package com.gathin.tvhome;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.SoundEffectConstants;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import androidx.core.content.res.ResourcesCompat;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Continue watching (config.xml youtube_history): unfinished videos from the YouTube account history
 * under the header; OK opens one in SmartTube at its resume point, a long press opens a menu that can also
 * remove it from the row for good. Until the account is signed in, the row holds one card with the
 * google.com/device code instead.
 */
final class ContinueRow {
    private static final String TAG = "ContinueRow";
    private static final String SMARTTUBE = "org.smarttube.beta";
    private static final int MAX_VIDEOS = 10;
    private static final long REFRESH_MS = 60_000L;
    private static final int EDGE_DP = 14;
    /** Video ids removed from the row with the long-press menu. */
    private static final String HIDDEN = "hidden";

    /** Where focus goes when it leaves the row. */
    interface Exits {
        void up();

        void down();

        void focused();
    }

    private final Context context;
    private final YouTube youtube;
    private final SharedPreferences prefs;
    private final Exits exits;
    private final float density;
    private final LinearLayout block;
    private final TextView label;
    private final HorizontalScrollView scroller;
    private final LinearLayout cards;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Bitmap> thumbnails = new HashMap<>();
    private final Runnable poll = this::pollSignIn;
    private List<YouTube.Video> videos = Collections.emptyList();
    private PopupWindow actions;
    private YouTube.SignIn signIn;
    private boolean visible;
    private boolean aside;
    private boolean loading;
    private long fetched;
    private int lastFocused;

    ContinueRow(Context context, FrameLayout root, int topDp, int startDp, Exits exits) {
        this.context = context;
        this.exits = exits;
        density = context.getResources().getDisplayMetrics().density;
        youtube = new YouTube(context.getSharedPreferences("youtube", Context.MODE_PRIVATE));
        prefs = context.getSharedPreferences("continue_row", Context.MODE_PRIVATE);
        block = new LinearLayout(context);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setClipChildren(false);
        block.setClipToPadding(false);
        block.setVisibility(View.GONE);
        label = new TextView(context);
        label.setText(R.string.continue_watching);
        label.setAllCaps(true);
        label.setLetterSpacing(0.22f);
        label.setTextSize(12f);
        label.setTextColor(0xB3FFFFFF);
        label.setTypeface(ResourcesCompat.getFont(context, R.font.outfit_medium));
        label.setPadding(dp(4 + EDGE_DP), 0, 0, dp(8));
        block.addView(label);
        scroller = new HorizontalScrollView(context);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        cards = new LinearLayout(context);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        cards.setClipChildren(false);
        cards.setClipToPadding(false);
        // A focused card grows 8% (about 7dp a side). The scroller clips the strip at the strip's bounds, so
        // the room for that and the outline is the strip's own padding; the block is shifted out by the
        // same amount so the first card stays in line with the clock.
        cards.setPadding(dp(4 + EDGE_DP), dp(8), dp(EDGE_DP), dp(8));
        scroller.addView(cards);
        block.addView(scroller);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        lp.leftMargin = dp(startDp - EDGE_DP);
        lp.rightMargin = dp(startDp - EDGE_DP);
        // Above the main layout, below the glass highlight (the last child).
        root.addView(block, root.getChildCount() - 1, lp);
    }

    /**
     * The row floats over the grid's top, so it steps aside (slides up, fades) while focus is in the rows
     * below the dock, and comes back on the dock, the row or the top bar.
     */
    void setAside(boolean aside) {
        if (aside == this.aside) return;
        this.aside = aside;
        // A faded row must not catch focus from the focus finder.
        block.setDescendantFocusability(aside ? ViewGroup.FOCUS_BLOCK_DESCENDANTS : ViewGroup.FOCUS_AFTER_DESCENDANTS);
        block.animate().cancel();
        if (aside) {
            block.animate().alpha(0f).translationY(-dp(40)).setDuration(220).start();
        } else {
            block.animate().alpha(1f).translationY(0f).setDuration(220).start();
        }
    }

    /** True when the row shows something focus can move to. */
    boolean focusable() {
        return block.getVisibility() == View.VISIBLE && !aside && cards.getChildCount() > 0;
    }

    void focus() {
        if (!focusable()) return;
        cards.getChildAt(Math.min(lastFocused, cards.getChildCount() - 1)).requestFocus();
    }

    void start() {
        visible = true;
        if (!youtube.signedIn()) {
            if (signIn == null || System.currentTimeMillis() > signIn.expiresAt) beginSignIn();
            else main.postDelayed(poll, signIn.intervalMs);
            return;
        }
        if (!loading && System.currentTimeMillis() - fetched > REFRESH_MS) load();
    }

    void stop() {
        visible = false;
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
        worker.execute(() -> {
            List<YouTube.Video> videos = null;
            try {
                videos = youtube.history(MAX_VIDEOS, hidden);
            } catch (Exception e) {
                Log.w(TAG, "history: " + e);
            }
            List<YouTube.Video> shown = videos;
            main.post(() -> {
                loading = false;
                if (shown == null) {
                    if (!youtube.signedIn() && visible) beginSignIn();   // the refresh token was revoked
                    return;
                }
                fetched = System.currentTimeMillis();
                Set<String> hiddenNow = hidden();   // a card removed while this read ran stays out
                shown.removeIf(video -> hiddenNow.contains(video.id));
                showVideos(shown);
            });
        });
    }

    private void beginSignIn() {
        worker.execute(() -> {
            YouTube.SignIn started = null;
            try {
                started = youtube.startSignIn();
            } catch (Exception e) {
                Log.w(TAG, "sign-in: " + e);
            }
            YouTube.SignIn shown = started;
            main.post(() -> {
                signIn = shown;
                if (shown == null) return;
                showSignIn(shown);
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
            } catch (Exception e) {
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

    private void showSignIn(YouTube.SignIn s) {
        boolean hadFocus = cards.hasFocus();
        cards.removeAllViews();
        TextView card = new TextView(context);
        card.setText(context.getString(R.string.youtube_sign_in, s.verificationUrl, s.userCode));
        card.setTextColor(0xFFFFFFFF);
        card.setTextSize(15f);
        card.setLineSpacing(dp(4), 1f);
        card.setTypeface(ResourcesCompat.getFont(context, R.font.outfit_regular));
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(18), 0, dp(18), 0);
        card.setBackground(rounded(0x99141416));
        card.setOnClickListener(v -> beginSignIn());
        cards.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(90)));
        setUpFocus(card, 0, 1);
        block.setVisibility(View.VISIBLE);
        if (hadFocus) card.requestFocus();
    }

    private void showVideos(List<YouTube.Video> videos) {
        this.videos = videos;
        boolean hadFocus = cards.hasFocus();
        cards.removeAllViews();
        Map<String, Bitmap> keep = new HashMap<>();
        for (int i = 0; i < videos.size(); i++) {
            YouTube.Video video = videos.get(i);
            View card = videoCard(video, keep);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(160), ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(18);
            cards.addView(card, lp);
            setUpFocus(card, i, videos.size());
        }
        thumbnails.clear();
        thumbnails.putAll(keep);
        block.setVisibility(videos.isEmpty() ? View.GONE : View.VISIBLE);
        if (videos.isEmpty() && hadFocus) exits.down();
        else if (hadFocus) focus();
    }

    private View videoCard(YouTube.Video video, Map<String, Bitmap> keep) {
        LinearLayout item = new LinearLayout(context);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setFocusable(true);
        item.setClipChildren(false);
        FrameLayout frame = new FrameLayout(context);
        frame.setBackground(rounded(0xFF222226));
        frame.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(10));
            }
        });
        frame.setClipToOutline(true);
        ImageView thumb = new ImageView(context);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(thumb, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Bitmap cached = thumbnails.get(video.id);
        if (cached != null) {
            thumb.setImageBitmap(cached);
            keep.put(video.id, cached);
        } else {
            loadThumbnail(video, thumb);
        }
        View track = new View(context);
        track.setBackgroundColor(0x66000000);
        FrameLayout.LayoutParams trackLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4), Gravity.BOTTOM);
        frame.addView(track, trackLp);
        View progress = new View(context);
        progress.setBackgroundColor(0xFFFF2D3C);
        FrameLayout.LayoutParams progressLp = new FrameLayout.LayoutParams(dp(160) * video.percent / 100, dp(4), Gravity.BOTTOM);
        frame.addView(progress, progressLp);
        TextView left = new TextView(context);
        left.setText(timeLeft(video.secondsLeft));
        left.setTextSize(11f);
        left.setTextColor(0xFFFFFFFF);
        left.setTypeface(ResourcesCompat.getFont(context, R.font.outfit_medium));
        left.setPadding(dp(6), dp(1), dp(6), dp(2));
        left.setBackground(rounded(0xCC000000, 6));
        FrameLayout.LayoutParams leftLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        leftLp.setMargins(0, 0, dp(6), dp(9));
        frame.addView(left, leftLp);
        item.addView(frame, new LinearLayout.LayoutParams(dp(160), dp(90)));
        TextView title = new TextView(context);
        title.setText(video.title);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTextSize(13f);
        title.setTextColor(0xB3FFFFFF);
        title.setTypeface(ResourcesCompat.getFont(context, R.font.outfit_regular));
        title.setShadowLayer(dp(3), 0, 0, 0x99000000);
        title.setPadding(dp(2), dp(6), dp(2), 0);
        item.addView(title);
        item.setOnClickListener(v -> open(video));
        item.setOnLongClickListener(v -> {
            showActions(video, v);
            return true;
        });
        item.setOnFocusChangeListener((v, focused) -> {
            v.animate().scaleX(focused ? 1.08f : 1f).scaleY(focused ? 1.08f : 1f).setDuration(150).start();
            frame.setForeground(focused ? stroke() : null);
            title.setTextColor(focused ? 0xFFFFFFFF : 0xB3FFFFFF);
        });
        return item;
    }

    private void setUpFocus(View card, int index, int count) {
        card.setFocusable(true);
        card.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            // Every move is made here, with the click the dock and grid make: HorizontalScrollView would move
            // focus on Left/Right itself, silently. The row's ends do not move and stay silent.
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_UP:
                    v.playSoundEffect(SoundEffectConstants.NAVIGATION_UP);
                    exits.up();
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    v.playSoundEffect(SoundEffectConstants.NAVIGATION_DOWN);
                    exits.down();
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    if (index > 0) {
                        v.playSoundEffect(SoundEffectConstants.NAVIGATION_LEFT);
                        cards.getChildAt(index - 1).requestFocus();
                    }
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (index < count - 1) {
                        v.playSoundEffect(SoundEffectConstants.NAVIGATION_RIGHT);
                        cards.getChildAt(index + 1).requestFocus();
                    }
                    return true;
                default:
                    return false;
            }
        });
        View.OnFocusChangeListener inner = card.getOnFocusChangeListener();
        card.setOnFocusChangeListener((v, focused) -> {
            if (inner != null) inner.onFocusChange(v, focused);
            if (focused) {
                lastFocused = index;
                exits.focused();
                keepClear(v);
            }
        });
    }

    /** Scrolls so the focused card keeps EDGE_DP to both ends of the row; the scroller alone stops flush. */
    private void keepClear(View card) {
        scroller.post(() -> {
            int edge = dp(EDGE_DP);
            int x = scroller.getScrollX();
            int min = card.getRight() + edge - scroller.getWidth();
            int max = card.getLeft() - edge;
            if (x < min) scroller.smoothScrollTo(min, 0);
            else if (x > max) scroller.smoothScrollTo(Math.max(0, max), 0);
        });
    }

    private void open(YouTube.Video video) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(video.watchUrl()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(new Intent(intent).setPackage(SMARTTUBE));
        } catch (ActivityNotFoundException e) {
            try {
                context.startActivity(intent);
            } catch (ActivityNotFoundException ignored) {
                Log.w(TAG, "nothing opens " + video.watchUrl());
            }
        }
        fetched = 0;   // back on Home, read the history again: this video moved on
    }

    /** The long-press menu under the card: Play, or remove the video from the row. */
    private void showActions(YouTube.Video video, View card) {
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
        addAction(rows, R.string.continue_play, () -> {
            menu.dismiss();
            open(video);
        });
        addAction(rows, R.string.continue_hide, () -> {
            menu.dismiss();
            hide(video);
        });
        menu.showAsDropDown(card, 0, dp(8));
        rows.getChildAt(0).requestFocus();
    }

    private void addAction(LinearLayout rows, int label, Runnable action) {
        View row = LayoutInflater.from(context).inflate(R.layout.item_input, rows, false);
        ((TextView) row.findViewById(R.id.title)).setText(label);
        row.setFocusableInTouchMode(true);
        row.findViewById(R.id.icon).setVisibility(View.GONE);
        row.findViewById(R.id.dot).setVisibility(View.GONE);
        row.findViewById(R.id.status).setVisibility(View.GONE);
        row.setOnClickListener(v -> action.run());
        rows.addView(row);
    }

    /** Keeps the video out of the row from now on and takes its card out at once. */
    private void hide(YouTube.Video video) {
        Set<String> hidden = hidden();
        hidden.add(video.id);
        prefs.edit().putStringSet(HIDDEN, hidden).apply();
        List<YouTube.Video> rest = new ArrayList<>(videos);
        rest.remove(video);
        showVideos(rest);
        fetched = 0;   // a card from further back in the history can take the free place
        if (visible && !loading) load();
    }

    /** A copy: the set SharedPreferences returns must not be changed. */
    private Set<String> hidden() {
        return new HashSet<>(prefs.getStringSet(HIDDEN, Collections.emptySet()));
    }

    private void loadThumbnail(YouTube.Video video, ImageView into) {
        worker.execute(() -> {
            Bitmap bitmap = null;
            File file = new File(context.getCacheDir(), "thumb_" + video.id + ".jpg");
            try {
                if (!file.isFile()) Net.download(video.thumbnailUrl(), file);
                bitmap = BitmapFactory.decodeFile(file.getPath());
            } catch (Exception e) {
                Log.w(TAG, "thumbnail " + video.id + ": " + e);
            }
            Bitmap shown = bitmap;
            if (shown == null) return;
            main.post(() -> {
                thumbnails.put(video.id, shown);
                into.setImageBitmap(shown);
            });
        });
    }

    private String timeLeft(int seconds) {
        int minutes = Math.max(1, Math.round(seconds / 60f));
        if (minutes < 60) return context.getString(R.string.minutes_left, minutes);
        return context.getString(R.string.hours_minutes_left, minutes / 60, minutes % 60);
    }

    private GradientDrawable rounded(int color) {
        return rounded(color, 10);
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable stroke() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(0);
        d.setCornerRadius(dp(10));
        d.setStroke(dp(3), 0xFFFFFFFF);
        return d;
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
