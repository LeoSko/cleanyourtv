package com.gathin.tvhome;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BannerShapeTest {
    @Test
    public void wideBannersAreKept() {
        assertTrue(TileImages.isBannerShaped(320, 180));
        assertTrue(TileImages.isBannerShaped(1920, 1080));
    }

    @Test
    public void squareAndTallPicturesAreNotBanners() {
        assertFalse(TileImages.isBannerShaped(64, 64));
        assertFalse(TileImages.isBannerShaped(256, 256));
        assertFalse(TileImages.isBannerShaped(100, 160));
    }

    @Test
    public void drawablesWithoutAnIntrinsicSizeStillFillTheTile() {
        assertTrue(TileImages.isBannerShaped(-1, -1));
        assertTrue(TileImages.isBannerShaped(0, 0));
    }
}
