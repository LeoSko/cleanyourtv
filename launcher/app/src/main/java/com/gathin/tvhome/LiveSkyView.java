package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.View;

import com.gathin.sky.SkyRenderer;

/**
 * Hosts a SkyRenderer in the Home screen: draws its frame and asks for the next one only while Home is
 * resumed and the view is on screen, at the pace the renderer names (a few frames a second for the
 * twinkle, more for rain or snow, none at all for a still daytime sky).
 */
final class LiveSkyView extends View {
    private final Runnable nextFrame = this::invalidate;
    private SkyRenderer renderer;
    private boolean running;
    /** The shortest wait between two frames; the screensaver runs for hours and keeps it at 100 ms. */
    private long minFrameMs;

    LiveSkyView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Full-screen and opaque: no offscreen layer for the alpha of the views above it. */
    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }

    void setMinFrameMs(long ms) {
        minFrameMs = ms;
    }

    void setRenderer(SkyRenderer renderer) {
        this.renderer = renderer;
    }

    /** Home resumed (true) or paused (false): the animation runs only in between. */
    void setRunning(boolean on) {
        running = on;
        removeCallbacks(nextFrame);
        if (on) invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (renderer == null) return;
        renderer.draw(canvas, SystemClock.uptimeMillis());
        removeCallbacks(nextFrame);
        long delay = renderer.frameDelay();
        if (running && delay > 0 && isShown()) postDelayed(nextFrame, Math.max(delay, minFrameMs));
    }
}
