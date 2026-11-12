package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.List;

public class YouTubeTest {

    private static String tile(String id, int percent, String duration, int start) {
        return "{\"tileRenderer\":{\"contentId\":\"" + id + "\",\"contentType\":\"TILE_CONTENT_TYPE_VIDEO\","
                + "\"header\":{\"tileHeaderRenderer\":{\"thumbnailOverlays\":["
                + "{\"thumbnailOverlayResumePlaybackRenderer\":{\"percentDurationWatched\":" + percent + "}},"
                + "{\"thumbnailOverlayTimeStatusRenderer\":{\"text\":{\"simpleText\":\"" + duration + "\"}}}]}},"
                + "\"metadata\":{\"tileMetadataRenderer\":{\"title\":{\"simpleText\":\"T " + id + "\"},"
                + "\"lines\":[{\"lineRenderer\":{\"items\":[{\"lineItemRenderer\":{\"text\":{\"runs\":[{\"text\":\"Ch\"}]}}}]}}]}},"
                + "\"onSelectCommand\":{\"watchEndpoint\":{\"videoId\":\"" + id + "\",\"startTimeSeconds\":" + start + "}}}}";
    }

    private static List<YouTube.Video> parse(String... tiles) throws Exception {
        return YouTube.parseHistory(new JSONObject("{\"items\":[" + String.join(",", tiles) + "]}"), 10,
                Collections.emptySet());
    }

    @Test
    public void skipsHiddenVideosBeforeTheLimit() throws Exception {
        List<YouTube.Video> v = YouTube.parseHistory(new JSONObject("{\"items\":["
                + tile("a", 50, "30:00", 900) + "," + tile("b", 50, "30:00", 900) + ","
                + tile("c", 50, "30:00", 900) + "]}"), 2, Collections.singleton("a"));
        assertEquals(2, v.size());
        assertEquals("b", v.get(0).id);
        assertEquals("c", v.get(1).id);
    }

    @Test
    public void keepsOnlyStartedUnfinishedLongVideos() throws Exception {
        List<YouTube.Video> v = parse(
                tile("half", 52, "1:27:57", 2748),
                tile("done", 100, "21:00", 0),
                tile("nearEnd", 90, "21:00", 1134),
                tile("clip", 40, "3:46", 90),
                tile("barely", 3, "40:00", 72),
                tile("endScreen", 89, "8:00", 440),
                tile("half", 52, "1:27:57", 2748));
        assertEquals(1, v.size());
        assertEquals("half", v.get(0).id);
        assertEquals("Ch", v.get(0).channel);
        assertEquals(5277 - 2748, v.get(0).secondsLeft);
        assertEquals("https://www.youtube.com/watch?v=half&t=2748s", v.get(0).watchUrl());
    }

    @Test
    public void parsesDurations() {
        assertEquals(699, YouTube.parseDuration("11:39"));
        assertEquals(5277, YouTube.parseDuration("1:27:57"));
        assertEquals(-1, YouTube.parseDuration("LIVE"));
        assertEquals(-1, YouTube.parseDuration("42"));
    }

    @Test
    public void searchTakesTheFirstVideoOrMusicCard() throws Exception {
        JSONObject page = new JSONObject("{\"contents\":{\"items\":["
                + "{\"lockupViewModel\":{\"contentType\":\"LOCKUP_CONTENT_TYPE_PLAYLIST\",\"contentId\":\"PL1\"}},"
                + "{\"lockupViewModel\":{\"contentType\":\"LOCKUP_CONTENT_TYPE_MUSIC\",\"contentId\":\"a-8XiE7W7u4\","
                + "\"metadata\":{\"lockupMetadataViewModel\":{\"title\":{\"content\":\"Alps 4K\"}}}}},"
                + "{\"lockupViewModel\":{\"contentType\":\"LOCKUP_CONTENT_TYPE_VIDEO\",\"contentId\":\"later\"}}]}}");
        YouTube.Video v = YouTube.parseSearch(page);
        assertEquals("a-8XiE7W7u4", v.id);
        assertEquals("Alps 4K", v.title);
        assertNull(YouTube.parseSearch(new JSONObject("{}")));
    }
}
