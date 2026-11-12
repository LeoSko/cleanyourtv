package com.gathin.tvhome;

import com.gathin.sky.OpenMeteo;

import org.json.JSONException;

import java.io.IOException;
import java.util.Locale;

/** Current weather from Open-Meteo (no key) for the top bar: "☀ 24° Clear". */
final class Weather {
    private Weather() {
    }

    /** Blocking; api is Open-Meteo's forecast URL (weather_api), location "latitude,longitude". Returns the top bar's line. */
    static String fetch(String api, String location) throws IOException, JSONException {
        OpenMeteo.Current now = OpenMeteo.current(api, location);
        return line(now.celsius, now.code, now.day);
    }

    static String line(double celsius, int code, boolean day) {
        return String.format(Locale.ROOT, "%s  %d°  %s", symbol(code, day), Math.round(celsius), description(code));
    }

    /** WMO weather interpretation codes, as Open-Meteo documents them. */
    static String description(int code) {
        if (code == 0) return "Clear";
        if (code <= 2) return "Partly cloudy";
        if (code == 3) return "Overcast";
        if (code <= 48) return "Fog";
        if (code <= 57) return "Drizzle";
        if (code <= 67) return "Rain";
        if (code <= 77) return "Snow";
        if (code <= 82) return "Showers";
        if (code <= 86) return "Snow showers";
        return "Thunderstorm";
    }

    static String symbol(int code, boolean day) {
        if (code == 0) return day ? "☀" : "☾";
        if (code <= 2) return day ? "⛅" : "☁";
        if (code == 3) return "☁";
        if (code <= 48) return "≋";
        if (code <= 67 || (code >= 80 && code <= 82)) return "☂";
        if (code <= 86) return "❄";
        return "⚡";
    }
}
