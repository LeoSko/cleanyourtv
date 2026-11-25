package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import java.util.HashMap;
import java.util.Map;

/**
 * Home's own line icons for the drawn tiles (FLEET-501): one simplified mark per app, keeping only the idea
 * of the app's logo (YouTube's rounded screen and play, Kodi's four-part kite, Spotify's three waves). Each
 * is drawn on a 24-unit square with a light {@code line} and one {@code accent} part in the background's key
 * colour. An app without a mark here gets its initial instead.
 */
final class Glyphs {
    /** One app's mark on the 24-unit square. */
    private interface Mark {
        void draw(Canvas c, Paint line, Paint accent);
    }

    private static final Map<String, Mark> MARKS = new HashMap<>();

    static {
        MARKS.put("org.smarttube.beta", Glyphs::play);
        MARKS.put("org.smarttube.stable", Glyphs::play);
        MARKS.put("com.teamsmart.videomanager.tv", Glyphs::play);
        MARKS.put("com.google.android.youtube.tv", Glyphs::play);
        MARKS.put("org.xbmc.kodi", Glyphs::kite);
        MARKS.put("com.spotify.tv.android", Glyphs::waves);
        MARKS.put("com.stremio.one", Glyphs::gem);
        MARKS.put("com.android.vending", Glyphs::store);
        MARKS.put("com.google.android.play.games", Glyphs::pad);
        MARKS.put("com.google.android.videos", Glyphs::screen);
        MARKS.put("com.vt.tv.tvcenter", Glyphs::screen);
        MARKS.put("com.kinopub", Glyphs::film);
        MARKS.put("com.phlox.tvwebbrowser", Glyphs::globe);
        MARKS.put("com.cxinventor.file.explorer", Glyphs::folder);
        MARKS.put("com.esaba.downloader", Glyphs::download);
        MARKS.put("com.frogmind.badland", Glyphs::creature);
        MARKS.put("com.android.tv.settings", Glyphs::gear);
        MARKS.put("com.vt.tv.ai_sense", Glyphs::spark);
        MARKS.put("com.vt.tv.mediacenter", Glyphs::reel);
        MARKS.put("com.vt.tv.mobiledeviceconnectiontips", Glyphs::cast);
        MARKS.put("com.vt.tv.singlelisten", Glyphs::phones);
        MARKS.put("com.gathin.tvhome", Glyphs::home);
    }

    private Glyphs() {
    }

    /** Whether {@code pkg} has a mark of its own; the others get the monogram. */
    static boolean has(String pkg) {
        return MARKS.containsKey(pkg);
    }

    /** Draws {@code pkg}'s mark on a 24-unit square already mapped onto the tile; false when it has none. */
    static boolean draw(Canvas c, String pkg, Paint line, Paint accent) {
        Mark mark = MARKS.get(pkg);
        if (mark == null) return false;
        mark.draw(c, line, accent);
        return true;
    }

    private static void play(Canvas c, Paint line, Paint accent) {
        Path p = new Path();
        c.drawRoundRect(new RectF(2, 5, 22, 19), 5, 5, line);
        tri(p, 10, 9, 10, 15, 15.5f, 12);
        c.drawPath(p, accent);
    }

    private static void kite(Canvas c, Paint line, Paint accent) {
        diamond(c, 13.5f, 12, 4.6f, accent);
        diamond(c, 13.5f, 4, 2.8f, line);
        diamond(c, 13.5f, 20, 2.8f, line);
        diamond(c, 5, 12, 2.8f, line);
    }


    private static void waves(Canvas c, Paint line, Paint accent) {
        Paint open = stroke(accent);
        Path p = new Path();
        c.drawCircle(12, 12, 10, line);
        wave(c, p, 9.2f, 6.8f, 0.9f, open);
        wave(c, p, 12.4f, 5.6f, 0.7f, open);
        wave(c, p, 15.4f, 4.4f, 0.5f, open);
    }

    private static void gem(Canvas c, Paint line, Paint accent) {
        Path p = new Path();
        diamond(c, 12, 12, 9.5f, line);
        tri(p, 10, 8.8f, 10, 15.2f, 15, 12);
        c.drawPath(p, accent);
    }

    private static void store(Canvas c, Paint line, Paint accent) {
        Path p = new Path();
        p.moveTo(5, 3.5f);
        p.lineTo(5, 20.5f);
        p.lineTo(20, 12);
        p.close();
        c.drawPath(p, line);
        p.reset();
        tri(p, 5, 3.5f, 5, 12, 12.5f, 7.75f);
        c.drawPath(p, accent);
    }

    private static void pad(Canvas c, Paint line, Paint accent) {
        c.drawRoundRect(new RectF(2, 7, 22, 18), 5.5f, 5.5f, line);
        c.drawLine(7, 10.5f, 7, 14.5f, line);
        c.drawLine(5, 12.5f, 9, 12.5f, line);
        c.drawCircle(15.5f, 11.2f, 1.3f, accent);
        c.drawCircle(18, 13.8f, 1.3f, accent);
    }

    private static void screen(Canvas c, Paint line, Paint accent) {
        Path p = new Path();
        c.drawRoundRect(new RectF(2.5f, 4, 21.5f, 17), 2.5f, 2.5f, line);
        c.drawLine(8, 20.5f, 16, 20.5f, line);
        tri(p, 10.5f, 8, 10.5f, 13, 14.5f, 10.5f);
        c.drawPath(p, accent);
    }

    private static void film(Canvas c, Paint line, Paint accent) {
        Paint open = stroke(accent);
        Path p = new Path();
        c.drawRoundRect(new RectF(3, 9, 21, 20), 2, 2, line);
        p.moveTo(3, 9);
        p.lineTo(20.5f, 4);
        c.drawPath(p, line);
        p.reset();
        p.moveTo(8, 7.6f);
        p.lineTo(10.5f, 11.5f);
        p.moveTo(13.5f, 6.2f);
        p.lineTo(16, 10);
        c.drawPath(p, open);
    }

    private static void globe(Canvas c, Paint line, Paint accent) {
        c.drawCircle(12, 12, 9.5f, line);
        c.drawOval(new RectF(8, 2.5f, 16, 21.5f), line);
        c.drawLine(2.5f, 12, 21.5f, 12, accent);
    }

    private static void folder(Canvas c, Paint line, Paint accent) {
        Path p = new Path();
        p.moveTo(2.5f, 7);
        p.lineTo(2.5f, 19);
        p.lineTo(21.5f, 19);
        p.lineTo(21.5f, 8.5f);
        p.lineTo(11.5f, 8.5f);
        p.lineTo(9.5f, 5.5f);
        p.lineTo(3.5f, 5.5f);
        p.close();
        c.drawPath(p, line);
        c.drawLine(6, 13.5f, 18, 13.5f, accent);
    }

    private static void download(Canvas c, Paint line, Paint accent) {
        Paint open = stroke(accent);
        Path p = new Path();
        c.drawLine(12, 3, 12, 14, open);
        p.moveTo(7.5f, 9.5f);
        p.lineTo(12, 14);
        p.lineTo(16.5f, 9.5f);
        c.drawPath(p, open);
        p.reset();
        p.moveTo(3.5f, 15);
        p.lineTo(3.5f, 20);
        p.lineTo(20.5f, 20);
        p.lineTo(20.5f, 15);
        c.drawPath(p, line);
    }

    private static void creature(Canvas c, Paint line, Paint accent) {
        c.drawCircle(11, 13, 7.5f, line);
        c.drawCircle(13.2f, 11.6f, 2.6f, accent);
        c.drawLine(3.8f, 8.6f, 1.6f, 6.2f, line);
        c.drawLine(4.6f, 7.2f, 3.4f, 4.2f, line);
        c.drawLine(18.5f, 9.2f, 20.6f, 6.4f, line);
    }

    private static void gear(Canvas c, Paint line, Paint accent) {
        for (int i = 0; i < 8; i++) {
            double a = Math.PI / 4 * i;
            c.drawLine((float) (12 + 7 * Math.cos(a)), (float) (12 + 7 * Math.sin(a)),
                    (float) (12 + 10 * Math.cos(a)), (float) (12 + 10 * Math.sin(a)), line);
        }
        c.drawCircle(12, 12, 6.5f, line);
        c.drawCircle(12, 12, 2.4f, accent);
    }

    private static void spark(Canvas c, Paint line, Paint accent) {
        Path p = new Path();
        star(p, 10, 13, 8);
        c.drawPath(p, line);
        p.reset();
        star(p, 18.5f, 5.5f, 3.5f);
        c.drawPath(p, accent);
    }

    private static void reel(Canvas c, Paint line, Paint accent) {
        c.drawCircle(12, 12, 9.5f, line);
        c.drawCircle(12, 6.8f, 1.8f, accent);
        c.drawCircle(12, 17.2f, 1.8f, accent);
        c.drawCircle(6.8f, 12, 1.8f, accent);
        c.drawCircle(17.2f, 12, 1.8f, accent);
    }

    private static void cast(Canvas c, Paint line, Paint accent) {
        Paint open = stroke(accent);
        c.drawRoundRect(new RectF(6.5f, 2.5f, 15.5f, 21.5f), 2.5f, 2.5f, line);
        c.drawArc(new RectF(14, 7, 21, 17), -50, 100, false, open);
        c.drawArc(new RectF(16.5f, 4, 23.5f, 20), -45, 90, false, open);
    }

    private static void phones(Canvas c, Paint line, Paint accent) {
        c.drawArc(new RectF(3.5f, 3.5f, 20.5f, 22), 180, 180, false, line);
        c.drawRoundRect(new RectF(2.5f, 13, 7.5f, 21), 2, 2, accent);
        c.drawRoundRect(new RectF(16.5f, 13, 21.5f, 21), 2, 2, accent);
    }

    private static void home(Canvas c, Paint line, Paint accent) {
        Path p = new Path();
        p.moveTo(3, 11);
        p.lineTo(12, 3.5f);
        p.lineTo(21, 11);
        p.moveTo(5.5f, 9);
        p.lineTo(5.5f, 20.5f);
        p.lineTo(18.5f, 20.5f);
        p.lineTo(18.5f, 9);
        c.drawPath(p, line);
        c.drawRoundRect(new RectF(10, 13.5f, 14, 20.5f), 1, 1, accent);
    }

    /** The accent as a line, for its open strokes and arcs: the fill would close them. */
    private static Paint stroke(Paint accent) {
        Paint open = new Paint(accent);
        open.setStyle(Paint.Style.STROKE);
        return open;
    }

    /** A closed triangle through three points given as x, y pairs. */
    private static void tri(Path p, float... xy) {
        p.moveTo(xy[0], xy[1]);
        p.lineTo(xy[2], xy[3]);
        p.lineTo(xy[4], xy[5]);
        p.close();
    }

    private static void diamond(Canvas c, float x, float y, float r, Paint paint) {
        Path p = new Path();
        p.moveTo(x, y - r);
        p.lineTo(x + r, y);
        p.lineTo(x, y + r);
        p.lineTo(x - r, y);
        p.close();
        c.drawPath(p, paint);
    }

    /** One of Spotify's waves: a shallow arc across the circle at {@code y}, {@code half} wide each side. */
    private static void wave(Canvas c, Path p, float y, float half, float sag, Paint paint) {
        p.reset();
        p.moveTo(12 - half, y);
        p.quadTo(12, y - 2.6f * sag - 0.6f, 12 + half, y + sag);
        c.drawPath(p, paint);
    }

    /** A four-point sparkle at {@code x, y} reaching {@code r} out. */
    private static void star(Path p, float x, float y, float r) {
        float k = r * 0.22f;
        p.moveTo(x, y - r);
        p.quadTo(x + k, y - k, x + r, y);
        p.quadTo(x + k, y + k, x, y + r);
        p.quadTo(x - k, y + k, x - r, y);
        p.quadTo(x - k, y - k, x, y - r);
        p.close();
    }
}
