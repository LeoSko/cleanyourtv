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
    /** The erosion of the sky in {@link #flowMask}, in map pixels. */
    static final int ERODE = 3;
    /** The darkness that keeps the picture still, as a share of the light round it (see {@link #flowMask}). */
    static final float DARK_LOW = 0.15f;
    static final float DARK_HIGH = 0.3f;
    static final float DARK_SPREAD = 2;
    /** The most the motion's clock moves in one frame, in milliseconds: a late frame slows it, never jumps it. */
    static final long MAX_STEP_MS = 100;

    /** The motion's own clock and the uptime of the frame before, in milliseconds. */
    private long clock;
    private long last;

    /** The motion clock after a frame at {@code now}: it follows the real time, by at most {@link #MAX_STEP_MS}. */
    static long steady(long clock, long last, long now) {
        return last == 0 ? clock : clock + Math.max(0, Math.min(MAX_STEP_MS, now - last));
    }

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
        clock = steady(clock, last, uptime);
        last = uptime;
        float mx = pathX(clock);
        float my = pathY(clock);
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
        shear(flowA, phase(clock, 0) * seconds, dir);
        float b = phase(clock, 1);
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

    /**
     * The flow mask of a {@code w} x {@code h} sky map and the picture's ARGB pixels at the same size: open sky
     * eroded by {@link #ERODE} map pixels and softened, smoothstep(0.92, 1), times 1 - the darkness detail. The
     * darkness is how far max(R, G, B) falls under its blur, as a share of that blur, smoothstep(DARK_LOW,
     * DARK_HIGH), the most within 2 pixels, blurred 1 pixel and scaled by DARK_SPREAD: a tree or a branch is a fifth or more darker than its
     * surroundings, the shaded edge of a cloud about a tenth. A box spread of a darkness in levels held still
     * squares along every cloud's edge while the rest of the cloud flowed (FLEET-631).
     */
    static byte[] flowMask(byte[] sky, int[] rgb, int w, int h) {
        float[] value = new float[w * h];
        float[] open = new float[w * h];
        for (int i = 0; i < value.length; i++) {
            int c = rgb[i];
            value[i] = Math.max((c >> 16) & 0xFF, Math.max((c >> 8) & 0xFF, c & 0xFF));
            open[i] = (sky[i] & 0xFF) / 255f;
        }
        float[] around = blur(value, w, h, 2);
        float[] dark = new float[w * h];
        for (int i = 0; i < dark.length; i++) {
            dark[i] = smooth(DARK_LOW, DARK_HIGH, Math.max(0, around[i] - value[i]) / Math.max(around[i], 1));
        }
        float[] eroded = blur(spread(open, w, h, ERODE, -1), w, h, 1);
        float[] detail = blur(spread(dark, w, h, 2, 1), w, h, 1);
        byte[] out = new byte[w * h];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Math.round(255 * smooth(0.92f, 1, eroded[i]) * (1 - Math.min(1, DARK_SPREAD * detail[i])));
        }
        return out;
    }

    /** About a Gaussian of {@code r} pixels: three box means of radius {@code r}. */
    private static float[] blur(float[] map, int w, int h, int r) {
        return spread(spread(spread(map, w, h, r, 0), w, h, r, 0), w, h, r, 0);
    }

    /**
     * {@code map} spread over {@code r} pixels on each axis, edges clamped: the least value for {@code pick} -1,
     * the most for 1, the mean (a box blur) for 0.
     */
    private static float[] spread(float[] map, int w, int h, int r, int pick) {
        return pass(pass(map, w, h, r, pick, true), w, h, r, pick, false);
    }

    /** One axis of {@link #spread}: along the rows when {@code across}, else down the columns. */
    private static float[] pass(float[] map, int w, int h, int r, int pick, boolean across) {
        float[] out = new float[map.length];
        int count = across ? w : h;
        int step = across ? 1 : w;
        for (int line = 0; line < (across ? h : w); line++) {
            int start = across ? line * w : line;
            for (int at = 0; at < count; at++) {
                float result = pick < 0 ? Float.MAX_VALUE : pick > 0 ? -Float.MAX_VALUE : 0;
                for (int k = at - r; k <= at + r; k++) {
                    float value = map[start + Math.max(0, Math.min(count - 1, k)) * step];
                    result = pick < 0 ? Math.min(result, value) : pick > 0 ? Math.max(result, value) : result + value;
                }
                out[start + at * step] = pick == 0 ? result / (2 * r + 1) : result;
            }
        }
        return out;
    }

    private static float smooth(float a, float b, float x) {
        float t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }
}
