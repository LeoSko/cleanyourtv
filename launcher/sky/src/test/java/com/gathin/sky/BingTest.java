package com.gathin.sky;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class BingTest {

    @Test
    public void pictureIdIgnoresMarketAndNumber() {
        assertEquals("BrownSloth", Bing.id("/th?id=OHR.BrownSloth_EN-US6816754257"));
        assertEquals("BrownSloth", Bing.id("/th?id=OHR.BrownSloth_DE-DE1234567890"));
        assertEquals("", Bing.id(""));
    }
}
