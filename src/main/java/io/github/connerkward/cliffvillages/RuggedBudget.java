package io.github.connerkward.cliffvillages;

import java.util.HashSet;
import java.util.Set;

/**
 * Per-start sample accounting for the rugged finders and planner: wraps a {@link RuggedPlan.Terrain} and counts the DISTINCT
 * {@value RuggedStructure.Noise#G}-block grid samples (each = two getBaseHeight reads) the start touches, with the same grid
 * mapping as {@link RuggedStructure.Noise}. The set is local to the start, so the count and the cut-off are the same cold or
 * warm; past {@code cap} it throws {@link Exceeded} and the start has no site.
 */
final class RuggedBudget implements RuggedPlan.Terrain {
    static final class Exceeded extends RuntimeException {
        Exceeded() { super("rugged sample budget", null, false, false); }
    }

    private static final int G = RuggedStructure.Noise.G;
    private final RuggedPlan.Terrain in;
    private final int cap;
    private final Set<Long> seen = new HashSet<>();
    /** set by {@link RuggedStructure#search} when the cap was hit */
    boolean over;

    RuggedBudget(RuggedPlan.Terrain in, int cap) { this.in = in; this.cap = cap; }

    /** Distinct grid samples touched so far. */
    int samples() { return seen.size(); }

    private void touch(int gx, int gz) {
        if (seen.add(RuggedPlan.xz(gx, gz)) && seen.size() > cap) throw new Exceeded();
    }
    private void lerp(int x, int z) {
        int gx = Math.floorDiv(x, G), gz = Math.floorDiv(z, G);
        touch(gx, gz); touch(gx + 1, gz); touch(gx, gz + 1); touch(gx + 1, gz + 1);
    }
    private void near(int x, int z) { touch(Math.floorDiv(x + G / 2, G), Math.floorDiv(z + G / 2, G)); }

    @Override public int ground(int x, int z) { lerp(x, z); return in.ground(x, z); }
    @Override public boolean wet(int x, int z) { near(x, z); return in.wet(x, z); }
    @Override public int wtop(int x, int z) { near(x, z); return in.wtop(x, z); }
    @Override public String biome(int x, int z) { near(x, z); return in.biome(x, z); }
    @Override public int seaLevel() { return in.seaLevel(); }
    @Override public int floor(int x, int z) { near(x, z); return in.floor(x, z); }
    @Override public int channelY(int x, int z) { return in.channelY(x, z); }
    @Override public java.util.List<io.github.connerkward.tradewindlib.streams.Falls.Fall> plannedFalls(int a, int b, int c, int d) { return in.plannedFalls(a, b, c, d); }
}
