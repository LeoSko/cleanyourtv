package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.time.LocalDate;

/**
 * The theme's festive skin (see Festival) while the festival is on today: pill icons that move (a bell,
 * a diya, a marigold), its accent on the glass and the greeting, and a petal shower on the first Home of the day.
 */
final class FestiveSkin {
    /** The day the petal shower last played, so it greets the first Home of each day only. */
    private static LocalDate lastPetalShower;

    private final Activity activity;
    private final FrameLayout root;
    private final Festival festival;
    /** Whether the festival was on when Home was created. */
    private final boolean active;
    private final boolean reducedMotion;
    private final float density;
    private DiyaDrawable diya;

    FestiveSkin(Activity activity, FrameLayout root, Config cfg, float density) {
        this.activity = activity;
        this.root = root;
        this.density = density;
        festival = cfg.festival;
        active = festival.active(LocalDate.now());
        reducedMotion = cfg.reducedMotion;
    }

    boolean active() {
        return active;
    }

    /** The festival started or ended since Home was created, so Home must be rebuilt with or without it. */
    boolean outdated() {
        return active != festival.active(LocalDate.now());
    }

    /** The glass accent: the festival's colour, or 0 for plain glass. */
    int accent() {
        return active ? festival.accentColor() : 0;
    }

    /** The festival's greeting, or "" for the usual time-of-day one. */
    String greeting() {
        return active ? festival.greetingText() : "";
    }

    int greetingColor() {
        return liftTowardsWhite(festival.accentColor(), 0.25f);
    }

    /** The network pill's diya, whose flame follows the connection; null without the skin. */
    DiyaDrawable diya() {
        return diya;
    }

    /**
     * Swaps the pill icons for the festival's: a bell for Inputs that swings when focused, a diya for the
     * network whose flame follows the connection, and a marigold for Settings that turns when focused.
     */
    void apply(TextView inputs, TextView network, TextView settings) {
        BellDrawable bell = new BellDrawable(density);
        MarigoldDrawable marigold = new MarigoldDrawable(density);
        diya = new DiyaDrawable(density);
        bell.setReducedMotion(reducedMotion);
        marigold.setReducedMotion(reducedMotion);
        diya.setReducedMotion(reducedMotion);
        setFestiveIcon(inputs, bell);
        setFestiveIcon(network, diya);
        setFestiveIcon(settings, marigold);
        addFocusAction(inputs, bell::ring);
        addFocusAction(settings, marigold::turn);
    }

    private static void setFestiveIcon(TextView pill, Drawable icon) {
        // The pills tint their icons to follow focus; the festive ones keep their own colours.
        pill.setCompoundDrawableTintList(null);
        pill.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
    }

    /** Runs {@code action} when the view gains focus, keeping any focus listener it already had. */
    private static void addFocusAction(View view, Runnable action) {
        View.OnFocusChangeListener previous = view.getOnFocusChangeListener();
        view.setOnFocusChangeListener((v, focused) -> {
            if (previous != null) previous.onFocusChange(v, focused);
            if (focused) action.run();
        });
    }

    /** Home is on screen: the diya burns, and the first Home of the day gets the petal shower. */
    void resume(Handler handler) {
        if (!active || diya == null) return;
        diya.start();
        LocalDate today = LocalDate.now();
        if (!reducedMotion && !today.equals(lastPetalShower)) {
            lastPetalShower = today;
            handler.postDelayed(this::playPetalShower, 450);
        }
    }

    void pause() {
        if (diya != null) diya.stop();
    }

    private void playPetalShower() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        PetalShowerView shower = new PetalShowerView(activity);
        root.addView(shower, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        shower.play(60, 2200, () -> root.removeView(shower));
    }

    private static int liftTowardsWhite(int argb, float amount) {
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        r += (int) ((255 - r) * amount);
        g += (int) ((255 - g) * amount);
        b += (int) ((255 - b) * amount);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}
