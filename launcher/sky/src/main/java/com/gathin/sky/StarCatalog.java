package com.gathin.sky;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The bright stars of the live sky: assets/stars.csv, the Yale Bright Star Catalogue to magnitude 4.5
 * (about 900 stars; the file header names the source). One row is "ra,dec,vmag,b-v", J2000 degrees; a
 * missing B-V reads as 0.6, a white star.
 *
 * Plain Java on an InputStream, so the JVM tests read the real asset.
 */
final class StarCatalog {
    static final String ASSET = "stars.csv";
    private static final float WHITE_BV = 0.6f;

    final float[] ra;
    final float[] dec;
    final float[] magnitude;
    final float[] colorIndex;

    private StarCatalog(int n) {
        ra = new float[n];
        dec = new float[n];
        magnitude = new float[n];
        colorIndex = new float[n];
    }

    int size() {
        return ra.length;
    }

    static StarCatalog read(InputStream in) throws IOException {
        List<String[]> rows = new ArrayList<>();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        for (String line; (line = reader.readLine()) != null; ) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            rows.add(line.split(",", -1));
        }
        StarCatalog catalog = new StarCatalog(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            String[] row = rows.get(i);
            catalog.ra[i] = Float.parseFloat(row[0]);
            catalog.dec[i] = Float.parseFloat(row[1]);
            catalog.magnitude[i] = Float.parseFloat(row[2]);
            catalog.colorIndex[i] = row[3].isEmpty() ? WHITE_BV : Float.parseFloat(row[3]);
        }
        return catalog;
    }

    /** Star colour from B-V: blue-white under 0, white near 0.4, yellow near 1, orange over 1.4. */
    static int tint(float bv) {
        if (bv < 0) return SkyModel.lerpColor(0xFFB4C8FF, 0xFFE6EEFF, (bv + 0.4f) / 0.4f);
        if (bv < 0.5f) return SkyModel.lerpColor(0xFFE6EEFF, 0xFFFFFFFF, bv / 0.5f);
        if (bv < 1.0f) return SkyModel.lerpColor(0xFFFFFFFF, 0xFFFFEBC4, (bv - 0.5f) / 0.5f);
        return SkyModel.lerpColor(0xFFFFEBC4, 0xFFFFC890, (bv - 1.0f) / 0.6f);
    }
}
