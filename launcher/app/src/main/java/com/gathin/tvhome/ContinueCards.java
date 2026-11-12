package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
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
 * The cards of the Continue watching row (ContinueRow): thumbnail with the progress bar and the time left,
 * the title under it, and the thumbnails already loaded, so a refresh of the row does not fetch them again.
 */
final class ContinueCards {
    private static final String TAG = "ContinueCards";
    static final int WIDTH_DP = 160;

    private final Context context;
    private final ExecutorService worker;
    private final Handler main;
    private final float density;
    private Map<String, Bitmap> thumbnails = new HashMap<>();
    private Map<String, Bitmap> next = new HashMap<>();

    ContinueCards(Context context, ExecutorService worker, Handler main) {
        this.context = context;
        this.worker = worker;
        this.main = main;
        density = context.getResources().getDisplayMetrics().density;
    }

    /** Starts a new set of cards: thumbnails the new set does not use are let go at finish(). */
    void begin() {
        next = new HashMap<>();
    }

    void finish() {
        thumbnails = next;
    }

    /** One card; the caller adds the click, long press and the row's focus moves. */
    View card(YouTube.Video video) {
        LinearLayout item = new LinearLayout(context);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setFocusable(true);
        item.setClipChildren(false);
        FrameLayout frame = thumbnailFrame(video);
        item.addView(frame, new LinearLayout.LayoutParams(dp(WIDTH_DP), dp(90)));
        TextView title = new TextView(context);
        title.setText(video.title);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTextSize(13f);
        title.setTextColor(0xB3FFFFFF);
        title.setTypeface(ResourcesCompat.getFont(context, R.font.outfit_regular));
        title.setShadowLayer(dp(3), 0, 0, 0x99000000);
        title.setPadding(dp(2), dp(6), dp(2), 0);
        item.addView(title);
        item.setOnFocusChangeListener((v, focused) -> {
            v.animate().scaleX(focused ? 1.08f : 1f).scaleY(focused ? 1.08f : 1f).setDuration(150).start();
            frame.setForeground(focused ? stroke() : null);
            title.setTextColor(focused ? 0xFFFFFFFF : 0xB3FFFFFF);
        });
        return item;
    }

    private FrameLayout thumbnailFrame(YouTube.Video video) {
        FrameLayout frame = new FrameLayout(context);
        frame.setBackground(rounded(0xFF222226, 10));
        frame.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(10));
            }
        });
        frame.setClipToOutline(true);
        ImageView thumb = new ImageView(context);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(thumb, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Bitmap cached = thumbnails.get(video.id);
        if (cached != null) {
            thumb.setImageBitmap(cached);
            next.put(video.id, cached);
        } else {
            loadThumbnail(video, thumb);
        }
        View track = new View(context);
        track.setBackgroundColor(0x66000000);
        frame.addView(track, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4), Gravity.BOTTOM));
        View progress = new View(context);
        progress.setBackgroundColor(0xFFFF2D3C);
        frame.addView(progress, new FrameLayout.LayoutParams(dp(WIDTH_DP) * video.percent / 100, dp(4), Gravity.BOTTOM));
        TextView left = new TextView(context);
        left.setText(timeLeft(video.secondsLeft));
        left.setTextSize(11f);
        left.setTextColor(0xFFFFFFFF);
        left.setTypeface(ResourcesCompat.getFont(context, R.font.outfit_medium));
        left.setPadding(dp(6), dp(1), dp(6), dp(2));
        left.setBackground(rounded(0xCC000000, 6));
        FrameLayout.LayoutParams leftLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        leftLp.setMargins(0, 0, dp(6), dp(9));
        frame.addView(left, leftLp);
        return frame;
    }

    private void loadThumbnail(YouTube.Video video, ImageView into) {
        worker.execute(() -> {
            Bitmap bitmap = null;
            File file = new File(context.getCacheDir(), "thumb_" + video.id + ".jpg");
            try {
                if (!file.isFile()) Net.download(video.thumbnailUrl(), file);
                bitmap = BitmapFactory.decodeFile(file.getPath());
            } catch (Exception e) {
                Log.w(TAG, "thumbnail " + video.id + ": " + e);
            }
            Bitmap shown = bitmap;
            if (shown == null) return;
            main.post(() -> {
                thumbnails.put(video.id, shown);
                into.setImageBitmap(shown);
            });
        });
    }

    private String timeLeft(int seconds) {
        int minutes = Math.max(1, Math.round(seconds / 60f));
        if (minutes < 60) return context.getString(R.string.minutes_left, minutes);
        return context.getString(R.string.hours_minutes_left, minutes / 60, minutes % 60);
    }

    GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable stroke() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(0);
        d.setCornerRadius(dp(10));
        d.setStroke(dp(3), 0xFFFFFFFF);
        return d;
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
