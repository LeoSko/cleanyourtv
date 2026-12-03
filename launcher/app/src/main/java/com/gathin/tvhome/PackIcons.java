package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import com.gathin.sky.Net;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The app logos the home PC drew in the style of each background (FLEET-501, docs/live-sky.md, App icons).
 * Home sends its apps with their own icons to the bridge when the list changes; the home PC draws each one
 * for every sky pack, and Home downloads the set of the pack that shows into {@code files/pack_icons/<pack>}.
 * A new app shows its own icon cut out until its drawn logo is there.
 */
final class PackIcons {
    private static final String TAG = "PackIcons";
    /** A look at the pack's icon list at most this often: the home PC adds a new app's logo within minutes. */
    private static final long CHECK_MS = 10 * 60_000L;
    /** The side, in pixels, of each app icon sent to the bridge. */
    private static final int SENT = 256;

    private final String base;
    private final String token;
    private final File skyRoot;
    private final File root;
    private final SharedPreferences preferences;
    private final Runnable changed;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Bitmap> icons = new HashMap<>();
    private String pack = "";
    private long checkedAt;
    private boolean busy;

    /** {@code changed} runs on the main thread when the shown pack's icons changed. */
    PackIcons(Context ctx, Runnable changed) {
        base = ctx.getString(R.string.bridge_url).trim();
        token = ctx.getString(R.string.bridge_token).trim();
        skyRoot = new File(ctx.getFilesDir(), "sky");
        root = new File(ctx.getFilesDir(), "pack_icons");
        preferences = ctx.getSharedPreferences("pack_icons", Context.MODE_PRIVATE);
        this.changed = changed;
        String last = preferences.getString("pack", "");
        if (!last.isEmpty()) loadFrom(last);
    }

    /** The drawn logo of {@code pkg} for the pack that shows; null when there is none yet. */
    Bitmap icon(String pkg) {
        return icons.get(pkg);
    }

    /** Looks at the pack that shows and its icon list when due; a new pack is looked at at once. */
    void check() {
        if (base.isEmpty() || token.isEmpty() || busy) return;
        String shown = shownPack();
        long now = System.currentTimeMillis();
        if (shown.isEmpty() || shown.equals(pack) && now - checkedAt < CHECK_MS) return;
        busy = true;
        checkedAt = now;
        worker.execute(() -> {
            boolean fresh = false;
            try {
                fresh = sync(shown);
            } catch (IOException | JSONException e) {
                Log.w(TAG, "icons of " + shown + ": " + e);
            }
            boolean show = fresh || !shown.equals(pack);
            main.post(() -> {
                busy = false;
                if (!show) return;
                loadFrom(shown);
                preferences.edit().putString("pack", shown).apply();
                changed.run();
            });
        });
    }

    /** Sends the apps and their own icons to the bridge when the list differs from the last one sent. */
    void report(List<TileEntry> entries) {
        if (base.isEmpty() || token.isEmpty()) return;
        List<String> pkgs = new ArrayList<>();
        Map<String, TileEntry> byPkg = new HashMap<>();
        for (TileEntry e : entries) {
            if (e.kind == TileEntry.HOME_SETTINGS || e.icon == null || byPkg.containsKey(e.pkg)) continue;
            pkgs.add(e.pkg);
            byPkg.put(e.pkg, e);
        }
        Collections.sort(pkgs);
        String signature = String.join(",", pkgs);
        if (pkgs.isEmpty() || signature.equals(preferences.getString("sent", ""))) return;
        List<String[]> apps = new ArrayList<>();
        for (String pkg : pkgs) apps.add(new String[]{pkg, byPkg.get(pkg).label, png(byPkg.get(pkg).icon)});
        worker.execute(() -> {
            try {
                JSONArray list = new JSONArray();
                for (String[] a : apps) list.put(new JSONObject().put("pkg", a[0]).put("label", a[1]).put("icon", a[2]));
                String answer = Net.post(base + "/api/tv/device/apps?token=" + token, "application/json",
                        new JSONObject().put("apps", list).toString(), null);
                if (new JSONObject(answer).optBoolean("ok")) preferences.edit().putString("sent", signature).apply();
            } catch (IOException | JSONException e) {
                Log.w(TAG, "report: " + e);
            }
        });
    }

    /** The pack every screen shows, as the sky controller last heard it from the bridge; empty before that. */
    private String shownPack() {
        try {
            return new String(Files.readAllBytes(new File(skyRoot, "shared.txt").toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    /** Downloads the pack's new or changed icons, drops the ones it no longer lists and the other packs' sets; true when something changed. */
    private boolean sync(String id) throws IOException, JSONException {
        String url = base + "/api/tv/device/sky/icons/" + id + "/";
        JSONObject index;
        try {
            index = new JSONObject(Net.get(url + "index.json?token=" + token));
        } catch (JSONException e) {
            // A pack with no drawn icons yet: the bridge answers 404.
            return false;
        }
        File dir = new File(root, id);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdir " + dir);
        boolean any = false;
        Set<String> listed = new HashSet<>();
        for (Iterator<String> it = index.keys(); it.hasNext(); ) {
            String pkg = it.next();
            listed.add(pkg);
            String sha = index.getString(pkg);
            File file = new File(dir, pkg + ".png");
            if (file.isFile() && sha.equals(preferences.getString(id + "/" + pkg, ""))) continue;
            Net.download(url + pkg + ".png?token=" + token, file);
            preferences.edit().putString(id + "/" + pkg, sha).apply();
            any = true;
        }
        // FLEET-702: the home PC drops an app whose drawn logo was bad; it shows its own icon again.
        for (String name : stale(listed, dir.list())) {
            File file = new File(dir, name);
            if (!file.delete()) {
                Log.w(TAG, "delete " + file);
                continue;
            }
            preferences.edit().remove(id + "/" + name.substring(0, name.length() - 4)).apply();
            any = true;
        }
        File[] packs = root.listFiles();
        if (packs != null) for (File other : packs) if (!other.getName().equals(id)) deleteTree(other);
        return any;
    }

    /** The icon files among {@code names} whose app is not in {@code listed}, the pack's icon list. */
    static List<String> stale(Set<String> listed, String[] names) {
        List<String> out = new ArrayList<>();
        if (names == null) return out;
        for (String name : names) {
            if (name.endsWith(".png") && !listed.contains(name.substring(0, name.length() - 4))) out.add(name);
        }
        return out;
    }

    private void loadFrom(String id) {
        pack = id;
        icons.clear();
        File[] files = new File(root, id).listFiles((d, name) -> name.endsWith(".png"));
        if (files == null) return;
        for (File f : files) {
            Bitmap b = BitmapFactory.decodeFile(f.getPath());
            if (b != null) icons.put(f.getName().substring(0, f.getName().length() - 4), b);
        }
    }

    /** The app's own icon drawn at SENT pixels, as base64 PNG. */
    private static String png(Drawable icon) {
        Bitmap bitmap = Bitmap.createBitmap(SENT, SENT, Bitmap.Config.ARGB_8888);
        Drawable d = icon.getConstantState() != null ? icon.getConstantState().newDrawable().mutate() : icon;
        d.setBounds(0, 0, SENT, SENT);
        d.draw(new Canvas(bitmap));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    private static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        if (!f.delete()) Log.w(TAG, "delete " + f);
    }
}
