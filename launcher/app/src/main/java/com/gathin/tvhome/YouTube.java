package com.gathin.tvhome;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import com.gathin.sky.Net;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The YouTube account history for the Continue watching row (config.xml youtube_history). Signs in with
 * the YouTube TV device flow (a code entered at google.com/device, the same flow SmartTube uses) and reads
 * the TV client's FEhistory page, whose tiles carry the watched percentage and the resume time.
 * Every network call blocks: call off the main thread.
 */
final class YouTube {
    private static final String SMARTTUBE = "org.smarttube.beta";
    private static final String CLIENT_VERSION = "7.20250120.19.00";
    // Resume rules: Jellyfin's defaults (MinResumePct 5, MaxResumePct 90, MinResumeDurationSeconds 300), and
    // Android TV's Watch Next guidelines, which keep clips and other short-form content out of the row.
    private static final int MIN_PERCENT = 5;
    private static final int FINISHED_PERCENT = 90;
    private static final int MIN_DURATION_SECONDS = 300;
    /** Less than this left is the end screen: the video counts as watched. */
    private static final int MIN_SECONDS_LEFT = 60;

    /** One unfinished video from the history. */
    static final class Video {
        final String id;
        final String title;
        final String channel;
        final int percent;
        final int startSeconds;
        final int secondsLeft;

        Video(String id, String title, String channel, int percent, int startSeconds, int secondsLeft) {
            this.id = id;
            this.title = title;
            this.channel = channel;
            this.percent = percent;
            this.startSeconds = startSeconds;
            this.secondsLeft = secondsLeft;
        }

        String thumbnailUrl() {
            return "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg";
        }

        String watchUrl() {
            return "https://www.youtube.com/watch?v=" + id + (startSeconds > 0 ? "&t=" + startSeconds + "s" : "");
        }
    }

    /** A pending sign-in: show userCode and verificationUrl, then poll with deviceCode. */
    static final class SignIn {
        final String deviceCode;
        final String userCode;
        final String verificationUrl;
        final long expiresAt;
        final long intervalMs;

        SignIn(String deviceCode, String userCode, String verificationUrl, long expiresAt, long intervalMs) {
            this.deviceCode = deviceCode;
            this.userCode = userCode;
            this.verificationUrl = verificationUrl;
            this.expiresAt = expiresAt;
            this.intervalMs = intervalMs;
        }
    }

    private final SharedPreferences store;
    private final String clientId;
    private final String clientSecret;
    private final String scope;
    private final String oauth;
    private final String api;
    private final String deviceUrl;

    /** The sign-in lives in the "youtube" preferences; the client and the endpoints in res/values/youtube.xml. */
    YouTube(Context context) {
        store = context.getSharedPreferences("youtube", Context.MODE_PRIVATE);
        clientId = context.getString(R.string.youtube_client_id);
        clientSecret = context.getString(R.string.youtube_client_secret);
        scope = context.getString(R.string.youtube_scope);
        oauth = context.getString(R.string.youtube_oauth_url);
        api = context.getString(R.string.youtube_api_url);
        deviceUrl = context.getString(R.string.youtube_device_url);
    }

    boolean signedIn() {
        return !store.getString("refresh_token", "").isEmpty();
    }

    SignIn startSignIn() throws IOException, JSONException {
        JSONObject r = new JSONObject(Net.post(oauth + "device/code", "application/x-www-form-urlencoded",
                form("client_id", clientId, "scope", scope, "device_id", UUID.randomUUID().toString(),
                        "device_model", "ytlr::"), null));
        if (!r.has("device_code")) throw new IOException("device/code: " + r);
        String url = r.optString("verification_url", deviceUrl);
        return new SignIn(r.getString("device_code"), r.getString("user_code"),
                url.replaceFirst("^https?://(www\\.)?", ""),
                System.currentTimeMillis() + r.optLong("expires_in", 1800) * 1000,
                Math.max(5, r.optLong("interval", 5)) * 1000);
    }

    /** True once the owner approved the code; false while it is still pending. */
    boolean finishSignIn(SignIn signIn) throws IOException, JSONException {
        JSONObject r = new JSONObject(Net.post(oauth + "token", "application/x-www-form-urlencoded",
                form("client_id", clientId, "client_secret", clientSecret, "code", signIn.deviceCode,
                        "grant_type", "http://oauth.net/grant_type/device/1.0"), null));
        if (!r.has("access_token")) {
            String error = r.optString("error");
            if (error.equals("authorization_pending") || error.equals("slow_down")) return false;
            throw new IOException("token: " + r);
        }
        keepToken(r);
        return true;
    }

    /**
     * The unfinished videos, most recent first, without the hidden ids; signs out when Google no longer
     * accepts the refresh token.
     */
    List<Video> history(int limit, Set<String> hidden) throws IOException, JSONException {
        return parseHistory(tv("browse", "\"browseId\":\"FEhistory\"", true), limit, hidden);
    }

    /**
     * The first video YouTube finds for the words, or null; the owner's account ranks it when signed in
     * (the projector bridge, Bridge.java).
     */
    Video search(String query) throws IOException, JSONException {
        return parseSearch(tv("search", "\"query\":" + JSONObject.quote(query), signedIn()));
    }

    /** Search results come as lockupViewModel cards; music videos count as videos. */
    static Video parseSearch(JSONObject page) {
        List<JSONObject> cards = new ArrayList<>();
        collect(page, "lockupViewModel", cards);
        for (JSONObject card : cards) {
            String type = card.optString("contentType");
            String id = card.optString("contentId");
            if (id.isEmpty() || !(type.equals("LOCKUP_CONTENT_TYPE_VIDEO") || type.equals("LOCKUP_CONTENT_TYPE_MUSIC"))) {
                continue;
            }
            JSONObject title = path(card, "metadata", "lockupMetadataViewModel", "title");
            return new Video(id, title != null ? title.optString("content") : "", "", 0, 0, 0);
        }
        return null;
    }

    /** Opens the video in SmartTube, or in whatever else takes a YouTube link; false when nothing does. */
    static boolean open(Context context, Video video) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(video.watchUrl())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(new Intent(intent).setPackage(SMARTTUBE));
            return true;
        } catch (ActivityNotFoundException e) {
            try {
                context.startActivity(intent);
                return true;
            } catch (ActivityNotFoundException ignored) {
                Log.w("YouTube", "nothing opens " + video.watchUrl());
                return false;
            }
        }
    }

    /** One TVHTML5 InnerTube call; field is the request's own JSON member after the client context. */
    private JSONObject tv(String endpoint, String field, boolean auth) throws IOException, JSONException {
        String body = "{\"context\":{\"client\":{\"clientName\":\"TVHTML5\",\"clientVersion\":\"" + CLIENT_VERSION
                + "\",\"hl\":\"en\",\"gl\":\"US\"}}," + field + "}";
        Map<String, String> headers = new HashMap<>();
        if (auth) headers.put("Authorization", "Bearer " + accessToken());
        headers.put("User-Agent", "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version");
        return new JSONObject(Net.post(api + endpoint + "?prettyPrint=false", "application/json", body, headers));
    }

    static List<Video> parseHistory(JSONObject page, int limit, Set<String> hidden) {
        List<JSONObject> tiles = new ArrayList<>();
        collect(page, "tileRenderer", tiles);
        List<Video> videos = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JSONObject tile : tiles) {
            if (videos.size() >= limit) break;
            if (!"TILE_CONTENT_TYPE_VIDEO".equals(tile.optString("contentType"))) continue;
            JSONObject header = path(tile, "header", "tileHeaderRenderer");
            JSONArray overlays = header != null ? header.optJSONArray("thumbnailOverlays") : null;
            int percent = -1;
            int duration = -1;
            for (int i = 0; overlays != null && i < overlays.length(); i++) {
                JSONObject o = overlays.optJSONObject(i);
                JSONObject resume = o != null ? o.optJSONObject("thumbnailOverlayResumePlaybackRenderer") : null;
                if (resume != null) percent = resume.optInt("percentDurationWatched", -1);
                JSONObject time = path(o, "thumbnailOverlayTimeStatusRenderer", "text");
                if (time != null) duration = parseDuration(time.optString("simpleText"));
            }
            if (percent < MIN_PERCENT || percent >= FINISHED_PERCENT || duration < MIN_DURATION_SECONDS) continue;
            JSONObject meta = path(tile, "metadata", "tileMetadataRenderer");
            JSONObject watch = path(tile, "onSelectCommand", "watchEndpoint");
            int start = watch != null ? watch.optInt("startTimeSeconds", 0) : 0;
            int left = Math.max(0, duration - (start > 0 ? start : duration * percent / 100));
            if (left < MIN_SECONDS_LEFT) continue;
            String id = tile.optString("contentId");
            if (id.isEmpty() || seen.contains(id) || hidden.contains(id)) continue;
            seen.add(id);
            videos.add(new Video(id, text(meta != null ? meta.optJSONObject("title") : null),
                    firstLine(meta), percent, start, left));
        }
        return videos;
    }

    /** "1:27:57" or "11:39" to seconds; -1 for anything else (a live badge, "SHORTS"). */
    static int parseDuration(String text) {
        String[] parts = text.trim().split(":");
        int seconds = 0;
        try {
            for (String part : parts) seconds = seconds * 60 + Integer.parseInt(part);
        } catch (NumberFormatException e) {
            return -1;
        }
        return parts.length >= 2 ? seconds : -1;
    }

    private String accessToken() throws IOException, JSONException {
        if (System.currentTimeMillis() < store.getLong("expires_at", 0)) return store.getString("access_token", "");
        JSONObject r = new JSONObject(Net.post(oauth + "token", "application/x-www-form-urlencoded",
                form("client_id", clientId, "client_secret", clientSecret,
                        "refresh_token", store.getString("refresh_token", ""), "grant_type", "refresh_token"), null));
        if (!r.has("access_token")) {
            // Revoked or expired for good: forget it, so the row offers a new sign-in.
            if ("invalid_grant".equals(r.optString("error"))) store.edit().clear().apply();
            throw new IOException("refresh: " + r);
        }
        keepToken(r);
        return r.getString("access_token");
    }

    private void keepToken(JSONObject r) throws JSONException {
        SharedPreferences.Editor e = store.edit()
                .putString("access_token", r.getString("access_token"))
                .putLong("expires_at", System.currentTimeMillis() + (r.optLong("expires_in", 3600) - 120) * 1000);
        // A refresh answer carries no new refresh token; keep the one from sign-in.
        if (r.has("refresh_token")) e.putString("refresh_token", r.getString("refresh_token"));
        e.apply();
    }

    /** Every object stored under key, anywhere in the tree (not looking inside a found one). */
    private static void collect(Object node, String key, List<JSONObject> out) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject hit = o.optJSONObject(key);
            if (hit != null) {
                out.add(hit);
                return;
            }
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) collect(o.opt(it.next()), key, out);
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collect(a.opt(i), key, out);
        }
    }

    private static JSONObject path(JSONObject o, String... keys) {
        for (String k : keys) {
            if (o == null) return null;
            o = o.optJSONObject(k);
        }
        return o;
    }

    private static String firstLine(JSONObject meta) {
        JSONArray lines = meta != null ? meta.optJSONArray("lines") : null;
        JSONObject line = lines != null ? path(lines.optJSONObject(0), "lineRenderer") : null;
        JSONArray items = line != null ? line.optJSONArray("items") : null;
        JSONObject item = items != null ? path(items.optJSONObject(0), "lineItemRenderer") : null;
        return text(item != null ? item.optJSONObject("text") : null);
    }

    private static String text(JSONObject t) {
        if (t == null) return "";
        if (t.has("simpleText")) return t.optString("simpleText");
        JSONArray runs = t.optJSONArray("runs");
        StringBuilder b = new StringBuilder();
        for (int i = 0; runs != null && i < runs.length(); i++) b.append(runs.optJSONObject(i).optString("text"));
        return b.toString();
    }

    private static String form(String... pairs) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            if (b.length() > 0) b.append('&');
            try {
                b.append(pairs[i]).append('=').append(URLEncoder.encode(pairs[i + 1], StandardCharsets.UTF_8.name()));
            } catch (java.io.UnsupportedEncodingException e) {
                throw new AssertionError(e);
            }
        }
        return b.toString();
    }
}
