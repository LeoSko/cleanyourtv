package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DailyWallpaperTest {

    @Test
    public void pictureIdIgnoresMarketAndNumber() {
        assertEquals("BrownSloth", DailyWallpaper.id("/th?id=OHR.BrownSloth_EN-US6816754257"));
        assertEquals("BrownSloth", DailyWallpaper.id("/th?id=OHR.BrownSloth_DE-DE1234567890"));
        assertEquals("", DailyWallpaper.id(""));
    }
}
