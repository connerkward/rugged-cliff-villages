package io.github.connerkward.cliffvillages;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The planner on real test-world noise terrain dumped from a server (src/test/resources/rugged). */
class RuggedFixtureTest {
    static RuggedPlan run(String fixture, String variant, int x, int z) {
        Fixture f = new Fixture(fixture);
        long t0 = System.currentTimeMillis();
        java.util.List<String> why = new java.util.ArrayList<>();
        RuggedPlan p = RuggedPlan.plan(f, variant, x, z, 12345L, why);
        System.out.println("FIX " + fixture + " " + variant + " @" + x + "," + z + ": " + (p == null ? "NO SITE " + why : p.pieces.size() + " pieces " + p.notes) + " " + (System.currentTimeMillis() - t0) + "ms");
        if (p != null) PlanDump.write(p, fixture + "-" + variant);
        return p;
    }
    @Test void gorge() { assertNotNull(run("gorge", "gorge", 1720, 872)); }
    @Test void razed() { assertNotNull(run("razed", "gorge_illager_razed", -40, -1736)); }
    @Test void cliff() { assertNotNull(run("cliff", "cliff", 1064, -1512)); }
    @Test void terrace() { assertNotNull(run("terrace", "terrace", -8, -1528)); }
    @Test void waterfall1() { assertNull(run("waterfall1", "waterfall", 1720, 872), "no Streams plan: the noise terrain alone no longer yields a waterfall village"); }
    @Test void waterfall2() { assertNull(run("waterfall2", "waterfall", 2440, 1032)); }

    /** MM-105: the bridge was a roofed tunnel of 78 blocks over a valley 17 deep. */
    @Test void theRoofOfABridgeKeepsToTheGapBelowIt() {
        RuggedPlan shallow = run("gorge", "gorge", 1720, 872), deep = run("razed", "gorge", -40, -1736);
        assertTrue(roof(shallow) <= 45, "roofed " + roof(shallow));
        assertTrue(roof(shallow) >= RuggedPlan.COVERED_MIN);
        assertTrue(roof(deep) >= 45, "over a deep gorge the roof stays: " + roof(deep));
    }
    private static int roof(RuggedPlan p) {
        int[] g = p.gInfo; int n = 0;
        for (int s = Math.min(g[4], g[5]) - 4; s <= Math.max(g[4], g[5]) + 4; s++) {
            String at = p.at(g[2] + g[0] * s, g[6] + 6, g[3] + g[1] * s);
            if (at != null && at.contains("dark_oak_planks")) n++;
        }
        return n;
    }

    /** Along every row of the deck the blown part is one gap: no block stands in it by itself. */
    @Test void theBlownBridgeHasNoLooseBlocksInItsGap() {
        RuggedPlan p = run("razed", "gorge_illager_razed", -40, -1736);
        int[] g = p.gInfo; int D = g[6];
        for (int u = -3; u <= 3; u++) {
            int gaps = 0; boolean was = true;
            for (int s = Math.min(g[4], g[5]) + 2; s <= Math.max(g[4], g[5]) - 2; s++) {
                String at = p.at(g[2] + g[0] * s - g[1] * u, D - 1, g[3] + g[1] * s + g[0] * u);
                boolean here = at != null && !at.equals(RuggedPlan.AIR);
                if (was && !here) gaps++;
                was = here;
            }
            assertEquals(1, gaps, "row " + u);
        }
    }
}
