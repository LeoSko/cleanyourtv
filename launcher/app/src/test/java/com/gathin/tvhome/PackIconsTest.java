package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** The drawn logos the launcher drops when the pack's icon list no longer has their app (FLEET-702). */
public class PackIconsTest {
    @Test
    public void anIconWhoseAppLeftTheListIsStale() {
        Set<String> listed = new HashSet<>(Arrays.asList("com.a", "com.b"));
        String[] files = {"com.a.png", "com.b.png", "com.gone.png"};
        assertEquals(Collections.singletonList("com.gone.png"), PackIcons.stale(listed, files));
    }

    @Test
    public void anEmptyListDropsEveryIconButNotOtherFiles() {
        String[] files = {"com.a.png", "com.b.png.tmp"};
        assertEquals(Collections.singletonList("com.a.png"), PackIcons.stale(Collections.emptySet(), files));
    }

    @Test
    public void aMissingFolderHasNothingStale() {
        assertEquals(Collections.emptyList(), PackIcons.stale(Collections.singleton("com.a"), null));
    }
}
