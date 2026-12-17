// Conner Ward via Opus 5.5 2026
package io.github.connerkward.cliffvillages;

import java.util.*;

/**
 * Pure rules for the mining town's water (design 2026-12-16 s4.2): the trough's height profile and a vanilla-flow simulator that the
 * containment test runs over the plan's ops. No Minecraft classes beyond BlockPos packing, so the unit tests run it on synthetic terrain.
 */
final class Flume {
    private Flume() {}

    /** a level run (cells of one water height, counting the source or the landing cell of a drop) is at most this long: flowing water reaches 7 */
    static final int MAX_RUN = 6;
    /** deepest the trough may be sunk below its target (ground + 1) before the route is refused */
    static final int MAX_DITCH = 5;
    /** tallest trestle under the trough */
    static final int MAX_TRESTLE = 14;

    /**
     * Water y of each trough cell. Cell 0 holds the source at {@code y0}. The water never rises, drops at most 1 per cell, never runs more than
     * {@link #MAX_RUN} cells at one height, and follows {@code target} from above (drops whenever it is above the target). The last {@code tail}
     * cells are one level run started by a drop (the wheel and sluice sit there). null when the line would need a ditch deeper than
     * {@link #MAX_DITCH} or a trestle taller than {@link #MAX_TRESTLE}.
     */
    static int[] profile(int y0, int[] target, int tail) {
        int n = target.length;
        int[] y = new int[n];
        y[0] = y0;
        int run = 1, tailStart = tail > 0 ? n - tail : n;
        for (int i = 1; i < n; i++) {
            boolean drop;
            if (i == tailStart) drop = true;
            else if (i > tailStart) drop = false;
            else drop = run >= MAX_RUN || y[i - 1] > target[i];
            y[i] = drop ? y[i - 1] - 1 : y[i - 1];
            run = drop ? 1 : run + 1;
            if (i > tailStart && run > MAX_RUN) return null;
            if (y[i] < target[i] - MAX_DITCH || y[i] - target[i] > MAX_TRESTLE) return null;
        }
        return y;
    }

    /** can water occupy (x, y, z)? false = it holds water back */
    interface Solid { boolean solid(int x, int y, int z); }

    /**
     * Vanilla flow, simplified to a superset: a source spreads down and to all four sides; a flowing cell over an open cell falls, over a solid cell spreads
     * to all four sides with one level less (vanilla only takes the sides toward the nearest hole, so this reaches at least every real cell), over water
     * it does not spread (vanilla isWaterHole); a falling cell landing on a solid cell spreads at level 1. Returns position -> MC level (0 source, 1..7
     * flowing, 8 falling); stops after {@code limit} cells (the result then holds limit + 1 entries: a leak).
     */
    static Map<Long, Integer> simulate(Collection<Long> sources, Solid s, int limit) { return simulate(sources, s, null, limit); }

    /** a cell of natural water the line may run into: recorded when reached, never spread from (the lake or stream takes the water) */
    interface Sink { boolean sink(int x, int y, int z); }

    static Map<Long, Integer> simulate(Collection<Long> sources, Solid s, Sink sink, int limit) {
        Map<Long, Integer> lv = new HashMap<>();
        ArrayDeque<Long> q = new ArrayDeque<>();
        for (long k : sources) { lv.put(k, 0); q.add(k); }
        while (!q.isEmpty()) {
            if (lv.size() > limit) break;
            long k = q.poll();
            int x = net.minecraft.core.BlockPos.getX(k), y = net.minecraft.core.BlockPos.getY(k), z = net.minecraft.core.BlockPos.getZ(k);
            int l = lv.get(k);
            if (sink != null && sink.sink(x, y, z)) continue;
            boolean src = l == 0, falling = l >= 8;
            long below = RuggedPlan.key(x, y - 1, z);
            boolean belowSolid = s.solid(x, y - 1, z), belowWater = lv.containsKey(below);
            int sideAmount;                      // vanilla "amount": 8 source, 7..1 flowing
            if (!belowSolid && !belowWater) {
                set(lv, q, below, 8);
                sideAmount = src ? 7 : 0;
            } else if (belowWater && !belowSolid) {
                sideAmount = src ? 7 : 0;
            } else {
                sideAmount = src || falling ? 7 : 8 - l - 1;
            }
            if (sideAmount < 1) continue;
            for (int[] d : RuggedSites.D4) {
                int nx = x + d[0], nz = z + d[1];
                if (s.solid(nx, y, nz)) continue;
                set(lv, q, RuggedPlan.key(nx, y, nz), 8 - sideAmount);
            }
        }
        return lv;
    }

    private static void set(Map<Long, Integer> lv, ArrayDeque<Long> q, long k, int level) {
        Integer cur = lv.get(k);
        if (cur == null || (cur != 0 && (level == 8 ? cur != 8 : cur != 8 && level < cur))) { lv.put(k, level); q.add(k); }
    }

    private static final java.util.regex.Pattern NONSOLID = java.util.regex.Pattern.compile(
            "air$|rail|torch|lantern|chain|carpet|cobweb|flower|tulip|poppy|dandelion|grass$|short_grass|fern|sapling|button|pressure_plate|lever|tripwire|vine|redstone_wire|create:(shaft|cogwheel|large_cogwheel|water_wheel|large_water_wheel)");

    /** does a plan state string hold water back? (water itself and the open / breakable blocks above do not) */
    static boolean holds(String state) {
        if (state.startsWith("minecraft:water")) return false;
        String id = state.contains("[") ? state.substring(0, state.indexOf('[')) : state;
        if (id.contains("#")) id = id.substring(0, id.indexOf('#'));
        return !NONSOLID.matcher(id).find();
    }

    /** solidity of a planned world: ops first (column ops fill from their top down to the ground), then the noise terrain */
    static Solid ofPlan(RuggedPlan p) {
        Map<Long, Integer> colTop = new HashMap<>();
        for (var e : p.ops.entrySet()) {
            if (e.getValue().kind() != 1 && e.getValue().kind() != 2) continue;
            long k = e.getKey();
            colTop.merge(RuggedPlan.xz(net.minecraft.core.BlockPos.getX(k), net.minecraft.core.BlockPos.getZ(k)), net.minecraft.core.BlockPos.getY(k), Math::max);
        }
        return (x, y, z) -> {
            RuggedPlan.Op o = p.ops.get(RuggedPlan.key(x, y, z));
            if (o != null) return o.kind() != 0 || holds(o.state());
            Integer ct = colTop.get(RuggedPlan.xz(x, z));
            if (ct != null && y <= ct) return true;
            return y <= p.gl(x, z);
        };
    }

    /** MC block state of a simulated cell */
    static String state(int level) { return level == 0 ? "minecraft:water" : "minecraft:water[level=" + level + "]"; }
}
