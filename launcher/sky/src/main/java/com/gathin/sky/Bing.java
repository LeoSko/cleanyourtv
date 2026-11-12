package com.gathin.sky;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;

/**
 * Bing's picture of the day: the archive entries the TV launcher walks through, the UHD download, and
 * the picture id a sky pack is named by (docs/live-sky.md). The launcher's DailyWallpaper and the phone
 * wallpaper pick the same picture for the same day, entry 0, so both find the same pack.
 */
public final class Bing {
    private static final String ARCHIVE = "https://www.bing.com/HPImageArchive.aspx?format=js&n=1";
    /** Bing keeps 8 days per market; walking them, then the next market, gives a few dozen different pictures. */
    private static final String[] MARKETS = {"en-US", "en-GB", "de-DE", "fr-FR", "ja-JP", "en-AU", "it-IT", "es-ES"};
    private static final int DAYS = 8;
    /** Archive entries {@link #picture} takes, 0 (today, en-US) to CHOICES - 1. */
    public static final int CHOICES = MARKETS.length * DAYS;

    private Bing() {
    }

    /** Blocking. Archive entry number pick: day pick % 8 of market pick / 8. */
    public static JSONObject picture(int pick) throws IOException, JSONException {
        String url = ARCHIVE + "&idx=" + (pick % DAYS) + "&mkt=" + MARKETS[pick / DAYS % MARKETS.length];
        return new JSONObject(Net.get(url)).getJSONArray("images").getJSONObject(0);
    }

    /** Blocking. Downloads the UHD picture (3840x2160) of an archive entry; returns its urlbase. */
    public static String download(JSONObject picture, File target) throws IOException, JSONException {
        String urlbase = picture.getString("urlbase");
        Net.download("https://www.bing.com" + urlbase + "_UHD.jpg", target);
        return urlbase;
    }

    /** "/th?id=OHR.BrownSloth_EN-US6816754257" to "BrownSloth": markets share pictures under other names. */
    public static String id(String urlbase) {
        int dot = urlbase.indexOf("OHR.");
        String name = dot >= 0 ? urlbase.substring(dot + 4) : urlbase;
        int cut = name.indexOf('_');
        return cut >= 0 ? name.substring(0, cut) : name;
    }
}
