package com.gathin.sky;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The picture's clouds block the sun's rays, blue sky does not (FLEET-362); colours from the Hong Kong pack. */
public class SunRaysTest {

    private static float cloud(int r, int g, int b) {
        return SunRays.cloud(0xFF000000 | r << 16 | g << 8 | b);
    }

    @Test
    public void whiteCloudsBlockAndBlueSkyLetsTheSunThrough() {
        assertTrue("white cloud blocks", cloud(230, 236, 239) > 0.8f);
        assertTrue("faintly blue cloud blocks most", cloud(218, 221, 226) > 0.8f);
        assertEquals(0, cloud(54, 159, 216), 0.01f);
        assertEquals(0, cloud(119, 184, 226), 0.01f);
        assertTrue("grey cloud base blocks less", cloud(150, 155, 165) < 0.3f);
        assertTrue("haze by the horizon lets the sun through", cloud(183, 194, 204) < 0.3f);
    }
}
