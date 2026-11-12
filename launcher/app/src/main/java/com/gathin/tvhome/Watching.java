package com.gathin.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * One card of Continue watching (FLEET-341), from whichever app it was watched in: a YouTube video
 * (SmartTube), a Kodi library movie or episode, a kino.pub series or movie, or a Stremio title played
 * through Jacktook. The row shows them together, the last watched first.
 */
final class Watching {
    /** How old the YouTube history counts on the first read, when it gives no times (youtubeTimes). */
    static final long UNKNOWN_AGE_MS = 7 * 86_400_000L;

    /** The app a card opens in, with the name and colour of its badge. */
    enum Source {
        YOUTUBE("YouTube", 0xFFE62117),
        KODI("Kodi", 0xFF1F9BDE),
        KINOPUB("kino.pub", 0xFFF2994A),
        STREMIO("Stremio", 0xFF7B5BE6);

        final String badge;
        final int color;

        Source(String badge, int color) {
            this.badge = badge;
            this.color = color;
        }
    }

    final Source source;
    /** Unique across sources; a YouTube card's key is the bare video id (the hidden list predates the others). */
    final String key;
    final String title;
    /** Second line, such as the episode; empty for none. */
    final String subtitle;
    /** Picture URLs, best first: the card takes the first that loads. */
    final List<String> images;
    /** Watched share, 0 to 100; -1 when the app does not say (no progress bar). */
    final int percent;
    /** Time left; -1 when unknown (no time label). */
    final int secondsLeft;
    /** When it was last watched, ms since the epoch: the row's sort key. */
    final long watchedAt;
    /** The Kodi JSON-RPC call that opens it ({@code method}, {@code params}); null for a YouTube card. */
    final JSONObject open;
    /** The video a YouTube card opens in SmartTube; null for the others. */
    final YouTube.Video video;

    Watching(Source source, String key, String title, String subtitle, List<String> images, int percent,
             int secondsLeft, long watchedAt, JSONObject open, YouTube.Video video) {
        this.source = source;
        this.key = key;
        this.title = title;
        this.subtitle = subtitle;
        this.images = images;
        this.percent = percent;
        this.secondsLeft = secondsLeft;
        this.watchedAt = watchedAt;
        this.open = open;
        this.video = video;
    }

    static Watching youtube(YouTube.Video v, long watchedAt) {
        List<String> images = new ArrayList<>();
        images.add(v.thumbnailUrl());
        return new Watching(Source.YOUTUBE, v.id, v.title, v.channel, images, v.percent, v.secondsLeft,
                watchedAt, null, v);
    }

    /** The newest first, at most limit cards. */
    static List<Watching> merge(List<Watching> cards, int limit) {
        List<Watching> sorted = new ArrayList<>(cards);
        sorted.sort(Comparator.comparingLong((Watching w) -> w.watchedAt).reversed());
        return sorted.size() > limit ? new ArrayList<>(sorted.subList(0, limit)) : sorted;
    }

    /**
     * When each video of the YouTube history was last watched. The history page gives no times, only
     * the order, so the row keeps what it saw last time (id to percent and time, in {@code seen}): a video
     * whose watched share changed, or a new one at the top, was watched just now; one already seen keeps
     * its time. Every video stays older than the one before it, so the history's own order holds. With
     * nothing seen yet (the first read) the times are unknown: the history starts UNKNOWN_AGE_MS back,
     * behind what the other apps know they played this week.
     */
    static long[] youtubeTimes(List<YouTube.Video> videos, Map<String, long[]> seen, long now) {
        long[] at = new long[videos.size()];
        long top = seen.isEmpty() ? now - UNKNOWN_AGE_MS : now;
        for (int i = 0; i < at.length; i++) {
            YouTube.Video v = videos.get(i);
            long[] last = seen.get(v.id);
            long time;
            if (last != null && last[0] == v.percent) time = last[1];
            else if (last != null || i == 0) time = top;
            else time = at[i - 1] - 1;
            at[i] = i > 0 ? Math.min(time, at[i - 1] - 1) : time;
        }
        return at;
    }

    JSONObject toJson() throws JSONException {
        return new JSONObject().put("source", source.name()).put("key", key).put("title", title)
                .put("subtitle", subtitle).put("images", new JSONArray(images)).put("percent", percent)
                .put("left", secondsLeft).put("at", watchedAt).put("open", open);
    }

    /** A card saved with toJson; YouTube cards are never saved (the history is read fresh). */
    static Watching fromJson(JSONObject o) throws JSONException {
        JSONArray a = o.getJSONArray("images");
        List<String> images = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) images.add(a.getString(i));
        return new Watching(Source.valueOf(o.getString("source")), o.getString("key"), o.getString("title"),
                o.optString("subtitle"), images, o.optInt("percent", -1), o.optInt("left", -1), o.getLong("at"),
                o.getJSONObject("open"), null);
    }
}
