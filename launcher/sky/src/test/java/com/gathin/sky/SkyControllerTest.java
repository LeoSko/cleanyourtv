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

    /**
     * FLEET-334: a new picture keeps the old frame until its own pack loads. Two packs with the same rev are
     * still two pictures, so the new one replaces the old.
     */
    @Test
    public void aNewPictureReplacesTheFrameOfTheOldOne() throws Exception {
        File root = folder.getRoot();
        SkyPack fern = pack(root, "FibonacciFern");
        SkyPack window = pack(root, "NorthWindow");
        assertEquals(fern.rev, window.rev);
        assertEquals(true, SkyController.replaces(fern, "NorthWindow"));
        assertEquals(false, SkyController.replaces(window, "NorthWindow"));
    }

    private static SkyPack pack(File root, String id) throws Exception {
        File dir = new File(root, id);
        assertEquals(true, dir.mkdir());
        for (String name : new String[]{"day.jpg", "dawn.jpg", "dusk.jpg", "blue.jpg", "night.jpg", "sky.png", "depth.png"}) {
            assertEquals(true, new File(dir, name).createNewFile());
        }
        Files.write(new File(dir, "scene.json").toPath(), "{\"rev\": 2}".getBytes(StandardCharsets.UTF_8));
        return SkyPack.load(root, id);
    }

    /** FLEET-618: a move of 10 km or more gives the sky a new place; a few streets do not. */
    @Test
    public void onlyABigMoveChangesThePlace() {
        assertEquals(false, SkyController.far(34.7030, 33.0502, 34.7100, 33.0600));
        assertEquals(true, SkyController.far(34.7030, 33.0502, 34.9200, 33.6300));
        assertEquals(true, SkyController.far(34.7030, 33.0502, 51.5072, -0.1276));
    }
}
