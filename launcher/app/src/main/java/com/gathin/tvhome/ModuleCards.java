package com.gathin.tvhome;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Module cards (config.xml module_cards): discovered on every tile rebuild, asked about one prompt at a time,
 * and listed under the Settings pill to switch between Shown and Hidden. Nothing shows until the owner says Show.
 * Every step into the card code runs under CardFeature: if it fails, cards stay off for this process.
 */
final class ModuleCards {
    private final Activity activity;
    private final FrameLayout root;
    private final DropDowns dropDowns;
    private final float density;
    /** hidden_apps as the adapter sees them (config.xml or a theme's config.json): a hidden app gets no card either. */
    private final Set<String> hiddenApps;
    /** Rebuilds the tiles; a decision changes which cards stand in for their app's tile. */
    private final Runnable reloadTiles;
    /** Puts focus back on the tiles after a prompt; it also asks for the next prompt. */
    private final Runnable restoreFocus;
    private List<Cards.Card> cards = Collections.emptyList();
    private Dialog cardPrompt;
    /** Set when a decision could not be saved: no more prompts until the next resume, instead of asking in a loop. */
    private boolean promptsPaused;

    ModuleCards(Activity activity, FrameLayout root, DropDowns dropDowns, Collection<String> hiddenApps,
                Runnable reloadTiles, Runnable restoreFocus, float density) {
        this.activity = activity;
        this.root = root;
        this.dropDowns = dropDowns;
        this.hiddenApps = new HashSet<>(hiddenApps);
        this.reloadTiles = reloadTiles;
        this.restoreFocus = restoreFocus;
        this.density = density;
    }

    /** Discovers the cards again and returns the ones the owner chose to show, which stand in for their app's tile. */
    List<Cards.Card> reload() {
        final List<Cards.Card> none = Collections.emptyList();
        cards = CardFeature.run(() -> Cards.discover(activity, hiddenApps, Cards.load(Cards.storeFile(activity))), none);
        return cards.isEmpty() ? none : CardFeature.run(() -> Cards.shown(cards), none);
    }

    /** Home is resumed: a decision that failed to save may be asked again. */
    void allowPrompts() {
        promptsPaused = false;
    }

    /** Nothing of ours stays on screen over another app; an undecided prompt simply returns next time. */
    void dismissPrompt() {
        if (cardPrompt != null) cardPrompt.dismiss();
    }

    /**
     * Asks about the next card that has no decision for its current signing key. One prompt at a
     * time, only with window focus (not under a popup or another app), and the next one follows as
     * soon as this one is answered. The caller waits for a laid out grid outside reorder mode.
     */
    void prompt() {
        if (promptsPaused || cardPrompt != null || !activity.hasWindowFocus() || activity.isFinishing()) return;
        if (cards.isEmpty() || !CardFeature.working()) return;
        CardFeature.run(() -> {
            showPrompt();
            return null;
        }, null);
    }

    private void showPrompt() {
        final Cards.Card card = Cards.firstPending(cards);
        if (card == null) return;
        View panel = promptPanel(card);
        TextView keep = panel.findViewById(R.id.btnKeep);
        TextView show = panel.findViewById(R.id.btnShow);

        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(panel);
        dialog.setCanceledOnTouchOutside(false);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (440 * density), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.6f);
        }
        // One decision per prompt: the buttons and Back (cancel) all end here.
        final boolean[] decided = {false};
        View.OnClickListener choose = v -> {
            if (decided[0]) return;
            decided[0] = true;
            cardPrompt = null;
            dialog.dismiss();
            decide(card, v.getId() == R.id.btnShow);   // guards its own card calls; the tile reload stays outside
            restoreFocus.run();   // the tiles changed under the prompt; this also chains the next prompt
        };
        keep.setOnClickListener(choose);
        show.setOnClickListener(choose);
        dialog.setOnCancelListener(d -> choose.onClick(keep));
        dialog.setOnDismissListener(d -> {
            if (cardPrompt == dialog) cardPrompt = null;
        });
        // Left and Right move between the two buttons; Up and Down stay put; the ends don't wrap.
        View.OnKeyListener keys = (v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return true;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return v.getId() == R.id.btnKeep;
            return keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && v.getId() == R.id.btnShow;
        };
        keep.setOnKeyListener(keys);
        show.setOnKeyListener(keys);
        cardPrompt = dialog;
        dialog.show();
        keep.requestFocus();
    }

    /** The prompt's text: which app offers the card, why it asks again, and the package and key. */
    private View promptPanel(Cards.Card card) {
        View panel = activity.getLayoutInflater().inflate(R.layout.dialog_card_prompt, root, false);
        ((TextView) panel.findViewById(R.id.title)).setText(activity.getString(R.string.card_prompt_title, card.appLabel));
        ((TextView) panel.findViewById(R.id.body)).setText(card.state == Cards.State.RESIGNED
                ? activity.getString(R.string.card_prompt_resigned, card.appLabel)
                : card.state == Cards.State.RELABELLED
                ? activity.getString(R.string.card_prompt_relabelled, card.appLabel)
                : activity.getString(R.string.card_prompt_body, card.appLabel));
        TextView names = panel.findViewById(R.id.names);
        if (Cards.fold(card.label).equals(Cards.fold(card.appLabel))) names.setVisibility(View.GONE);
        else names.setText(activity.getString(R.string.card_prompt_names, card.label, card.appLabel));
        ((TextView) panel.findViewById(R.id.identity)).setText(
                activity.getString(R.string.card_prompt_identity, card.pkg, Cards.shortDigest(card.digest)));
        return panel;
    }

    /** Writes the owner's decision and rebuilds the tiles; focus is left where it is. */
    private void decide(Cards.Card card, boolean show) {
        boolean saved = CardFeature.run(() -> Cards.decide(Cards.storeFile(activity), card, show), false);
        if (!saved) {
            Toast.makeText(activity, R.string.card_not_saved, Toast.LENGTH_SHORT).show();
            promptsPaused = true;
        }
        reloadTiles.run();
    }

    /** Dropdown under the Settings pill (hold OK): every discovered card, its package and key; OK toggles Shown and Hidden. */
    void showList() {
        if (cards.isEmpty() || !CardFeature.working()) {
            Toast.makeText(activity, R.string.no_module_cards, Toast.LENGTH_SHORT).show();
            return;
        }
        CardFeature.run(() -> {
            showListNow();
            return null;
        }, null);
    }

    private void showListNow() {
        View anchor = activity.findViewById(R.id.btnSettings);
        View panel = activity.getLayoutInflater().inflate(R.layout.popup_cards, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);
        final PopupWindow popup = dropDowns.create(panel, (int) (400 * density));
        List<Cards.Card> listed = new ArrayList<>(cards);
        Collections.sort(listed, Cards::byLabel);
        for (Cards.Card card : listed) rows.addView(listRow(rows, card));
        updateStates(rows);
        // Scroll inside the panel instead of running off the bottom of a 720p screen.
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int[] at = new int[2];
        anchor.getLocationInWindow(at);
        int room = root.getHeight() - (at[1] + anchor.getHeight()) - (int) (34 * density);
        popup.setHeight(Math.min(panel.getMeasuredHeight(), Math.max(room, (int) (120 * density))));
        dropDowns.dropIn(popup, panel, anchor, Gravity.END);
        rows.getChildAt(0).requestFocus();
    }

    private View listRow(LinearLayout rows, Cards.Card card) {
        View row = activity.getLayoutInflater().inflate(R.layout.item_card_row, rows, false);
        row.setTag(card.pkg);
        ((TextView) row.findViewById(R.id.title)).setText(card.label);
        TextView app = row.findViewById(R.id.app);
        if (Cards.fold(card.label).equals(Cards.fold(card.appLabel))) app.setVisibility(View.GONE);
        else app.setText(activity.getString(R.string.card_app_name, card.appLabel));
        ((TextView) row.findViewById(R.id.pkg)).setText(card.pkg);
        ((TextView) row.findViewById(R.id.digest)).setText(Cards.longDigest(card.digest));
        final String pkg = card.pkg;
        row.setOnClickListener(v -> CardFeature.run(() -> {
            // The list stays open; the decision is for the card as it is now, not as it was listed.
            Cards.Card now = cardFor(pkg);
            if (now == null) return null;
            decide(now, now.state != Cards.State.SHOWN);
            // Every row, not only this one: a toggle can move another card across the limit of 8.
            updateStates(rows);
            return null;
        }, null));
        return row;
    }

    private Cards.Card cardFor(String pkg) {
        for (Cards.Card c : cards) if (c.pkg.equals(pkg)) return c;
        return null;
    }

    /** Writes the state of every row in the Module cards list from the current card list. */
    private void updateStates(LinearLayout rows) {
        List<Cards.Card> drawn = Cards.shown(cards);
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            Cards.Card card = row.getTag() instanceof String ? cardFor((String) row.getTag()) : null;
            ((TextView) row.findViewById(R.id.state)).setText(card != null ? stateText(card, drawn.contains(card)) : "");
        }
    }

    /** The row's state: a card the owner set to Shown but which is beyond the eight drawn says so. */
    private String stateText(Cards.Card card, boolean drawn) {
        switch (card.state) {
            case SHOWN:
                return activity.getString(drawn ? R.string.card_state_shown : R.string.card_state_over_limit);
            case HIDDEN:
                return activity.getString(R.string.card_state_hidden);
            case RESIGNED:
                return activity.getString(R.string.card_state_new_key);
            case RELABELLED:
                return activity.getString(R.string.card_state_new_label);
            default:
                return activity.getString(R.string.card_state_new);
        }
    }
}
