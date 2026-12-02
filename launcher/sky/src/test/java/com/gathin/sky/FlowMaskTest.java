package com.gathin.sky;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;

public class FlowMaskTest {
    private static final int W = 40;
    private static final int H = 20;

    private static byte[] allSky() {
        byte[] sky = new byte[W * H];
        Arrays.fill(sky, (byte) 255);
        return sky;
    }

    private static int at(byte[] flow, int u, int v) {
        return flow[v * W + u] & 0xFF;
    }

    @Test
    public void aDarkTreeInTheFogDoesNotFlow() {
        int[] rgb = new int[W * H];
        Arrays.fill(rgb, 0xFFE0E4E8);
        for (int v = 4; v < 16; v++) Arrays.fill(rgb, v * W + 19, v * W + 22, 0xFF283020);
        byte[] flow = SkyMotion.flowMask(allSky(), rgb, W, H);
        for (int u = 18; u <= 22; u++) assertEquals("column " + u, 0, at(flow, u, 10));
        assertEquals(255, at(flow, 5, 10));
    }

    @Test
    public void theBlueSkyBesideASoftCloudStillFlows() {
        int[] rgb = new int[W * H];
        for (int v = 0; v < H; v++) {
            for (int u = 0; u < W; u++) {
                // A white cloud's edge fades over 8 pixels into a blue whose brightest channel is 0xE0.
                int top = 0xE0 + Math.round(0x1F * Math.max(0, Math.min(1, (24 - u) / 8f)));
                int rg = Math.round((top - 0xE0) / 31f * 0xFF + (0xFF - (top - 0xE0) / 31f * 0xFF) * 0x60 / 0xFF);
                rgb[v * W + u] = 0xFF000000 | rg << 16 | rg << 8 | top;
            }
        }
        byte[] flow = SkyMotion.flowMask(allSky(), rgb, W, H);
        for (int u = 0; u < W; u++) assertEquals("column " + u, 255, at(flow, u, 10));
    }

    @Test
    public void landAndItsRimDoNotFlow() {
        byte[] sky = allSky();
        for (int v = 15; v < H; v++) Arrays.fill(sky, v * W, (v + 1) * W, (byte) 0);
        int[] rgb = new int[W * H];
        Arrays.fill(rgb, 0xFF4A90E0);
        byte[] flow = SkyMotion.flowMask(sky, rgb, W, H);
        assertEquals(0, at(flow, 10, 12));
        assertEquals(255, at(flow, 10, 5));
    }

    /** FLEET-631: the shaded edge of a cloud, a tenth darker than the sky round it, flows with the rest. */
    @Test
    public void theShadedEdgeOfACloudFlows() {
        int[] rgb = new int[W * H];
        Arrays.fill(rgb, 0xFFE0C8C0);
        for (int v = 0; v < H; v++) Arrays.fill(rgb, v * W + 18, v * W + 22, 0xFFC8B4AC);
        byte[] flow = SkyMotion.flowMask(allSky(), rgb, W, H);
        for (int u = 0; u < W; u++) assertEquals("column " + u, 255, at(flow, u, 10));
    }
}
