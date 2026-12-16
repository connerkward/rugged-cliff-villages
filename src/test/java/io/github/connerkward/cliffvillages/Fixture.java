package io.github.connerkward.cliffvillages;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Noise terrain dumped from a real test server (/canaltowns rugged dump), read back with the same 4-block interpolation as {@code RuggedStructure.Noise}. */
final class Fixture implements RuggedPlan.Terrain {
    static final int G = 4;
    final Map<Long, int[]> cache = new HashMap<>();
    final Map<Long, String> bio = new HashMap<>();

    Fixture(String name) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Fixture.class.getResourceAsStream("/rugged/" + name + ".csv.gz"))))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith("#")) continue;
                String[] a = l.split(",");
                int gx = Integer.parseInt(a[0]) / G, gz = Integer.parseInt(a[1]) / G;
                long k = RuggedPlan.xz(Math.floorDiv(Integer.parseInt(a[0]), G), Math.floorDiv(Integer.parseInt(a[1]), G));
                cache.put(k, new int[]{Integer.parseInt(a[2]), Integer.parseInt(a[3])});
                bio.put(k, a.length > 4 ? a[4] : "");
            }
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
    /** outside the dumped window the edge sample repeats (the planner's search area can reach past the dump) */
    private int[] samp(int gx, int gz) {
        if (minX == Integer.MAX_VALUE) for (long k : cache.keySet()) { int x = (int) (k >> 32), z = (int) k; minX = Math.min(minX, x); maxX = Math.max(maxX, x); minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z); }
        return cache.get(RuggedPlan.xz(Math.max(minX, Math.min(maxX, gx)), Math.max(minZ, Math.min(maxZ, gz))));
    }
    private double lerp(int x, int z, int i) {
        int gx = Math.floorDiv(x, G), gz = Math.floorDiv(z, G);
        double fx = (x - gx * G) / (double) G, fz = (z - gz * G) / (double) G;
        return (samp(gx, gz)[i] * (1 - fx) + samp(gx + 1, gz)[i] * fx) * (1 - fz) + (samp(gx, gz + 1)[i] * (1 - fx) + samp(gx + 1, gz + 1)[i] * fx) * fz;
    }
    private int[] near(int x, int z) { return samp(Math.floorDiv(x + G / 2, G), Math.floorDiv(z + G / 2, G)); }
    @Override public int ground(int x, int z) { return (int) Math.floor(lerp(x, z, 0) + 0.5); }
    @Override public boolean wet(int x, int z) { int[] c = near(x, z); return c[1] > c[0]; }
    @Override public int wtop(int x, int z) { return near(x, z)[1]; }
    @Override public String biome(int x, int z) { return bio.getOrDefault(RuggedPlan.xz(Math.floorDiv(x + G / 2, G), Math.floorDiv(z + G / 2, G)), ""); }
}
