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
}
