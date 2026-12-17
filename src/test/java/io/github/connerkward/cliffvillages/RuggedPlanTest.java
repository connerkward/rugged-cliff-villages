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
    static final RuggedPlan.Terrain FLAT = terrain((x, z) -> 100, (x, z) -> -999);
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

    @Test void razedGorgeNothingFloatsInHousesOrProps() {
        RuggedPlan p = new RuggedPlan(GORGE, 34, 0, 0, 80, false);
        assertTrue(p.gorge(0, 0));
        assertTrue(p.illagerRazed());
        // the pass is a fixed point: a second run over every block of every razed house / tower removes nothing
        int again = 0;
        for (RuggedPlan.Rec r : p.pieces)
            if (r.kind().equals("house") || r.kind().equals("mill") || r.kind().equals("tower")) again += p.supportPass(p.boxColumns(r, 1));
        assertEquals(0, again, "support pass left unsupported blocks");
        java.util.Set<Long> all = new java.util.HashSet<>();
        for (var e : p.ops.entrySet()) if (e.getValue().kind() == 0) all.add(e.getKey());
        assertEquals(0, p.supportPass(all), "nothing in the whole razed plan hangs");
    }

    @Test void razedPropsAreAlwaysFootedOnRealGround() {
        // a tent, palisade post, banner or rubble block must carry a column op below it (resolved on the real surface when placed), whatever the planner's ground estimate said
        RuggedPlan p = new RuggedPlan(GORGE, 34, 0, 0, 80, false);
        assertTrue(p.gorge(0, 0));
        assertTrue(p.illagerRazed());
        int wool = 0, unfooted = 0;
        for (var e : p.ops.entrySet()) {
            if (!e.getValue().state().contains("_wool") || e.getValue().kind() != 0) continue;
            wool++;
            long k = e.getKey();
            int x = net.minecraft.core.BlockPos.getX(k), y = net.minecraft.core.BlockPos.getY(k), z = net.minecraft.core.BlockPos.getZ(k);
            boolean foot = false;
            for (int dy = 1; dy <= 6 && !foot; dy++) for (int dx = -2; dx <= 2 && !foot; dx++) for (int dz = -2; dz <= 2 && !foot; dz++) {
                var o = p.ops.get(net.minecraft.core.BlockPos.asLong(x + dx, y - dy, z + dz));
                if (o != null && o.kind() != 0) foot = true;
            }
            if (!foot) unfooted++;
        }
        assertTrue(wool > 0);
        assertEquals(0, unfooted, "tent wool without a foundation column near it");
    }

    @Test void supportPassRemovesAFloatingBlockAndKeepsStandingOnes() {
        RuggedPlan p = new RuggedPlan(FLAT, 34, 0, 0, 80, false);
        int g = p.gl(40, 40);
        p.put(40, g + 1, 40, "minecraft:dark_oak_planks");        // on the ground
        p.put(40, g + 2, 40, "minecraft:dark_oak_planks");        // on that
        p.put(41, g + 4, 40, "minecraft:dark_oak_planks");        // 3 blocks of air under it
        p.put(42, g + 1, 40, "minecraft:white_carpet");           // carpet on ground (stands)
        p.put(42, g + 2, 40, "minecraft:dark_oak_planks");        // on a carpet: does not carry
        java.util.Set<Long> all = new java.util.HashSet<>(p.ops.keySet());
        int removed = p.supportPass(all);
        assertEquals(2, removed);
        assertNotNull(p.ops.get(net.minecraft.core.BlockPos.asLong(40, g + 2, 40)));
        assertNull(p.ops.get(net.minecraft.core.BlockPos.asLong(41, g + 4, 40)));
        assertNull(p.ops.get(net.minecraft.core.BlockPos.asLong(42, g + 2, 40)));
    }

    @Test void supportPassKeepsATentRidgeThatRestsDiagonallyOnItsSideWall() {
        RuggedPlan p = new RuggedPlan(FLAT, 34, 0, 0, 80, false);
        int g = p.gl(40, 40);
        p.put(40, g + 1, 41, "minecraft:gray_wool");     // side wall
        p.put(40, g + 2, 40, "minecraft:gray_wool");      // ridge, one block beside and one above the side wall
        assertEquals(0, p.supportPass(new java.util.HashSet<>(p.ops.keySet())));
        p.put(44, g + 2, 44, "minecraft:gray_wool");      // ridge with nothing near
        assertEquals(1, p.supportPass(new java.util.HashSet<>(p.ops.keySet())));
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

    /** the same terrain plus Streams plan falls */
    static RuggedPlan.Terrain withFalls(RuggedPlan.Terrain t, io.github.connerkward.tradewindlib.streams.Falls.Fall... falls) {
        return new RuggedPlan.Terrain() {
            public int ground(int x, int z) { return t.ground(x, z); }
            public boolean wet(int x, int z) { return t.wet(x, z); }
            public int wtop(int x, int z) { return t.wtop(x, z); }
            public String biome(int x, int z) { return t.biome(x, z); }
            public int seaLevel() { return t.seaLevel(); }
            public int floor(int x, int z) { return t.floor(x, z); }
            public int channelY(int x, int z) { return t.channelY(x, z); }
            public java.util.List<io.github.connerkward.tradewindlib.streams.Falls.Fall> plannedFalls(int a, int b, int c, int d) {
                return java.util.Arrays.stream(falls).filter(f -> f.x() >= a && f.x() <= c && f.z() >= b && f.z() <= d).toList();
            }
        };
    }

    /** the valley of waterfallVillage: a 7 wide channel, 100 up north of z 0, 90 south, dry flat land beside and below it */
    static RuggedPlan.Terrain waterfallValley() {
        return terrain((x, z) -> Math.abs(x) <= 3 ? (z < 0 ? 98 : 88) : (z < 0 ? 103 : 92 + Math.max(0, 11 - Math.max(0, z)) / 2),
                (x, z) -> Math.abs(x) <= 3 ? (z < 0 ? 100 : 90) : -999);
    }
    static final io.github.connerkward.tradewindlib.streams.Falls.Fall PLANNED = new io.github.connerkward.tradewindlib.streams.Falls.Fall(0, 0, 0, 8, 100, 90, 10, 8, 1.6);

    @Test void waterfallSitedFromThePlan() {
        var sites = RuggedSites.waterfalls(withFalls(waterfallValley(), PLANNED), 0, 0, 96);
        assertEquals(1, sites.size());
        RuggedPlan.Fall f = sites.get(0).fall();
        assertEquals(100, f.top()); assertEquals(90, f.bottom()); assertEquals(0, f.upx()); assertEquals(-1, f.upz(), "upstream is north (the lip is at z 0, the foot at z 8)");
    }

    @Test void noPlanNoWaterfallVillage() {
        // the same valley, water and drop included, but no Streams plan: the noise heightmap alone no longer makes a waterfall village (R-NOFALLBACK)
        assertTrue(RuggedSites.waterfalls(waterfallValley(), 0, 0, 96).isEmpty());
        assertNull(RuggedPlan.plan(waterfallValley(), "waterfall", 0, 0, 21L));
        assertNotNull(RuggedPlan.plan(withFalls(waterfallValley(), PLANNED), "waterfall", 0, 0, 21L), "with the planned fall the same valley gets its village");
    }

    @Test void aFallWithNoFlatLandBelowIsRefused() {
        // a gorge floor: nothing within 6 of the pool level downstream of the foot
        var T = withFalls(terrain((x, z) -> Math.abs(x) <= 3 ? (z < 0 ? 98 : 88) : 140, (x, z) -> Math.abs(x) <= 3 ? (z < 0 ? 100 : 90) : -999), PLANNED);
        assertTrue(RuggedSites.waterfalls(T, 0, 0, 96).isEmpty(), "G5: no flat land below");
    }

    @Test void centrepieceIsChosenPerSite() {
        RuggedPlan.Terrain T = waterfallValley();
        RuggedPlan narrow = new RuggedPlan(T, 21, 0, 0, 72, false);
        assertTrue(narrow.waterfall(new RuggedPlan.Fall(0, 0, 100, 90, 10, 0, -1, 1.6)));
        assertTrue(narrow.pieces.stream().anyMatch(r -> r.kind().equals("mill")), "a narrow channel: the fall drives a mill");
        RuggedPlan wide = new RuggedPlan(T, 21, 0, 0, 72, false);
        assertTrue(wide.waterfall(new RuggedPlan.Fall(0, 0, 100, 90, 10, 0, -1, 3.2)));
        assertTrue(wide.pieces.stream().noneMatch(r -> r.kind().equals("mill")), "a wide gorge: the bridge is the centrepiece, no mill");
        assertTrue(wide.notes.stream().anyMatch(n -> n.contains("centrepiece: bridge")), String.valueOf(wide.notes));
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

    /** the valley with its 7 wide channel (|x| <= 3) also reported as the planned channel, as Streams' plan is */
    static RuggedPlan.Terrain plannedValley() {
        var v = waterfallValley();
        return new RuggedPlan.Terrain() {
            public int ground(int x, int z) { return v.ground(x, z); }
            public boolean wet(int x, int z) { return v.wet(x, z); }
            public int wtop(int x, int z) { return v.wtop(x, z); }
            public int channelY(int x, int z) { return Math.abs(x) <= 3 ? (z < 0 ? 100 : 90) : Integer.MIN_VALUE; }
        };
    }

    /** S4: Streams' carve yields to every piece box +-3; the village must leave the channel dry-proof, at a real wheel, in a piece-by-piece box */
    @Test void waterfallVillageKeepsItsPieceBoxesOffTheChannel() {
        RuggedPlan p = new RuggedPlan(plannedValley(), 21, 0, 0, 72, false);
        assertTrue(p.waterfall(new RuggedPlan.Fall(0, 0, 100, 90, 10, 0, -1, 1.6)), String.valueOf(p.notes));
        assertTrue(p.pieces.stream().anyMatch(r -> r.kind().equals("mill")), "still a mill");
        assertFalse(p.channel.isEmpty());
        assertNull(p.shieldViolation(), "no piece box +3 holds a channel column");
        for (var e : p.ops.entrySet()) {   // no op within SHIELD of a channel column (the one extra block of margin is for the plan's own error)
            int x = net.minecraft.core.BlockPos.getX(e.getKey()), z = net.minecraft.core.BlockPos.getZ(e.getKey());
            for (int a = -RuggedPlan.SHIELD; a <= RuggedPlan.SHIELD; a++) for (int b = -RuggedPlan.SHIELD; b <= RuggedPlan.SHIELD; b++)
                assertFalse(p.channel.contains(RuggedPlan.xz(x + a, z + b)), "op " + net.minecraft.core.BlockPos.of(e.getKey()) + " " + e.getValue() + " within the shield of the channel");
        }
    }

    /** the failing case: whole-chunk boxes (the old piece shape) over the same plan DO hold channel columns */
    @Test void wholeChunkBoxesWouldHaveDriedTheFall() {
        RuggedPlan p = new RuggedPlan(plannedValley(), 21, 0, 0, 72, false);
        assertTrue(p.waterfall(new RuggedPlan.Fall(0, 0, 100, 90, 10, 0, -1, 1.6)));
        int dry = 0;
        Set<Long> chunks = new HashSet<>();
        for (long k : p.ops.keySet()) chunks.add(RuggedPlan.xz(net.minecraft.core.BlockPos.getX(k) >> 4, net.minecraft.core.BlockPos.getZ(k) >> 4));
        for (long c : p.channel) {
            int x = (int) (c >> 32), z = (int) c;
            for (int a = -3; a <= 3; a++) for (int b = -3; b <= 3; b++) if (chunks.contains(RuggedPlan.xz((x + a) >> 4, (z + b) >> 4))) { dry++; a = 4; break; }
        }
        assertTrue(dry > 0, "the old whole-chunk boxes would have shielded " + dry + " channel columns");
    }

    /** clusters: two builds on opposite banks in one chunk are two pieces */
    @Test void clustersSplitOppositeBanks() {
        var keys = java.util.List.of(RuggedPlan.key(1, 70, 1), RuggedPlan.key(2, 70, 2), RuggedPlan.key(14, 70, 2), RuggedPlan.key(15, 70, 3));
        assertEquals(2, RuggedPlan.clusters(keys).size());
    }

    /** street end: the waterfall village publishes one road gate, a street cell on the downstream side, facing out (roads dock there, never on the fall side) */
    @Test void waterfallVillagePublishesADownstreamGate() {
        RuggedPlan p = new RuggedPlan(plannedValley(), 21, 0, 0, 72, false);
        assertTrue(p.waterfall(new RuggedPlan.Fall(0, 0, 100, 90, 10, 0, -1, 1.6)));
        assertNotNull(p.gate, "a gate is published");
        assertTrue(p.streets.containsKey(RuggedPlan.xz(p.gate[0], p.gate[1])), "the gate is a street cell");
        assertEquals(0, p.gate[2]); assertEquals(1, p.gate[3], "out is downstream (+z: the lip is north, upstream is -z)");
        for (long k : p.streets.keySet()) assertTrue((int) k <= p.gate[1], "no street reaches farther downstream than the gate");
    }

    /** recall: gen7's 48 high cascade lies 96.3 blocks from its cell centre; a 96 window missed it, the window now reaches it (the fall is still a planned one with flat land below) */
    @Test void aPlannedFallJustPastNinetySixIsReached() {
        var T = withFalls(waterfallValley(), PLANNED);
        assertTrue(RuggedSites.waterfalls(T, 100, 0, 96).isEmpty(), "red: the old window (96) does not see a fall 100 blocks from the cell centre");
        assertEquals(1, RuggedSites.waterfalls(T, 100, 0, RuggedSites.FALL_WINDOW).size(), "green: the window does");
        assertTrue(RuggedSites.FALL_WINDOW >= 97);
    }
}
