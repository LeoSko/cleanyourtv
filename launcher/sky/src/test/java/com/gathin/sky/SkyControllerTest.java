package com.gathin.sky;

import static org.junit.Assert.assertEquals;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** A new Home starts from the picture the bridge named last, when its pack is on disk (FLEET-488). */
public class SkyControllerTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void lastSharedPickNeedsItsPack() throws Exception {
        File root = folder.getRoot();
        assertEquals("", SkyController.lastShared(root));
        Files.write(new File(root, "shared.txt").toPath(), "FibonacciFern\n".getBytes(StandardCharsets.UTF_8));
        assertEquals("", SkyController.lastShared(root));
        assertEquals(true, new File(root, "FibonacciFern").mkdir());
        assertEquals("FibonacciFern", SkyController.lastShared(root));
    }
}
