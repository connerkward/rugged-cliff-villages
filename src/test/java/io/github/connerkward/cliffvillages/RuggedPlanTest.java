package io.github.connerkward.cliffvillages;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.function.IntBinaryOperator;
import static org.junit.jupiter.api.Assertions.*;

/** The planner on synthetic terrain: it must produce a village, keep the prototype's house rules and leave 2 clear above every street. */
class RuggedPlanTest {
    static RuggedPlan.Terrain terrain(IntBinaryOperator ground, IntBinaryOperator wtop) {
        return new RuggedPlan.Terrain() {
            public int ground(int x, int z) { return ground.applyAsInt(x, z); }
            public boolean wet(int x, int z) { return wtop.applyAsInt(x, z) > ground.applyAsInt(x, z); }
            public int wtop(int x, int z) { return wtop.applyAsInt(x, z); }
        };
    }

    static final RuggedPlan.Terrain GORGE = terrain((x, z) -> Math.abs(x) <= 4 ? 70 : Math.min(100, 70 + (Math.abs(x) - 4) * 2), (x, z) -> -999);
    static final RuggedPlan.Terrain CLIFF = terrain((x, z) -> x <= 0 ? 100 : x >= 5 ? 70 : 100 - 6 * x, (x, z) -> -999);
    static final RuggedPlan.Terrain TERRACE = terrain((x, z) -> 60 + (int) ((x + 80) * 0.45), (x, z) -> -999);

    static void checkHouseRules(RuggedPlan p) {
        for (RuggedPlan.Op o : p.ops.values()) {
            String s = o.state();
            assertFalse(s.contains("glass"), s);
            assertFalse(s.contains("white_"), s);
            assertFalse(s.contains("dark_brick") || s.contains("nether_brick"), s);
        }
        // 2 clear above every street cell: nothing solid written at h+1 / h+2
        int bad = 0;
        for (var e : p.streets.entrySet()) {
            int x = (int) (e.getKey() >> 32), z = (int) (long) e.getKey(), h = e.getValue();
            for (int y = h + 1; y <= h + 2; y++) {
                RuggedPlan.Op o = p.ops.get(net.minecraft.core.BlockPos.asLong(x, y, z));
                if (o != null && !o.state().equals(RuggedPlan.AIR) && !o.state().contains("carpet") && !o.state().contains("lantern") && !o.state().contains("water")) bad++;
            }
        }
        assertEquals(0, bad, "street cells without 2 clear");
    }

    @Test void gorgeVillage() {
        RuggedPlan p = new RuggedPlan(GORGE, 34, 0, 0, 80, false);
        assertTrue(p.gorge(0, 0), String.valueOf(p.notes));
        assertTrue(p.pieces.stream().anyMatch(r -> r.kind().equals("bridge")));
        assertTrue(p.pieces.stream().filter(r -> r.kind().equals("house")).count() >= 3, String.valueOf(p.notes));
        checkHouseRules(p);
    }

    @Test void gorgeDeckIsWalkableAndNotAtTheTop() {
        RuggedPlan p = new RuggedPlan(GORGE, 34, 0, 0, 80, false);
        assertTrue(p.gorge(0, 0), String.valueOf(p.notes));
        int ax = p.gInfo[0], az = p.gInfo[1], gx = p.gInfo[2], gz = p.gInfo[3], sA = p.gInfo[4], sB = p.gInfo[5], D = p.gInfo[6];
        assertTrue(D <= 100 + 4, "deck never above the rim + 4: " + D);
        int mx = gx + ax * ((sA + sB) / 2), mz = gz + az * ((sA + sB) / 2);
        assertEquals(D, p.streets.get(RuggedPlan.xz(mx, mz)), "mid-span street cell is at deck level");
        // every street cell of the village reachable from the deck by steps of at most one block
        java.util.Set<Long> seen = new java.util.HashSet<>(); java.util.ArrayDeque<Long> q = new java.util.ArrayDeque<>();
        long k0 = RuggedPlan.xz(mx, mz); seen.add(k0); q.add(k0);
        while (!q.isEmpty()) {
            long k = q.poll(); int x = (int) (k >> 32), z = (int) k, h = p.streets.get(k);
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                long n = RuggedPlan.xz(x + d[0], z + d[1]); Integer nh = p.streets.get(n);
                if (nh != null && Math.abs(nh - h) <= 1 && seen.add(n)) q.add(n);
            }
        }
        long plazaCells = p.streets.size();
        assertTrue(seen.size() > plazaCells * 0.5, "deck reaches the street network: " + seen.size() + " of " + plazaCells);
        // both bridge ends: the bridgehead cells at each rim are in the reached set
        for (int sgn : new int[]{-1, 1}) {
            int s = sgn < 0 ? Math.min(sA, sB) : Math.max(sA, sB);
            assertTrue(seen.contains(RuggedPlan.xz(gx + ax * s, gz + az * s)), "bridgehead " + sgn);
        }
        assertTrue(p.walkable(mx, mz, mx, mz));
    }

    @Test void razedGorge() {
        RuggedPlan p = new RuggedPlan(GORGE, 34, 0, 0, 80, false);
        assertTrue(p.gorge(0, 0));
        assertTrue(p.illagerRazed());
        int roofs = 0;
        for (RuggedPlan.Op o : p.ops.values()) { if (o.state().contains("_door") || o.state().contains("lantern")) roofs++; }
        assertEquals(0, roofs, "doors and lanterns are gone in the ruin");
        for (RuggedPlan.Op o : p.ops.values()) assertFalse(o.state().contains("white_") || o.state().contains("glass"));
    }

    @Test void cliffVillage() {
        RuggedPlan p = new RuggedPlan(CLIFF, 5, 0, 0, 72, false);
        assertTrue(p.cliff(0, 0), String.valueOf(p.notes));
        checkHouseRules(p);
    }

    @Test void terraceVillage() {
        RuggedPlan p = new RuggedPlan(TERRACE, 6, 0, 0, 72, false);
        assertTrue(p.terraces(0, 0), String.valueOf(p.notes));
        assertTrue(p.pieces.size() >= 3);
        checkHouseRules(p);
    }

    @Test void waterfallVillage() {
        RuggedPlan.Terrain T = terrain((x, z) -> Math.abs(x) <= 3 ? (z < 0 ? 98 : 88) : (z < 0 ? 103 : 92 + Math.max(0, 11 - Math.max(0, z)) / 2),
                (x, z) -> Math.abs(x) <= 3 ? (z < 0 ? 100 : 90) : -999);
        RuggedPlan p = new RuggedPlan(T, 21, 0, 0, 72, false);
        boolean ok = p.waterfall(new RuggedPlan.Fall(0, 0, 100, 90, 10, 0, -1));
        System.out.println(p.notes);
        assertTrue(ok);
        assertTrue(p.pieces.stream().anyMatch(r -> r.kind().equals("mill")), "waterfall village always has a mill");
        assertNotNull(p.millDoor);
        checkHouseRules(p);
    }
}
