package com.gathin.tvhome;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Locale;

/** Current weather from Open-Meteo (no key) for the top bar: "☀ 24° Clear". */
final class Weather {
    private Weather() {
    }

    /** Blocking; location is "latitude,longitude". Returns the line for the top bar. */
    static String fetch(String location) throws IOException, JSONException {
        String[] parts = location.split(",");
        if (parts.length != 2) throw new IOException("weather_location must be \"latitude,longitude\": " + location);
        String url = "https://api.open-meteo.com/v1/forecast?latitude=" + parts[0].trim()
                + "&longitude=" + parts[1].trim() + "&current=temperature_2m,weather_code,is_day&timezone=auto";
        JSONObject current = new JSONObject(Net.get(url)).getJSONObject("current");
        return line(current.getDouble("temperature_2m"), current.getInt("weather_code"), current.optInt("is_day", 1) == 1);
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
