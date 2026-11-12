package com.gathin.tvhome;

import android.content.Context;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.res.ResourcesCompat;

/**
 * The views and motion of Continue watching (ContinueRow fills it): on the dock row, in the slots after the
 * last dock app, a small arrow while closed, and the strip of cards under its heading that slides out of the
 * arrow to the right and back into it. The arrow fades while focus is in the rows below the dock.
 */
final class ContinuePanel {
    /** Room around the strip for a focused card's zoom and outline. */
    private static final int EDGE_DP = 14;
    /** The arrow's alpha while focus is elsewhere on the dock. */
    private static final float RESTING = 0.6f;
    private static final int ARROW_DP = 40;
    private static final int SLIDE_DP = 120;
    private static final long SLIDE_MS = 280;

    private final FrameLayout root;
    private final ContinueRow.Exits exits;
    private final float density;
    private final LinearLayout block;
    private final TextView label;
    private final HorizontalScrollView scroller;
    /** The cards, which ContinueRow adds. */
    final LinearLayout cards;
    /** The closed panel: the only thing on the dock row until it opens. */
    private final View arrow;
    private boolean open;
    private boolean aside = true;

    ContinuePanel(Context context, FrameLayout root, ContinueCards cardViews, ContinueRow.Exits exits) {
        this.root = root;
        this.exits = exits;
        density = context.getResources().getDisplayMetrics().density;
        block = new LinearLayout(context);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setClipChildren(false);
        block.setClipToPadding(false);
        block.setVisibility(View.GONE);
        block.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        label = new TextView(context);
        label.setText(R.string.continue_watching);
        label.setAllCaps(true);
        label.setLetterSpacing(0.22f);
        label.setTextSize(12f);
        label.setTextColor(0xB3FFFFFF);
        label.setTypeface(ResourcesCompat.getFont(context, R.font.outfit_medium));
        label.setPadding(dp(EDGE_DP + 2), 0, 0, dp(2));
        block.addView(label);
        scroller = new HorizontalScrollView(context);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        cards = new LinearLayout(context);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        cards.setClipChildren(false);
        cards.setClipToPadding(false);
        // The scroller clips the strip at the strip's bounds, so the room for a focused card's zoom is the
        // strip's own padding; place() shifts the block out by the same amount.
        cards.setPadding(dp(EDGE_DP), dp(EDGE_DP), dp(EDGE_DP), dp(EDGE_DP));
        scroller.addView(cards);
        block.addView(scroller);
        // Above the main layout, below the glass highlight (the last child).
        root.addView(block, root.getChildCount() - 1, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        arrow = cardViews.arrow();
        arrow.setVisibility(View.GONE);
        arrow.setAlpha(0f);
        arrow.setOnKeyListener((v, keyCode, event) -> event.getAction() == KeyEvent.ACTION_DOWN && arrowKey(v, keyCode));
        View.OnFocusChangeListener zoom = arrow.getOnFocusChangeListener();
        arrow.setOnFocusChangeListener((v, focused) -> {
            zoom.onFocusChange(v, focused);
            if (focused) exits.focused();
            if (!aside) v.animate().alpha(focused ? 1f : RESTING).setDuration(150).start();
        });
        root.addView(arrow, root.getChildCount() - 1, new FrameLayout.LayoutParams(dp(ARROW_DP), dp(ARROW_DP)));
    }

    /** The block of cards, for Ambient's dimming. */
    View view() {
        return block;
    }

    /** Right or OK opens; the other arrows leave as from a card. */
    private boolean arrowKey(View v, int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER) {
            v.playSoundEffect(SoundEffectConstants.NAVIGATION_RIGHT);
            slideOut();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            v.playSoundEffect(SoundEffectConstants.NAVIGATION_LEFT);
            exits.back();
            return true;
        }
        return leave(v, keyCode);
    }

    /** Up and Down from the arrow or a card: the panel shuts and focus goes to the top bar or the grid. */
    boolean leave(View v, int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            v.playSoundEffect(SoundEffectConstants.NAVIGATION_UP);
            slideIn(false);
            exits.up();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            v.playSoundEffect(SoundEffectConstants.NAVIGATION_DOWN);
            slideIn(false);
            exits.down();
            return true;
        }
        return false;
    }

    /**
     * Puts the arrow and the strip on the dock row: the first card at left, top (root coordinates of the
     * first slot after the dock apps, the dock parked), the arrow centred on a tileHeight row there.
     */
    void place(int left, int top, int tileHeight, int pitch) {
        label.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) block.getLayoutParams();
        lp.leftMargin = left - dp(EDGE_DP);
        lp.topMargin = top - dp(EDGE_DP) - label.getMeasuredHeight();
        lp.width = Math.max(pitch, root.getWidth() - lp.leftMargin);
        block.setLayoutParams(lp);
        FrameLayout.LayoutParams at = (FrameLayout.LayoutParams) arrow.getLayoutParams();
        at.leftMargin = left;
        at.topMargin = top + (tileHeight - dp(ARROW_DP)) / 2;
        arrow.setLayoutParams(at);
    }

    /** The arrow shows only with focus on the dock; in the rows below it fades and an open panel shuts. */
    void setAside(boolean aside) {
        if (aside == this.aside) return;
        this.aside = aside;
        if (aside) slideIn(false);
        // A hidden arrow must not catch focus from the focus finder.
        arrow.setFocusable(!aside);
        arrow.animate().cancel();
        arrow.animate().alpha(aside ? 0f : RESTING).setDuration(220).start();
    }

    /** True when the arrow is there for focus to move to. */
    boolean focusable() {
        return arrow.getVisibility() == View.VISIBLE && !aside;
    }

    /** Right from the last dock app: the arrow. */
    void focus() {
        if (focusable()) arrow.requestFocus();
    }

    /** After the cards were rebuilt: the arrow with something behind it, nothing with no cards. */
    void shown(boolean focusedBefore) {
        if (cards.getChildCount() == 0) {
            boolean arrowFocused = arrow.hasFocus();
            open = false;
            block.setVisibility(View.GONE);
            arrow.setVisibility(View.GONE);
            if (focusedBefore || arrowFocused) exits.back();
        } else if (!open) {
            arrow.setVisibility(View.VISIBLE);
        }
    }

    boolean isOpen() {
        return open;
    }

    /** Opens the panel from the arrow: the cards slide out to the right, focus on the first. */
    private void slideOut() {
        if (open || cards.getChildCount() == 0) return;
        open = true;
        arrow.setVisibility(View.INVISIBLE);
        scroller.scrollTo(0, 0);
        block.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        block.setVisibility(View.VISIBLE);
        block.animate().cancel();
        block.setAlpha(0f);
        block.setTranslationX(-dp(SLIDE_DP));
        block.animate().alpha(1f).translationX(0f).setDuration(SLIDE_MS)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        cards.getChildAt(0).requestFocus();
    }

    /** Shuts the panel onto the arrow; toArrow moves focus there (Left or Back from the first card). */
    void slideIn(boolean toArrow) {
        if (!open) return;
        open = false;
        block.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        block.animate().cancel();
        block.animate().alpha(0f).translationX(-dp(SLIDE_DP)).setDuration(SLIDE_MS * 2 / 3)
                .withEndAction(() -> {
                    if (!open) block.setVisibility(View.GONE);
                }).start();
        if (cards.getChildCount() > 0) arrow.setVisibility(View.VISIBLE);
        if (toArrow) arrow.requestFocus();
    }

    /** Home is left: shut at once, so it comes back closed. */
    void shut() {
        slideIn(false);
        block.animate().cancel();
        block.setVisibility(View.GONE);
    }

    /** Scrolls so the focused card keeps EDGE_DP to both ends of the strip; the scroller alone stops flush. */
    void keepClear(View card) {
        scroller.post(() -> {
            int edge = dp(EDGE_DP);
            int x = scroller.getScrollX();
            int min = card.getRight() + edge - scroller.getWidth();
            int max = card.getLeft() - edge;
            if (x < min) scroller.smoothScrollTo(min, 0);
            else if (x > max) scroller.smoothScrollTo(Math.max(0, max), 0);
        });
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
