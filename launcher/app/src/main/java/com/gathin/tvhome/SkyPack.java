package com.gathin.tvhome;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * One picture's sky pack on disk (docs/live-sky.md): five aligned variants, the sky mask, the depth map
 * and scene.json, in {@code <root>/<id>/}. {@link #sync} fetches a pack from the projector bridge when its
 * index lists a newer revision; it downloads into {@code <id>.part} and renames the folder at the end, so a
 * pack on disk is always complete.
 *
 * Needs no Activity: a live wallpaper can keep its own root folder.
 */
final class SkyPack {
    static final String SKY = "sky.png";
    static final String DEPTH = "depth.png";
    private static final String SCENE = "scene.json";
    /** The index revision this copy came from; scene.json may carry another number. */
    private static final String REV = "rev";
    private static final String[] FILES = {SCENE, "day.jpg", "dawn.jpg", "dusk.jpg", "blue.jpg", "night.jpg", SKY, DEPTH};

    final File dir;
    /** Horizon as a fraction of the picture height from the top. */
    final float horizon;
    final int rev;

    private SkyPack(File dir, float horizon, int rev) {
        this.dir = dir;
        this.horizon = horizon;
        this.rev = rev;
    }

    /** The pack of picture {@code id}, or null when none is on disk. */
    static SkyPack load(File root, String id) {
        File dir = new File(root, id);
        for (String name : FILES) {
            if (!new File(dir, name).isFile()) return null;
        }
        try {
            JSONObject scene = new JSONObject(read(new File(dir, SCENE)));
            File rev = new File(dir, REV);
            int number = rev.isFile() ? Integer.parseInt(read(rev).trim()) : scene.optInt("rev", 0);
            return new SkyPack(dir, (float) scene.optDouble("horizon", 0.5), number);
        } catch (IOException | JSONException | NumberFormatException e) {
            return null;
        }
    }

    /** A pack picture by variant name ("day", "dawn", "dusk", "blue", "night") or file name. */
    File file(String name) {
        return new File(dir, name.contains(".") ? name : name + ".jpg");
    }

    /**
     * Blocking. Brings the pack of {@code id} up to the index revision and drops the packs the index no
     * longer lists. Returns true when it downloaded a new copy.
     */
    static boolean sync(File root, String id, String base, String token) throws IOException, JSONException {
        String api = base + "/api/tv/device/sky/";
        JSONObject packs = new JSONObject(Net.get(api + "index.json?token=" + token)).optJSONObject("packs");
        if (packs == null) return false;
        prune(root, packs);
        int rev = packs.optInt(id, 0);
        SkyPack local = load(root, id);
        if (rev <= 0 || (local != null && local.rev >= rev)) return false;
        File part = new File(root, id + ".part");
        delete(part);
        if (!part.mkdirs()) throw new IOException("mkdir failed: " + part);
        for (String name : FILES) Net.download(api + id + "/" + name + "?token=" + token, new File(part, name));
        write(new File(part, REV), Integer.toString(rev));
        File dir = new File(root, id);
        delete(dir);
        if (!part.renameTo(dir)) throw new IOException("rename failed: " + dir);
        return true;
    }

    /** Packs of pictures the index dropped, and parts of cut downloads, go. */
    private static void prune(File root, JSONObject packs) {
        File[] dirs = root.listFiles(File::isDirectory);
        if (dirs == null) return;
        for (File dir : dirs) {
            if (!packs.has(dir.getName())) delete(dir);
        }
    }

    private static void delete(File dir) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) f.delete();
        }
        dir.delete();
    }

    private static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static void write(File f, String text) throws IOException {
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }
}
