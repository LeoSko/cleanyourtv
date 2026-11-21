package com.gathin.sky;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/**
 * Current weather from Open-Meteo (no key): the values the live sky animates (docs/live-sky.md,
 * weather). The TV launcher's top bar reads its one-line summary from the same reading.
 */
public final class OpenMeteo {
    private static final String FIELDS = "temperature_2m,weather_code,is_day,cloud_cover_low,cloud_cover_mid,"
            + "cloud_cover_high,precipitation,rain,snowfall,wind_speed_10m,wind_direction_10m,visibility";
    /**
     * Thin high cirrus lets the sun through and hardly greys the sky; Open-Meteo's total cover counts it in full,
     * so a day with few low clouds under a cirrus veil read as overcast (FLEET-421).
     */
    static final double HIGH_CLOUD_WEIGHT = 0.25;

    /** One reading of the current values; units as Open-Meteo sends them (mm, cm, km/h, m, degrees). */
    public static final class Current {
        public final double celsius;
        public final int code;
        public final boolean day;
        public final int cloudCover;
        public final double precipitation;
        public final double snowfall;
        public final double windKmh;
        public final double windFrom;
        public final double visibility;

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

    private OpenMeteo() {
    }

    /** Blocking; api is Open-Meteo's forecast URL (weather_api), location "latitude,longitude". */
    public static Current current(String api, String location) throws IOException, JSONException {
        double[] at = latLon(location);
        String url = api + "?latitude=" + at[0] + "&longitude=" + at[1]
                + "&current=" + FIELDS + "&timezone=auto";
        JSONObject c = new JSONObject(Net.get(url)).getJSONObject("current");
        return new Current(c.getDouble("temperature_2m"), c.getInt("weather_code"), c.optInt("is_day", 1) == 1,
                seenCover(c.optDouble("cloud_cover_low", 0), c.optDouble("cloud_cover_mid", 0),
                        c.optDouble("cloud_cover_high", 0)),
                c.optDouble("precipitation", 0), c.optDouble("snowfall", 0),
                c.optDouble("wind_speed_10m", 0), c.optDouble("wind_direction_10m", 0),
                c.optDouble("visibility", 50_000));
    }

    /** The cloud cover the eye sees, percent, from the low, mid and high layer covers in percent. */
    static int seenCover(double low, double mid, double high) {
        return (int) Math.round(100 * (1 - (1 - low / 100) * (1 - mid / 100) * (1 - HIGH_CLOUD_WEIGHT * high / 100)));
    }

    /** "34.7030,33.0502" to {34.703, 33.0502}. */
    public static double[] latLon(String location) throws IOException {
        String bad = "weather_location must be \"latitude,longitude\": " + location;
        String[] parts = location.split(",");
        if (parts.length != 2) throw new IOException(bad);
        try {
            return new double[]{Double.parseDouble(parts[0].trim()), Double.parseDouble(parts[1].trim())};
        } catch (NumberFormatException e) {
            throw new IOException(bad, e);
        }
    }
}
