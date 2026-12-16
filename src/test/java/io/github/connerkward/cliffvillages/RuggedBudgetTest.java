package io.github.connerkward.cliffvillages;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Distinct grid samples one rugged start reads, per variant, on the synthetic terrains; deterministic and bounded. */
class RuggedBudgetTest {
    static int run(RuggedPlan.Terrain t, String variant, int[] out) {
        RuggedBudget b = new RuggedBudget(t, RuggedStructure.MAX_SAMPLES);
        RuggedPlan p = RuggedSites.reliefPossible(b, variant, 0, 0) ? RuggedPlan.plan(b, variant, 0, 0, 5L) : null;
        out[0] = p == null ? 0 : 1;
        return b.samples();
    }

    @Test void measuredSamplesPerStart() {
        RuggedPlan.Terrain wf = RuggedPlanTest.terrain((x, z) -> Math.abs(x) <= 3 ? (z < 0 ? 98 : 88) : (z < 0 ? 103 : 92 + Math.max(0, 11 - Math.max(0, z)) / 2),
                (x, z) -> Math.abs(x) <= 3 ? (z < 0 ? 100 : 90) : -999);
        RuggedPlan.Terrain flat = RuggedPlanTest.terrain((x, z) -> 70, (x, z) -> -999);
        int[] ok = new int[1];
        String[] names = {"gorge", "cliff", "terrace", "waterfall", "gorge(flat, no site)", "cliff(flat, no site)"};
        int[] n = {
            run(RuggedPlanTest.GORGE, "gorge", ok), run(RuggedPlanTest.CLIFF, "cliff", ok), run(RuggedPlanTest.TERRACE, "terrace", ok), run(wf, "waterfall", ok),
            run(flat, "gorge", ok), run(flat, "cliff", ok)};
        for (int i = 0; i < n.length; i++) System.out.println("RuggedBudget: " + names[i] + " " + n[i] + " grid samples (" + 2 * n[i] + " getBaseHeight)");
        for (int i = 0; i < n.length; i++) assertTrue(n[i] <= RuggedStructure.MAX_SAMPLES, names[i]);
        assertTrue(n[4] <= 350 && n[5] <= 350, "a flat cell (the common case) costs at most 350 grid samples: " + n[4] + ", " + n[5]);
        for (int i = 0; i < 4; i++) assertEquals(1, runOk(i, wf), names[i] + " still finds its site");
    }

    static int runOk(int i, RuggedPlan.Terrain wf) {
        int[] ok = new int[1];
        run(new RuggedPlan.Terrain[]{RuggedPlanTest.GORGE, RuggedPlanTest.CLIFF, RuggedPlanTest.TERRACE, wf}[i], new String[]{"gorge", "cliff", "terrace", "waterfall"}[i], ok);
        return ok[0];
    }

    @Test void deterministicAndCapped() {
        int[] ok = new int[1];
        assertEquals(run(RuggedPlanTest.GORGE, "gorge", ok), run(RuggedPlanTest.GORGE, "gorge", ok));
        RuggedBudget tiny = new RuggedBudget(RuggedPlanTest.GORGE, 50);
        assertThrows(RuggedBudget.Exceeded.class, () -> RuggedPlan.plan(tiny, "gorge", 0, 0, 5L));
        assertTrue(tiny.samples() <= 51);
    }
}
