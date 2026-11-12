package com.gathin.tvhome;

import android.content.Context;

import com.gathin.sky.Net;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * kino.pub's "I'm watching" list for Continue watching. The token is the one the kino.pub add-on in Kodi
 * signed in with, read from Kodi for every refresh (Kodi.setting): the add-on renews it, so the launcher
 * only reads and never needs its own sign-in. A card opens the add-on's own play URL in Kodi, so playback,
 * resume marks and "watched" stay with the add-on. Every call blocks: call off the main thread.
 */
final class KinoPub {
    static final String ADDON = "video.kino.pub";
    private static final String PLAY = "plugin://" + ADDON + "/play/";
    /** Less than this left: the episode is over and the next one is the one to continue with. */
    private static final int END_SECONDS = 60;

    private final String api;
    private final String posters;
    private final String episodeCode;

    /** The endpoints are in res/values/kinopub.xml. */
    KinoPub(Context context) {
        api = context.getString(R.string.kinopub_api_url);
        posters = context.getString(R.string.kinopub_poster_url);
        episodeCode = context.getString(R.string.episode_code);
    }

    /** The followed series and the started movies, each at the episode or the time to continue from. */
    List<Watching> watching(String token) throws IOException, JSONException {
        Map<String, String> auth = new HashMap<>();
        auth.put("Authorization", "Bearer " + token);
        List<Watching> out = new ArrayList<>();
        for (String list : new String[]{"watching/serials?subscribed=1", "watching/movies"}) {
            JSONArray items = get(list, auth).optJSONArray("items");
            for (int i = 0; items != null && i < items.length(); i++) {
                int id = items.getJSONObject(i).getInt("id");
                Watching w = parseItem(get("watching?id=" + id, auth).getJSONObject("item"), episodeCode, posters);
                if (w != null) out.add(w);
            }
        }
        return out;
    }

    private JSONObject get(String path, Map<String, String> auth) throws IOException, JSONException {
        JSONObject r = new JSONObject(Net.get(api + path, auth));
        if (r.has("error") || r.optInt("status", 200) != 200) throw new IOException("kino.pub " + path + ": " + r);
        return r;
    }

    /**
     * One {@code watching?id=} item: a series ({@code seasons}), a multi-part film ({@code videos}, more
     * than one) or a movie. Continues with the last watched video, or the one after it when that one is
     * over; null when nothing is left to watch.
     */
    static Watching parseItem(JSONObject item, String episodeCode, String posters) throws JSONException {
        int id = item.getInt("id");
        List<JSONObject> videos = new ArrayList<>();
        List<int[]> places = new ArrayList<>();   // season position and video position, both from 1
        JSONArray seasons = item.optJSONArray("seasons");
        if (seasons != null) {
            for (int s = 0; s < seasons.length(); s++) {
                JSONArray episodes = seasons.getJSONObject(s).getJSONArray("episodes");
                for (int e = 0; e < episodes.length(); e++) {
                    videos.add(episodes.getJSONObject(e));
                    places.add(new int[]{s + 1, e + 1});
                }
            }
        } else {
            JSONArray list = item.optJSONArray("videos");
            for (int v = 0; list != null && v < list.length(); v++) {
                videos.add(list.getJSONObject(v));
                places.add(new int[]{0, v + 1});
            }
        }
        int last = -1;
        long updated = 0;
        for (int i = 0; i < videos.size(); i++) {
            long u = videos.get(i).optLong("updated", 0);
            if (u > updated) {
                updated = u;
                last = i;
            }
        }
        if (last < 0) return null;
        int next = last;
        if (over(videos.get(last))) {
            next = last + 1;
            while (next < videos.size() && videos.get(next).optInt("status") == 1) next++;
            if (next >= videos.size()) return null;
        }
        JSONObject video = videos.get(next);
        int[] place = places.get(next);
        int duration = video.optInt("duration");
        int time = over(video) ? 0 : video.optInt("time");
        String url = PLAY + id;
        String subtitle = "";
        if (seasons != null) {
            url += "?season_index=" + place[0] + "&index=" + place[1];
            subtitle = String.format(Locale.ROOT, episodeCode, seasons.getJSONObject(place[0] - 1).optInt("number", place[0]),
                    video.optInt("number", place[1])) + episodeTitle(video);
        } else if (videos.size() > 1) {
            url += "?index=" + place[1];
            subtitle = String.format(Locale.ROOT, "%d / %d", place[1], videos.size());
        }
        JSONObject options = new JSONObject();
        if (time > 0) options.put("resume", new JSONObject().put("hours", time / 3600)
                .put("minutes", time / 60 % 60).put("seconds", time % 60));
        return new Watching(Watching.Source.KINOPUB, "kp:" + id, item.optString("title"), subtitle,
                Arrays.asList(posters + "wide/" + id + ".jpg", posters + "big/" + id + ".jpg"),
                duration > 0 ? time * 100 / duration : -1, duration > 0 ? duration - time : -1, updated * 1000L,
                Kodi.playCall(new JSONObject().put("file", url), options.length() > 0 ? options : null), null);
    }

    private static boolean over(JSONObject video) {
        int duration = video.optInt("duration");
        return video.optInt("status") == 1 || (duration > 0 && duration - video.optInt("time") < END_SECONDS);
    }

    /** " · Title" from "Russian / English"; kino.pub names episodes in both. */
    private static String episodeTitle(JSONObject video) {
        String title = video.optString("title").trim();
        int slash = title.lastIndexOf(" / ");
        if (slash >= 0) title = title.substring(slash + 3).trim();
        return title.isEmpty() ? "" : " · " + title;
    }
}
