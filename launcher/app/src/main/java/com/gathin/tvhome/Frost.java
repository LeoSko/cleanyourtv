package com.gathin.tvhome;

/** A box blur on ARGB pixels, plain Java: three passes of it look like a Gaussian (the tiles' frost, FLEET-501). */
final class Frost {
    private Frost() {
    }

    /** {@code px} ({@code w} x {@code h}) blurred over {@code r} pixels each way, rows then columns; opaque. */
    static int[] blur(int[] px, int w, int h, int r) {
        return pass(pass(px, w, h, r, true), w, h, r, false);
    }

    private static int[] pass(int[] in, int w, int h, int r, boolean rows) {
        int[] out = new int[in.length];
        int lines = rows ? h : w, len = rows ? w : h;
        for (int line = 0; line < lines; line++) {
            for (int i = 0; i < len; i++) {
                int sr = 0, sg = 0, sb = 0, n = 0;
                for (int k = Math.max(0, i - r); k <= Math.min(len - 1, i + r); k++) {
                    int c = in[rows ? line * w + k : k * w + line];
                    sr += (c >> 16) & 0xFF;
                    sg += (c >> 8) & 0xFF;
                    sb += c & 0xFF;
                    n++;
                }
                out[rows ? line * w + i : i * w + line] = 0xFF000000 | (sr / n) << 16 | (sg / n) << 8 | (sb / n);
            }
        }
        return out;
    }
}
