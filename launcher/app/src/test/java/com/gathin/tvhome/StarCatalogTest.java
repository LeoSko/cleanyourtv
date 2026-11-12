package com.gathin.tvhome;

import org.junit.Test;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The committed star asset: its size, its brightest star, and the tint by colour index. */
public class StarCatalogTest {

    @Test
    public void assetHoldsTheBrightStars() throws IOException {
        StarCatalog stars;
        try (InputStream in = new FileInputStream("src/main/assets/" + StarCatalog.ASSET)) {
            stars = StarCatalog.read(in);
        }
        assertTrue(stars.size() > 850 && stars.size() < 950);
        // Sirius first: RA 6h45m09s, Dec -16 deg 43', V -1.46.
        assertEquals(101.29, stars.ra[0], 0.01);
        assertEquals(-16.72, stars.dec[0], 0.01);
        assertEquals(-1.46, stars.magnitude[0], 0.01);
        for (int i = 0; i < stars.size(); i++) assertTrue(stars.magnitude[i] <= 4.5f);
    }

    @Test
    public void redStarsLookWarmerThanBlueOnes() {
        int blue = StarCatalog.tint(-0.3f);
        int red = StarCatalog.tint(1.6f);
        assertTrue((blue & 0xFF) > ((blue >> 16) & 0xFF));
        assertTrue(((red >> 16) & 0xFF) > (red & 0xFF));
    }
}
