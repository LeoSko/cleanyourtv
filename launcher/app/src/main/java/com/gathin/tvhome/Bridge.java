package com.gathin.tvhome;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import com.gathin.sky.Net;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/**
 * The projector bridge (FLEET-329, FLEET-330): long-polls tg-intel's /api/tv/device/poll. A command there
 * is the owner's "put on X" from the dashboard: search YouTube, open the first video. An update there is
 * a newer APK of this launcher, which SelfUpdate installs. The URL and the token come from
 * local.properties (tv.bridge.url, tv.bridge.token) at build time; without them the bridge stays off.
 * MainActivity and InputKeyService both start it, whichever runs first: the accessibility service keeps
 * the process, and so the poll, alive while another app plays.
 */
final class Bridge {
    private static final String TAG = "Bridge";
    private static final long MAX_BACKOFF_MS = 60_000;
    private static Thread thread;

    private Bridge() {
    }

    static synchronized void start(Context context) {
        if (thread != null) return;
        Context app = context.getApplicationContext();
        String base = app.getString(R.string.bridge_url).trim();
        String token = app.getString(R.string.bridge_token).trim();
        if (base.isEmpty() || token.isEmpty()) return;
        PackageInfo info = packageInfo(app);
        SelfUpdate.announce(app, info);
        long version = info.getLongVersionCode();
        thread = new Thread(() -> loop(app, base, token, version), "bridge");
        thread.setDaemon(true);
        thread.start();
    }

    private static void loop(Context app, String base, String token, long version) {
        YouTube youtube = new YouTube(app);
        long backoff = 0;
        while (true) {
            try {
                if (backoff > 0) Thread.sleep(backoff);
                JSONObject r = new JSONObject(Net.get(base + "/api/tv/device/poll?token=" + token + "&v=" + version));
                JSONObject cmd = r.optJSONObject("cmd");
                if (cmd != null) play(app, youtube, base, token, cmd);
                JSONObject update = r.optJSONObject("update");
                if (update != null) {
                    SelfUpdate.install(app, base + "/api/tv/device/apk?token=" + token, update.getString("sha256"));
                }
                backoff = 0;
            } catch (InterruptedException e) {
                return;
            } catch (IOException | JSONException | RuntimeException e) {
                // Off the network (the projector just woke) or tg-dash restarting: wait longer each time.
                Log.w(TAG, "poll: " + e);
                backoff = Math.min(Math.max(backoff * 2, 5_000), MAX_BACKOFF_MS);
            }
        }
    }

    private static void play(Context app, YouTube youtube, String base, String token, JSONObject cmd)
            throws JSONException {
        JSONObject result = new JSONObject().put("id", cmd.optLong("id"));
        try {
            YouTube.Video video = youtube.search(cmd.getString("query"));
            if (video == null) {
                result.put("ok", false).put("error", "no video found");
            } else {
                boolean opened = YouTube.open(app, video);
                result.put("ok", opened).put("title", video.title).put("error", opened ? "" : "no YouTube app");
            }
        } catch (IOException | JSONException e) {
            result.put("ok", false).put("error", String.valueOf(e.getMessage()));
        }
        try {
            Net.post(base + "/api/tv/device/result?token=" + token, "application/json", result.toString(), null);
        } catch (IOException e) {
            Log.w(TAG, "result: " + e);
        }
    }

    private static PackageInfo packageInfo(Context app) {
        try {
            return app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException e) {
            throw new AssertionError(e);
        }
    }
}
