package io.github.connerkward.cliffvillages;

import net.minecraft.core.BlockPos;

/**
 * Sea gate for the rugged villages (MM-D533). The planner reads the terrain only; nothing stopped it from reading the sea shore as a waterfall
 * or planting a gorge village in an ocean. Pure helpers, unit-tested in SeaGateTest.
 */
final class SeaGate {
    private SeaGate() {}

    /** a village whose footprint has more than this share of columns under water deeper than {@link #MAX_DEPTH} with the floor below sea level is rejected */
    static final double MAX_WET_SHARE = 0.20;
    static final int MAX_DEPTH = 2;
    static final int STRIDE = 4;

    /** A "waterfall" whose upper water is at or below sea level is the shoreline of the sea (log: "fall at -596,866: lip 62, pool 57" at sea 63). */
    static boolean seaFall(int upperWaterTop, int sea) { return upperWaterTop <= sea; }

    /** Share of the sampled columns of the box (every {@link #STRIDE} blocks) holding water deeper than 2 whose floor lies below sea level (floor < sea). */
    static double wetShare(RuggedPlan.Terrain T, int sea, int minX, int minZ, int maxX, int maxZ) {
        int n = 0, wet = 0;
        for (int z = minZ; z <= maxZ; z += STRIDE) for (int x = minX; x <= maxX; x += STRIDE) {
            n++;
            if (T.wet(x, z) && T.wtop(x, z) - T.floor(x, z) > MAX_DEPTH && T.floor(x, z) < sea) wet++;
        }
        return n == 0 ? 0 : wet / (double) n;
    }

    /** Reason to reject a planned village, or null. {@code ocean} = the start or centre biome is #minecraft:is_ocean. */
    static String reject(RuggedPlan p, RuggedPlan.Terrain T, int sea, boolean ocean) {
        if (ocean) return "start or centre biome is ocean";
        if (p.ops.isEmpty()) return null;
        int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        for (long k : p.ops.keySet()) {
            int x = BlockPos.getX(k), z = BlockPos.getZ(k);
            x0 = Math.min(x0, x); x1 = Math.max(x1, x); z0 = Math.min(z0, z); z1 = Math.max(z1, z);
        }
        double share = wetShare(T, sea, x0, z0, x1, z1);
        return share > MAX_WET_SHARE ? String.format("%.0f%% of the footprint is open water deeper than %d below sea level", share * 100, MAX_DEPTH) : null;
    }
}
