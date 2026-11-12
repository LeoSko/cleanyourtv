package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.StringReader;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The Continue watching sources (FLEET-341): Kodi's answers, kino.pub's watching items, the merged order. */
public class ContinueSourcesTest {
    private static final String CODE = "S%1$d E%2$d";

    private static YouTube.Video video(String id, int percent) {
        return new YouTube.Video(id, "T " + id, "Ch", percent, 60, 600);
    }

    private static Watching card(String key, long at) {
        return new Watching(Watching.Source.KODI, key, key, "", Collections.emptyList(), -1, -1, at, null, null);
    }

    @Test
    public void readsOneObjectPastNotificationsAndBracesInStrings() throws Exception {
        StringReader in = new StringReader("{\"method\":\"Player.OnPlay\",\"params\":{\"x\":\"}{\"}}"
                + "{\"id\":1,\"result\":{\"label\":\"a \\\"}\\\" b\"}}");
        assertEquals("{\"method\":\"Player.OnPlay\",\"params\":{\"x\":\"}{\"}}", Kodi.readObject(in));
        assertEquals("a \"}\" b", new JSONObject(Kodi.readObject(in)).getJSONObject("result").getString("label"));
        assertNull(Kodi.readObject(in));
    }

    @Test
    public void keepsOnlyWebPictures() {
        assertEquals("https://image.tmdb.org/t/p/w780/x.jpg",
                Kodi.imageUrl("image://https%3a%2f%2fimage.tmdb.org%2ft%2fp%2fw780%2fx.jpg/"));
        assertNull(Kodi.imageUrl("image://video@smb%3a%2f%2f192.168.10.20%2fa.mkv/"));
        assertNull(Kodi.imageUrl(""));
    }

    @Test
    public void libraryCardsResumeWhereKodiStopped() throws Exception {
        JSONObject movies = new JSONObject("{\"movies\":[{\"movieid\":20,\"title\":\"The Martian\","
                + "\"lastplayed\":\"2026-11-07 15:08:58\",\"resume\":{\"position\":2458.0,\"total\":8499.0},"
                + "\"art\":{\"poster\":\"image://smb%3a%2f%2fh%2fp.jpg/\",\"fanart\":\"image://https%3a%2f%2ff.tv%2fa.jpg/\"}}]}");
        JSONObject episodes = new JSONObject("{\"episodes\":[{\"episodeid\":7,\"showtitle\":\"Silo\",\"title\":\"Pilot\","
                + "\"season\":2,\"episode\":5,\"lastplayed\":\"2026-11-08 10:00:00\",\"resume\":{\"position\":30,\"total\":60}}]}");
        List<Watching> cards = Kodi.parseLibrary(movies, episodes, CODE);
        assertEquals(2, cards.size());
        Watching movie = cards.get(0);
        assertEquals("kodi:movie:20", movie.key);
        assertEquals(29, movie.percent);
        assertEquals(8499 - 2458, movie.secondsLeft);
        assertEquals(Collections.singletonList("https://f.tv/a.jpg"), movie.images);
        assertEquals("Player.Open", movie.open.getString("method"));
        assertEquals(20, movie.open.getJSONObject("params").getJSONObject("item").getInt("movieid"));
        assertTrue(movie.open.getJSONObject("params").getJSONObject("options").getBoolean("resume"));
        assertEquals("S2 E5 · Pilot", cards.get(1).subtitle);
        assertTrue(cards.get(1).watchedAt > movie.watchedAt);
    }

    @Test
    public void stremioTitlesOpenTheirLastFile() throws Exception {
        String play = "plugin://plugin.video.jacktook/?action=play_media&data=%7B%22ids%22%3A+%7B%22tmdb_id%22%3A+1429%7D%7D";
        JSONObject titles = new JSONObject("{\"files\":["
                + "{\"label\":\"Clear Titles\",\"file\":\"plugin://plugin.video.jacktook/?action=clear_history\"},"
                + "{\"label\":\"Attack on Titan — Fri, 13 Nov 2026 12:30 AM\",\"filetype\":\"directory\","
                + "\"file\":\"plugin://plugin.video.jacktook/?action=show_seasons_details&ids=%7B%22tmdb_id%22%3A+1429%7D\"},"
                + "{\"label\":\"Clayface — Tue, 27 Oct 2026 12:08 AM\",\"filetype\":\"file\","
                + "\"file\":\"plugin://plugin.video.jacktook/?action=search&ids=%7B%22tmdb_id%22%3A+%221400940%22%7D\"},"
                + "{\"label\":\"Old — Mon, 01 Jun 2026 10:00 PM\",\"filetype\":\"file\","
                + "\"file\":\"plugin://plugin.video.jacktook/?action=search&ids=%7B%22tmdb_id%22%3A+%2255%22%7D\"}]}");
        JSONObject files = new JSONObject("{\"files\":[{\"file\":\"" + play + "\"}]}");
        long now = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ENGLISH).parse("2026-11-13").getTime();
        List<Watching> cards = Kodi.parseStremio(titles, files, now);
        assertEquals(2, cards.size());
        assertEquals("Attack on Titan", cards.get(0).title);
        assertEquals("jt:1429", cards.get(0).key);
        assertEquals(play, cards.get(0).open.getJSONObject("params").getJSONObject("item").getString("file"));
        assertEquals("Player.Open", cards.get(1).open.getString("method"));
        assertEquals("jt:1400940", cards.get(1).key);
    }

    @Test
    public void kinoPubContinuesWithTheNextEpisodeAfterAFinishedOne() throws Exception {
        JSONObject item = new JSONObject("{\"id\":89797,\"title\":\"Silo\",\"seasons\":["
                + "{\"number\":1,\"episodes\":[{\"number\":1,\"title\":\"Кто ты? / Who Are You?\",\"duration\":3110,\"time\":3063,\"status\":1,\"updated\":100},"
                + "{\"number\":2,\"title\":\"Б / Second\",\"duration\":3000,\"time\":0,\"status\":0,\"updated\":0}]}]}");
        Watching w = KinoPub.parseItem(item, CODE, "https://p/");
        assertEquals("S1 E2 · Second", w.subtitle);
        assertEquals(0, w.percent);
        assertEquals(100_000L, w.watchedAt);
        JSONObject params = w.open.getJSONObject("params");
        assertEquals("plugin://video.kino.pub/play/89797?season_index=1&index=2", params.getJSONObject("item").getString("file"));
        assertTrue(!params.has("options"));
        assertEquals(Arrays.asList("https://p/wide/89797.jpg", "https://p/big/89797.jpg"), w.images);
    }

    @Test
    public void kinoPubResumesAMovieAndSkipsAFinishedSeries() throws Exception {
        Watching movie = KinoPub.parseItem(new JSONObject("{\"id\":5,\"title\":\"M\",\"videos\":["
                + "{\"number\":1,\"duration\":7200,\"time\":3725,\"status\":0,\"updated\":50}]}"), CODE, "https://p/");
        assertEquals("plugin://video.kino.pub/play/5", movie.open.getJSONObject("params").getJSONObject("item").getString("file"));
        JSONObject resume = movie.open.getJSONObject("params").getJSONObject("options").getJSONObject("resume");
        assertEquals(1, resume.getInt("hours"));
        assertEquals(2, resume.getInt("minutes"));
        assertEquals(5, resume.getInt("seconds"));
        assertEquals(51, movie.percent);
        assertNull(KinoPub.parseItem(new JSONObject("{\"id\":6,\"seasons\":[{\"episodes\":["
                + "{\"duration\":100,\"time\":100,\"status\":1,\"updated\":9}]}]}"), CODE, "https://p/"));
    }

    @Test
    public void youtubeTimesFollowTheHistoryAndChangedProgress() {
        Map<String, long[]> seen = new HashMap<>();
        seen.put("b", new long[]{40, 500});
        seen.put("c", new long[]{10, 400});
        long[] at = Watching.youtubeTimes(Arrays.asList(video("a", 20), video("b", 40), video("c", 15), video("d", 30)),
                seen, 1000);
        assertEquals(1000, at[0]);   // new at the top: just watched
        assertEquals(500, at[1]);    // unchanged: keeps its time
        assertEquals(499, at[2]);    // progress changed, but the history has it older than b
        assertEquals(498, at[3]);    // new further down: just older than the one before
        long[] first = Watching.youtubeTimes(Arrays.asList(video("a", 20), video("b", 40)), new HashMap<>(), 1_000_000_000L);
        assertEquals(1_000_000_000L - Watching.UNKNOWN_AGE_MS, first[0]);
        assertEquals(first[0] - 1, first[1]);
    }

    @Test
    public void mergePutsTheLastWatchedFirst() {
        List<Watching> merged = Watching.merge(Arrays.asList(card("old", 1), card("new", 3), card("mid", 2)), 2);
        assertEquals(2, merged.size());
        assertEquals("new", merged.get(0).key);
        assertEquals("mid", merged.get(1).key);
    }
}
