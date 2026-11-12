package com.gathin.tvhome;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Locale;

/**
 * Current weather from Open-Meteo (no key): the top bar's line, "☀ 24° Clear", and the values the live
 * sky animates (docs/live-sky.md, weather).
 */
final class Weather {
    private static final String FIELDS = "temperature_2m,weather_code,is_day,cloud_cover,precipitation,rain,"
            + "snowfall,wind_speed_10m,wind_direction_10m,visibility";

    /** One reading of the current values; units as Open-Meteo sends them (mm, cm, km/h, m, degrees). */
    static final class Current {
        final double celsius;
        final int code;
        final boolean day;
        final int cloudCover;
        final double precipitation;
        final double snowfall;
        final double windKmh;
        final double windFrom;
        final double visibility;

        Current(double celsius, int code, boolean day, int cloudCover, double precipitation, double snowfall,
                double windKmh, double windFrom, double visibility) {
            this.celsius = celsius;
            this.code = code;
            this.day = day;
            this.cloudCover = cloudCover;
            this.precipitation = precipitation;
            this.snowfall = snowfall;
            this.windKmh = windKmh;
            this.windFrom = windFrom;
            this.visibility = visibility;
        }

        /** The same reading with another code and cloud cover: the live sky's debug broadcast. */
        Current with(int newCode, int newCloudCover) {
            return new Current(celsius, newCode, day, newCloudCover, precipitation, snowfall, windKmh, windFrom,
                    visibility);
        }
    }

    private Weather() {
    }

    /** Blocking; api is Open-Meteo's forecast URL (weather_api), location "latitude,longitude". Returns the top bar's line. */
    static String fetch(String api, String location) throws IOException, JSONException {
        Current now = current(api, location);
        return line(now.celsius, now.code, now.day);
    }

    /** Blocking; api is Open-Meteo's forecast URL (weather_api), location "latitude,longitude". */
    static Current current(String api, String location) throws IOException, JSONException {
        double[] at = latLon(location);
        String url = api + "?latitude=" + at[0] + "&longitude=" + at[1]
                + "&current=" + FIELDS + "&timezone=auto";
        JSONObject c = new JSONObject(Net.get(url)).getJSONObject("current");
        return new Current(c.getDouble("temperature_2m"), c.getInt("weather_code"), c.optInt("is_day", 1) == 1,
                c.optInt("cloud_cover", 0), c.optDouble("precipitation", 0), c.optDouble("snowfall", 0),
                c.optDouble("wind_speed_10m", 0), c.optDouble("wind_direction_10m", 0),
                c.optDouble("visibility", 50_000));
    }

    /** "34.7030,33.0502" to {34.703, 33.0502}. */
    static double[] latLon(String location) throws IOException {
        String bad = "weather_location must be \"latitude,longitude\": " + location;
        String[] parts = location.split(",");
        if (parts.length != 2) throw new IOException(bad);
        try {
            return new double[]{Double.parseDouble(parts[0].trim()), Double.parseDouble(parts[1].trim())};
        } catch (NumberFormatException e) {
            throw new IOException(bad, e);
        }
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
