package com.gathin.sky;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The camera parallax and the flow of the picture's clouds (docs/live-sky.md, Motion; FLEET-507). */
public class SkyMotionTest {

    /** The doc's read-back: the shown pixel at uv takes the picture at s. */
    private static float source(float uv, float a, float m, float d) {
        return 0.5f + (uv - 0.5f) * (1 - 2 * a * d) + a * m * d;
    }

    @Test
    public void theCameraPathIsTheDocsLissajousCurve() {
        assertEquals(0, SkyMotion.pathX(0), 1e-6);
        assertEquals(1, SkyMotion.pathX(47_000 / 4), 1e-6);
        assertEquals(Math.sin(1.3), SkyMotion.pathY(0), 1e-6);
        assertEquals(Math.sin(2 * Math.PI * 10 / 71.0 + 1.3), SkyMotion.pathY(10_000), 1e-6);
        // Periodic, and smooth after days of uptime.
        long days = 9L * 24 * 3600 * 1000;
        assertEquals(SkyMotion.pathX(1234), SkyMotion.pathX(47_000L * 1_000_000 + 1234), 1e-6);
        assertTrue(Math.abs(SkyMotion.pathX(days + 66) - SkyMotion.pathX(days)) < 0.01f);
    }

    @Test
    public void theMeshIsTheInverseOfTheReadBack() {
        float[] amps = {0.008f, 0.004f * 16 / 9f, 0.004f * 9 / 19.5f};
        for (float a : amps) {
            for (float d = 0; d <= 1; d += 0.25f) {
                for (float m = -1; m <= 1; m += 0.5f) {
                    for (float uv = 0; uv <= 1; uv += 0.1f) {
                        float s = source(uv, a, m, d);
                        assertTrue("s in the picture: " + s, s >= -1e-6f && s <= 1 + 1e-6f);
                        assertEquals(uv, SkyMotion.forward(s, a, m, d), 1e-5);
                    }
                }
            }
        }
    }

    @Test
    public void theSkyStaysAndNearLandCoversTheEdges() {
        assertEquals(0.3f, SkyMotion.forward(0.3f, 0.008f, 1, 0), 1e-6);
        // Near land reaches past both edges at any camera, so no gap opens.
        for (float m = -1; m <= 1; m += 0.25f) {
            assertTrue(SkyMotion.forward(0, 0.008f, m, 1) <= 1e-6f);
            assertTrue(SkyMotion.forward(1, 0.008f, m, 1) >= 1 - 1e-6f);
        }
    }

    @Test
    public void theFlowWeightsSumToOne() {
        for (long t = 0; t < 30_000; t += 137) {
            float a = SkyMotion.phase(t, 0);
            float b = SkyMotion.phase(t, 1);
            assertTrue(a >= 0 && a < 1 && b >= 0 && b < 1);
            assertEquals(1, SkyMotion.weight(a) + SkyMotion.weight(b), 1e-5);
        }
        // A phase jumps back where its weight is 0.
        assertEquals(0, SkyMotion.weight(SkyMotion.phase(0, 0)), 1e-6);
        assertEquals(1, SkyMotion.weight(SkyMotion.phase(0, 1)), 1e-6);
    }

    @Test
    public void rowsMoveFastestOverheadAndNotAtTheHorizon() {
        assertEquals(0.0015f * 1920, SkyMotion.rowSpeed(0, 600, 1920, 1), 1e-4);
        assertEquals(-0.0015f * 1920 / 2, SkyMotion.rowSpeed(300, 600, 1920, -1), 1e-4);
        assertEquals(0, SkyMotion.rowSpeed(600, 600, 1920, 1), 1e-6);
        assertEquals(0, SkyMotion.rowSpeed(900, 600, 1920, 1), 1e-6);
    }

    @Test
    public void theMeshesMoveOnlyWhatTheyShould() {
        // Sky over the top half, near land under it; the depth reads the nearest value of the vertex's cell.
        SkyMotion motion = new SkyMotion(1920, 1080, 540, (x, y, rx, ry) -> y + ry > 540 ? 1 : 0);
        // The first frame starts the motion clock at 0.
        motion.update(5_000, 1);
        int cols = motion.cols;
        int rows = motion.rows;
        assertEquals(96, cols);
        assertEquals(54, rows);
        float cellW = 1920f / cols;
        float cellH = 1080f / rows;
        // A sky vertex stays put; a land vertex moves, and so does the last sky row next to the land.
        int sky = 5 * (cols + 1) + 20;
        assertEquals(20 * cellW, motion.camera[2 * sky], 1e-3);
        assertEquals(5 * cellH, motion.camera[2 * sky + 1], 1e-3);
        int land = 40 * (cols + 1) + 20;
        assertTrue(Math.abs(motion.camera[2 * land] - 20 * cellW) > 1);
        int rim = 27 * (cols + 1) + 20;
        assertTrue(Math.abs(motion.camera[2 * rim] - 20 * cellW) > 1);
        // The flow: the top row shifts by its speed times the phase, the horizon row not, the upwind edge stays.
        assertEquals(540, motion.flowHeight);
        float shiftA = 0.0015f * 1920 * SkyMotion.phase(0, 0) * 10;
        assertEquals(cellW + shiftA, motion.flowA[2], 1e-3);
        assertEquals(0, motion.flowA[0], 1e-6);
        int horizon = rows * (cols + 1) + 1;
        assertEquals(cellW, motion.flowB[2 * horizon], 1e-3);
        assertEquals(SkyMotion.weight(SkyMotion.phase(0, 1)), motion.weightB, 1e-6);
        // A portrait surface puts the long side of the grid upright.
        assertEquals(54, new SkyMotion(1080, 2340, 900, (x, y, rx, ry) -> 0).cols);
    }

    @Test
    public void aLateFrameSlowsTheMotionAndNeverJumpsIt() {
        assertEquals(0, SkyMotion.steady(0, 0, 5_000));
        assertEquals(1_066, SkyMotion.steady(1_000, 10_000, 10_066));
        assertEquals(1_000 + SkyMotion.MAX_STEP_MS, SkyMotion.steady(1_000, 10_000, 12_000));
        assertEquals(1_000, SkyMotion.steady(1_000, 10_000, 9_000));
    }
}
