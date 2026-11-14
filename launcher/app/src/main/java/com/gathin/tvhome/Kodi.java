package com.gathin.tvhome;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Kodi on the same TV, over its JSON-RPC TCP port (127.0.0.1:9090). Kodi opens that port to apps on the
 * device without a password ("Allow remote control from applications on this system", on by default),
 * so the launcher needs none of the web server's credentials. Gives the in-progress library movies and
 * episodes, the Stremio titles last played through Jacktook, and an add-on's setting (the kino.pub
 * token, see KinoPub), and opens any of them in Kodi. Every call blocks: call off the main thread.
 */
final class Kodi {
    static final String PACKAGE = "org.xbmc.kodi";
    private static final String TAG = "Kodi";
    private static final int PORT = 9090;
    private static final int CONNECT_MS = 2_000;
    /** An add-on directory runs the add-on, which may wait on its own server. */
    private static final int READ_MS = 30_000;
    /** How long a card waits for a Kodi that it just started to answer. */
    private static final long START_WAIT_MS = 40_000;
    private static final String JACKTOOK = "plugin://plugin.video.jacktook/?action=";
    private static final String MODAL = "System.HasActiveModalDialog";
    private static final int STREMIO_DAYS = 30;
    private static final int MAX_STREMIO = 5;
    /** The braces of a JSON object, as code points (readObject counts them). */
    private static final int OPEN = 0x7B, CLOSE = 0x7D;

    private Kodi() { }

    static boolean installed(Context context) {
        try {
            context.getPackageManager().getPackageInfo(PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** One call; the answer's {@code result}. IOException when Kodi does not run or answers an error. */
    static Object call(String method, JSONObject params) throws IOException, JSONException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", PORT), CONNECT_MS);
            socket.setSoTimeout(READ_MS);
            JSONObject request = new JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", method);
            if (params != null) request.put("params", params);
            OutputStream out = socket.getOutputStream();
            out.write(request.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            Reader in = new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8);
            // Kodi also sends its notifications (Player.OnPlay and so on) down this socket: skip them.
            for (String text; (text = readObject(in)) != null; ) {
                JSONObject answer = new JSONObject(text);
                if (!answer.has("id")) continue;
                if (answer.has("error")) throw new IOException(method + ": " + answer.get("error"));
                return answer.get("result");
            }
            throw new IOException(method + ": no answer");
        }
    }

    /** The next whole JSON object on the socket, or null at its end; the port sends them back to back. */
    static String readObject(Reader in) throws IOException {
        StringBuilder b = new StringBuilder();
        int depth = 0;
        boolean string = false, escaped = false;
        for (int c; (c = in.read()) >= 0; ) {
            if (depth == 0 && c != OPEN) continue;
            b.append((char) c);
            if (string) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') string = false;
            } else if (c == '"') {
                string = true;
            } else if (c == OPEN) {
                depth++;
            } else if (c == CLOSE && --depth == 0) {
                return b.toString();
            }
        }
        return null;
    }

    static String setting(String addon, String id) throws IOException, JSONException {
        String label = "Addon.SettingStr(" + addon + "," + id + ")";
        JSONObject r = (JSONObject) call("XBMC.GetInfoLabels", new JSONObject().put("labels", new JSONArray().put(label)));
        return r.optString(label);
    }

    /** Library movies and episodes with a resume point. */
    static List<Watching> library(String episodeCode) throws IOException, JSONException {
        JSONObject filter = new JSONObject().put("field", "inprogress").put("operator", "true").put("value", "");
        JSONObject movies = (JSONObject) call("VideoLibrary.GetMovies", new JSONObject().put("filter", filter)
                .put("properties", new JSONArray("[\"title\",\"resume\",\"lastplayed\",\"art\"]")));
        JSONObject episodes = (JSONObject) call("VideoLibrary.GetEpisodes", new JSONObject().put("filter", filter)
                .put("properties", new JSONArray("[\"title\",\"showtitle\",\"season\",\"episode\",\"resume\",\"lastplayed\",\"art\"]")));
        return parseLibrary(movies, episodes, episodeCode);
    }

    static List<Watching> parseLibrary(JSONObject movies, JSONObject episodes, String episodeCode) throws JSONException {
        List<Watching> out = new ArrayList<>();
        JSONArray m = movies.optJSONArray("movies");
        for (int i = 0; m != null && i < m.length(); i++) {
            JSONObject o = m.getJSONObject(i);
            int id = o.getInt("movieid");
            out.add(libraryCard(o, "kodi:movie:" + id, o.optString("title"), "",
                    art(o.optJSONObject("art"), "landscape", "fanart", "thumb", "poster"),
                    new JSONObject().put("movieid", id)));
        }
        JSONArray e = episodes.optJSONArray("episodes");
        for (int i = 0; e != null && i < e.length(); i++) {
            JSONObject o = e.getJSONObject(i);
            int id = o.getInt("episodeid");
            String code = String.format(Locale.ROOT, episodeCode, o.optInt("season"), o.optInt("episode"));
            out.add(libraryCard(o, "kodi:episode:" + id, o.optString("showtitle"), code + " · " + o.optString("title"),
                    art(o.optJSONObject("art"), "thumb", "tvshow.landscape", "tvshow.fanart", "fanart", "tvshow.poster"),
                    new JSONObject().put("episodeid", id)));
        }
        return out;
    }

    private static Watching libraryCard(JSONObject o, String key, String title, String subtitle, List<String> images,
                                        JSONObject item) throws JSONException {
        JSONObject resume = o.optJSONObject("resume");
        double position = resume != null ? resume.optDouble("position", 0) : 0;
        double total = resume != null ? resume.optDouble("total", 0) : 0;
        int percent = total > 0 ? (int) Math.round(position * 100 / total) : -1;
        int left = total > 0 ? (int) Math.max(0, total - position) : -1;
        return new Watching(Watching.Source.KODI, key, title, subtitle, images, percent, left,
                time(o.optString("lastplayed"), "yyyy-MM-dd HH:mm:ss"),
                playCall(item, new JSONObject().put("resume", true)), null);
    }

    /**
     * Jacktook's "Recently watched titles" (its label ends in the time it was played), each opened with
     * the file it last played from "Recently watched files" when that is there, so it carries on with the
     * same stream; otherwise the title's own page. Jacktook keeps no progress Kodi can read.
     */
    static List<Watching> stremio(long now) throws IOException, JSONException {
        JSONArray props = new JSONArray("[\"title\",\"art\"]");
        JSONObject titles = (JSONObject) call("Files.GetDirectory", new JSONObject()
                .put("directory", JACKTOOK + "titles_history").put("media", "video").put("properties", props));
        JSONObject files = (JSONObject) call("Files.GetDirectory", new JSONObject()
                .put("directory", JACKTOOK + "files_history").put("media", "video").put("properties", props));
        return parseStremio(titles, files, now);
    }

    static List<Watching> parseStremio(JSONObject titles, JSONObject files, long now) throws JSONException {
        Map<String, String> lastFile = new HashMap<>();
        JSONArray f = files.optJSONArray("files");
        for (int i = 0; f != null && i < f.length(); i++) {
            String file = f.getJSONObject(i).optString("file");
            String tmdb = tmdbId(file);
            if (tmdb != null && !lastFile.containsKey(tmdb)) lastFile.put(tmdb, file);
        }
        List<Watching> out = new ArrayList<>();
        JSONArray t = titles.optJSONArray("files");
        for (int i = 0; t != null && i < t.length() && out.size() < MAX_STREMIO; i++) {
            JSONObject o = t.getJSONObject(i);
            String label = o.optString("label");
            int dash = label.lastIndexOf(" — ");
            String file = o.optString("file");
            String tmdb = tmdbId(file);
            if (dash <= 0 || tmdb == null) continue;   // "Clear Titles" and the like
            long at = time(label.substring(dash + 3), "EEE, dd MMM yyyy hh:mm a");
            if (at <= 0 || now - at > STREMIO_DAYS * 86_400_000L) continue;
            String play = lastFile.get(tmdb);
            JSONObject open;
            if (play != null) open = playCall(new JSONObject().put("file", play), null);
            else if ("directory".equals(o.optString("filetype"))) open = windowCall(file, true);
            else open = playCall(new JSONObject().put("file", file), null);
            out.add(new Watching(Watching.Source.STREMIO, "jt:" + tmdb, label.substring(0, dash), "",
                    art(o.optJSONObject("art"), "tvshow.landscape", "fanart", "landscape", "poster", "thumb"),
                    -1, -1, at, open, null));
        }
        return out;
    }

    /** Jacktook puts the TMDB id in its URLs as JSON, {@code "tmdb_id": 1429} or {@code "tmdb_id": "1429"}. */
    static String tmdbId(String url) {
        String decoded;
        try {
            decoded = URLDecoder.decode(url, "UTF-8");
            decoded = URLDecoder.decode(decoded, "UTF-8");   // play_media nests an encoded URL in its data
        } catch (IllegalArgumentException | java.io.UnsupportedEncodingException e) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"tmdb_id\":\\s*\"?(\\d+)").matcher(decoded);
        return m.find() ? m.group(1) : null;
    }

    static JSONObject playCall(JSONObject item, JSONObject options) throws JSONException {
        JSONObject params = new JSONObject().put("item", item);
        if (options != null) params.put("options", options);
        return new JSONObject().put("method", "Player.Open").put("params", params);
    }

    /**
     * Opens {@code directory} in Kodi's Videos window. With {@code back}, Back leaves Kodi's Videos window at
     * once ("return"). A remote button's folder (RemoteKeys) goes without it: with "return", Kodi kept its last
     * folder instead of kino.pub's root (FLEET-143).
     */
    static JSONObject windowCall(String directory, boolean back) throws JSONException {
        JSONArray parameters = new JSONArray().put(directory);
        if (back) parameters.put("return");
        return new JSONObject().put("method", "GUI.ActivateWindow").put("params", new JSONObject()
                .put("window", "videos").put("parameters", parameters));
    }

    /**
     * Brings Kodi to the front, then sends the card's call once Kodi answers: at once when it runs,
     * after its start-up otherwise. An open dialog (an add-on's message) blocks GUI.ActivateWindow, so Back
     * closes it first (FLEET-143).
     */
    static void open(Context context, JSONObject call) {
        PackageManager pm = context.getPackageManager();
        Intent launch = pm.getLeanbackLaunchIntentForPackage(PACKAGE);
        if (launch == null) launch = pm.getLaunchIntentForPackage(PACKAGE);
        if (launch == null) return;
        Launch.open(context, launch);
        new Thread(() -> {
            long deadline = System.currentTimeMillis() + START_WAIT_MS;
            while (System.currentTimeMillis() < deadline) {
                try {
                    closeDialogs();
                    call(call.getString("method"), call.optJSONObject("params"));
                    return;
                } catch (IOException e) {
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException stop) {
                        return;
                    }
                } catch (JSONException e) {
                    Log.w(TAG, "open: " + e);
                    return;
                }
            }
            Log.w(TAG, "Kodi did not answer: " + call);
        }, "kodi-open").start();
    }

    /** Back on each modal dialog Kodi shows, three at most. */
    private static void closeDialogs() throws IOException, JSONException {
        JSONObject ask = new JSONObject().put("booleans", new JSONArray().put(MODAL));
        for (int i = 0; i < 3 && ((JSONObject) call("XBMC.GetInfoBooleans", ask)).optBoolean(MODAL); i++) {
            call("Input.Back", null);
        }
    }

    /** Picture URLs from Kodi's art in this order; only web ones (a file share needs Kodi's own access). */
    static List<String> art(JSONObject art, String... keys) {
        List<String> out = new ArrayList<>();
        for (int i = 0; art != null && i < keys.length; i++) {
            String url = imageUrl(art.optString(keys[i]));
            if (url != null && !out.contains(url)) out.add(url);
        }
        return out;
    }

    /** "image://https%3a%2f%2f.../" to the https URL inside; null for anything else. */
    static String imageUrl(String image) {
        if (!image.startsWith("image://")) return image.startsWith("http") ? image : null;
        String inner = image.substring("image://".length());
        if (inner.endsWith("/")) inner = inner.substring(0, inner.length() - 1);
        try {
            inner = URLDecoder.decode(inner, "UTF-8");
        } catch (IllegalArgumentException | java.io.UnsupportedEncodingException e) {
            return null;
        }
        return inner.startsWith("http") ? inner : null;
    }

    /** A Kodi time in the TV's own zone; 0 when it does not parse. */
    private static long time(String text, String pattern) {
        try {
            return new SimpleDateFormat(pattern, Locale.ENGLISH).parse(text.trim()).getTime();
        } catch (ParseException e) {
            return 0;
        }
    }
}
