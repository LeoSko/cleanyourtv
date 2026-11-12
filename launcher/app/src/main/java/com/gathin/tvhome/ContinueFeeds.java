package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the cards of Continue watching (ContinueRow) from every app: the YouTube history, and through Kodi
 * its library, Stremio by way of Jacktook, and kino.pub with the add-on's token. What each Kodi source gave
 * last is kept in the row's preferences and stands in while Kodi does not answer (not running) or a source
 * fails. Blocks: call on the row's worker.
 */
final class ContinueFeeds {
    private static final String TAG = "ContinueFeeds";
    private static final int MAX_VIDEOS = 10;
    /** YouTube video id to [percent, watched at] from the last read (Watching.youtubeTimes). */
    private static final String SEEN = "youtube_times";
    /** Prefix of the cards each Kodi source gave last, by Watching.Source name. */
    private static final String CACHE = "cache_";

    /** One source of cards. */
    private interface Feed {
        List<Watching> read() throws IOException, JSONException;
    }

    private final YouTube youtube;
    private final KinoPub kinoPub;
    private final boolean kodi;
    private final String episodeCode;
    private final SharedPreferences prefs;

    ContinueFeeds(Context context, YouTube youtube, SharedPreferences prefs) {
        this.youtube = youtube;
        this.prefs = prefs;
        kinoPub = new KinoPub(context);
        kodi = Kodi.installed(context);
        episodeCode = context.getString(R.string.episode_code);
    }

    /** Every card, unsorted; hidden keys stay out of the YouTube read, before stands in when it fails. */
    List<Watching> read(Set<String> hidden, List<Watching> before, long now) {
        List<Watching> all = new ArrayList<>(youtubeCards(hidden, before, now));
        if (!kodi) return all;
        all.addAll(cached(Watching.Source.KODI, () -> Kodi.library(episodeCode)));
        all.addAll(cached(Watching.Source.STREMIO, () -> Kodi.stremio(now)));
        all.addAll(cached(Watching.Source.KINOPUB, () -> {
            String token = Kodi.setting(KinoPub.ADDON, "access_token");
            if (token.isEmpty()) throw new IOException("kino.pub is not signed in");
            return kinoPub.watching(token);
        }));
        return all;
    }

    /** The unfinished videos of the YouTube history; the cards from before when the read fails. */
    private List<Watching> youtubeCards(Set<String> hidden, List<Watching> before, long now) {
        List<Watching> out = new ArrayList<>();
        if (!youtube.signedIn()) return out;
        try {
            List<YouTube.Video> videos = youtube.history(MAX_VIDEOS, hidden);
            long[] at = Watching.youtubeTimes(videos, seen(), now);
            JSONObject next = new JSONObject();
            for (int i = 0; i < videos.size(); i++) {
                out.add(Watching.youtube(videos.get(i), at[i]));
                next.put(videos.get(i).id, new JSONArray().put(videos.get(i).percent).put(at[i]));
            }
            prefs.edit().putString(SEEN, next.toString()).apply();
        } catch (IOException | JSONException e) {
            Log.w(TAG, "history: " + e);
            for (Watching w : before) if (w.source == Watching.Source.YOUTUBE) out.add(w);
        }
        return out;
    }

    private Map<String, long[]> seen() {
        Map<String, long[]> out = new HashMap<>();
        try {
            JSONObject o = new JSONObject(prefs.getString(SEEN, "{}"));
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String id = it.next();
                JSONArray a = o.getJSONArray(id);
                out.put(id, new long[]{a.getLong(0), a.getLong(1)});
            }
        } catch (JSONException e) {
            Log.w(TAG, "seen: " + e);
        }
        return out;
    }

    /** The feed's cards, kept for next time; the ones kept last time when the feed cannot be read. */
    private List<Watching> cached(Watching.Source source, Feed feed) {
        try {
            List<Watching> read = feed.read();
            JSONArray saved = new JSONArray();
            for (Watching w : read) saved.put(w.toJson());
            prefs.edit().putString(CACHE + source.name(), saved.toString()).apply();
            return read;
        } catch (IOException | JSONException e) {
            Log.w(TAG, source.badge + ": " + e);
        }
        List<Watching> kept = new ArrayList<>();
        try {
            JSONArray saved = new JSONArray(prefs.getString(CACHE + source.name(), "[]"));
            for (int i = 0; i < saved.length(); i++) kept.add(Watching.fromJson(saved.getJSONObject(i)));
        } catch (JSONException e) {
            Log.w(TAG, source.badge + " kept: " + e);
        }
        return kept;
    }
}
