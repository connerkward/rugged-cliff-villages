// Conner Ward via Opus 5.5 2026
package io.github.connerkward.cliffvillages;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The mining town on a synthetic hill: it plans, its water stays in the trough (and the flow test goes red when a wall is missing), the pure rules hold. */
class MineTownTest {
    /** summit at x = 0, the hill falls 0.6 per block toward +x down to a flat at 80, steeply behind the summit, level across z */
    static final RuggedPlan.Terrain HILL = RuggedPlanTest.terrain((x, z) -> x < 0 ? 140 + (int) Math.floor(x * 0.25) : Math.max(80, 140 - (int) Math.floor(x * 0.6)), (x, z) -> -999);

    @AfterEach void reset() { RuggedPlan.createWheels = false; }

    static RuggedPlan town(String variant, boolean create) {
        RuggedPlan.createWheels = create;
        List<String> why = new ArrayList<>();
        RuggedPlan p = RuggedPlan.plan(HILL, variant, 30, 0, 291, why);
        assertNotNull(p, String.valueOf(why));
        assertNotNull(p.mine);
        return p;
    }

    static long kinds(RuggedPlan p, String k) { return p.pieces.stream().filter(r -> r.kind().equals(k)).count(); }

    @Test void plansAWholeTown() {
        RuggedPlan p = town("mine", true);
        for (String k : new String[]{"works", "adit", "headframe", "hoist", "pond", "dressing", "incline", "smithy"}) assertEquals(1, kinds(p, k), k + " " + p.notes);
        long homes = p.pieces.stream().filter(r -> Set.of("cottage", "store", "assay", "saloon", "boarding").contains(r.kind())).count();
        assertTrue(homes >= 4, "houses " + homes + " " + p.notes);
        assertNotNull(p.gate, "road gate");
        assertTrue(p.gate[0] > p.mine.sx + 20, "the gate is downhill of the works: " + Arrays.toString(p.gate));
        RuggedPlanTest.checkHouseRules(p);
        // every op within 8 chunks of the start chunk (the reference range): pieces past it are never placed
        int out = 0;
        for (long k : p.ops.keySet()) {
            int x = net.minecraft.core.BlockPos.getX(k) >> 4, z = net.minecraft.core.BlockPos.getZ(k) >> 4;
            if (Math.abs(x - p.refCx) > 8 || Math.abs(z - p.refCz) > 8) out++;
        }
        assertEquals(0, out, "ops past the 8-chunk reference range of start chunk " + p.refCx + "," + p.refCz);
        assertTrue(p.ops.values().stream().anyMatch(o -> o.state().startsWith("create:large_water_wheel")));
        assertTrue(p.ops.values().stream().anyMatch(o -> o.state().startsWith("create:water_wheel")));
        assertTrue(p.ops.values().stream().anyMatch(o -> o.state().startsWith("create:large_cogwheel")));
    }

    @Test void vanillaTownHasNoCreateBlocks() {
        RuggedPlan p = town("mine", false);
        assertTrue(p.ops.values().stream().noneMatch(o -> o.state().contains("create:")), "pseudo machinery only");
    }

    /** every water block the plan writes is a trough, drop or pond cell, and a fresh pour over the final ops agrees */
    @Test void waterStaysInTheTrough() {
        RuggedPlan p = town("mine", true);
        MineTown m = p.mine;
        Map<Long, Integer> sim = Flume.simulate(m.sources, Flume.ofPlan(p), 4000);
        assertTrue(sim.size() < 4000, "pour did not run away");
        Set<Long> out = new HashSet<>(sim.keySet()); out.removeAll(m.allowedWater);
        assertEquals(Set.of(), out, "water outside the trough");
        long waterOps = p.ops.entrySet().stream().filter(e -> e.getValue().state().startsWith("minecraft:water") && m.allowedWater.contains(e.getKey())).count();
        assertEquals(sim.size(), waterOps);
        // the line reaches the pond: the last trough cell holds water
        int n = m.troughU.length;
        assertTrue(sim.containsKey(RuggedPlan.key(m.X(m.troughU[n - 1], 1), m.troughY[n - 1], m.Z(m.troughU[n - 1], 1))), "water reaches the end of the flume");
    }

    /** nothing built after the pour (wheels, axles, props) sits on a water cell, with or without Create */
    @Test void machineryLeavesTheWaterAlone() {
        for (boolean create : new boolean[]{true, false}) {
            RuggedPlan p = town("mine", create);
            for (long k : p.mine.water.keySet())
                assertTrue(p.ops.get(k).state().startsWith("minecraft:water"), (create ? "Create" : "vanilla") + ": water cell overwritten by " + p.ops.get(k).state());
        }
    }

    /** the flow test can fail: take one wall of the launder away and the pour leaks */
    @Test void flowTestGoesRedWithoutAWall() {
        RuggedPlan p = town("mine", true);
        MineTown m = p.mine;
        int i = m.troughU.length / 2;
        int x = m.X(m.troughU[i], 0), y = m.troughY[i], z = m.Z(m.troughU[i], 0);   // the wall on the v = 0 side
        assertTrue(Flume.holds(p.ops.get(RuggedPlan.key(x, y, z)).state()));
        p.ops.put(RuggedPlan.key(x, y, z), new RuggedPlan.Op(RuggedPlan.AIR, 0));
        p.ops.put(RuggedPlan.key(x, y - 1, z), new RuggedPlan.Op(RuggedPlan.AIR, 0));
        Map<Long, Integer> sim = Flume.simulate(m.sources, Flume.ofPlan(p), 4000);
        Set<Long> out = new HashSet<>(sim.keySet()); out.removeAll(m.allowedWater);
        assertFalse(out.isEmpty(), "a missing wall must leak");
    }

    @Test void troughKeepsOffHousesAndMagazineStandsApart() {
        RuggedPlan p = town("mine", true);
        Set<Long> tc = p.mine.troughCells;
        RuggedPlan.Rec mag = null;
        for (RuggedPlan.Rec r : p.pieces) {
            if (r.kind().equals("magazine")) mag = r;
            if (!Set.of("cottage", "store", "assay", "saloon", "boarding", "smithy").contains(r.kind())) continue;
            for (int x = r.x0() - 2; x <= r.x1() + 2; x++) for (int z = r.z0() - 2; z <= r.z1() + 2; z++)
                assertFalse(tc.contains(RuggedPlan.xz(x, z)), "trough within 2 of " + r);
        }
        assertNotNull(mag, String.valueOf(p.notes));
        for (RuggedPlan.Rec r : p.pieces) {
            if (!Set.of("cottage", "store", "assay", "saloon", "boarding", "smithy").contains(r.kind())) continue;
            double dx = Math.max(0, Math.max(r.x0() - mag.x1(), mag.x0() - r.x1())), dz = Math.max(0, Math.max(r.z0() - mag.z1(), mag.z0() - r.z1()));
            assertTrue(Math.hypot(dx, dz) >= 24, "magazine " + Math.hypot(dx, dz) + " from " + r);
        }
    }

    /** MM-D589 / MM-403: whichever look, the magazine is a big landmark; no earth wall stands around it (Conner 2026-12-18) and it is not left floating or holed */
    @Test void magazineHasNoEarthWallAndIsSolid() {
        String keep = MineTown.magStyle;
        try {
            for (String st : new String[]{"A", "B"}) for (String variant : new String[]{"mine", "mine_abandoned"}) {
                MineTown.magStyle = st;
                RuggedPlan p = town(variant, true);
                MineTown m = p.mine;
                assertNotNull(m.magC, st + variant + " " + p.notes);
                int dirtWall = 0;
                for (var e : p.ops.entrySet()) {
                    int x = net.minecraft.core.BlockPos.getX(e.getKey()), y = net.minecraft.core.BlockPos.getY(e.getKey()), z = net.minecraft.core.BlockPos.getZ(e.getKey());
                    double d = Math.hypot(x - m.magC[0], z - m.magC[1]);
                    if (d < 7.5 || d > 12.5 || y < p.gl(x, z) + 2) continue;
                    String s = e.getValue().state();
                    if (s.contains("dirt") || s.contains("grass_block")) dirtWall++;
                }
                assertEquals(0, dirtWall, st + " " + variant + ": earth blocks 2+ above the ground around the magazine");
                RuggedPlan.Rec mag = p.pieces.stream().filter(r -> r.kind().equals("magazine")).findFirst().get();
                // not floating: the centre column is filled from the floor down at least one block
                boolean under = false;
                for (int y = mag.y0(); y >= mag.y0() - 4; y--) { var o = p.ops.get(RuggedPlan.key(m.magC[0], y, m.magC[1])); if (o != null && !o.state().equals(RuggedPlan.AIR)) under = true; }
                assertTrue(under, st + " " + variant + ": nothing under the magazine centre");
                if (variant.equals("mine")) assertTrue(mag.x1() - mag.x0() >= 16 && mag.y1() - mag.y0() >= 18, "a landmark: " + mag);
                if (!variant.equals("mine")) assertTrue(p.notes.stream().anyMatch(n -> n.startsWith("blown magazine")), "blown: " + p.notes);
            }
        } finally { MineTown.magStyle = keep; }
    }

    @Test void pondLiesBelowNearbyFloors() {
        RuggedPlan p = town("mine", true);
        int py = p.mine.pondY;
        for (RuggedPlan.Rec r : p.pieces) {
            if (r.doorY() == 0) continue;
            for (int[] c : p.mine.pondCells) {
                double d = Math.hypot(Math.max(0, Math.max(r.x0() - c[0], c[0] - r.x1())), Math.max(0, Math.max(r.z0() - c[1], c[1] - r.z1())));
                if (d <= 6) assertTrue(py <= r.doorY() - 2, "pond cell " + c[0] + "," + c[1] + " d " + d + " water " + py + " vs floor " + (r.doorY() - 1) + " of " + r);
            }
        }
    }

    @Test void playedOutTownIsDry() {
        RuggedPlan p = town("mine_abandoned", true);
        Set<Long> pond = new HashSet<>();
        for (int[] c : p.mine.pondCells) pond.add(RuggedPlan.xz(c[0], c[1]));
        for (var e : p.ops.entrySet()) {
            if (!e.getValue().state().startsWith("minecraft:water")) continue;
            long k = e.getKey();
            int x = net.minecraft.core.BlockPos.getX(k), z = net.minecraft.core.BlockPos.getZ(k);
            boolean well = Math.abs(x - (p.centre[0] - 2)) <= 1 && Math.abs(z - p.centre[2]) <= 1;
            assertTrue(well || pond.contains(RuggedPlan.xz(x, z)), "only the pond (and the plaza well) hold water: " + x + "," + z);
        }
        assertTrue(p.ops.values().stream().anyMatch(o -> o.state().contains("spawner=")), "mobs in the gallery");
        assertTrue(p.ops.values().stream().anyMatch(o -> o.state().contains("#cart=")), "carts left on the incline");
        assertTrue(p.ops.values().stream().noneMatch(o -> o.state().startsWith("minecraft:lantern")), "lights out");
    }

    @Test void profileRules() {
        Random r = new Random(7);
        for (int t = 0; t < 400; t++) {
            int n = 20 + r.nextInt(80);
            int[] target = new int[n]; int g = 100;
            for (int i = 0; i < n; i++) { g -= r.nextInt(3); target[i] = g + 1; }
            int[] y = Flume.profile(101, target, 6);
            if (y == null) continue;
            int run = 1;
            for (int i = 1; i < n; i++) {
                assertTrue(y[i] == y[i - 1] || y[i] == y[i - 1] - 1, "drops of 0 or 1");
                run = y[i] == y[i - 1] ? run + 1 : 1;
                assertTrue(run <= Flume.MAX_RUN, "run " + run + " at " + i);
            }
            for (int i = n - 5; i < n; i++) assertEquals(y[n - 6], y[i], "level tail");
            assertEquals(y[n - 7] - 1, y[n - 6], "the tail starts with a drop");
        }
    }

    @Test void simulatorFollowsVanillaRules() {
        // a source on a 1-wide floor with walls: reaches 7 cells, then stops; a flowing cell over water does not spread sideways
        Flume.Solid s = (x, y, z) -> y < 0 || (y == 0 && (z != 0 || x < 0));
        Map<Long, Integer> w = Flume.simulate(List.of(RuggedPlan.key(0, 0, 0)), s, 1000);
        assertEquals(8, w.size(), "source + 7 flowing");
        assertEquals(7, w.get(RuggedPlan.key(7, 0, 0)));
    }

    /** MM-D555: the settling pond is 7 x 9, and with a lake below it within reach the overflow runs there in an open race */
    @Test void tailraceJoinsANearbyLake() {
        RuggedPlan.Terrain lake = RuggedPlanTest.terrain((x, z) -> x >= 125 && x <= 150 && z >= -60 && z <= -30 ? 72 : HILL.ground(x, z),
                (x, z) -> x >= 125 && x <= 150 && z >= -60 && z <= -30 ? 77 : -999);
        RuggedPlan.createWheels = true;
        List<String> why = new ArrayList<>();
        RuggedPlan p = RuggedPlan.plan(lake, "mine", 30, 0, 291, why);
        assertNotNull(p, String.valueOf(why));
        MineTown m = p.mine;
        assertEquals(63, m.pondCells.size(), "pond interior 7 x 9");
        assertTrue(m.raceX.length > 0, "a tailrace: " + p.notes);
        Map<Long, Integer> sim = Flume.simulate(m.sources, Flume.ofPlan(p), m::sink, 6000);
        long sunk = sim.keySet().stream().filter(k -> m.sink(net.minecraft.core.BlockPos.getX(k), net.minecraft.core.BlockPos.getY(k), net.minecraft.core.BlockPos.getZ(k))).count();
        assertTrue(sunk > 0, "the race reaches the lake");
        Set<Long> out = new HashSet<>(sim.keySet()); out.removeAll(m.allowedWater);
        out.removeIf(k -> m.sink(net.minecraft.core.BlockPos.getX(k), net.minecraft.core.BlockPos.getY(k), net.minecraft.core.BlockPos.getZ(k)));
        assertEquals(Set.of(), out, "race water outside the race");
        int last = m.raceX.length - 1;
        assertTrue(p.ops.get(RuggedPlan.key(m.raceX[last], m.raceY[last], m.raceZ[last])).state().startsWith("minecraft:water"), "water at the race end");
        // no plan water over the lake itself, except the race's own last cells (it runs on into open water, MM-D563)
        for (var e : p.ops.entrySet()) if (e.getValue().state().startsWith("minecraft:water")) {
            int x = net.minecraft.core.BlockPos.getX(e.getKey()), z = net.minecraft.core.BlockPos.getZ(e.getKey());
            assertFalse(lake.wet(x, z) && net.minecraft.core.BlockPos.getY(e.getKey()) <= 77 && !m.raceCells.contains(RuggedPlan.xz(x, z)), "water op inside the lake, off the race");
        }
    }

    /** MM-D563 Q282: a race aimed at a planned Streams channel runs on into the channel to its centre line, not to the first planned cell */
    @Test void tailraceCarriesIntoAPlannedChannelToItsCentre() {
        boolean[] inCh = new boolean[1];
        RuggedPlan.Terrain base = RuggedPlanTest.terrain((x, z) -> x >= 150 && x <= 158 ? 76 : HILL.ground(x, z), (x, z) -> -999);
        RuggedPlan.Terrain chan = new RuggedPlan.Terrain() {
            public int ground(int x, int z) { return base.ground(x, z); }
            public boolean wet(int x, int z) { return x >= 150 && x <= 158; }
            public int wtop(int x, int z) { return x >= 150 && x <= 158 ? 77 : -999; }
            public int channelY(int x, int z) { return x >= 150 && x <= 158 ? 77 : Integer.MIN_VALUE; }
        };
        RuggedPlan.createWheels = true;
        List<String> why = new ArrayList<>();
        RuggedPlan p = RuggedPlan.plan(chan, "mine", 30, 0, 291, why);
        assertNotNull(p, String.valueOf(why));
        MineTown m = p.mine;
        assertTrue(m.raceX.length > 0, "a tailrace: " + p.notes);
        assertTrue(Arrays.stream(m.raceX).anyMatch(x -> x == 154), "the race reaches the channel's centre line (154): " + p.notes);
        assertTrue(m.raceOut[0] >= 154, "and runs on past it: " + p.notes);
        assertTrue(Arrays.stream(m.raceX).anyMatch(x -> x >= 150 && x <= 153), "race cells inside the channel");
        Map<Long, Integer> sim = Flume.simulate(m.sources, Flume.ofPlan(p), m::sink, 6000);
        Set<Long> out = new HashSet<>(sim.keySet()); out.removeAll(m.allowedWater);
        out.removeIf(k -> m.sink(net.minecraft.core.BlockPos.getX(k), net.minecraft.core.BlockPos.getY(k), net.minecraft.core.BlockPos.getZ(k)));
        assertEquals(Set.of(), out, "race water outside the race");
    }

    /** MM-D563 Q283: a race that would lie level with its lake for more than 20 cells is a canal of source blocks behind a weir, and holds its water */
    @Test void longLevelStretchBecomesAWeirAndACanal() {
        RuggedPlan.Terrain basin = RuggedPlanTest.terrain((x, z) -> x >= 100 && x <= 165 ? 76 : HILL.ground(x, z), (x, z) -> x >= 140 && x <= 165 && z >= -90 && z <= -20 ? 77 : -999);
        RuggedPlan.createWheels = true;
        List<String> why = new ArrayList<>();
        RuggedPlan p = RuggedPlan.plan(basin, "mine", 30, 0, 291, why);
        assertNotNull(p, String.valueOf(why));
        MineTown m = p.mine;
        assertTrue(m.raceX.length > 0, "a tailrace: pond " + Arrays.toString(m.pondCells.get(0)) + " y " + m.pondY + " " + p.notes);
        assertTrue(p.notes.stream().anyMatch(n -> n.contains("level canal")), "canal note: " + p.notes);
        Map<Long, Integer> sim = Flume.simulate(m.sources, Flume.ofPlan(p), m::sink, 6000);
        assertTrue(sim.size() < 6000, "no runaway");
        Set<Long> out = new HashSet<>(sim.keySet()); out.removeAll(m.allowedWater);
        out.removeIf(k -> m.sink(net.minecraft.core.BlockPos.getX(k), net.minecraft.core.BlockPos.getY(k), net.minecraft.core.BlockPos.getZ(k)));
        assertEquals(Set.of(), out, "canal water outside the canal");
        int last = m.raceX.length - 1;
        assertTrue(p.ops.get(RuggedPlan.key(m.raceX[last], m.raceY[last], m.raceZ[last])).state().equals("minecraft:water"), "the canal end is a source block");
    }

    /** MM-D555: the shaft runs ~100 below the collar with stations; with Create a rope pulley on a looping gearshift program works it, without Create a ladder shaft */
    @Test void shaftIsDeepAndTheHoistIsProgrammed() {
        for (boolean create : new boolean[]{true, false}) {
            RuggedPlan p = town("mine", create);
            MineTown m = p.mine;
            assertEquals(m.yW - 100, m.shaftFloor);
            assertTrue(m.stations.size() >= 4, "stations " + m.stations);
            int ladders = 0;
            for (int y = m.shaftFloor + 1; y <= m.yW; y++) {
                if (create || y < m.yW - 7) assertEquals(RuggedPlan.AIR, p.ops.get(RuggedPlan.key(m.X(m.uC, 11), y, m.Z(m.uC, 11))).state(), "kibble path clear at y " + y);
                if (p.ops.get(RuggedPlan.key(m.X(m.uC, 12), y, m.Z(m.uC, 12))).state().startsWith("minecraft:ladder")) ladders++;
            }
            assertEquals(100, ladders, "ladder all the way down");
            boolean pulley = p.ops.values().stream().anyMatch(o -> o.state().startsWith("create:rope_pulley"));
            assertEquals(create, pulley);
            if (create) {
                int top = m.yW + 16, d = Math.min(MineTown.HOIST_TRAVEL, top - 2 - (m.shaftFloor + 1));
                assertEquals(top - 2 - d, m.stations.get(m.stations.size() - 1), "the cage stops level with the deepest station");
                String gs = p.ops.get(RuggedPlan.key(m.X(m.uC, 10), top - 1, m.Z(m.uC, 10))).state();
                assertTrue(gs.startsWith("create:sequenced_gearshift") && gs.contains("Value:" + d + "}") && gs.contains("Value:" + MineTown.HOIST_HOME + "}"), gs);
                assertTrue(p.ops.values().stream().anyMatch(o -> o.state().startsWith("create:pulse_timer")));
                for (int y = m.yW + 1; y < top - 2; y++) {
                    RuggedPlan.Op o = p.ops.get(RuggedPlan.key(m.X(m.uC, 11), y, m.Z(m.uC, 11)));
                    assertTrue(o == null || o.state().equals(RuggedPlan.AIR), "cage path in the headframe at y " + y + ": " + o);
                }
            }
        }
    }

    /** MM-D555: the played-out town is decayed, not razed -- every building stands with most of its fabric, the ruin model's damage and growth show, nothing floats */
    @Test void playedOutTownDecaysWithoutFloating() {
        RuggedPlan live = town("mine", true);
        RuggedPlan dead = town("mine_abandoned", true);
        assertTrue(dead.mine.abandoned);
        for (String k : new String[]{"mossy_cobblestone", "vine", "cobweb", "dead_bush", "moss_carpet"})
            assertTrue(dead.ops.values().stream().anyMatch(o -> o.state().startsWith("minecraft:" + k)), k + " " + dead.notes);
        long liveFabric = 0, deadFabric = 0;
        for (RuggedPlan.Rec h : live.pieces) if (MineTown.HOUSES.contains(h.kind())) liveFabric += fabric(live, h);
        for (RuggedPlan.Rec h : dead.pieces) if (MineTown.HOUSES.contains(h.kind())) deadFabric += fabric(dead, h);
        double kept = deadFabric / (double) liveFabric;
        System.out.println("DECAY kept " + kept + " " + dead.notes);
        assertTrue(kept > 0.7 && kept < 0.98, "share of building fabric kept " + kept + " (decayed, not razed)");
        Set<Long> all = new HashSet<>();
        for (var e : dead.ops.entrySet()) if (e.getValue().kind() == 0 && net.minecraft.core.BlockPos.getY(e.getKey()) >= dead.mine.yE - 4) all.add(e.getKey());
        assertEquals(0, dead.supportPass(all), "nothing hangs after the decay");
    }

    static long fabric(RuggedPlan p, RuggedPlan.Rec h) {
        long n = 0;
        for (int x = h.x0(); x <= h.x1(); x++) for (int z = h.z0(); z <= h.z1(); z++) for (int y = h.y0() + 2; y <= h.y1() + 4; y++) {
            RuggedPlan.Op o = p.ops.get(RuggedPlan.key(x, y, z));
            if (o != null && o.kind() == 0 && (o.state().contains("planks") || o.state().contains("log") || o.state().contains("cobble") || o.state().contains("brick") || o.state().contains("stairs"))) n++;
        }
        return n;
    }

    /** MM-D617: the abandoned variant is flagged on its pieces (ports and mills read it), the working town is not */
    @Test void abandonedVariantIsFlagged() {
        assertTrue(town("mine_abandoned", false).abandonedTown());
        assertFalse(town("mine", false).abandonedTown());
    }

    /** MM-D624: a mining town is a village, so it has a bell (the meeting point) standing on its plaza */
    @Test void townHasABell() {
        RuggedPlan p = town("mine", false);
        assertEquals(1, p.ops.values().stream().filter(o -> o.state().startsWith("minecraft:bell")).count(), p.notes.toString());
    }

    // ---- MM-404: the way down ----

    private static boolean air(RuggedPlan p, long k) {
        var o = p.ops.get(k);
        if (o == null || o.kind() != 0) return o != null && o.kind() == 3 && !o.state().startsWith("minecraft:chest");
        String s = o.state();
        return s.equals(RuggedPlan.AIR) || s.startsWith("minecraft:rail") || s.startsWith("minecraft:lantern") || s.startsWith("minecraft:cobweb") || s.startsWith("minecraft:ladder") || s.contains("cobblestone_stairs");
    }

    /** cells a player can stand in, walked from {@code from}: two high, one up or down at a time */
    private static Set<Long> walk(RuggedPlan p, int[] from) {
        Set<Long> seen = new HashSet<>();
        ArrayDeque<int[]> q = new ArrayDeque<>(List.of(from));
        seen.add(RuggedPlan.key(from[0], from[1], from[2]));
        while (!q.isEmpty()) {
            int[] c = q.poll();
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) for (int dy = 1; dy >= -1; dy--) {
                int x = c[0] + d[0], y = c[1] + dy, z = c[2] + d[1];
                if (!air(p, RuggedPlan.key(x, y, z)) || !air(p, RuggedPlan.key(x, y + 1, z)) || air(p, RuggedPlan.key(x, y - 1, z)) && !p.ops.get(RuggedPlan.key(x, y - 1, z)).state().contains("stairs")) continue;
                if (p.ops.get(RuggedPlan.key(x, y - 1, z)) == null) continue;
                if (seen.add(RuggedPlan.key(x, y, z))) q.add(new int[]{x, y, z});
            }
        }
        return seen;
    }

    @Test void theAditAndTheShaftBothLeadToTheWorkings() {
        for (String variant : new String[]{"mine", "mine_abandoned"}) {
            RuggedPlan p = town(variant, true);
            MineTown m = p.mine;
            assertNotNull(m.deep.room, p.notes.toString());
            int[] w = m.marks.get("workings");
            Set<Long> reached = walk(p, m.marks.get("portal"));
            assertTrue(reached.contains(RuggedPlan.key(w[0], w[1], w[2])), variant + ": no way from the portal to the workings; " + reached.size() + " cells; " + p.notes);
            assertTrue(m.deep.byShaft, p.notes.toString());
            int ys = m.stations.get(m.stations.size() - 1);
            assertTrue(reached.contains(RuggedPlan.key(m.X(m.uC - 4, 11), ys, m.Z(m.uC - 4, 11))), variant + ": no way on to the deepest station");
            for (long k : reached) {
                int x = net.minecraft.core.BlockPos.getX(k), y = net.minecraft.core.BlockPos.getY(k), z = net.minecraft.core.BlockPos.getZ(k);
                if (m.uOf(x, z) < m.u0 - m.adit) assertTrue(p.gl(x, z) >= y + 4, "the way comes out of the hill at " + x + "," + y + "," + z);
            }
        }
    }

    @Test void theWorkingsKeepToTheirGround() {
        RuggedPlan p = town("mine", true);
        var start = new net.minecraft.world.level.ChunkPos(p.refCx, p.refCz);
        int most = 0;
        for (int seed = 0; seed < 40; seed++) {
            var pieces = MineWorkings.lay(p, HILL, start, net.minecraft.util.RandomSource.create(seed));
            most = Math.max(most, pieces.size());
            int[] r = p.mine.deep.room;
            var first = pieces.get(0).getBoundingBox();
            assertEquals(r[0], first.minX()); assertEquals(r[1], first.minY()); assertEquals(r[2], first.minZ());
            for (var s : pieces.subList(1, pieces.size())) {
                var b = s.getBoundingBox();
                assertTrue(b.minY() >= MineWorkings.LOWEST && Math.abs((b.minX() >> 4) - start.x) <= 8 && Math.abs((b.maxZ() >> 4) - start.z) <= 8, b.toString());
                for (int x = b.minX(); x <= b.maxX(); x++) for (int z = b.minZ(); z <= b.maxZ(); z++) assertTrue(HILL.ground(x, z) > b.maxY() + 2, "a gallery comes out of the hill: " + b);
                for (var rec : p.pieces) if (rec.kind().equals("shaft") || rec.kind().equals("mine_stair"))
                    assertFalse(b.intersects(new net.minecraft.world.level.levelgen.structure.BoundingBox(rec.x0(), rec.y0(), rec.z0(), rec.x1(), rec.y1(), rec.z1())), rec.kind() + " cut by " + b);
            }
        }
        assertTrue(most > 20, "the biggest of 40 mineshafts has " + most + " pieces");
    }

    /** the ore line's tunnel leaves by the stair's outer wall: reached from the portal, a wall until it is cut, and nothing else of the mine right behind it */
    @Test void aTunnelMayLeaveTheStair() {
        for (String variant : new String[]{"mine", "mine_abandoned"}) {
            RuggedPlan p = town(variant, true);
            Set<Long> reached = walk(p, p.mine.marks.get("portal"));
            assertTrue(p.mine.deep.mouths.size() > 10, "mouths " + p.mine.deep.mouths.size());
            int[][] solid = MineLine.solid(p);
            for (int[] m : p.mine.deep.mouths) {
                assertEquals(1, Math.abs(m[3]) + Math.abs(m[4]), Arrays.toString(m));
                assertTrue(reached.contains(RuggedPlan.key(m[0] - m[3], m[1], m[2] - m[4])), variant + ": nobody can stand before " + Arrays.toString(m));
                assertFalse(reached.contains(RuggedPlan.key(m[0], m[1], m[2])), variant + ": open already " + Arrays.toString(m));
                assertFalse(reached.contains(RuggedPlan.key(m[0] + m[3], m[1], m[2] + m[4])), variant + ": leads back into the mine " + Arrays.toString(m));
            }
            for (long k : reached) {
                int x = net.minecraft.core.BlockPos.getX(k), y = net.minecraft.core.BlockPos.getY(k), z = net.minecraft.core.BlockPos.getZ(k);
                if (HILL.ground(x, z) - y < 6) continue;
                assertTrue(Arrays.stream(solid).anyMatch(b -> x >= b[0] && y >= b[1] && z >= b[2] && x <= b[3] && y <= b[4] && z <= b[5]), variant + ": a way underground a tunnel could cut into, " + x + " " + y + " " + z);
            }
        }
    }

    /** a narrow crest: the hill falls away 10 blocks behind the works, so the adit is cut short and the stair goes down inside the rock there is */
    @Test void aNarrowHillStillHasAWayDown() {
        RuggedPlan.Terrain ridge = RuggedPlanTest.terrain((x, z) -> x < 0 ? Math.max(80, 140 + x * 2) : Math.max(80, 140 - (int) Math.floor(x * 0.6)), (x, z) -> -999);
        List<String> why = new ArrayList<>();
        RuggedPlan p = RuggedPlan.plan(ridge, "mine", 30, 0, 291, why);
        assertNotNull(p, String.valueOf(why));
        assertNotNull(p.mine.deep.room, p.notes.toString());
        int[] w = p.mine.marks.get("workings");
        assertTrue(walk(p, p.mine.marks.get("portal")).contains(RuggedPlan.key(w[0], w[1], w[2])), p.mine.adit + " " + p.notes);
    }

    /** an aquifer or a lava pool beside the way must not run in: every open cell and every step has a planned block (or the way itself) on all six sides */
    @Test void theWayDownIsSealed() {
        RuggedPlan p = town("mine", true);
        MineTown m = p.mine;
        int[] r = m.deep.room;
        for (long k : walk(p, m.marks.get("portal"))) for (int h = -1; h <= 1; h++) {
            int x = net.minecraft.core.BlockPos.getX(k), y = net.minecraft.core.BlockPos.getY(k) + h, z = net.minecraft.core.BlockPos.getZ(k);
            if (m.uOf(x, z) >= m.u0 - m.adit || h < 0 && !p.ops.get(RuggedPlan.key(x, y, z)).state().contains("stairs")) continue;
            if (x >= r[0] - 1 && x <= r[0] + MineDeep.ROOM && z >= r[2] - 1 && z <= r[2] + MineDeep.ROOM) continue;      // the chamber is the mineshaft's
            for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}})
                assertNotNull(p.ops.get(RuggedPlan.key(x + d[0], y + d[1], z + d[2])), "open side at " + x + "," + y + "," + z + " towards " + Arrays.toString(d));
        }
    }
}
