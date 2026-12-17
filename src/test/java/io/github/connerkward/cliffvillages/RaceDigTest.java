// Conner Ward via Sonnet 5.5 2026
package io.github.connerkward.cliffvillages;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** MM-D580: the race's placement-time end digs to the real water and its source water stays in the dug canal */
class RaceDigTest {
    /** flat ground to y 69, real water x >= 20 (top 66, bed 60), everything else air */
    static RaceDig.World world(Set<Long> placed, int minX, int maxX) {
        return new RaceDig.World() {
            boolean sol(int x, int y, int z) { return placed.contains(RuggedPlan.key(x, y, z)) || (x < 20 ? y <= 69 : y <= 60); }
            public int waterTop(int x, int z, int from) { return x >= 20 ? 66 : Integer.MIN_VALUE; }
            public boolean solid(int x, int y, int z) { return sol(x, y, z); }
            public boolean water(int x, int y, int z) { return x >= 20 && y > 60 && y <= 66; }
            public boolean inside(int x, int z) { return x >= minX && x <= maxX; }
        };
    }

    @Test void digsToTheRealWaterAndHoldsItsWater() {
        RaceDig.Result r = RaceDig.plan(world(Set.of(), -50, 50), 10, 70, 0, List.of());
        assertNotNull(r);
        assertEquals(66, r.target()[1]);
        Set<Long> placed = new HashSet<>(), sources = new HashSet<>(), air = new HashSet<>();
        Set<Long> cellsXZ = new HashSet<>();
        for (int[] o : r.ops()) {
            long k = RuggedPlan.key(o[0], o[1], o[2]);
            if (o[3] == RaceDig.SOLID) placed.add(k); else if (o[3] == RaceDig.SOURCE) { sources.add(k); cellsXZ.add(RuggedPlan.xz(o[0], o[2])); } else air.add(k);
        }
        assertFalse(sources.isEmpty());
        RaceDig.World w = world(placed, -50, 50);
        Flume.Solid solid = (x, y, z) -> !air.contains(RuggedPlan.key(x, y, z)) && !sources.contains(RuggedPlan.key(x, y, z)) && w.solid(x, y, z);
        Map<Long, Integer> sim = Flume.simulate(sources, solid, (x, y, z) -> x >= 20 && y <= 66 && y > 60, 3000);
        assertTrue(sim.size() < 3000, "no runaway");
        for (long k : sim.keySet()) {
            int x = net.minecraft.core.BlockPos.getX(k), z = net.minecraft.core.BlockPos.getZ(k), y = net.minecraft.core.BlockPos.getY(k);
            assertTrue(x >= 20 && y <= 66 || cellsXZ.contains(RuggedPlan.xz(x, z)), "water outside the dug canal at " + x + "," + y + "," + z);
        }
    }

    @Test void keepsClearOfBuildings() {
        List<int[]> avoid = List.of(new int[]{12, -3, 16, 3});
        RaceDig.Result r = RaceDig.plan(world(Set.of(), -50, 50), 10, 70, 0, avoid);
        if (r != null) for (int[] o : r.ops()) assertFalse(RaceDig.near(avoid, o[0], o[2], 2), "op in the building margin at " + o[0] + "," + o[2]);
    }

    @Test void noWaterInReachMeansNoDig() {
        assertNull(RaceDig.plan(world(Set.of(), -50, 50), -30, 70, 0, List.of()));
    }
}
