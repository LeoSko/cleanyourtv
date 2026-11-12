package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.res.ResourcesCompat;

import com.gathin.sky.Net;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * The cards of the Continue watching panel (ContinueRow), each the size of a dock tile so the panel reads
 * as the dock row going on: the picture, the title over a shade at its foot, the app's badge, the time
 * left and the progress bar. Keeps the pictures already loaded, so a refresh does not fetch them again.
 */
final class ContinueCards {
    private static final String TAG = "ContinueCards";
    private static final int RADIUS_DP = 10;

    private final Context context;
    private final ExecutorService worker;
    private final Handler main;
    private final float density;
    private Map<String, Bitmap> pictures = new HashMap<>();
    private Map<String, Bitmap> next = new HashMap<>();

    ContinueCards(Context context, ExecutorService worker, Handler main) {
        this.context = context;
        this.worker = worker;
        this.main = main;
        density = context.getResources().getDisplayMetrics().density;
    }

    /** Starts a new set of cards: pictures the new set does not use are let go at finish(). */
    void begin() {
        next = new HashMap<>();
    }

    void finish() {
        pictures = next;
    }

    /** One card of width by height pixels; the caller adds the click, long press and the panel's focus moves. */
    View card(Watching item, int width, int height) {
        FrameLayout frame = new FrameLayout(context);
        frame.setFocusable(true);
        frame.setBackground(rounded(0xFF222226, RADIUS_DP));
        frame.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(RADIUS_DP));
            }
        });
        frame.setClipToOutline(true);
        ImageView picture = new ImageView(context);
        picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(picture, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Bitmap cached = pictures.get(item.key);
        if (cached != null) {
            picture.setImageBitmap(cached);
            next.put(item.key, cached);
        } else {
            loadPicture(item, picture, width);
        }
        View shade = new View(context);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0, 0xD9000000}));
        frame.addView(shade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height * 2 / 3, Gravity.BOTTOM));
        FrameLayout.LayoutParams text = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        text.bottomMargin = dp(9);
        frame.addView(titles(item), text);
        frame.addView(badge(item.source), corner(Gravity.TOP | Gravity.START));
        if (item.secondsLeft > 0) frame.addView(timeLeft(item.secondsLeft), corner(Gravity.TOP | Gravity.END));
        if (item.percent >= 0) {
            View track = new View(context);
            track.setBackgroundColor(0x66FFFFFF);
            frame.addView(track, bar(ViewGroup.LayoutParams.MATCH_PARENT));
            View progress = new View(context);
            progress.setBackgroundColor(item.source.color);
            frame.addView(progress, bar(width * Math.min(100, item.percent) / 100));
        }
        frame.setOnFocusChangeListener((v, focused) -> {
            v.animate().scaleX(focused ? 1.08f : 1f).scaleY(focused ? 1.08f : 1f).setDuration(150).start();
            frame.setForeground(focused ? stroke(RADIUS_DP) : null);
        });
        return frame;
    }

    /** The closed panel's handle: a small round arrow, outlined and larger while focused. */
    View arrow() {
        TextView t = new TextView(context);
        t.setText("\u203A");
        t.setGravity(Gravity.CENTER);
        t.setTextSize(24f);
        t.setTextColor(0xFFFFFFFF);
        t.setIncludeFontPadding(false);
        t.setPadding(0, 0, 0, dp(3));
        t.setTypeface(ResourcesCompat.getFont(context, R.font.outfit_medium));
        t.setContentDescription(context.getString(R.string.continue_watching));
        t.setFocusable(true);
        GradientDrawable resting = rounded(0x66000000, 20);
        resting.setStroke(dp(1), 0x59FFFFFF);
        t.setBackground(resting);
        t.setOnFocusChangeListener((v, focused) -> {
            v.animate().scaleX(focused ? 1.2f : 1f).scaleY(focused ? 1.2f : 1f).setDuration(150).start();
            v.setForeground(focused ? stroke(20) : null);
        });
        return t;
    }

    private LinearLayout titles(Watching item) {
        LinearLayout lines = new LinearLayout(context);
        lines.setOrientation(LinearLayout.VERTICAL);
        lines.setPadding(dp(10), 0, dp(10), 0);
        lines.addView(line(item.title, 13f, 0xFFFFFFFF, R.font.outfit_medium));
        if (!item.subtitle.isEmpty()) lines.addView(line(item.subtitle, 11f, 0xB3FFFFFF, R.font.outfit_regular));
        return lines;
    }

    private TextView line(String text, float sp, int color, int font) {
        TextView t = new TextView(context);
        t.setText(text);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(ResourcesCompat.getFont(context, font));
        t.setShadowLayer(dp(3), 0, 0, 0x99000000);
        return t;
    }

    private TextView badge(Watching.Source source) {
        TextView t = chip(source.badge);
        t.setBackground(rounded(source.color, 6));
        return t;
    }

    private TextView timeLeft(int seconds) {
        int minutes = Math.max(1, Math.round(seconds / 60f));
        String text = minutes < 60 ? context.getString(R.string.minutes_left, minutes)
                : context.getString(R.string.hours_minutes_left, minutes / 60, minutes % 60);
        TextView t = chip(text);
        t.setBackground(rounded(0xCC000000, 6));
        return t;
    }

    private TextView chip(String text) {
        TextView t = new TextView(context);
        t.setText(text);
        t.setTextSize(10f);
        t.setTextColor(0xFFFFFFFF);
        t.setTypeface(ResourcesCompat.getFont(context, R.font.outfit_medium));
        t.setPadding(dp(6), dp(1), dp(6), dp(2));
        return t;
    }

    private FrameLayout.LayoutParams corner(int gravity) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, gravity);
        lp.setMargins(dp(7), dp(7), dp(7), 0);
        return lp;
    }

    /** The progress bar and its track along the card's foot. */
    private FrameLayout.LayoutParams bar(int width) {
        return new FrameLayout.LayoutParams(width, dp(3), Gravity.BOTTOM | Gravity.START);
    }

    /** The first of the card's pictures that loads, scaled down near the card's width on the way in. */
    private void loadPicture(Watching item, ImageView into, int width) {
        worker.execute(() -> {
            Bitmap bitmap = null;
            File file = new File(context.getCacheDir(), "thumb_" + item.key.replaceAll("[^A-Za-z0-9_-]", "_") + ".jpg");
            for (int i = 0; bitmap == null && i < item.images.size(); i++) {
                try {
                    if (!file.isFile()) Net.download(item.images.get(i), file);
                    bitmap = decode(file, width);
                } catch (Exception e) {
                    Log.w(TAG, "picture " + item.key + ": " + e);
                }
                if (bitmap == null && !file.delete()) Log.w(TAG, "cannot drop " + file);
            }
            Bitmap shown = bitmap;
            if (shown == null) return;
            main.post(() -> {
                pictures.put(item.key, shown);
                into.setImageBitmap(shown);
            });
        });
    }

    /** kino.pub's wide posters are about 2000 pixels across: decode at a power-of-two share near width. */
    private static Bitmap decode(File file, int width) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), bounds);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (bounds.outWidth / (options.inSampleSize * 2) >= width) options.inSampleSize *= 2;
        return BitmapFactory.decodeFile(file.getPath(), options);
    }

    GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable stroke(int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(0);
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(3), 0xFFFFFFFF);
        return d;
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
