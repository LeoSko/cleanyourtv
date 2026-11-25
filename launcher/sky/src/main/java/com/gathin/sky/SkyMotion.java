package com.gathin.sky;

/**
 * The motion of the live sky (docs/live-sky.md, Motion; FLEET-507): the camera's slow parallax drift and the
 * sideways flow of the picture's clouds, as vertex meshes for Canvas.drawBitmapMesh. Plain math on float
 * arrays, so the JVM tests check it without Android.
 *
 * The camera mesh covers the surface: the vertex at picture point src goes to the screen point that reads
 * it, so near land (depth 1) shifts and zooms a little while the sky (depth 0) stays put. The flow meshes
 * cover the sky-only picture, rows 0 to the horizon, each row shifted by its cloud speed and the flow phase.
 *
 * Time is uptime in milliseconds, and every period is taken modulo first: after days of uptime a float
 * second count would step visibly.
 */
final class SkyMotion {
    /** Grid cells on the long and on the short side of the surface. */
    private static final int LONG_CELLS = 96;
    private static final int SHORT_CELLS = 54;
    /** The camera path's periods and the phase of its vertical part. */
    private static final long PATH_X_MS = 47_000;
    private static final long PATH_Y_MS = 71_000;
    private static final double PATH_Y_PHASE = 1.3;
    /** The camera amplitude across, in uv; the one in height is AMP_Y * W / H. */
    private static final float AMP_X = 0.008f;
    private static final float AMP_Y = 0.004f;
    /** The picture's clouds overhead move this share of the width per second. */
    private static final float FLOW_SPEED = 0.0015f;
    /** One flow phase lasts this long, in milliseconds. */
    private static final long FLOW_MS = 10_000;

    /**
     * A depth map: 0 far to 1 near, the nearest within {@code rx} x {@code ry} surface pixels of x, y. A
     * vertex takes the nearest depth of its cell, so near land keeps its shape and covers far land.
     */
    interface Depth {
        float at(float x, float y, float rx, float ry);
    }

    /** The mesh size in cells, for drawBitmapMesh. */
    final int cols;
    final int rows;
    /** The camera mesh over the surface, (cols + 1) x (rows + 1) vertices as x, y pairs. */
    final float[] camera;
    /** The flow meshes of phase A and B over the sky-only picture. */
    final float[] flowA;
    final float[] flowB;
    /** The sky-only picture's height: the rows above the horizon, the only ones that flow. */
    final int flowHeight;
    /** The weight of phase B for the last {@link #update}; phase A has the rest. */
    float weightB;

    private final int width;
    private final int height;
    private final float horizonY;
    /** The depth under each vertex, read once. */
    private final float[] depth;

    SkyMotion(int width, int height, float horizonY, Depth map) {
        this.width = width;
        this.height = height;
        this.horizonY = horizonY;
        boolean wide = width >= height;
        cols = wide ? LONG_CELLS : SHORT_CELLS;
        rows = wide ? SHORT_CELLS : LONG_CELLS;
        flowHeight = Math.max(1, Math.min(height, Math.round(horizonY)));
        int n = (cols + 1) * (rows + 1);
        camera = new float[2 * n];
        flowA = new float[2 * n];
        flowB = new float[2 * n];
        depth = new float[n];
        for (int j = 0; j <= rows; j++) {
            for (int i = 0; i <= cols; i++) {
                depth[j * (cols + 1) + i] = map.at(i * (float) width / cols, j * (float) height / rows,
                        width / (2f * cols), height / (2f * rows));
            }
        }
    }

    /** Fills the meshes for {@code uptime}; {@code dir} is +1 or -1, the way the wind carries the clouds. */
    void update(long uptime, float dir) {
        float mx = pathX(uptime);
        float my = pathY(uptime);
        float ax = AMP_X;
        float ay = AMP_Y * width / height;
        for (int j = 0; j <= rows; j++) {
            for (int i = 0; i <= cols; i++) {
                int k = j * (cols + 1) + i;
                float d = depth[k];
                camera[2 * k] = width * forward(i / (float) cols, ax, mx, d);
                camera[2 * k + 1] = height * forward(j / (float) rows, ay, my, d);
            }
        }
        float seconds = FLOW_MS / 1000f;
        shear(flowA, phase(uptime, 0) * seconds, dir);
        float b = phase(uptime, 1);
        shear(flowB, b * seconds, dir);
        weightB = weight(b);
    }

    /**
     * One flow phase: each row moves by its speed times {@code seconds}. The column the clouds come from
     * stays on the edge, so the edge cell stretches and no gap opens.
     */
    private void shear(float[] mesh, float seconds, float dir) {
        for (int j = 0; j <= rows; j++) {
            float y = j * (float) flowHeight / rows;
            float shift = rowSpeed(y, horizonY, width, dir) * seconds;
            for (int i = 0; i <= cols; i++) {
                int k = j * (cols + 1) + i;
                float x = i * (float) width / cols;
                boolean pinned = i == 0 && shift > 0 || i == cols && shift < 0;
                mesh[2 * k] = pinned ? x : x + shift;
                mesh[2 * k + 1] = y;
            }
        }
    }

    /** The camera path across, -1 to 1. */
    static float pathX(long uptime) {
        return (float) Math.sin(2 * Math.PI * (uptime % PATH_X_MS) / PATH_X_MS);
    }

    /** The camera path in height, -1 to 1. */
    static float pathY(long uptime) {
        return (float) Math.sin(2 * Math.PI * (uptime % PATH_Y_MS) / PATH_Y_MS + PATH_Y_PHASE);
    }

    /**
     * Where the picture point {@code src} (uv, one axis) shows on screen, at amplitude {@code a}, camera
     * {@code m} and depth {@code d}: the inverse of the doc's s = 0.5 + (uv - 0.5) (1 - 2 a d) + a m d.
     */
    static float forward(float src, float a, float m, float d) {
        return 0.5f + (src - 0.5f - a * m * d) / (1 - 2 * a * d);
    }

    /** The picture's cloud speed in pixels a second on row {@code y}: fastest overhead, 0 from the horizon down. */
    static float rowSpeed(float y, float horizonY, int width, float dir) {
        if (horizonY <= 0) return 0;
        return FLOW_SPEED * width * dir * Math.max(0, horizonY - y) / horizonY;
    }

    /** Flow phase {@code k} (0 or 1) at {@code uptime}, 0 to 1; the two are half a period apart. */
    static float phase(long uptime, int k) {
        float p = (uptime % FLOW_MS) / (float) FLOW_MS + k * 0.5f;
        return p >= 1 ? p - 1 : p;
    }

    /** The weight of a phase at {@code p}: 0 when it jumps back, 1 half way; the two phases sum to 1. */
    static float weight(float p) {
        return 1 - Math.abs(1 - 2 * p);
    }
}
