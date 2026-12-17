// Conner Ward via Opus 5.5 2026
package io.github.connerkward.cliffvillages;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The rival test of the major-structure spacing (RuggedStructure.coarseExists) runs the start's own site search. Before 1.4.1 it was the switch and
 * the roll only, i.e. "exists" on every terrain below; gen8 lost CTOV/vanilla villages to rugged_gorge placements that never generated.
 */
class RuggedSiteExistsTest {
    static boolean exists(RuggedPlan.Terrain t, String variant) {
        RuggedBudget b = new RuggedBudget(t, RuggedStructure.MAX_SAMPLES);
        return RuggedSites.search(b, variant, variant, 0, 0, 5L, new java.util.ArrayList<>()) != null;
    }

    /** open plains on a river: 10 blocks of relief over 80 blocks, banks sloping 1 in 8 (no walls) */
    static final RuggedPlan.Terrain RIVER_PLAINS = RuggedPlanTest.terrain((x, z) -> 64 + Math.min(10, Math.abs(x) / 8), (x, z) -> Math.abs(x) < 12 ? 63 : -999);

    @Test void noRivalWhereThereIsNoSite() {
        for (String v : new String[]{"gorge", "cliff", "terrace", "gorge_illager_razed"}) {
            assertFalse(exists(RuggedPlanTest.FLAT, v), v + " on flat ground");
            assertFalse(exists(RIVER_PLAINS, v), v + " on river plains");
        }
    }

    @Test void rivalWhereTheStartWouldBuild() {
        assertTrue(exists(RuggedPlanTest.GORGE, "gorge"));
        assertTrue(exists(RuggedPlanTest.CLIFF, "cliff"));
        assertTrue(exists(RuggedPlanTest.TERRACE, "terrace"));
    }

    @Test void blownBudgetIsNoSite() {
        RuggedBudget tiny = new RuggedBudget(RuggedPlanTest.GORGE, 50);
        assertNull(RuggedSites.search(tiny, "gorge", "gorge", 0, 0, 5L, new java.util.ArrayList<>()));
        assertTrue(tiny.over);
    }
}
