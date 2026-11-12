package com.gathin.tvhome;

import android.app.Activity;
import android.os.Handler;
import android.util.Log;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.widget.TextView;

import java.util.Calendar;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The header: the greeting, the Shamsi date and the weather line on the left; on the right the pills
 * (Inputs, network, reorder, Settings) and how the D-pad moves between them and down to the tiles.
 */
final class TopBar {
    private static final String TAG = "Home";
    private static final long MINUTE_MS = 60_000L;

    private final Activity activity;
    private final FestiveSkin skin;
    private final Handler handler;
    private final TextView greeting;
    private final int greetingColor;
    /** greeting_name: said after the greeting, which is shown in capitals. */
    private final String greetingName;
    private final boolean shamsi;
    private final TextView shamsiDate;
    private final TextView weather;
    private final String weatherLocation;
    private final String weatherApi;
    private final ExecutorService weatherWorker = Executors.newSingleThreadExecutor();
    private long weatherFetched;
    private boolean weatherLoading;
    private final View inputs;
    private final View network;
    private final View settings;

    TopBar(Activity activity, Config cfg, TileFocus focus, FestiveSkin skin, Handler handler, float density) {
        this.activity = activity;
        this.skin = skin;
        this.handler = handler;
        greeting = activity.findViewById(R.id.greeting);
        greetingColor = greeting.getCurrentTextColor();
        greetingName = cfg.greetingName;
        shamsi = cfg.shamsiDate;
        shamsiDate = activity.findViewById(R.id.shamsiDate);
        if (shamsi) {
            shamsiDate.setVisibility(View.VISIBLE);
            TextView date = activity.findViewById(R.id.date);
            date.setTextSize(11f);
            date.setPadding(0, (int) (4 * density), 0, 0);
        }
        weather = activity.findViewById(R.id.weather);
        weatherLocation = cfg.weatherLocation;
        weatherApi = cfg.weatherApi;
        inputs = activity.findViewById(R.id.btnInputs);
        network = activity.findViewById(R.id.btnWifi);
        settings = activity.findViewById(R.id.btnSettings);
        View reorder = activity.findViewById(R.id.btnReorder);
        View.OnKeyListener pillKeys = pillKeys(focus);
        View[] pills = {inputs, network, reorder, settings};
        for (View pill : pills) pill.setOnKeyListener(pillKeys);
        if (cfg.animations && cfg.advancedEffects) {
            for (View pill : pills) {
                pill.setOnFocusChangeListener((view, focused) -> view.animate()
                        .scaleX(focused ? 1.04f : 1f).scaleY(focused ? 1.04f : 1f)
                        .setDuration(160).start());
            }
        }
        if (skin.active()) skin.apply((TextView) inputs, (TextView) network, (TextView) settings);
        if (!cfg.settingsLabel) cogOnly((TextView) settings, density);
    }

    /**
     * Keeps focus on the top bar at its ends and at the top: Android's focus finder would otherwise
     * jump to a tile far below when there is nothing in that direction.
     */
    private View.OnKeyListener pillKeys(TileFocus focus) {
        boolean rtlMenuBar = activity.getResources().getBoolean(R.bool.rtl_menu_bar);
        return (v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) return true;
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                // Moved by hand, so the click the focus finder would make comes from here.
                v.playSoundEffect(SoundEffectConstants.NAVIGATION_DOWN);
                focus.focusBelowTopBar();
                return true;
            }
            int firstButton = firstPill().getId();
            int leftButton = rtlMenuBar ? R.id.btnSettings : firstButton;
            int rightButton = rtlMenuBar ? firstButton : R.id.btnSettings;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return v.getId() == leftButton;
            return keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && v.getId() == rightButton;
        };
    }

    /** The cog alone, shaped like TopButtonIcon: a 42dp circle with the icon centred. */
    private static void cogOnly(TextView cog, float density) {
        cog.setContentDescription(cog.getText());
        cog.setText(null);
        cog.setCompoundDrawablePadding(0);
        cog.setPadding((int) (10 * density), cog.getPaddingTop(), (int) (10 * density), cog.getPaddingBottom());
        cog.getLayoutParams().width = (int) (42 * density);
    }

    /** The first pill shown in reading order: Inputs, else the network pill, else Settings. */
    View firstPill() {
        return inputs.getVisibility() == View.VISIBLE ? inputs
                : network.getVisibility() == View.VISIBLE ? network : settings;
    }

    void updateGreeting() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int res;
        if (hour < 5) res = R.string.good_night;
        else if (hour < 12) res = R.string.good_morning;
        else if (hour < 17) res = R.string.good_afternoon;
        else if (hour < 22) res = R.string.good_evening;
        else res = R.string.good_night;
        String festiveGreeting = skin.greeting();
        if (!festiveGreeting.isEmpty()) {
            greeting.setText(festiveGreeting);
            greeting.setTextColor(skin.greetingColor());
        } else {
            greeting.setText(greetingName.isEmpty() ? activity.getString(res)
                    : activity.getString(R.string.greeting_with_name, activity.getString(res), greetingName));
            greeting.setTextColor(greetingColor);
        }
        if (shamsi) shamsiDate.setText(Shamsi.today());
    }

    /** The network is up: a weather line that never showed is fetched again at once. */
    void retryWeather() {
        if (weather.getVisibility() != View.VISIBLE) weatherFetched = 0;
        updateWeather();
    }

    /** Refreshes the weather line every 30 minutes (1 after a failure, e.g. no network yet at boot) while Home is visible. */
    void updateWeather() {
        if (weatherLocation.isEmpty() || weatherLoading) return;
        long now = System.currentTimeMillis();
        if (now - weatherFetched < 30 * MINUTE_MS) return;
        weatherLoading = true;
        weatherWorker.execute(() -> {
            String line = null;
            try {
                line = Weather.fetch(weatherApi, weatherLocation);
            } catch (Exception e) {
                Log.w(TAG, "weather: " + e);
            }
            String shown = line;
            handler.post(() -> {
                weatherLoading = false;
                weatherFetched = shown != null ? System.currentTimeMillis()
                        : System.currentTimeMillis() - 30 * MINUTE_MS + 45_000L;
                if (shown != null) {
                    weather.setText(shown);
                    weather.setVisibility(View.VISIBLE);
                }
            });
        });
    }

    void close() {
        weatherWorker.shutdownNow();
    }
}
