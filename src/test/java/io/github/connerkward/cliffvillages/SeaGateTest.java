package io.github.connerkward.cliffvillages;

import org.junit.jupiter.api.Test;
import java.util.function.IntBinaryOperator;
import static org.junit.jupiter.api.Assertions.*;

/** MM-D533: the sea gate must be able to fail: the same terrain is accepted with the gate off and rejected with it on. */
class SeaGateTest {
    static RuggedPlan.Terrain terrain(int sea, IntBinaryOperator ground, IntBinaryOperator wtop) {
        return new RuggedPlan.Terrain() {
            public int ground(int x, int z) { return ground.applyAsInt(x, z); }
            public boolean wet(int x, int z) { return wtop.applyAsInt(x, z) > ground.applyAsInt(x, z); }
            public int wtop(int x, int z) { return wtop.applyAsInt(x, z); }
            public int seaLevel() { return sea; }
        };
    }

    static io.github.connerkward.tradewindlib.streams.Falls.Fall fall(double top) {
        return new io.github.connerkward.tradewindlib.streams.Falls.Fall(0, 0, 0, 8, top, top - 10, 10, 8, 1.6);
    }
    static final IntBinaryOperator GROUND = (x, z) -> 50;

    @Test void seaShorelineIsNotAWaterfall() {
        // a planned "fall" whose lip is at sea level is the shoreline (gen6: "fall at -596,866: lip 62, pool 57" at sea 63)
        var low = terrain(Integer.MIN_VALUE, GROUND, (x, z) -> -999);
        assertFalse(RuggedSites.waterfalls(RuggedPlanTest.withFalls(withSea(low, Integer.MIN_VALUE), fall(62)), 0, 0, 24).isEmpty(), "gate off: the shore reads as a fall");
        assertTrue(RuggedSites.waterfalls(RuggedPlanTest.withFalls(withSea(low, 63), fall(62)), 0, 0, 24).isEmpty(), "gate on: no fall at sea level");
    }

    static RuggedPlan.Terrain withSea(RuggedPlan.Terrain t, int sea) { return terrain(sea, (x, z) -> t.ground(x, z), (x, z) -> t.wtop(x, z)); }

    @Test void inlandPlannedFallStillNominated() {
        var T = RuggedPlanTest.withFalls(terrain(63, (x, z) -> 80, (x, z) -> -999), fall(90));
        assertFalse(RuggedSites.waterfalls(T, 0, 0, 24).isEmpty());
    }

    @Test void seaFallRule() {
        assertTrue(SeaGate.seaFall(62, 63));
        assertTrue(SeaGate.seaFall(63, 63));
        assertFalse(SeaGate.seaFall(64, 63));
    }

    @Test void wetShareCountsOnlyDeepWaterBelowSea() {
        // deep sea on the west half, dry on the east
        var sea = terrain(63, (x, z) -> x < 0 ? 40 : 70, (x, z) -> x < 0 ? 62 : -999);
        assertEquals(0.5, SeaGate.wetShare(sea, 63, -40, -40, 39, 39), 0.06);
        // a mountain lake above sea level (floor 120) is not sea
        var lake = terrain(63, (x, z) -> 120, (x, z) -> 125);
        assertEquals(0.0, SeaGate.wetShare(lake, 63, -40, -40, 39, 39));
        // a 2-deep pond is not deep water
        var pond = terrain(63, (x, z) -> 60, (x, z) -> 62);
        assertEquals(0.0, SeaGate.wetShare(pond, 63, -40, -40, 39, 39));
    }

    @Test void riverThroughGorgeIsAllowedButFlooddedFootprintIsNot() {
        // 8-wide river in an 80-wide footprint = 10%: allowed; 40-wide = 50%: rejected
        var river = terrain(63, (x, z) -> Math.abs(x) < 4 ? 50 : 75, (x, z) -> Math.abs(x) < 4 ? 62 : -999);
        assertTrue(SeaGate.wetShare(river, 63, -40, -40, 39, 39) <= SeaGate.MAX_WET_SHARE);
        var bay = terrain(63, (x, z) -> Math.abs(x) < 20 ? 50 : 75, (x, z) -> Math.abs(x) < 20 ? 62 : -999);
        assertTrue(SeaGate.wetShare(bay, 63, -40, -40, 39, 39) > SeaGate.MAX_WET_SHARE);
    }
}
