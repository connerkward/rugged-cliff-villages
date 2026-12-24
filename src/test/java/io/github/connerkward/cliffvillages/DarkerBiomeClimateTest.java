package io.github.connerkward.cliffvillages;

import static org.junit.jupiter.api.Assertions.*;

import java.util.function.IntBinaryOperator;
import org.junit.jupiter.api.Test;

/** MM-D587 (Q293 A): a rugged town spanning two biomes takes the climate of the darker one, not the commoner one. */
class DarkerBiomeClimateTest {
    /** west of x = 0 swamp, east plains; plains is the commoner biome under a centre at x = -20 */
    private static RuggedPlan.Terrain split(String west, String east, int edge) { return split(west, east, edge, Integer.MIN_VALUE); }

    /** swamp for x in (lo, edge), plains elsewhere when lo is set */
    private static RuggedPlan.Terrain split(String west, String east, int edge, int lo) {
        return new RuggedPlan.Terrain() {
            public int ground(int x, int z) { return 70; }
            public boolean wet(int x, int z) { return false; }
            public int wtop(int x, int z) { return 70; }
            @Override public String biome(int x, int z) { return x < edge && x > lo ? west : east; }
            @Override public double darkness(String b) { return switch (b) { case "swamp" -> 0.13; case "plains" -> 0.36; case "taiga" -> 0.33; default -> Double.NaN; }; }
        };
    }

    @Test void plainsStartWithSwampOnTheEdgeBecomesJungleClass() {
        // centre in plains (x = 30), a third of the footprint is swamp: the old plurality vote said TEMPERATE
        Object[] cl = RuggedPlan.climateOf(split("swamp", "plains", 15), 30, 0, 40, true);
        assertEquals(RuggedPlan.Climate.JUNGLE, cl[1]);
    }

    @Test void ruleOffKeepsThePluralityClimate() {
        // MM-D609: the two-biome rule is off by default; the commoner biome decides
        assertEquals(RuggedPlan.Climate.TEMPERATE, RuggedPlan.climateOf(split("swamp", "plains", 15), 30, 0, 40, false)[1]);
    }

    @Test void oneBiomeIsUnchanged() {
        assertEquals(RuggedPlan.Climate.TEMPERATE, RuggedPlan.climateOf(split("plains", "plains", 0), 0, 0, 40)[1]);
    }

    @Test void aSliverDoesNotCount() {
        // 2 of ~15 columns of swamp: below the 15% share
        assertEquals(RuggedPlan.Climate.TEMPERATE, RuggedPlan.climateOf(split("swamp", "plains", -34), 0, 0, 40)[1]);
    }

    @Test void startInTheDarkerBiomeKeepsThePluralityRule() {
        // centre in a swamp strip, plains commoner: nothing is darker than the start, so the old rule (commoner climate) stands
        assertEquals(RuggedPlan.Climate.TEMPERATE, RuggedPlan.climateOf(split("swamp", "plains", -30, -50), -41, 0, 60)[1]);
    }
}
