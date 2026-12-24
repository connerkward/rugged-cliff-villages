package io.github.connerkward.cliffvillages;

import io.github.connerkward.tradewindlib.RuinRules;
import io.github.connerkward.tradewindlib.Site;

import io.github.connerkward.tradewindlib.SupportTaper;
import java.util.*;

/**
 * Rugged-village planner, a Java translation of tools/rugged-villages/{kit,village,types_}.py (DECISIONS 2026-12-09).
 * Site anchor -> plaza -> signature pieces -> houses -> streets; one A* router over (x, z, deck height h) joins every door to the
 * street network with steps of at most 1 block (stairs), cut/fill terraces on land and timber walkways on posts over water and drops.
 *
 * <p>Output is an op list (block state strings by position), not blocks in a world: {@link RuggedPiece} replays it chunk by chunk.
 * Columns ({@link Op#kind} 1 and 2) fill downward from their top until real ground, so a few blocks of difference between the
 * noise heightmap read here and the final terrain never leave a hanging footing. Pure Java (no Minecraft classes) so the unit tests
 * run it on synthetic terrain.</p>
 *
 * <p>Differences from the prototype (also in the DECISIONS entry): terrain comes from the noise heightmap, not generated blocks (no
 * caves, trees or flowing water seen); the block-level walk gate and its repair ladder are not ported (a house whose door has no route
 * is simply not placed); the stream tap of the mill and the footings are resolved when the chunk is placed.</p>
 */
final class RuggedPlan {
    interface Terrain {
        /** Top natural solid y of the column (water bed under water). */
        int ground(int x, int z);
        boolean wet(int x, int z);
        /** Water surface y (top water block), meaningful where wet. */
        int wtop(int x, int z);
        /** biome path of the column ("river", "stony_peaks", ...); "" when unknown */
        default String biome(int x, int z) { return ""; }
        /** MM-D587: the darkness score of a biome path as {@link io.github.connerkward.tradewindlib.VillageBiomes#score} (lower = darker); NaN = unknown (fixtures) */
        default double darkness(String biomePath) { return Double.NaN; }
        /** Sea level for the sea gate (MM-D533); MIN_VALUE = unknown (fixtures): the gate and the sea-fall rule are off. */
        default int seaLevel() { return Integer.MIN_VALUE; }
        /** Ocean-floor top of the column as the {@link #wet} / {@link #wtop} sample sees it (nearest sample), unlike {@link #ground}, which interpolates. */
        default int floor(int x, int z) { return ground(x, z); }
        /**
         * Falls of the Streams plan whose lip lies in the block box (cascade rule, tradewind-lib {@code Falls}); empty when Streams is absent or its plates
         * are not built. A waterfall village exists only where this is non-empty: nothing is dug to fake a fall.
         */
        default java.util.List<io.github.connerkward.tradewindlib.streams.Falls.Fall> plannedFalls(int minX, int minZ, int maxX, int maxZ) { return java.util.List.of(); }
        /** Water surface y of a PLANNED Streams channel at the column, MIN_VALUE where none (S4: the village keeps its pieces off the protected reach). */
        default int channelY(int x, int z) { return Integer.MIN_VALUE; }
    }

    /** kind 0: set one block; 1: fill the column down from y to ground with the palette entry ("a|b|c" = hash pick); 2: timber post (footing + logs). */
    record Op(String state, int kind) {}

    record Rec(String kind, int x0, int y0, int z0, int x1, int y1, int z1, int doorX, int doorY, int doorZ) {}

    static final String AIR = "minecraft:air";
    static final int CUT = 3, FILL = 4, MAXB = 8;
    double bridgeCost = 3.0;

    final Terrain T;
    final Random rng;
    final int cx, cz, R;
    final Map<Long, Op> ops = new LinkedHashMap<>();
    final Set<Long> blocked = new HashSet<>();
    final Map<Long, Integer> streets = new HashMap<>();
    final Set<Long> deck = new HashSet<>();          // timber walkway cells (x, z key)
    final List<Rec> pieces = new ArrayList<>();
    final List<String> notes = new ArrayList<>();
    final List<int[]> houseFronts = new ArrayList<>();
    int[] centre;
    int dropped;
    // style
    final String infill, roofMat, wood;
    final String LOG, LOG2 = "dark_oak_log", STRIPPED, PLANK, FENCE, LATTICE = "dark_oak_fence", DOOR;
    final String[] stone, dress, pave, step;

    /** climate classes by biome: the wood species, infill and roof follow it (prototype: spruce / dark oak everywhere, paving by stone biome) */
    enum Climate { COLD, TEMPERATE, WARM, JUNGLE }

    private static final java.util.regex.Pattern STONE_B = java.util.regex.Pattern.compile("stony|peaks|slopes|windswept|gravelly|badlands|ice_spikes|stony_shore|snowy_plains|frozen|deep_dark|dripstone");
    private static final java.util.regex.Pattern COLD_B = java.util.regex.Pattern.compile("snowy|frozen|taiga|grove|jagged|ice|old_growth");
    private static final java.util.regex.Pattern WARM_B = java.util.regex.Pattern.compile("savanna|desert|badlands|mesa");
    private static final java.util.regex.Pattern JUNGLE_B = java.util.regex.Pattern.compile("jungle|bamboo|swamp|mangrove");

    /** biomes sampled every 6 blocks over the village area (the prototype's stone_biome counted surface blocks the same way): {stone share, climate} */
    static Object[] climateOf(Terrain T, int cx, int cz, int R) {
        return climateOf(T, cx, cz, R, io.github.connerkward.tradewindlib.VillageBiomeConfig.enabled());
    }

    /** darkerRule: MM-D587 two-biome rule on (config tradewind_lib-village-biome, off by default since MM-D609). */
    static Object[] climateOf(Terrain T, int cx, int cz, int R, boolean darkerRule) {
        int n = 0, st = 0; int[] c = new int[4];
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        for (int z = cz - R; z <= cz + R; z += 6) for (int x = cx - R; x <= cx + R; x += 6) {
            String b = T.biome(x, z);
            if (b.isEmpty()) continue;
            n++;
            counts.merge(b, 1, Integer::sum);
            if (STONE_B.matcher(b).find()) st++;
            c[climateClass(b).ordinal()]++;
        }
        if (n == 0) return new Object[]{false, Climate.COLD};
        int best = 0; for (int i = 1; i < 4; i++) if (c[i] > c[best]) best = i;
        // MM-D587 (Q293 A): a town that spans two biomes is built in the darker one, not the commoner one
        String start = T.biome(cx, cz);
        if (!start.isEmpty() && counts.size() > 1 && !Double.isNaN(T.darkness(start))) {
            String d = io.github.connerkward.tradewindlib.VillageBiomes.choose(counts, start, T::darkness, id -> true,
                    io.github.connerkward.tradewindlib.VillageBiomeConfig.params());
            if (!d.equals(start) && darkerRule) best = climateClass(d).ordinal();
        }
        return new Object[]{st > 0.45 * n, Climate.values()[best]};
    }

    /** the lib palette that stands for each climate (taiga spruce, plains oak, savanna acacia, ctov_jungle jungle) */
    static String styleOf(Climate c) {
        return switch (c) { case COLD -> "taiga"; case TEMPERATE -> "plains"; case WARM -> "savanna"; case JUNGLE -> "ctov_jungle"; };
    }

    /** the climate's wood family from Tradewind Lib's palette table (MM-341); the old literals stay as the fallback when the lib has no such role */
    static String woodOf(Climate c) {
        String fallback = switch (c) { case COLD -> "spruce"; case TEMPERATE -> "oak"; case WARM -> "acacia"; case JUNGLE -> "jungle"; };
        return io.github.connerkward.tradewindlib.Palettes.roles(styleOf(c)).getOrDefault("wood", fallback);
    }

    private static String role(Climate c, String role, String fallback) {
        return io.github.connerkward.tradewindlib.Palettes.roles(styleOf(c)).getOrDefault(role, fallback);
    }

    /** wall stones by Tradewind Lib's palette (MM-341): plain stone twice, aged, dressed brick (the lib has no such role), and the style's second stone */
    static String[] stoneOf(Climate c) {
        String s = role(c, "stone", "cobblestone");
        String alt = role(c, "stone_alt", "andesite");
        if (alt.contains("terracotta")) alt = "andesite"; // savanna's second "stone": loose yellow cubes in a rubble foundation
        return new String[]{s, s, role(c, "stone_aged", "mossy_cobblestone"), "stone_bricks", alt};
    }

    /** steps to match {@link #stoneOf} */
    static String[] stepOf(Climate c) {
        String s = role(c, "stone_stairs", "cobblestone_stairs");
        return new String[]{s, s, role(c, "stone_aged", "mossy_cobblestone") + "_stairs", "stone_brick_stairs"};
    }

    private static Climate climateClass(String b) {
        if (WARM_B.matcher(b).find()) return Climate.WARM;
        if (JUNGLE_B.matcher(b).find()) return Climate.JUNGLE;
        if (COLD_B.matcher(b).find()) return Climate.COLD;
        return Climate.TEMPERATE;
    }

    RuggedPlan(Terrain t, long seed, int cx, int cz, int radius, boolean stoneBiome) { this(t, seed, cx, cz, radius, stoneBiome, Climate.COLD); }

    RuggedPlan(Terrain t, long seed, int cx, int cz, int radius, boolean stoneBiome, Climate climate) {
        this.T = t; this.rng = new Random(seed); this.cx = cx; this.cz = cz; this.R = radius;
        String w = woodOf(climate);
        wood = w;
        LOG = w + "_log"; STRIPPED = "stripped_" + w + "_log"; PLANK = w + "_planks"; FENCE = w + "_fence"; DOOR = w + "_door";
        String[] inf = switch (climate) {
            case COLD -> new String[]{"spruce_planks", "packed_mud", "oak_planks"};
            case TEMPERATE -> new String[]{"oak_planks", "packed_mud", "spruce_planks"};
            case WARM -> new String[]{"acacia_planks", "packed_mud", "terracotta"};
            case JUNGLE -> new String[]{"jungle_planks", "packed_mud", "oak_planks"};
        };
        infill = inf[rng.nextInt(3)];
        roofMat = rng.nextBoolean() ? "dark_oak" : (climate == Climate.TEMPERATE ? "spruce" : w);
        stone = stoneOf(climate);
        dress = new String[]{"stone_bricks", "stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks"};
        pave = stoneBiome ? new String[]{"cobblestone", "gravel", "andesite", "stone_bricks", "cobblestone"}
                : new String[]{"dirt_path", "dirt_path", "dirt_path", "dirt_path", "dirt_path", "gravel", "coarse_dirt", "cobblestone"};
        step = stepOf(climate);
    }

    /** Finder + planner for one variant around (cx, cz); null when there is no site or the planner refuses it. */
    static RuggedPlan plan(Terrain T, String variant, int cx, int cz, long seed) { return plan(T, variant, cx, cz, seed, new ArrayList<>()); }

    /** {@code why} receives the finder's / planner's reasons when the result is null */
    static RuggedPlan plan(Terrain T, String variant, int cx, int cz, long seed, List<String> why) {
        String base = variant.equals("gorge_illager_razed") ? "gorge" : variant;
        if (base.startsWith("mine")) return mine(T, cx, cz, seed, variant.equals("mine_abandoned"), why);
        List<RuggedSites.Site> sites = switch (base) {
            case "gorge" -> RuggedSites.gorges(T, cx, cz, 40);
            case "waterfall" -> RuggedSites.waterfalls(T, cx, cz, RuggedSites.FALL_WINDOW, why);
            case "cliff" -> RuggedSites.cliffs(T, cx, cz, 48);
            default -> RuggedSites.terraces(T, cx, cz, 48);
        };
        if (sites.isEmpty()) { why.add("finder: no candidate"); return null; }
        for (RuggedSites.Site s : sites) {
            int rad = base.equals("gorge") ? 80 : 72;
            Object[] cl = climateOf(T, s.x(), s.z(), rad);
            RuggedPlan p = new RuggedPlan(T, seed, s.x(), s.z(), rad, (Boolean) cl[0], (Climate) cl[1]);
            boolean ok = switch (base) {
                case "gorge" -> p.gorge(s.x(), s.z()) && (!variant.equals("gorge_illager_razed") || p.illagerRazed());
                case "waterfall" -> p.waterfall(s.fall());
                case "cliff" -> p.cliff(s.x(), s.z());
                default -> p.terraces(s.x(), s.z());
            };
            if (ok && p.pieces.size() >= 3) return p;
            why.add("planner refused " + s.x() + "," + s.z() + " (ok " + ok + ", " + p.pieces.size() + " pieces): " + p.notes);
        }
        return null;
    }

    /** the town the last {@link #mine} call built (readback marks for the test commands); null for other variants */
    MineTown mine;

    /** a played-out mining town: every piece cut from the plan carries the flag (RuggedPiece.abandoned) */
    boolean abandonedTown() { return mine != null && mine.abandoned; }

    /** mining town (MineTown): each site, each side of the downhill line for the town, until one plans */
    static RuggedPlan mine(Terrain T, int cx, int cz, long seed, boolean abandoned, List<String> why) {
        List<RuggedSites.Site> sites = RuggedSites.mines(T, cx, cz, 48);
        if (sites.isEmpty()) { why.add("finder: no summit with " + RuggedSites.mineMinRelief + "+ of fall in 60 blocks"); return null; }
        for (RuggedSites.Site s : sites) {
            int dx = s.fall().upx(), dz = s.fall().upz();
            int px = s.x() + dx * 50, pz = s.z() + dz * 50;
            Object[] cl = climateOf(T, px, pz, 90);   // same centre for both sides: one 961-column biome scan per site, not two
            for (int side : new int[]{1, -1}) {
                RuggedPlan p = new RuggedPlan(T, seed, px, pz, 100, (Boolean) cl[0], (Climate) cl[1]);
                p.refCx = Math.floorDiv(cx, 16); p.refCz = Math.floorDiv(cz, 16);
                MineTown m = new MineTown(p, s.x(), s.z(), dx, dz, side, abandoned);
                if (m.build() && p.pieces.size() >= 3) {
                    // pieces are only placed within 8 chunks of the start chunk: refuse a layout whose pond, yard or flume pokes out (round 4: 72,18 once the Streams plan was ready)
                    int xLo = (p.refCx - 8) * 16, xHi = (p.refCx + 9) * 16 - 1, zLo = (p.refCz - 8) * 16, zHi = (p.refCz + 9) * 16 - 1;
                    long past = p.ops.keySet().stream().filter(k -> { int x = net.minecraft.core.BlockPos.getX(k), z = net.minecraft.core.BlockPos.getZ(k); return x < xLo || x > xHi || z < zLo || z > zHi; }).count();
                    if (past == 0) { p.mine = m; return p; }
                    p.notes.add("mine: " + past + " ops past the reference range");
                }
                why.add("mine refused summit " + s.x() + "," + s.z() + " down " + dx + "," + dz + " side " + side + ": " + p.notes);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ basics
    String B(String name, String... kv) {
        if (name.startsWith("spruce_")) name = wood + name.substring(6);
        else if (name.startsWith("stripped_spruce_")) name = "stripped_" + wood + name.substring(15);
        StringBuilder sb = new StringBuilder(name.contains(":") ? name : "minecraft:" + name);
        if (kv.length > 0) {
            sb.append('[');
            for (int i = 0; i < kv.length; i += 2) { if (i > 0) sb.append(','); sb.append(kv[i]).append('=').append(kv[i + 1]); }
            sb.append(']');
        }
        return sb.toString();
    }

    static String facing(int dx, int dz) {
        if (Math.abs(dx) >= Math.abs(dz)) return dx > 0 ? "east" : "west";
        return dz > 0 ? "south" : "north";
    }

    static String opp(String f) {
        return switch (f) { case "east" -> "west"; case "west" -> "east"; case "north" -> "south"; default -> "north"; };
    }

    static long xz(int x, int z) { return ((long) x << 32) ^ (z & 0xffffffffL); }
    static long key(int x, int y, int z) { return net.minecraft.core.BlockPos.asLong(x, y, z); }

    String pick(String[] l) { return l[rng.nextInt(l.length)]; }
    String pickB(String[] l) { return B(pick(l)); }
    String joined(String[] l) { StringBuilder sb = new StringBuilder(); for (String s : l) { if (sb.length() > 0) sb.append('|'); sb.append(B(s)); } return sb.toString(); }

    int gl(int x, int z) { return T.ground(x, z); }
    /** water the planner itself makes (spring-fed creek, pool): (x, z) -> water top y */
    final Map<Long, Integer> stream = new HashMap<>();
    boolean wet(int x, int z) { return T.wet(x, z) || stream.containsKey(xz(x, z)); }
    int wtop(int x, int z) { Integer w = stream.get(xz(x, z)); return w != null ? w : T.wtop(x, z); }
    boolean inside(int x, int z, int m) {
        if (Math.abs(x - cx) > R - m || Math.abs(z - cz) > R - m) return false;
        if (refCx == Integer.MIN_VALUE) return true;
        // a structure's pieces are only placed in chunks within 8 of its start chunk (the reference range): nothing may be planned past it
        int mm = Math.max(m, 0);
        return x - mm >= (refCx - 8) * 16 && x + mm <= (refCx + 9) * 16 - 1 && z - mm >= (refCz - 8) * 16 && z + mm <= (refCz + 9) * 16 - 1;
    }
    /** start chunk of the structure this plan belongs to (mining towns: their plan centre lies away from it), MIN_VALUE = no bound */
    int refCx = Integer.MIN_VALUE, refCz = Integer.MIN_VALUE;
    boolean inside(int x, int z) { return inside(x, z, 2); }

    int slope3(int x, int z) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int a = -2; a <= 2; a += 2) for (int b = -2; b <= 2; b += 2) { int h = gl(x + a, z + b); lo = Math.min(lo, h); hi = Math.max(hi, h); }
        return hi - lo;
    }

    void put(int x, int y, int z, String s) { ops.put(key(x, y, z), new Op(s, 0)); }
    String at(int x, int y, int z) { Op o = ops.get(key(x, y, z)); return o == null ? null : o.state; }
    void clear(int x, int z, int y0, int y1) { for (int y = y0; y <= y1; y++) put(x, y, z, AIR); }
    void block(int x, int z) { blocked.add(xz(x, z)); }
    void block(int x, int z, int m) { for (int a = -m; a <= m; a++) for (int b = -m; b <= m; b++) blocked.add(xz(x + a, z + b)); }
    boolean isBlocked(int x, int z) { return !inside(x, z, 0) || blocked.contains(xz(x, z)); }

    // ------------------------------------------------------------------ street ends (roads dock here)
    /** the village's road gate {x, z, outX, outZ, floorY}: the street cell farthest out along the given direction; null until set */
    int[] gate;
    /** the last cell of a mining town's tailrace {x, y, z}: placement digs on from here to the real water (RaceDig); null = no race */
    int[] tail;

    /** the gate is the street cell that reaches farthest in (outX, outZ); roads dock at it (caravan-roads reads it through {@link TownRoads}) */
    void setGate(int outX, int outZ) {
        long best = Long.MIN_VALUE; int[] g = null;
        for (var e : streets.entrySet()) {
            int x = (int) (e.getKey() >> 32), z = (int) (long) e.getKey();
            long proj = (long) (x - cx) * outX + (long) (z - cz) * outZ;
            if (proj > best) { best = proj; g = new int[]{x, z, outX, outZ, e.getValue()}; }
        }
        gate = g;
    }

    // ------------------------------------------------------------------ S4 protected reach
    /** Streams yields its carve to every piece box +/- this many blocks (RiverCarverFeature STRUCTURE-SHIELD), so the village keeps this far off the channel. */
    static final int SHIELD = 3;
    /** the protected reach extends this far above the lip and below the pool */
    static final int REACH_Y = 12;
    /** planned channel columns of the protected reach of the current fall (undilated) */
    final Set<Long> channel = new HashSet<>();
    /** the channel dilated by SHIELD + 1: nothing is built here (also in {@link #blocked}) */
    final Set<Long> reach = new HashSet<>();
    boolean inReach(int x, int z) { return reach.contains(xz(x, z)); }

    /** reads the planned channel from lip + REACH_Y down to pool - REACH_Y within 56 blocks of the fall and forbids building within SHIELD + 1 of it */
    void protectReach(Fall F) {
        channel.clear(); reach.clear();
        for (int dz = -56; dz <= 56; dz++) for (int dx = -56; dx <= 56; dx++) {
            int x = F.x + dx, z = F.z + dz, y = T.channelY(x, z);
            if (y != Integer.MIN_VALUE && y >= F.bottom - REACH_Y && y <= F.top + REACH_Y) channel.add(xz(x, z));
        }
        int m = SHIELD + 1;
        for (long c : channel) {
            int x = (int) (c >> 32), z = (int) c;
            for (int a = -m; a <= m; a++) for (int b = -m; b <= m; b++) reach.add(xz(x + a, z + b));
        }
        blocked.addAll(reach);
    }

    /** ops grouped into the pieces that will carry them: per chunk, 4-block cells that touch (8 neighbours) are one cluster, so a piece box hugs what is built and does not span the gap between two banks */
    static List<List<Long>> clusters(Collection<Long> opKeys) {
        Map<Long, List<Long>> byCell = new HashMap<>();
        for (long k : opKeys) {
            int x = net.minecraft.core.BlockPos.getX(k), z = net.minecraft.core.BlockPos.getZ(k);
            byCell.computeIfAbsent(xz(Math.floorDiv(x, 4), Math.floorDiv(z, 4)), q -> new ArrayList<>()).add(k);
        }
        Map<Long, Integer> label = new HashMap<>();
        List<List<Long>> out = new ArrayList<>();
        for (long c0 : byCell.keySet()) {
            if (label.containsKey(c0)) continue;
            List<Long> members = new ArrayList<>();
            ArrayDeque<Long> q = new ArrayDeque<>(); q.add(c0); label.put(c0, out.size());
            while (!q.isEmpty()) {
                long c = q.poll();
                members.addAll(byCell.get(c));
                int cx0 = (int) (c >> 32), cz0 = (int) c;
                for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) {
                    long n = xz(cx0 + a, cz0 + b);
                    if (byCell.containsKey(n) && !label.containsKey(n)) {
                        // a cluster stays inside one chunk: its box is a piece box
                        if (Math.floorDiv(cx0 + a, 4) != Math.floorDiv(cx0, 4) || Math.floorDiv(cz0 + b, 4) != Math.floorDiv(cz0, 4)) continue;
                        label.put(n, out.size()); q.add(n);
                    }
                }
            }
            out.add(members);
        }
        return out;
    }

    /** the xz boxes {x0, z0, x1, z1} of the pieces this plan would make */
    List<int[]> pieceBoxes() {
        List<int[]> out = new ArrayList<>();
        for (List<Long> cl : clusters(ops.keySet())) {
            int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
            for (long k : cl) {
                int x = net.minecraft.core.BlockPos.getX(k), z = net.minecraft.core.BlockPos.getZ(k);
                x0 = Math.min(x0, x); x1 = Math.max(x1, x); z0 = Math.min(z0, z); z1 = Math.max(z1, z);
            }
            out.add(new int[]{x0, z0, x1, z1});
        }
        return out;
    }

    /** S4: no piece box widened by SHIELD may contain a column of the protected channel; returns the first offending column or null */
    int[] shieldViolation() {
        for (int[] b : pieceBoxes())
            for (int x = b[0] - SHIELD; x <= b[2] + SHIELD; x++) for (int z = b[1] - SHIELD; z <= b[3] + SHIELD; z++)
                if (channel.contains(xz(x, z))) return new int[]{x, z, b[0], b[1], b[2], b[3]};
        return null;
    }

    /** masonry from the natural ground up to ytop (a column op: resolves the real ground when placed) */
    void found(int x, int z, int ytop, String[] mats) {
        if (gl(x, z) >= ytop) return;
        ops.put(key(x, ytop, z), new Op(joined(mats == null ? stone : mats), 1));
    }

    /**
     * Foundation of a prop (tent, rubble, palisade): always a column op, never skipped on the planner's ground estimate {@link #gl}. The column fills down to the
     * real surface when the chunk is placed (nothing when the block already rests on it), so a prop never hangs over ground that is lower than estimated.
     */
    void propFoot(int x, int z, int ytop) { ops.put(key(x, ytop, z), new Op(joined(stone), 1)); }

    void post(int x, int z, int ytop, String log) {
        ops.put(key(x, ytop, z), new Op(B(log == null ? LOG : log, "axis", "y") + "#" + joined(dress), 2));
    }

    // ------------------------------------------------------------------ router
    /** a routed cell: x, z, h, mode (0 land, 1 bridge, 2 goal) */
    record Cell(int x, int z, int h, int mode) {}

    private int mode(int x, int z, int h, int cut, int fill, int maxb) {
        if (!inside(x, z) || isBlocked(x, z)) return -1;
        int g = gl(x, z);
        if (wet(x, z)) return h >= wtop(x, z) + 2 && h - g <= maxb ? 1 : -1;
        if (h < g - cut) return -1;
        if (h <= g + fill) return 0;
        return h - g <= maxb ? 1 : -1;
    }

    List<Cell> route(int sx, int sz, int sh, Integer cutO, Integer fillO, Double bridgeO, int limit, Map<Long, Integer> goal) {
        int cut = cutO == null ? CUT : cutO, fill = fillO == null ? FILL : fillO;
        double br = bridgeO == null ? bridgeCost : bridgeO;
        Map<Long, Integer> targets = goal != null ? goal : streets;
        if (targets.isEmpty()) return null;
        // heuristic: distance to the nearest of at most ~160 targets (sampled)
        List<long[]> tl = new ArrayList<>();
        int stride = Math.max(1, targets.size() / 160), n0 = 0;
        for (Long k : targets.keySet()) if (n0++ % stride == 0) tl.add(new long[]{(int) (k >> 32), (int) (long) k});
        Map<Long, Double> hc = new HashMap<>();
        java.util.function.BiFunction<Integer, Integer, Double> H = (x, z) -> hc.computeIfAbsent(xz(x, z), k -> {
            double b = 1e9; for (long[] t : tl) b = Math.min(b, Math.abs(t[0] - x) + Math.abs(t[1] - z)); return b;
        });
        int g0 = gl(sx, sz);
        int startMode = wet(sx, sz) || sh > g0 + fill ? 1 : 0;
        if (sh < g0 - cut - 1) return null;
        record St(double f, double c, int x, int z, int h, int pdx, int pdz) {}
        PriorityQueue<St> open = new PriorityQueue<>(Comparator.comparingDouble(s -> s.f));
        Map<String, Double> best = new HashMap<>();
        Map<String, int[]> prev = new HashMap<>();
        open.add(new St(H.apply(sx, sz), 0, sx, sz, sh, -9, -9));
        best.put(sx + "," + sz + "," + sh, 0.0);
        int n = 0;
        int[][] D = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!open.isEmpty() && n < limit) {
            St s = open.poll(); n++;
            if (s.c > best.getOrDefault(s.x + "," + s.z + "," + s.h, 1e18) + 1e-9) continue;
            for (int[] d : D) {
                int nx = s.x + d[0], nz = s.z + d[1];
                Integer th = targets.get(xz(nx, nz));
                if (th != null) {
                    if (Math.abs(th - s.h) <= 1) {
                        List<Cell> path = new ArrayList<>();
                        path.add(new Cell(nx, nz, th, 2));
                        int[] k = {s.x, s.z, s.h};
                        while (true) {
                            int m = (k[0] == sx && k[1] == sz && k[2] == sh) ? startMode : mode(k[0], k[1], k[2], cut, fill, MAXB);
                            path.add(new Cell(k[0], k[1], k[2], m < 0 ? 0 : m));
                            if (k[0] == sx && k[1] == sz && k[2] == sh) break;
                            k = prev.get(k[0] + "," + k[1] + "," + k[2]);
                        }
                        Collections.reverse(path);
                        return path;
                    }
                    continue;
                }
                for (int dh : new int[]{0, -1, 1}) {
                    int nh = s.h + dh;
                    int m = mode(nx, nz, nh, cut, fill, MAXB);
                    if (m < 0) continue;
                    Integer exs = streets.get(xz(nx, nz));
                    if (exs != null && Math.abs(exs - nh) > 1) continue;   // lay() would skip this cell and leave a gap
                    boolean cliff = false;
                    for (int[] e : D) { Integer o = streets.get(xz(nx + e[0], nz + e[1])); if (o != null && Math.abs(o - nh) > 1) { cliff = true; break; } }
                    if (cliff) continue;
                    int g = gl(nx, nz);
                    double cost = 1.0 + (dh != 0 ? 1.3 : 0) + 0.45 * Math.max(0, g - nh) + (m == 0 ? 0.3 * Math.max(0, nh - g) : br)
                            + ((d[0] != s.pdx || d[1] != s.pdz) && s.pdx != -9 ? 0.4 : 0);
                    double nc = s.c + cost;
                    String k = nx + "," + nz + "," + nh;
                    if (nc < best.getOrDefault(k, 1e18)) {
                        best.put(k, nc); prev.put(k, new int[]{s.x, s.z, s.h});
                        open.add(new St(nc + H.apply(nx, nz), nc, nx, nz, nh, d[0], d[1]));
                    }
                }
            }
        }
        return null;
    }

    List<Cell> route(int sx, int sz, int sh, int limit) { return route(sx, sz, sh, null, null, null, limit, null); }

    // ------------------------------------------------------------------ streets
    List<int[]> lay(List<Cell> path, int width, String style) {
        List<int[]> cells = new ArrayList<>();
        List<Cell> pts = new ArrayList<>();
        for (Cell c : path) if (c.mode != 2) pts.add(c);
        for (int i = 0; i < pts.size(); i++) {
            Cell c = pts.get(i);
            Integer ex = streets.get(xz(c.x, c.z));
            if (ex != null && Math.abs(ex - c.h) > 1) continue;   // a side cell of the previous path cell one step off is re-laid at the path height
            int dx, dz;
            if (i > 0) { dx = c.x - pts.get(i - 1).x; dz = c.z - pts.get(i - 1).z; }
            else if (i + 1 < pts.size()) { dx = pts.get(i + 1).x - c.x; dz = pts.get(i + 1).z - c.z; }
            else { dx = 1; dz = 0; }
            int[] climb = null;
            Cell last = path.get(path.size() - 1);
            if (i > 0 && pts.get(i - 1).h == c.h - 1) climb = new int[]{c.x - pts.get(i - 1).x, c.z - pts.get(i - 1).z};
            else if (i + 1 < pts.size() && pts.get(i + 1).h == c.h - 1) climb = new int[]{c.x - pts.get(i + 1).x, c.z - pts.get(i + 1).z};
            else if (i + 1 == pts.size() && last.mode == 2 && last.h == c.h - 1) climb = new int[]{c.x - last.x, c.z - last.z};
            List<int[]> sides = new ArrayList<>();
            sides.add(new int[]{0, 0});
            if (width >= 3) { sides.add(new int[]{-dz, dx}); sides.add(new int[]{dz, -dx}); }
            for (int[] o : sides) {
                int x = c.x + o[0], z = c.z + o[1];
                if (o[0] != 0 || o[1] != 0) {
                    if (streets.containsKey(xz(x, z)) || isBlocked(x, z) || !inside(x, z)) continue;
                    int g2 = gl(x, z);
                    if (c.mode == 0 && wet(x, z)) continue;
                    if (c.mode == 0 && !(g2 - CUT <= c.h && c.h <= g2 + FILL)) continue;
                    if (neighbourCliff(x, z, c.h)) continue;
                }
                cell(x, z, c.h, c.mode == 1, style, climb);
                streets.put(xz(x, z), c.h); cells.add(new int[]{x, c.h, z});
            }
            if (c.mode == 1 && i % 3 == 0) {
                int w2 = width < 3 ? 1 : 2;
                for (int[] o : new int[][]{{-dz * w2, dx * w2}, {dz * w2, -dx * w2}}) {
                    int px = c.x + o[0], pz = c.z + o[1];
                    if (isBlocked(px, pz) || streets.containsKey(xz(px, pz)) || !inside(px, pz, 1)) continue;
                    post(px, pz, c.h - 1, LOG);
                }
            }
        }
        if (!pts.isEmpty() && last(path).mode == 2 && last(path).h == pts.get(pts.size() - 1).h + 1) {
            Cell g = last(path), l = pts.get(pts.size() - 1);
            String cur = at(g.x, g.h, g.z);
            if (cur == null || !cur.contains("_stairs")) {
                boolean wood = cur != null && cur.contains("planks");
                put(g.x, g.h, g.z, B(wood ? "spruce_stairs" : pick(step), "facing", facing(g.x - l.x, g.z - l.z), "half", "bottom"));
            }
        }
        edges(cells, style);
        return cells;
    }

    private static Cell last(List<Cell> p) { return p.get(p.size() - 1); }

    private boolean neighbourCliff(int x, int z, int h) {
        for (int[] e : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            Integer o = streets.get(xz(x + e[0], z + e[1]));
            if (o != null && Math.abs(o - h) > 1) return true;
        }
        return false;
    }

    void cell(int x, int z, int h, boolean bridge, String style, int[] climb) {
        int g = gl(x, z);
        clear(x, z, h + 1, g > h ? Math.max(h + 3, g + 1) : h + 3);
        if (bridge) {
            put(x, h, z, climb != null ? B("spruce_stairs", "facing", facing(climb[0], climb[1]), "half", "bottom") : B(PLANK));
            put(x, h - 1, z, B(STRIPPED, "axis", "x"));
            deck.add(xz(x, z));
        } else {
            boolean cause = style.equals("causeway");
            if (h > g) found(x, z, h - 1, cause ? null : null);
            String n;
            if (cause) n = B(pick(new String[]{"stone_bricks", "stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks"}));
            else if (style.equals("plaza")) n = B(pick(new String[]{"stone_bricks", "cobblestone", "andesite", "stone_bricks", "mossy_cobblestone"}));
            else n = pickB(pave);
            if (climb != null) n = B(cause ? "stone_brick_stairs" : pick(step), "facing", facing(climb[0], climb[1]), "half", "bottom");
            put(x, h, z, n);
            if (h > g) put(x, h - 1, z, pickB(cause ? dress : stone));
        }
    }

    void edges(List<int[]> cells, String style) {
        for (int[] c : cells) {
            int x = c[0], h = c[1], z = c[2];
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = x + d[0], nz = z + d[1];
                if (streets.containsKey(xz(nx, nz)) || isBlocked(nx, nz) || !inside(nx, nz, 1)) continue;
                int g = gl(nx, nz);
                if (deck.contains(xz(x, z))) {
                    if (g < h) { put(nx, h, nz, B(PLANK)); put(nx, h + 1, nz, B(FENCE)); block(nx, nz); }
                } else if (g <= h - 2 || wet(nx, nz) || style.equals("causeway") && g <= h) {
                    found(nx, nz, h, dress);
                    put(nx, h + 1, nz, B(style.equals("causeway") ? "stone_brick_wall" : "cobblestone_wall"));
                    block(nx, nz);
                }
            }
        }
    }

    int plaza(int px, int pz, int r, boolean well) {
        int[] hs = new int[(2 * r + 1) * (2 * r + 1)]; int i = 0;
        for (int a = -r; a <= r; a++) for (int b = -r; b <= r; b++) hs[i++] = gl(px + a, pz + b);
        Arrays.sort(hs);
        int h = hs[hs.length / 2];
        List<int[]> cells = new ArrayList<>();
        for (int a = -r; a <= r; a++) for (int b = -r; b <= r; b++) {
            if (Math.abs(a) == r && Math.abs(b) == r) continue;
            int x = px + a, z = pz + b;
            if (isBlocked(x, z) || (well && Math.abs(a) <= 1 && Math.abs(b) <= 1)) continue;
            cell(x, z, h, false, "plaza", null);
            streets.put(xz(x, z), h); cells.add(new int[]{x, h, z});
        }
        if (well) { well(px, pz, h); for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) block(px + a, pz + b); }
        edges(cells, "plaza");
        centre = new int[]{px + 2, h + 1, pz};
        return h;
    }

    // ------------------------------------------------------------------ houses (kit.house)
    int[] house(int x0, int z0, int w, int d, int fy, String doorSide, int storeys, boolean stilts, String kind) {
        int x1 = x0 + w - 1, z1 = z0 + d - 1, H = 3, ytop = fy + H * storeys;
        for (int x = x0 - 1; x <= x1 + 1; x++) for (int z = z0 - 1; z <= z1 + 1; z++) {
            boolean in = x0 <= x && x <= x1 && z0 <= z && z <= z1;
            clear(x, z, fy + 1, in ? Math.max(ytop + 8, gl(x, z) + 2) : fy + 6);
        }
        int low = Integer.MAX_VALUE;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) low = Math.min(low, gl(x, z));
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            boolean edge = x == x0 || x == x1 || z == z0 || z == z1;
            if (!stilts) found(x, z, fy - 1, stone);
            else if (edge && ((x - x0) % 3 == 0 || x == x1) && ((z - z0) % 3 == 0 || z == z1)) post(x, z, fy - 1, LOG2);
            put(x, fy, z, edge && !stilts ? pickB(dress) : B(PLANK));
        }
        if (stilts) {
            for (int x = x0; x <= x1; x++) for (int z : new int[]{z0, z1}) put(x, fy - 1, z, B(STRIPPED, "axis", "x"));
            for (int z = z0; z <= z1; z++) for (int x : new int[]{x0, x1}) put(x, fy - 1, z, B(STRIPPED, "axis", "z"));
            int[][] br = {{x0, z0, 1, 0}, {x1, z0, -1, 0}, {x0, z1, 1, 0}, {x1, z1, -1, 0}, {x0, z0, 0, 1}, {x0, z1, 0, -1}, {x1, z0, 0, 1}, {x1, z1, 0, -1}};
            for (int[] b : br) for (int k = 1; k <= 2; k++)
                if (gl(b[0] + b[2] * k, b[1] + b[3] * k) < fy - 1 - k) put(b[0] + b[2] * k, fy - 1 - k, b[1] + b[3] * k, B(FENCE));
        }
        for (int s = 0; s < storeys; s++) {
            int yb = fy + 1 + H * s;
            boolean masonry = (s == 0 && storeys > 1) || (s == 0 && rng.nextDouble() < 0.35);
            for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
                if (!(x == x0 || x == x1 || z == z0 || z == z1)) continue;
                boolean corner = (x == x0 || x == x1) && (z == z0 || z == z1);
                int along = (z == z0 || z == z1) ? x - x0 : z - z0;
                boolean postk = corner || along % 3 == 0 || ((z == z0 || z == z1) && x == x1) || ((x == x0 || x == x1) && z == z1);
                for (int y = yb; y < yb + H; y++) {
                    String n;
                    if (postk) n = B(LOG, "axis", "y");
                    else if (y == yb + H - 1) n = B(STRIPPED, "axis", (z == z0 || z == z1) ? "x" : "z");
                    else if (masonry) n = pickB(stone);
                    else n = B(infill);
                    put(x, y, z, n);
                }
                if (!postk && along % 3 == 2) put(x, yb + 1, z, B(LATTICE));
            }
            if (s > 0) for (int x = x0 + 1; x < x1; x++) for (int z = z0 + 1; z < z1; z++) put(x, yb - 1, z, B(PLANK));
        }
        int dx, dz, ox, oz;
        if (doorSide.equals("north") || doorSide.equals("south")) { dx = x0 + w / 2; dz = doorSide.equals("north") ? z0 : z1; ox = 0; oz = doorSide.equals("north") ? -1 : 1; }
        else { dz = z0 + d / 2; dx = doorSide.equals("west") ? x0 : x1; ox = doorSide.equals("west") ? -1 : 1; oz = 0; }
        put(dx, fy + 1, dz, B(DOOR, "facing", opp(doorSide), "half", "lower"));
        put(dx, fy + 2, dz, B(DOOR, "facing", opp(doorSide), "half", "upper"));
        put(dx, fy + 3, dz, B(STRIPPED, "axis", oz != 0 ? "x" : "z"));
        put(dx + (oz != 0 ? 1 : 0) + ox, fy + 3, dz + (ox != 0 ? 1 : 0) + oz, B("lantern"));
        roof(x0, z0, x1, z1, ytop + 1, w >= d);
        if (rng.nextDouble() < 0.7) {
            int ccx = w >= d ? x0 + 1 : x0 + w / 2, ccz = w >= d ? z0 + d / 2 : z0 + 1;
            int ridge = ytop + 1 + (Math.min(w, d) + 1) / 2 + 1;
            for (int y = fy + 1; y < ridge + 2; y++) put(ccx, y, ccz, B("cobblestone"));
            put(ccx, ridge + 2, ccz, B("cobblestone_wall"));
        }
        for (int x = x0 - 1; x <= x1 + 1; x++) for (int z = z0 - 1; z <= z1 + 1; z++) block(x, z);
        pieces.add(new Rec(kind, x0, low + 1, z0, x1, ytop + 1 + (Math.min(w, d) + 3) / 2, z1, dx, fy + 1, dz));
        return new int[]{dx + ox, dz + oz, fy};
    }

    void roof(int x0, int z0, int x1, int z1, int y0, boolean alongX) {
        String m = roofMat;
        int a0, a1, b0, b1;
        if (alongX) { a0 = x0 - 1; a1 = x1 + 1; b0 = z0 - 1; b1 = z1 + 1; } else { a0 = z0 - 1; a1 = z1 + 1; b0 = x0 - 1; b1 = x1 + 1; }
        int span = b1 - b0 + 1, half = span / 2;
        for (int k = 0; k < half; k++) {
            int y = y0 + k;
            for (int a = a0; a <= a1; a++) {
                int[] bs = {b0 + k, b1 - k};
                String[] fs = alongX ? new String[]{"south", "north"} : new String[]{"east", "west"};
                for (int i = 0; i < 2; i++) {
                    int x = alongX ? a : bs[i], z = alongX ? bs[i] : a;
                    put(x, y, z, B(m + "_stairs", "facing", fs[i], "half", "bottom"));
                }
            }
            for (int b = b0 + k + 1; b < b1 - k; b++) for (int a : new int[]{a0 + 1, a1 - 1}) {
                int x = alongX ? a : b, z = alongX ? b : a;
                if (b0 < b && b < b1) put(x, y, z, (b - b0) % 2 != 0 ? B(PLANK) : B(STRIPPED, "axis", "y"));
            }
        }
        int y = y0 + half;
        for (int a = a0; a <= a1; a++) {
            if (span % 2 != 0) { int x = alongX ? a : b0 + half, z = alongX ? b0 + half : a; put(x, y, z, B(m + "_slab", "type", "bottom")); }
            else for (int b : new int[]{b0 + half - 1, b0 + half}) { int x = alongX ? a : b, z = alongX ? b : a; put(x, y, z, B(m + "_slab", "type", "bottom")); }
        }
    }

    void tower(int tcx, int tcz, int ybase, int ytop, int r, int[] door, int[] floors) {
        for (int y = ybase; y <= ytop; y++) for (int x = tcx - r - 1; x <= tcx + r + 1; x++) for (int z = tcz - r - 1; z <= tcz + r + 1; z++) {
            double d = Math.hypot(x - tcx, z - tcz);
            if (d <= r + 0.5) { if (d > r - 0.6) put(x, y, z, pickB(y > ybase + 3 ? dress : stone)); else put(x, y, z, AIR); }
        }
        for (int y : floors) for (int x = tcx - r; x <= tcx + r; x++) for (int z = tcz - r; z <= tcz + r; z++)
            if (Math.hypot(x - tcx, z - tcz) <= r - 0.6) put(x, y, z, B(PLANK));
        int low = ybase - 1;
        for (int x = tcx - r; x <= tcx + r; x++) for (int z = tcz - r; z <= tcz + r; z++)
            if (Math.hypot(x - tcx, z - tcz) <= r + 0.5) {
                int g = gl(x, z);
                low = Math.min(low, g);
                found(x, z, ybase - 1, stone);
            }
        for (int y = ybase + 3; y < ytop - 1; y += 4) for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) put(tcx + d[0] * r, y, tcz + d[1] * r, AIR);
        for (int x = tcx - r - 1; x <= tcx + r + 1; x++) for (int z = tcz - r - 1; z <= tcz + r + 1; z++) {
            double d = Math.hypot(x - tcx, z - tcz);
            if (r + 0.5 < d && d <= r + 1.5) put(x, ytop, z, B("stone_brick_stairs", "facing", facing(x - tcx, z - tcz), "half", "top"));
        }
        cone(tcx, tcz, ytop + 1, r + 1.5);
        if (door != null) {
            int dx = door[0], dz = door[1], dy = door[2];
            String fac = facing(dx, dz);
            put(tcx + dx * r, dy - 1, tcz + dz * r, pickB(dress));
            put(tcx + dx * r, dy + 2, tcz + dz * r, pickB(dress));
            put(tcx + dx * r, dy, tcz + dz * r, B(DOOR, "facing", opp(fac), "half", "lower"));
            put(tcx + dx * r, dy + 1, tcz + dz * r, B(DOOR, "facing", opp(fac), "half", "upper"));
        }
        for (int x = tcx - r - 2; x <= tcx + r + 2; x++) for (int z = tcz - r - 2; z <= tcz + r + 2; z++) block(x, z);
        pieces.add(new Rec("tower", tcx - r - 1, low + 1, tcz - r - 1, tcx + r + 1, ytop + 2 * r + 4, tcz + r + 1, 0, 0, 0));
    }

    void cone(int ccx, int ccz, int y0, double r) {
        int y = y0;
        while (r > 0.6) {
            for (int x = (int) (ccx - r - 1); x < (int) (ccx + r + 2); x++) for (int z = (int) (ccz - r - 1); z < (int) (ccz + r + 2); z++) {
                double d = Math.hypot(x - ccx, z - ccz);
                if (d <= r) {
                    if (d > r - 1.1) put(x, y, z, d > 0.5 ? B("spruce_stairs", "facing", facing(ccx - x, ccz - z), "half", "bottom") : B("spruce_planks"));
                    else put(x, y, z, B("spruce_planks"));
                }
            }
            r -= 0.75; y++;
        }
        put(ccx, y, ccz, B("spruce_planks")); put(ccx, y + 1, ccz, B("spruce_fence")); put(ccx, y + 2, ccz, B("spruce_fence"));
    }

    void well(int wx, int wz, int y) {
        Set<Long> keep = new HashSet<>(blocked);
        for (int x = wx - 1; x <= wx + 1; x++) for (int z = wz - 1; z <= wz + 1; z++) {
            found(x, z, y - 1, null);
            boolean edge = !(x == wx && z == wz);
            put(x, y, z, edge ? pickB(dress) : B("water"));
            if (!edge) { put(x, y - 1, z, B("water")); put(x, y - 2, z, B("water")); }
        }
        for (int[] c : new int[][]{{wx - 1, wz - 1}, {wx + 1, wz - 1}, {wx - 1, wz + 1}, {wx + 1, wz + 1}}) { put(c[0], y + 1, c[1], B(FENCE)); put(c[0], y + 2, c[1], B(FENCE)); }
        roof(wx - 1, wz - 1, wx + 1, wz + 1, y + 3, true);
        for (int x = wx - 2; x <= wx + 2; x++) for (int z = wz - 2; z <= wz + 2; z++) block(x, z);
        pieces.add(new Rec("decoration", wx - 1, y, wz - 1, wx + 1, y + 5, wz + 1, 0, 0, 0));
    }

    void tent(int x0, int z0, int y, boolean alongX, String color) {
        int L = 4;
        for (int i = 0; i < L; i++) {
            for (int side = -1; side <= 1; side++) {
                int x = alongX ? x0 + i : x0 + 1 + side, z = alongX ? z0 + 1 + side : z0 + i;
                propFoot(x, z, y - 1);
                if (side == 0) { put(x, y + 1, z, B(color + "_wool")); if (i == 0 || i == L - 1) put(x, y, z, B(FENCE)); }
                else put(x, y, z, B(color + "_wool"));
            }
        }
        for (int x = x0 - 1; x < x0 + (alongX ? L : 3) + 1; x++) for (int z = z0 - 1; z < z0 + (alongX ? 3 : L) + 1; z++) block(x, z);
        pieces.add(new Rec("decoration", x0, y, z0, x0 + (alongX ? L - 1 : 2), y + 1, z0 + (alongX ? 2 : L - 1), 0, 0, 0));
    }

    void crane(int x, int z, int y, int dx, int dz, int reach, int height) {
        for (int yy = y + 1; yy <= y + height; yy++) put(x, yy, z, B(LOG, "axis", "y"));
        found(x, z, y, null);
        for (int k = 1; k <= reach; k++) put(x + dx * k, y + height, z + dz * k, B(LOG, "axis", dx != 0 ? "x" : "z"));
        for (int k = 1; k <= 2; k++) put(x + dx * k, y + height - k, z + dz * k, B(FENCE));
        int ex = x + dx * reach, ez = z + dz * reach;
        for (int k = 1; k <= 3; k++) put(ex, y + height - k, ez, B("chain"));
        put(ex, y + height - 4, ez, B("barrel"));
        block(x, z, 1);
        pieces.add(new Rec("decoration", Math.min(x, ex), y, Math.min(z, ez), Math.max(x, ex), y + height, Math.max(z, ez), 0, 0, 0));
    }

    // ------------------------------------------------------------------ lots
    static final int[][] SIZES = {{5, 7, 1}, {5, 7, 2}, {7, 9, 2}, {6, 8, 1}, {5, 6, 1}, {7, 7, 2}, {6, 9, 2}};

    static final class Lot {
        int x0, z0, w, d, st, fy; boolean stilts; double score;
    }

    interface Sides { boolean ok(double x, double z); }

    List<Lot> candidates(int ax, int az, int rmin, int rmax, int n, boolean stilts, int maxfound, Sides sides) {
        List<Lot> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double ang = rng.nextDouble() * 2 * Math.PI, rad = rmin + (rmax - rmin) * Math.sqrt(rng.nextDouble());
            int[] sz = SIZES[rng.nextInt(SIZES.length)];
            int w = sz[0], d = sz[1], st = sz[2];
            if (rng.nextBoolean()) { int t = w; w = d; d = t; }
            int x0 = (int) Math.rint(ax + rad * Math.cos(ang) - w / 2.0), z0 = (int) Math.rint(az + rad * Math.sin(ang) - d / 2.0);
            if (!(inside(x0 - 3, z0 - 3) && inside(x0 + w + 3, z0 + d + 3))) continue;
            if (sides != null && !sides.ok(x0 + w / 2.0, z0 + d / 2.0)) continue;
            int gmin = Integer.MAX_VALUE, gmax = Integer.MIN_VALUE;
            for (int x = x0; x < x0 + w; x++) for (int z = z0; z < z0 + d; z++) { int h = gl(x, z); gmin = Math.min(gmin, h); gmax = Math.max(gmax, h); }
            boolean wetAny = false;
            for (int x = x0 - 1; x < x0 + w + 1 && !wetAny; x++) for (int z = z0 - 1; z < z0 + d + 1; z++) if (wet(x, z)) { wetAny = true; break; }
            if (wetAny) continue;
            int fy = gmax - Math.min(2, (gmax - gmin) / 2), found = fy - gmin;
            boolean useStilts = false;
            if (found > SupportTaper.fillDepth) continue;
            if (found > maxfound) { if (!stilts || found > 16) continue; useStilts = true; }
            Lot l = new Lot();
            l.x0 = x0; l.z0 = z0; l.w = w; l.d = d; l.st = st; l.fy = fy; l.stilts = useStilts;
            l.score = rad * 0.6 + found * 0.5 + (gmax - fy) * 0.8 + rng.nextDouble() * 4;
            out.add(l);
        }
        out.sort(Comparator.comparingDouble(l -> l.score));
        return out;
    }

    boolean free(Lot c) {
        for (int x = c.x0 - 2; x < c.x0 + c.w + 2; x++) for (int z = c.z0 - 2; z < c.z0 + c.d + 2; z++) {
            if (isBlocked(x, z)) return false;
            if (streets.containsKey(xz(x, z)) && c.x0 - 1 <= x && x < c.x0 + c.w + 1 && c.z0 - 1 <= z && z < c.z0 + c.d + 1) return false;
        }
        return true;
    }

    int[] front(Lot c, String side) {
        return switch (side) {
            case "north" -> new int[]{c.x0 + c.w / 2, c.z0 - 1};
            case "south" -> new int[]{c.x0 + c.w / 2, c.z0 + c.d};
            case "west" -> new int[]{c.x0 - 1, c.z0 + c.d / 2};
            default -> new int[]{c.x0 + c.w, c.z0 + c.d / 2};
        };
    }

    int placeHouses(List<Lot> cands, int n, int[] toward, String kind) {
        int placed = 0, tries = 0;
        for (Lot c : cands) {
            if (placed >= n || tries >= 4 * n + 10) break;
            if (!free(c)) continue;
            tries++;
            List<String> sides = new ArrayList<>(List.of("north", "south", "east", "west"));
            if (toward != null) {
                double mx = c.x0 + c.w / 2.0, mz = c.z0 + c.d / 2.0;
                sides.sort(Comparator.comparingDouble(s -> -((toward[0] - mx) * (s.equals("east") ? 1 : s.equals("west") ? -1 : 0) + (toward[1] - mz) * (s.equals("south") ? 1 : s.equals("north") ? -1 : 0))));
            }
            Set<Long> saved = new HashSet<>(blocked);
            for (int x = c.x0 - 1; x < c.x0 + c.w + 1; x++) for (int z = c.z0 - 1; z < c.z0 + c.d + 1; z++) block(x, z);
            List<Cell> path = null; String side = null; int[] f = null;
            for (String s : sides) {
                f = front(c, s);
                if (streets.containsKey(xz(f[0], f[1]))) { path = new ArrayList<>(List.of(new Cell(f[0], f[1], streets.get(xz(f[0], f[1])), 2))); side = s; break; }
                blocked.remove(xz(f[0], f[1]));
                path = route(f[0], f[1], c.fy, 12000);
                blocked.add(xz(f[0], f[1]));
                if (path != null) { side = s; break; }
            }
            blocked.clear(); blocked.addAll(saved);
            if (path == null) continue;
            if (path.size() == 1 && path.get(0).mode == 2 && streets.get(xz(f[0], f[1])) != c.fy) continue;
            house(c.x0, c.z0, c.w, c.d, c.fy, side, c.st, c.stilts, kind);
            lay(path, 1, "street");
            houseFronts.add(new int[]{f[0], f[1], c.fy});
            placed++;
        }
        return placed;
    }

    /** the flattest dry cell near (x, z) for a plaza; null when none */
    interface Avoid { boolean bad(int x, int z); }

    int[] shelf(int x, int z, int r, int rmin, Integer want, int maxslope, Avoid avoid) {
        double best = 1e18; int[] b = null;
        for (int dz = -r; dz <= r; dz += 2) for (int dx = -r; dx <= r; dx += 2) {
            double d = Math.hypot(dx, dz);
            if (d > r || d < rmin) continue;
            int px = x + dx, pz = z + dz;
            if (!inside(px, pz, 8)) continue;
            boolean w = false;
            for (int a = -5; a <= 5 && !w; a += 5) for (int bb = -5; bb <= 5; bb += 5) if (wet(px + a, pz + bb) || inReach(px + a, pz + bb)) { w = true; break; }
            if (w) continue;
            if (avoid != null && avoid.bad(px, pz)) continue;
            int sl = slope3(px, pz);
            if (sl > maxslope + 3) continue;
            double sc = sl * 3 + d * 0.15 + (want != null ? Math.abs(gl(px, pz) - want) * 0.4 : 0);
            if (sc < best) { best = sc; b = new int[]{px, pz}; }
        }
        return b;
    }

    int[] shelf(int x, int z, int r, Integer want, Avoid avoid) { return shelf(x, z, r, 0, want, 2, avoid); }

    // ------------------------------------------------------------------ terraces
    boolean terraces(int x, int z) {
        int[] hs = new int[0];
        List<Integer> all = new ArrayList<>();
        for (int a = -R + 4; a <= R - 4; a += 4) for (int b = -R + 4; b <= R - 4; b += 4) all.add(gl(cx + a, cz + b));
        Collections.sort(all);
        int med = all.get(all.size() / 2);
        int[] b = shelf(x, z, 34, med, null);
        if (b == null) return false;
        plaza(b[0], b[1], 4, true);
        notes.add("plaza at " + b[0] + "," + b[1] + " (median ground " + med + ")");
        placeHouses(candidates(b[0], b[1], 9, 58, 900, false, 6, null), 13, b, "house");
        return true;
    }

    // ------------------------------------------------------------------ waterfall
    /** F: x, z, top (lip y), bottom (pool y), drop, upx, upz (upstream direction, 0,0 = unknown), width */
    record Fall(int x, int z, int top, int bottom, int drop, int upx, int upz, double halfWidth) {
        Fall(int x, int z, int top, int bottom, int drop, int upx, int upz) { this(x, z, top, bottom, drop, upx, upz, 0); }
    }

    /** Q256 A: the centrepiece is chosen per site. A channel whose half-width is at least this (5+ columns across) is a wide gorge: the bridge is the centrepiece; narrower, the fall drives a wheel. */
    static final double BRIDGE_HALF_WIDTH = 2.5;

    private int land(Fall F, int[] side, int ux, int uz) {
        int n = 0;
        for (int l = 4; l < 20; l++) for (int s = -6; s < 10; s++) {
            int xx = F.x - ux * s + side[0] * l, zz = F.z - uz * s + side[1] * l;
            if (inside(xx, zz) && !wet(xx, zz)) n++;
        }
        return n;
    }

    boolean waterfall(Fall F0) {
        int ux = F0.upx, uz = F0.upz;
        if (ux == 0 && uz == 0) {
            int bh = Integer.MIN_VALUE;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) { int h = gl(F0.x + 3 * d[0], F0.z + 3 * d[1]); if (h > bh) { bh = h; ux = d[0]; uz = d[1]; } }
        }
        final int fux = ux, fuz = uz;
        Fall F = new Fall(F0.x, F0.z, F0.top, F0.bottom, F0.drop, ux, uz, F0.halfWidth);
        notes.add("fall at " + F.x + "," + F.z + ": lip " + F.top + ", pool " + F.bottom + ", drop " + F.drop);
        protectReach(F);
        notes.add("S4: " + channel.size() + " protected channel columns, nothing built within " + (SHIELD + 1));
        List<int[]> lat = new ArrayList<>(List.of(new int[]{-uz, ux}, new int[]{uz, -ux}));
        lat.sort(Comparator.comparingInt(sd -> -land(F, sd, fux, fuz)));
        int[] side = lat.get(0);
        int want = F.bottom + (F.top - F.bottom) / 3;
        int[] b = shelf(F.x + side[0] * 18, F.z + side[1] * 18, 16, 0, want, 2, (xx, zz) -> Math.hypot(xx - F.x, zz - F.z) < 13);
        if (b == null) return false;
        int ax = b[0], az = b[1];
        plaza(ax, az, 4, true);
        // mill: centrepiece size first, house size if that does not fit, and the village is built even with no mill
        boolean milled = false, bridgeFirst = F.halfWidth >= BRIDGE_HALF_WIDTH;
        notes.add("centrepiece: " + (bridgeFirst ? "bridge (channel half-width " + F.halfWidth + ")" : "mill"));
        for (int[] sz : bridgeFirst ? new int[0][] : new int[][]{{9, 11}, {7, 9}}) {
            millW = sz[0]; millD = sz[1];
            if (mill(F, side)) { milled = true; break; }
            if (mill(F, lat.get(1))) { notes.add("mill on the far bank"); milled = true; break; }
        }
        if (!milled && !bridgeFirst) notes.add("no mill: no dry footprint reachable within flume span limits");
        int[] o = lat.get(1);
        int[] lk = shelf(F.x + o[0] * 10 + ux * 6, F.z + o[1] * 10 + uz * 6, 10, 0, F.bottom + 2, 2, (xx, zz) -> Math.hypot(xx - F.x, zz - F.z) < 6);
        if (lk != null) {
            int lx = lk[0], lz = lk[1], h = gl(lx, lz);
            Map<Long, Integer> look = new HashMap<>();
            for (int a = -1; a <= 1; a++) for (int bb = -1; bb <= 1; bb++) { cell(lx + a, lz + bb, h, false, "plaza", null); look.put(xz(lx + a, lz + bb), h); }
            put(lx + 1, h + 1, lz + 1, B(FENCE)); put(lx + 1, h + 2, lz + 1, B("lantern"));
            List<Cell> p = route(ax + 5, az, centre[1] - 1, null, null, 1.2, 80000, look);
            look.remove(xz(lx + 1, lz + 1));          // the railing post stands on that cell: not a street (2 clear)
            streets.putAll(look);
            if (p != null) { lay(p, 1, "street"); notes.add("footbridge path laid"); }
            placeHouses(candidates(lx, lz, 5, 22, 300, false, 6, (xx, zz) -> ((xx - F.x) * o[0] + (zz - F.z) * o[1]) > 4), 2, new int[]{lx, lz}, "house");
        }
        // the mill is the centre: houses gather round its door and face it; the mill street already leads to the plaza
        int[] hub = millDoor != null ? millDoor : new int[]{ax, az};
        List<Lot> c = candidates(hub[0], hub[1], 8, 34, 900, false, 7, (xx, zz) -> ((xx - F.x) * side[0] + (zz - F.z) * side[1]) > 5);
        int n = placeHouses(c, 10, hub, "house");
        notes.add(n + " houses round the mill");
        setGate(-ux, -uz);                         // the downstream end of the village is where a road joins; roads never approach the fall side
        int[] bad = shieldViolation();
        if (bad != null) { notes.add("S4 shield-clearance: a piece box " + Arrays.toString(Arrays.copyOfRange(bad, 2, 6)) + " +" + SHIELD + " holds channel column " + bad[0] + "," + bad[1] + ": site refused"); return false; }
        return true;
    }

    private static final Set<String> WHEEL = Set.of("minecraft:stripped_spruce_log", "minecraft:spruce_log", "minecraft:spruce_fence");
    /** Create is loaded (set once from CliffVillages): the mill gets a real Create large water wheel, shaft and millstone instead of the log-and-fence wheel. */
    static volatile boolean createWheels = false;
    /** Ropeway is loaded (soft compat): mining towns string a cable line from the tipple to the ore bin */
    static volatile boolean ropeway = false;

    /** Water wheel beside the fall at lateral offset >= 3, mill house beyond it, axle into its wall, flume from the lip (types_.mill). */
    /** Front cell of the mill door once placed; the waterfall houses gather round it. */
    int[] millDoor;
    int millW = 9, millD = 11;

    boolean mill(Fall F, int[] side) {
        int ux = F.upx, uz = F.upz, fx = -ux, fz = -uz, px = side[0], pz = side[1];
        int drop = F.drop, R = drop >= 9 ? 3 : 2, lip = F.top, cs = R;
        boolean overshot = drop >= 6;
        int topCy = overshot ? lip - R - 2 : F.bottom + R - 1, loCy = F.bottom + R - 1;
        int[] choice = null; List<Cell> chosenPath = null; String doorSide = null; int[] cdat = null;
        for (int o = 3; o < 46 && choice == null; o++) {
            int wx = F.x + fx * cs + px * o, wz = F.z + fz * cs + pz * o;
            int mw = millW, md = millD, x0, z0, w, d;   // 9x11 first (larger than any house, SIZES max 7x9), 7x9 as fallback
            if (px != 0) { x0 = px > 0 ? wx + 3 : wx - 3 - (mw - 1); z0 = wz - md / 2; w = mw; d = md; }
            else { z0 = pz > 0 ? wz + 3 : wz - 3 - (mw - 1); x0 = wx - md / 2; w = md; d = mw; }
            if (!(inside(x0 - 2, z0 - 2) && inside(x0 + w + 2, z0 + d + 2))) continue;
            boolean anyWet = false;
            for (int xx = x0 - 1; xx < x0 + w + 1 && !anyWet; xx++) for (int zz = z0 - 1; zz < z0 + d + 1; zz++) if (wet(xx, zz)) { anyWet = true; break; }
            if (anyWet) continue;
            // S4: house, wheel column and axle stay off the protected reach, and so does the trough from the first cell that is clear of it
            boolean inR = false;
            for (int xx = x0 - 1; xx < x0 + w + 1 && !inR; xx++) for (int zz = z0 - 1; zz < z0 + d + 1; zz++) if (inReach(xx, zz)) { inR = true; break; }
            for (int ss = -R - 1; ss <= R + 1 && !inR; ss++) for (int l = -1; l <= 4; l++) if (inReach(wx + fx * ss + px * l, wz + fz * ss + pz * l)) { inR = true; break; }
            if (inR) continue;
            List<Integer> hs = new ArrayList<>();
            for (int xx = x0; xx < x0 + w; xx++) for (int zz = z0; zz < z0 + d; zz++) hs.add(gl(xx, zz));
            Collections.sort(hs);
            int gmed = hs.get(hs.size() * 2 / 3);
            List<Integer> cys = new ArrayList<>();
            for (int cy = loCy; cy <= topCy; cy++) cys.add(cy);
            cys.sort(Comparator.comparingInt((Integer cy) -> Math.abs(cy - 2 - gmed)).thenComparingInt(cy -> -cy));
            for (int cy : cys.subList(0, Math.min(4, cys.size()))) {
                int fyl = cy - 2;
                Set<Long> saved = new HashSet<>(blocked);
                for (int xx = x0 - 1; xx < x0 + w + 1; xx++) for (int zz = z0 - 1; zz < z0 + d + 1; zz++) block(xx, zz);
                for (int s = -R - 1; s <= R + 1; s++) for (int l = -1; l <= 2; l++) block(wx + fx * s + px * l, wz + fz * s + pz * l);
                List<Cell> path = null; String ds = null;
                String[] order = {nameOf(fx, fz), nameOf(px, pz), nameOf(-fx, -fz)};
                for (String sd : order) {
                    int[] fr = front(x0, z0, w, d, sd);
                    blocked.remove(xz(fr[0], fr[1]));
                    path = route(fr[0], fr[1], fyl, 5, 6, null, 30000, null);
                    blocked.add(xz(fr[0], fr[1]));
                    if (path != null) { ds = sd; break; }
                }
                blocked.clear(); blocked.addAll(saved);
                if (path != null) { choice = new int[]{cy, wx, wz, o}; chosenPath = path; doorSide = ds; cdat = new int[]{x0, z0, w, d, fyl}; break; }
            }
        }
        if (choice == null) { notes.add("mill: no wheel height gives a door that routes to the plaza"); return false; }
        int cy = choice[0], wx = choice[1], wz = choice[2], o = choice[3];
        int x0 = cdat[0], z0 = cdat[1], w = cdat[2], d = cdat[3], fyl = cdat[4];
        for (int s = -R - 1; s <= R + 1; s++) for (int yy = cy - R - 1; yy <= cy + R + 1; yy++) for (int l = -1; l <= 1; l++) put(wx + fx * s + px * l, yy, wz + fz * s + pz * l, AIR);
        String axis = px != 0 ? "x" : "z";
        // a real Create wheel needs the water to fall past the wheel's far side (ring cells at distance 2), so the lip must clear the wheel top
        boolean real = createWheels && lip - cy >= 3;
        if (real) {
            ops.put(key(wx, cy, wz), new Op(B("create:large_water_wheel", "axis", axis) + "#" + B("spruce_planks"), 3));
        } else {
        for (int s = -R; s <= R; s++) for (int yy = cy - R; yy <= cy + R; yy++) {
            double dd = Math.hypot(s, yy - cy);
            int xx = wx + fx * s, zz = wz + fz * s;
            if (R - 0.5 <= dd && dd <= R + 0.5) put(xx, yy, zz, B("stripped_spruce_log", "axis", axis));
            else if (dd < R - 0.5 && (s == 0 || yy == cy || Math.abs(s) == Math.abs(yy - cy))) put(xx, yy, zz, B("spruce_fence"));
        }
        put(wx, cy, wz, B("spruce_log", "axis", axis));
        for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4;
            int s = (int) Math.rint((R + 1) * Math.cos(a)), yy = cy + (int) Math.rint((R + 1) * Math.sin(a));
            put(wx + fx * s, yy, wz + fz * s, B("spruce_slab", "type", "top"));
        }
        for (int l = 1; l < 4; l++) put(wx + px * l, cy, wz + pz * l, B("spruce_log", "axis", axis));
        }
        // flume: the trough starts IN the stream at lip height (a source is placed there when the chunk is made), runs across to the wheel line, then a chute steps down
        int endY = overshot ? cy + R + 1 : cy + 1, endS = overshot ? cs : cs - R - 1;
        if (real) { endY = Math.min(lip, cy + 4); endS = cs + 2; }   // the trough runs over the wheel and drops its water down the far side
        int a0 = -2, l0 = 0;                      // the trough starts 2 blocks off the lip line; S4: at the first cell clear of the protected reach (a source block there, not a tap in the channel)
        while (l0 < o && inReach(F.x - fx * a0 + px * l0, F.z - fz * a0 + pz * l0)) l0++;
        List<int[]> xzl = new ArrayList<>();
        for (int l = l0; l <= o; l++) xzl.add(new int[]{F.x - fx * a0 + px * l, F.z - fz * a0 + pz * l});
        int s = a0;
        while (s < endS) { s++; xzl.add(new int[]{F.x + fx * s + px * o, F.z + fz * s + pz * o}); }
        int N = xzl.size();
        Set<Long> cells = new HashSet<>();
        int[][] trough = new int[N][3];
        for (int i = 0; i < N; i++) { trough[i] = new int[]{xzl.get(i)[0], xzl.get(i)[1], Math.min(lip, endY + (N - 1 - i))}; cells.add(xz(trough[i][0], trough[i][1])); }
        for (int i = 0; i < N; i++) {
            int xx = trough[i][0], zz = trough[i][1], yy = trough[i][2];
            boolean lastCell = i == N - 1;
            clear(xx, zz, yy, yy + 2);
            if (!lastCell) put(xx, yy - 1, zz, B("spruce_planks"));
            put(xx, yy, zz, B("water"));
            if (!lastCell) for (int[] ab : new int[][]{{px, pz}, {-px, -pz}, {fx, fz}, {-fx, -fz}})
                if (!cells.contains(xz(xx + ab[0], zz + ab[1])) && !stream.containsKey(xz(xx + ab[0], zz + ab[1]))) put(xx + ab[0], yy, zz + ab[1], B("spruce_planks"));
            if (gl(xx, zz) < yy - 3 && (xx + zz) % 2 == 0) post(xx + px, zz + pz, yy - 1, LOG);
            block(xx, zz);
        }
        int[] fr = house(x0, z0, w, d, fyl, doorSide, 2, false, "mill");
        millDoor = fr;
        if (real) {
            // shaft through the wall into a gearbox, millstone on top of it; a walled pool takes the falling water under the wheel's far side
            for (int l = 1; l < 3; l++) put(wx + px * l, cy, wz + pz * l, B("create:shaft", "axis", axis));   // after house(): its clearing margin would eat them
            put(wx + px * 3, cy, wz + pz * 3, B("create:andesite_encased_shaft", "axis", axis));
            put(wx + px * 4, cy, wz + pz * 4, B("create:gearbox", "axis", fx != 0 ? "x" : "z"));
            put(wx + px * 4, cy + 1, wz + pz * 4, B("create:millstone"));
            int bx = wx + fx * 2, bz = wz + fz * 2, by = cy - 2;
            put(bx, by - 1, bz, B("spruce_planks"));
            for (int[] ab : new int[][]{{px, pz}, {-px, -pz}, {fx, fz}, {-fx, -fz}}) put(bx + ab[0], by, bz + ab[1], B("spruce_planks"));
            put(bx, by, bz, B("water"));
        }
        lay(chosenPath, 1, "street");
        for (int ss = -R - 1; ss <= R + 1; ss++) for (int l = -1; l <= 2; l++) block(wx + fx * ss + px * l, wz + fz * ss + pz * l);
        notes.add((overshot ? "overshot" : "breastshot") + " wheel d" + (2 * R + 1) + " at " + wx + "," + cy + "," + wz + "; drop " + drop + "; mill floor " + fyl + "; door " + doorSide);
        pieces.add(new Rec("mill", Math.min(wx, wx + fx * R) - R, cy - R, Math.min(wz, wz + fz * R) - R, wx + R, lip, wz + R, 0, 0, 0));
        return true;
    }

    private static String nameOf(int dx, int dz) { return dx == 1 ? "east" : dx == -1 ? "west" : dz == 1 ? "south" : "north"; }

    private static int[] front(int x0, int z0, int w, int d, String side) {
        return switch (side) {
            case "north" -> new int[]{x0 + w / 2, z0 - 1};
            case "south" -> new int[]{x0 + w / 2, z0 + d};
            case "west" -> new int[]{x0 - 1, z0 + d / 2};
            default -> new int[]{x0 + w, z0 + d / 2};
        };
    }

    // ------------------------------------------------------------------ gorge
    static final int ARCH_MAX = 22;

    /** best cardinal crossing near (x, z): score, ax, az, s0, floor, sA, hA, sB, hB, cx, cz, ys, sL, sR; null when none */
    int[] gorgeAxis(int x, int z) {
        double bestSc = -1e18; int[] best = null;
        for (int[] ax : new int[][]{{1, 0}, {0, 1}}) {
            for (int shift = -24; shift <= 24; shift += 3) {
                int gx = x - ax[1] * shift, gz = z + ax[0] * shift;
                Map<Integer, Integer> prof = new HashMap<>();
                for (int s = -60; s <= 60; s++) if (inside(gx + ax[0] * s, gz + ax[1] * s, 3)) prof.put(s, gl(gx + ax[0] * s, gz + ax[1] * s));
                if (prof.size() < 60) continue;
                int s0 = Integer.MIN_VALUE;
                for (int s : prof.keySet()) if (Math.abs(s) <= 12 && (s0 == Integer.MIN_VALUE || prof.get(s) < prof.get(s0) || prof.get(s).equals(prof.get(s0)) && s < s0)) s0 = s;
                if (s0 == Integer.MIN_VALUE) continue;
                int fl = prof.get(s0);
                int[] a = rim(prof, s0, -1), b = rim(prof, s0, 1);
                if (a == null || b == null) continue;
                int depth = Math.min(a[1], b[1]) - fl;
                if (depth < 12 || !(8 <= b[0] - a[0] && b[0] - a[0] <= 70)) continue;
                int D = Math.max(a[1], b[1]) + 4;
                int[] pick = null;
                for (int ys = D - 7; ys > fl + 3; ys--) {
                    Integer sL = wallAt(prof, s0, ys, -1), sR = wallAt(prof, s0, ys, 1);
                    if (sL == null || sR == null || sR - sL - 1 > ARCH_MAX) continue;
                    int mw = 0; boolean okw = true;
                    for (int y = fl + 1; y <= ys; y++) {
                        Integer l = wallAt(prof, s0, y, -1), r = wallAt(prof, s0, y, 1);
                        int wd = l == null || r == null ? 99 : r - l - 1;
                        mw = Math.max(mw, wd);
                    }
                    if (mw <= ARCH_MAX + 2) { pick = new int[]{ys, sL, sR}; break; }
                }
                if (pick == null) continue;
                int chord = pick[2] - pick[1] - 1;
                double sc = 0.5 * depth - Math.abs(a[1] - b[1]) * 1.5 - chord - Math.abs(shift) * 0.1;
                if (best == null || sc > bestSc) { bestSc = sc; best = new int[]{ax[0], ax[1], s0, fl, a[0], a[1], b[0], b[1], gx, gz, pick[0], pick[1], pick[2]}; }
            }
        }
        return best;
    }

    private static Integer wallAt(Map<Integer, Integer> prof, int s0, int y, int sg) {
        Integer r = null;
        for (Map.Entry<Integer, Integer> e : prof.entrySet()) {
            int s = e.getKey();
            if ((s - s0) * sg > 0 && e.getValue() >= y) { if (r == null || (sg < 0 ? s > r : s < r)) r = s; }
        }
        return r;
    }

    private static int[] rim(Map<Integer, Integer> prof, int s0, int sg) {
        int hmax = Integer.MIN_VALUE;
        for (Map.Entry<Integer, Integer> e : prof.entrySet()) { int s = e.getKey(); if ((s - s0) * sg > 0 && Math.abs(s - s0) <= 45) hmax = Math.max(hmax, e.getValue()); }
        if (hmax == Integer.MIN_VALUE) return null;
        for (int k = 1; k <= 45; k++) { int s = s0 + sg * k; Integer h = prof.get(s); if (h != null && h >= hmax - 3) return new int[]{s, h}; }
        return null;
    }

    private void archBody(int gx, int gz, int ax, int az, int D, int ys, int sL, int sR, int sLo, int sHi, int half) {
        String[] ring = {"deepslate_bricks", "deepslate_bricks", "cracked_deepslate_bricks"}, posts = {"cobblestone", "cobblestone", "mossy_cobblestone", "polished_andesite"};
        double sc = (sL + sR) / 2.0, c = (sR - sL - 1) / 2.0, rise = Math.min(c * 0.55, D - 4 - ys);
        java.util.function.IntUnaryOperator soffit = s -> { double t = Math.min(1.0, Math.abs(s - sc) / c); return ys + (int) Math.rint(rise * Math.sqrt(Math.max(0.0, 1 - t * t))); };
        for (int s = sLo; s <= sHi; s++) for (int u = -half; u <= half; u++) {
            int xx = gx + ax * s - az * u, zz = gz + az * s + ax * u;
            int g = gl(xx, zz);
            block(xx, zz);
            if (g >= D - 1) continue;
            if (sL < s && s < sR) {
                int so = soffit.applyAsInt(s), hi = Math.max(so + 1, Math.max(soffit.applyAsInt(Math.max(sL + 1, s - 1)), soffit.applyAsInt(Math.min(sR - 1, s + 1))));
                for (int y = Math.max(so, g + 1); y <= hi; y++) put(xx, y, zz, pickB(ring));
                for (int y = Math.max(hi + 1, g + 1); y < D - 1; y++)
                    if ((s - sL) % 6 == 0 && Math.abs(u) <= 1 || ((s - sL) % 6 == 0 || (s - sL) % 6 == 1) && Math.abs(u) == half) put(xx, y, zz, pickB(posts));
                put(xx, D - 1, zz, pickB(dress));
            } else if (ys - 1 <= g) {
                int k = s < sL ? Math.floorMod(s - sL, 8) : Math.floorMod(s - sR, 8);
                if (k == 0 || k == 1) { for (int y = g + 1; y < D - 1; y++) put(xx, y, zz, pickB(posts)); }
                else {
                    double t = (k - 4.5) / 3.0; int rim = D - 4 + (int) Math.rint(1.5 * Math.sqrt(Math.max(0.0, 1 - t * t)));
                    for (int y = Math.max(rim, g + 1); y < D - 1; y++) put(xx, y, zz, y == rim ? pickB(ring) : pickB(posts));
                }
                put(xx, D - 1, zz, pickB(dress));
            }
        }
    }

    /** The roof of a gorge bridge: over what stands this many blocks above the ground, and at least this long. */
    static final int COVERED_OVER = 9, COVERED_MIN = 14;
    int[] covered;         // first and last s of the roofed part (after gorge())

    /** How far the ground lies below the deck at this place along the bridge, by its highest column. */
    private int lowBy(int gx, int gz, int ax, int az, int s, int D) {
        int top = Integer.MIN_VALUE;
        for (int u = -2; u <= 2; u++) top = Math.max(top, gl(gx + ax * s - az * u, gz + az * s + ax * u));
        return D - top;
    }

    int[] gInfo;           // ax, az, gx, gz, sA, sB, D, fl, sg0, sr0, hr0 (after gorge(); the razed variant needs it)

    boolean gorge(int x, int z) {
        int[] G = gorgeAxis(x, z);
        if (G == null) return false;
        final int ax = G[0], az = G[1], fl = G[3], sA = G[4], hA = G[5], sB = G[6], hB = G[7], gx = G[8], gz = G[9], ysp = G[10], sL_ = G[11], sR_ = G[12];
        final int Dmax = Math.max(hA, hB) + 4;
        notes.add("gorge axis " + ax + "," + az + " floor " + fl + " rims " + hA + "/" + hB + "; deck max " + Dmax + "; span " + (sB - sA));
        // the side with more shelf behind its rim gets the main village
        int[][] sides = {{-1, sA, hA}, {1, sB, hB}};
        int[] cnt = new int[2];
        for (int i = 0; i < 2; i++) for (int s = 6; s < 40; s += 3) for (int u = -24; u <= 24; u += 4) {
            int xx = gx + ax * (sides[i][1] + sides[i][0] * s) - az * u, zz = gz + az * (sides[i][1] + sides[i][0] * s) + ax * u;
            if (inside(xx, zz) && Math.abs(gl(xx, zz) - sides[i][2]) <= 6 && !wet(xx, zz)) cnt[i]++;
        }
        if (cnt[1] > cnt[0]) { int[] t = sides[0]; sides[0] = sides[1]; sides[1] = t; }
        // main village shelf first: the deck is set from its level, not from the top of the gorge
        int msg = 0, msr = 0, mhr = 0;
        int[] b = null;
        for (int attempt = 0; attempt < 2 && b == null; attempt++) {                 // the richer rim first; when it has no flat shelf behind it, the other one
            if (attempt == 1) { int[] t = sides[0]; sides[0] = sides[1]; sides[1] = t; }
            msg = sides[0][0]; msr = sides[0][1]; mhr = sides[0][2];
            final int fsg0 = msg, fsr0 = msr, fhr0 = mhr;
            for (int[] tryAt : new int[][]{{24, 14, 2}, {16, 12, 3}, {32, 18, 3}, {24, 24, 4}}) {      // distance behind the rim, search radius, allowed slope
                b = shelf(gx + ax * (msr + msg * tryAt[0]), gz + az * (msr + msg * tryAt[0]), tryAt[1], 0, fhr0, tryAt[2], (xx, zz) -> Math.abs((xx - gx) * ax + (zz - gz) * az - fsr0) < 14);
                if (b != null) break;
            }
        }
        if (b == null) { gInfo = new int[]{ax, az, gx, gz, sA, sB, Dmax, fl, msg, msr, mhr}; notes.add("no flat shelf for the plaza behind either rim"); return false; }
        int[] hsv = new int[81]; int hi_ = 0;
        for (int a = -4; a <= 4; a++) for (int c = -4; c <= 4; c++) hsv[hi_++] = gl(b[0] + a, b[1] + c);
        Arrays.sort(hsv);
        int hv = hsv[40];
        // lowest deck the span allows: arch springs + 4, rims no more than 8 deep a trench, both approaches reachable (ent ground <= D + 3)
        int Dmin = Math.max(ysp + 4, Math.max(hA, hB) - 8);
        for (int[] sd : sides) {
            int ex = gx + ax * (sd[1] + sd[0] * 7), ez = gz + az * (sd[1] + sd[0] * 7);
            Dmin = Math.max(Dmin, gl(ex, ez) - 3);
        }
        final int D = Dmin > Dmax ? Dmax : Math.max(Dmin, Math.min(Dmax, hv));
        notes.add("deck " + D + " (village level " + hv + ", allowed " + Dmin + ".." + Dmax + ")");
        for (int[] sd : sides) {
            int sg = sd[0], sr = sd[1];
            for (int s = sr - sg; sg > 0 ? s < sr + sg * 7 : s > sr + sg * 7; s += sg) for (int u = -5; u <= 5; u++) {
                int xx = gx + ax * s - az * u, zz = gz + az * s + ax * u;
                found(xx, zz, D - 1, concat(dress, new String[]{"cobblestone", "mossy_cobblestone"}));
                put(xx, D, zz, B(pick(new String[]{"stone_bricks", "stone_bricks", "cobblestone", "mossy_stone_bricks", "cracked_stone_bricks"})));
                clear(xx, zz, D + 1, Math.max(D + 5, gl(xx, zz) + 1));
                boolean edge = Math.abs(u) == 5 || s == sr - sg;
                if (edge && Math.abs(u) > 1) put(xx, D + 1, zz, B("cobblestone_wall"));
                if (Math.abs(u) >= 2) block(xx, zz);
            }
            for (int u = -6; u <= 6; u++) for (int k = 1; k <= 3; k++) {
                int xx = gx + ax * (sr - sg * (1 + k)) - az * u, zz = gz + az * (sr - sg * (1 + k)) + ax * u;
                int top = D - 4 * k;
                if (gl(xx, zz) < top) found(xx, zz, top, stone);
            }
        }
        int lo = Math.min(sA, sB) - 6, hi = Math.max(sA, sB) + 6;
        for (int s = lo; s <= hi; s++) for (int u = -1; u <= 1; u++) streets.put(xz(gx + ax * s - az * u, gz + az * s + ax * u), D);
        archBody(gx, gz, ax, az, D, ysp, sL_, sR_, Math.min(sA, sB) - 1, Math.max(sA, sB) + 1, 3);
        notes.add("stone arch: springs at y " + ysp + ", chord " + (sR_ - sL_ - 1) + ", deck " + D);
        int b0 = Math.min(sA, sB) + 2, b1 = Math.max(sA, sB) - 2;
        // roofed only where the deck is well clear of the ground: over a shallow valley a roof from rim to rim is out of scale with the town (MM-105)
        int c0 = b0, c1 = b1;
        while (c1 - c0 > COVERED_MIN && lowBy(gx, gz, ax, az, c0, D) < COVERED_OVER) c0++;
        while (c1 - c0 > COVERED_MIN && lowBy(gx, gz, ax, az, c1, D) < COVERED_OVER) c1--;
        covered = new int[]{c0 - 1, c1 + 1};
        notes.add("roofed " + (c1 - c0 + 3) + " of " + (b1 - b0 + 3));
        for (int s = b0 - 1; s <= b1 + 1; s++) {
            if (s < c0 - 1 || s > c1 + 1) {                                  // the approach: an open stone deck between parapets
                for (int u = -3; u <= 3; u++) {
                    int xx = gx + ax * s - az * u, zz = gz + az * s + ax * u;
                    clear(xx, zz, D + 1, D + 8);
                    put(xx, D, zz, B(pick(new String[]{"stone_bricks", "stone_bricks", "cobblestone", "mossy_stone_bricks", "cracked_stone_bricks"})));
                    if (Math.abs(u) == 3) put(xx, D + 1, zz, B("cobblestone_wall"));
                    block(xx, zz);
                }
                continue;
            }
            for (int u = -3; u <= 3; u++) {
                int xx = gx + ax * s - az * u, zz = gz + az * s + ax * u;
                clear(xx, zz, D + 1, D + 8);
                if (Math.abs(u) <= 2) put(xx, D, zz, B("spruce_planks"));
                block(xx, zz);
            }
            for (int u : new int[]{-2, 2}) {
                int xx = gx + ax * s - az * u, zz = gz + az * s + ax * u;
                boolean postb = (s - c0) % 4 == 0 || s == c0 - 1 || s == c1 + 1;
                for (int y = D + 1; y < D + 4; y++) {
                    if (postb) put(xx, y, zz, B("spruce_log", "axis", "y"));
                    else if (y == D + 1) put(xx, y, zz, B("spruce_planks"));
                    else if (y == D + 2) put(xx, y, zz, B("spruce_fence"));
                    else put(xx, y, zz, B("spruce_planks"));
                }
                put(xx, D + 4, zz, B("stripped_dark_oak_log", "axis", ax != 0 ? "x" : "z"));
            }
            int[][] roofU = {{-3, D + 4}, {-2, D + 5}, {-1, D + 6}, {1, D + 6}, {2, D + 5}, {3, D + 4}};
            for (int[] uy : roofU) {
                int u = uy[0];
                int xx = gx + ax * s - az * u, zz = gz + az * s + ax * u;
                int sgn = u > 0 ? -1 : 1;
                put(xx, uy[1], zz, B("dark_oak_stairs", "facing", facing(-az * sgn, ax * sgn), "half", "bottom"));
            }
            int xx = gx + ax * s, zz = gz + az * s;
            put(xx, D + 6, zz, B("dark_oak_planks")); put(xx, D + 7, zz, B("dark_oak_slab", "type", "bottom"));
            if ((s - c0) % 8 == 2) put(xx, D + 5, zz, B("lantern"));
        }
        for (int s : new int[]{c0 - 1, c1 + 1}) {
            for (int u = -1; u <= 1; u++) put(gx + ax * s - az * u, D + 5, gz + az * s + ax * u, B("spruce_planks"));
            put(gx + ax * s, D + 4, gz + az * s, B("stripped_dark_oak_log", "axis", ax != 0 ? "z" : "x"));
        }
        pieces.add(new Rec("bridge", Math.min(gx + ax * (Math.min(sA, sB) - 1), gx + ax * (Math.max(sA, sB) + 1)) - 3, fl, Math.min(gz + az * (Math.min(sA, sB) - 1), gz + az * (Math.max(sA, sB) + 1)) - 3,
                Math.max(gx + ax * (Math.min(sA, sB) - 1), gx + ax * (Math.max(sA, sB) + 1)) + 3, D + 7, Math.max(gz + az * (Math.min(sA, sB) - 1), gz + az * (Math.max(sA, sB) + 1)) + 3, 0, 0, 0));
        // round towers, one per bridgehead, staggered
        for (int i = 0; i < 2; i++) {
            int sg = sides[i][0], sr = sides[i][1], sgn = i == 0 ? 1 : -1;
            int[] pickT = null;
            for (int sOff = 3; sOff <= 5 && pickT == null; sOff++) {
                for (int u : new int[]{sgn * 8, sgn * 7, sgn * 6, -sgn * 8, -sgn * 7}) {
                    int tcx = gx + ax * (sr + sg * sOff) - az * u, tcz = gz + az * (sr + sg * sOff) + ax * u;
                    boolean ok = true; int mg = Integer.MAX_VALUE;
                    for (int dx = -3; dx <= 3 && ok; dx++) for (int dz = -3; dz <= 3; dz++) {
                        if (dx * dx + dz * dz > 12.25) continue;
                        if (!inside(tcx + dx, tcz + dz, 2) || wet(tcx + dx, tcz + dz)) { ok = false; break; }
                        mg = Math.min(mg, gl(tcx + dx, tcz + dz));
                    }
                    if (!ok || D - mg > 16 || mg > D + 1) continue;
                    pickT = new int[]{tcx, tcz, u, Math.min(D, mg + 1)}; break;
                }
            }
            if (pickT == null) continue;
            int tcx = pickT[0], tcz = pickT[1], u = pickT[2], ybase = pickT[3];
            int ux = -az, uz = ax, su = (int) Math.signum(u);
            int[] toDeck = {-ux * su, -uz * su};
            tower(tcx, tcz, ybase, D + 10, 3, new int[]{toDeck[0], toDeck[1], D + 1}, new int[]{D});
            int fx = tcx + toDeck[0] * 4, fz = tcz + toDeck[1] * 4;
            put(fx, D + 1, fz, AIR);
            if (!streets.containsKey(xz(fx, fz))) { List<Cell> p = route(fx, fz, D, 20000); if (p != null) lay(p, 1, "street"); }
        }
        gInfo = new int[]{ax, az, gx, gz, sA, sB, D, fl, msg, msr, mhr};
        if (b == null) { notes.add("no flat shelf for the plaza behind either rim"); return false; }
        int h = plaza(b[0], b[1], 4, true);
        int[] ent = {gx + ax * (msr + msg * 7), gz + az * (msr + msg * 7)};
        Map<Long, Integer> plazaCells = new HashMap<>();
        for (Map.Entry<Long, Integer> e : streets.entrySet()) { int kx = (int) (e.getKey() >> 32), kz = (int) (long) e.getKey(); if (Math.abs(kx - b[0]) <= 4 && Math.abs(kz - b[1]) <= 4) plazaCells.put(e.getKey(), e.getValue()); }
        List<Cell> p = route(ent[0], ent[1], D, null, null, null, 80000, plazaCells);
        if (p != null) { lay(p, 3, "causeway"); notes.add("causeway " + p.size() + " cells, climbs " + (D - h)); } else { notes.add("no causeway route; rejected"); return false; }
        final int fsr = msr, fsg = msg;
        int n = placeHouses(candidates(b[0], b[1], 8, 40, 900, false, 7, (xx, zz) -> ((xx - gx) * ax + (zz - gz) * az - fsr) * fsg > 8), 10, b, "house");
        notes.add(n + " houses on the main rim");
        int ccx = gx + ax * msr - az * -12, ccz = gz + az * msr + ax * -12;
        if (!isBlocked(ccx, ccz) && Math.abs(gl(ccx, ccz) - mhr) <= 4) crane(ccx, ccz, gl(ccx, ccz), -ax * msg, -az * msg, 4, 7);
        // far rim: a few houses and tents when there is a shelf
        int sg2 = sides[1][0], sr2 = sides[1][1], hr2 = sides[1][2];
        int[] b2 = shelf(gx + ax * (sr2 + sg2 * 18), gz + az * (sr2 + sg2 * 18), 12, 0, hr2, 2, (xx, zz) -> Math.abs((xx - gx) * ax + (zz - gz) * az - sr2) < 10);
        int[] farPlaza = null;
        if (b2 != null) {
            int qx = b2[0], qz = b2[1], hh = gl(qx, qz);
            Map<Long, Integer> tgt = new HashMap<>();
            for (int a = -2; a <= 2; a++) for (int bb = -2; bb <= 2; bb++) tgt.put(xz(qx + a, qz + bb), hh);
            List<Cell> p2 = route(gx + ax * (sr2 + sg2 * 7), gz + az * (sr2 + sg2 * 7), D, null, null, null, 80000, tgt);
            if (p2 == null) { notes.add("far rim: no walkable route from the deck, skipped"); b2 = null; }
            else {
            for (int a = -2; a <= 2; a++) for (int bb = -2; bb <= 2; bb++) cell(qx + a, qz + bb, hh, false, "plaza", null);
            streets.putAll(tgt);
            lay(p2, 3, "causeway");
            farPlaza = new int[]{qx, qz};
            final int fsr2 = sr2, fsg2 = sg2;
            placeHouses(candidates(qx, qz, 6, 26, 400, false, 6, (xx, zz) -> ((xx - gx) * ax + (zz - gz) * az - fsr2) * fsg2 > 8), 3, new int[]{qx, qz}, "house");
            for (int k = 0; k < 2; k++) {
                int tx = qx + (-az) * (5 + 5 * k) * (k != 0 ? 1 : -1), tz = qz + ax * (5 + 5 * k) * (k != 0 ? 1 : -1);
                boolean ok = true;
                for (int a = -1; a < 5 && ok; a++) for (int bb = -1; bb < 4; bb++) if (isBlocked(tx + a, tz + bb)) { ok = false; break; }
                if (ok && slope3(tx + 2, tz + 1) <= 2) tent(tx, tz, gl(tx, tz) + 1, ax != 0, k == 0 ? "brown" : "red");
            }
            }
        }
        // villagers must be able to walk the deck: every deck end reaches the plaza by steps of at most one block
        int[] midDeck = {gx + ax * ((sA + sB) / 2), gz + az * ((sA + sB) / 2)};
        if (!walkable(midDeck[0], midDeck[1], b[0] + 2, b[1])) { notes.add("deck not walkable to the main plaza; rejected"); return false; }
        if (farPlaza != null && !walkable(midDeck[0], midDeck[1], farPlaza[0] + 2, farPlaza[1])) { notes.add("deck not walkable to the far plaza; rejected"); return false; }
        return true;
    }

    /** true when street cells connect (x0, z0) to (x1, z1) by 4-neighbour steps of at most one block of height (what a villager can path over) */
    boolean walkable(int x0, int z0, int x1, int z1) {
        long from = xz(x0, z0), to = xz(x1, z1);
        if (!streets.containsKey(from) || !streets.containsKey(to)) return false;
        Set<Long> seen = new HashSet<>(); ArrayDeque<Long> q = new ArrayDeque<>();
        seen.add(from); q.add(from);
        while (!q.isEmpty()) {
            long k = q.poll();
            if (k == to) return true;
            int x = (int) (k >> 32), z = (int) k, h = streets.get(k);
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                long n = xz(x + d[0], z + d[1]);
                Integer nh = streets.get(n);
                if (nh != null && Math.abs(nh - h) <= 1 && seen.add(n)) q.add(n);
            }
        }
        return false;
    }

    private static String[] concat(String[] a, String[] b) { String[] r = Arrays.copyOf(a, a.length + b.length); System.arraycopy(b, 0, r, a.length, b.length); return r; }

    // ------------------------------------------------------------------ cliff
    boolean cliff(int x, int z) {
        bridgeCost = 1.6;
        int[] bd = null; int bdrop = Integer.MIN_VALUE;
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            int drop = gl(x - d[0] * 8, z - d[1] * 8) - gl(x + d[0] * 8, z + d[1] * 8);
            if (drop > bdrop) { bdrop = drop; bd = d; }
        }
        int dx = bd[0], dz = bd[1], lx = -dz, lz = dx;
        TreeMap<Integer, int[]> edge = new TreeMap<>();
        for (int t = -40; t <= 40; t++) for (int k = -24; k <= 24; k++) {
            int px = x + lx * t + dx * k, pz = z + lz * t + dz * k;
            if (!inside(px, pz, 4)) continue;
            if (gl(px, pz) - gl(px + dx * 3, pz + dz * 3) >= 6 && !wet(px, pz)) { edge.put(t, new int[]{px, pz, gl(px, pz)}); break; }
        }
        if (edge.size() < 12) return false;
        List<Integer> tops = new ArrayList<>(); for (int[] e : edge.values()) tops.add(e[2]); Collections.sort(tops);
        notes.add("cliff face toward " + dx + "," + dz + ", drop " + bdrop + ", edge on " + edge.size() + " of 81 offsets, top ~" + tops.get(tops.size() / 2));
        int t0 = Collections.min(edge.keySet(), Comparator.comparingInt(Math::abs));
        int ex = edge.get(t0)[0], ez = edge.get(t0)[1], eh = edge.get(t0)[2];
        int[] b = shelf(ex - dx * 14, ez - dz * 14, 9, 0, eh, 2, null);
        if (b == null) return false;
        int ax = b[0], az = b[1];
        plaza(ax, az, 4, true);
        List<Lot> cands = new ArrayList<>();
        int[][] SZ = {{5, 8, 1}, {5, 8, 2}, {6, 9, 2}, {5, 7, 1}, {7, 9, 2}};
        List<Integer> ts = new ArrayList<>(edge.keySet()); ts.sort(Comparator.comparingInt(Math::abs));
        for (int t : ts) {
            int[] e = edge.get(t);
            for (int rep = 0; rep < 2; rep++) {
                int[] sz = SZ[rng.nextInt(SZ.length)];
                int w = sz[0], d = sz[1], st = sz[2], back = 2;
                int mnx = Integer.MAX_VALUE, mnz = Integer.MAX_VALUE, mxx = Integer.MIN_VALUE, mxz = Integer.MIN_VALUE;
                for (int a : new int[]{0, w - 1}) for (int k : new int[]{-back, d - 1 - back}) {
                    int xx = e[0] + lx * a + dx * k, zz = e[1] + lz * a + dz * k;
                    mnx = Math.min(mnx, xx); mxx = Math.max(mxx, xx); mnz = Math.min(mnz, zz); mxz = Math.max(mxz, zz);
                }
                int W = mxx - mnx + 1, Dd = mxz - mnz + 1;
                if (!(inside(mnx - 3, mnz - 3) && inside(mnx + W + 3, mnz + Dd + 3))) continue;
                int gmin = Integer.MAX_VALUE, gmax = Integer.MIN_VALUE; boolean wetAny = false;
                for (int xx = mnx; xx < mnx + W; xx++) for (int zz = mnz; zz < mnz + Dd; zz++) { int h = gl(xx, zz); gmin = Math.min(gmin, h); gmax = Math.max(gmax, h); if (wet(xx, zz)) wetAny = true; }
                if (wetAny) continue;
                if (gmax - e[2] > 2) continue;
                int fy = gmax - 1, found = fy - gmin;
                if (found > 8) continue;   // LIMIT_STILT: at most 8 on legs
                Lot l = new Lot();
                l.x0 = mnx; l.z0 = mnz; l.w = W; l.d = Dd; l.st = st; l.fy = fy; l.stilts = found > 4; l.score = Math.abs(t) * 0.5 + rng.nextDouble() * 3;
                cands.add(l);
            }
        }
        cands.sort(Comparator.comparingDouble(l -> l.score));
        int n = placeHouses(cands, 8, new int[]{ax, az}, "house");
        final int fex = ex, fez = ez;
        int n2 = placeHouses(candidates(ax, az, 8, 26, 400, false, 5, (xx, zz) -> ((xx - fex) * dx + (zz - fez) * dz) < -6), 4, new int[]{ax, az}, "house");
        int[] fb = shelf(ex + dx * 20, ez + dz * 20, 12, 0, gl(ex + dx * 20, ez + dz * 20), 2, (xx, zz) -> ((xx - fex) * dx + (zz - fez) * dz) < 8);
        int n3 = 0;
        if (fb != null) {
            int qx = fb[0], qz = fb[1], hh = gl(qx, qz);
            Map<Long, Integer> tgt = new HashMap<>();
            for (int a = -2; a <= 2; a++) for (int bb = -2; bb <= 2; bb++) { if (isBlocked(qx + a, qz + bb)) continue; cell(qx + a, qz + bb, hh, false, "plaza", null); tgt.put(xz(qx + a, qz + bb), hh); }
            List<Cell> p = route(ax, az + 5, centre[1] - 1, 4, null, null, 120000, tgt);
            if (p != null) { lay(p, 1, "street"); notes.add("way down the face: " + p.size() + " cells"); } else notes.add("no way down the face");
            streets.putAll(tgt);
            if (p != null) n3 = placeHouses(candidates(qx, qz, 5, 22, 400, false, 5, (xx, zz) -> ((xx - fex) * dx + (zz - fez) * dz) > 8), 4, new int[]{qx, qz}, "house");
        }
        notes.add(n + " edge houses, " + n2 + " on the top, " + n3 + " at the foot");
        for (int t : ts) {
            int[] e = edge.get(t);
            if (!isBlocked(e[0], e[1]) && !isBlocked(e[0] - dx, e[1] - dz)) { crane(e[0] - dx, e[1] - dz, gl(e[0] - dx, e[1] - dz), dx, dz, 3, 6); break; }
        }
        return true;
    }

    // ------------------------------------------------------------------ illager-razed (variants.py)
    private static final java.util.regex.Pattern WOOD = java.util.regex.Pattern.compile("^minecraft:(?:\\w+?)_(log|wood|planks|stairs|slab|fence|fence_gate|door|trapdoor|button|pressure_plate|sign|wall_sign)(\\[.*\\])?$");
    private static final Set<String> GONE = Set.of("door", "trapdoor", "fence_gate", "button", "pressure_plate", "sign", "wall_sign");

    String scorch(String n) {
        if (n.equals(AIR)) return n;
        String base = n.contains("[") ? n.substring(0, n.indexOf('[')) : n, props = n.substring(base.length());
        if (base.equals("minecraft:lantern") || base.equals("minecraft:torch") || base.equals("minecraft:flower_pot") || base.endsWith("_bed") || base.endsWith("_banner") || base.endsWith("_carpet")) return AIR;
        java.util.regex.Matcher m = WOOD.matcher(n);
        if (!m.matches()) return n;
        String kind = m.group(1);
        if (GONE.contains(kind)) return AIR;
        if (kind.equals("planks") && rng.nextDouble() < 0.18) return "minecraft:coal_block";
        if ((kind.equals("log") || kind.equals("wood")) && rng.nextDouble() < 0.3) return "minecraft:stripped_dark_oak_log" + props;
        return "minecraft:dark_oak_" + switch (kind) { case "log", "wood" -> "log"; case "planks" -> "planks"; case "stairs" -> "stairs"; case "slab" -> "slab"; default -> "fence"; } + props;
    }

    private void scorchOp(long k, Op o) {
        if (o.kind == 0) ops.put(k, new Op(scorch(o.state), 0));
    }

    /** block id of a plan state string ("minecraft:oak_log[axis=y]" -> "minecraft:oak_log") */
    private static String idOf(String state) { int i = state.indexOf('['); return i < 0 ? state : state.substring(0, i); }

    /**
     * The Tradewind Lib ruin model ({@link RuinRules}) over one house / mill / tower box: damage is per wall segment (a smooth field over the ground
     * plan), counted from each column's own base, so posts, lower walls and masonry stay at a height that varies smoothly, roofs, upper floors and doors
     * go, timber is charred, and a retaining wall (masonry with terrain beside it) is never cut. Nothing is removed below a kept block;
     * {@link #supportPass} then drops what the building itself left hanging.
     */
    private void razePiece(Rec p) {
        final int x0 = p.x0 - 1, z0 = p.z0 - 1, w = p.x1 - p.x0 + 3, d = p.z1 - p.z0 + 3;
        int[] lowest = new int[w * d];
        boolean[] sup = new boolean[w * d];
        java.util.Arrays.fill(lowest, Integer.MIN_VALUE);
        for (int x = x0; x < x0 + w; x++) for (int z = z0; z < z0 + d; z++) {
            if (streets.containsKey(xz(x, z))) continue;
            for (int y = p.y0 - 2; y < p.y1 + 4; y++) {
                Op o = ops.get(key(x, y, z));
                if (o == null || o.kind != 0 || o.state.equals(AIR)) continue;
                lowest[(x - x0) * d + (z - z0)] = y;
                Op below = ops.get(key(x, y - 1, z));
                sup[(x - x0) * d + (z - z0)] = below == null ? terrainAt(x, y - 1, z) : below.kind != 0;
                break;
            }
        }
        int[] base = RuinRules.columnBases(w, d, lowest, sup);
        for (int x = x0; x < x0 + w; x++) for (int z = z0; z < z0 + d; z++) {
            int b = base[(x - x0) * d + (z - z0)];
            if (b == Integer.MIN_VALUE) continue;
            boolean cut = false;   // a load-bearing block of this column is gone: nothing above it stays
            boolean belowStruct = true;   // the cell below is load-bearing (a lintel has an open cell below it)
            for (int y = p.y0 - 2; y < p.y1 + 4; y++) {
                long k = key(x, y, z); Op o = ops.get(k);
                if (o == null || o.kind != 0 || o.state.equals(AIR)) { belowStruct = o != null && o.kind != 0 || o == null && terrainAt(x, y, z); continue; }
                RuinRules.Family f = RuinRules.family(idOf(o.state));
                boolean hanging = !belowStruct && y > b;
                belowStruct = RuinRules.structural(f);
                boolean terrace = RuinRules.isStone(f) && (terrainAt(x + 1, y, z) || terrainAt(x - 1, y, z) || terrainAt(x, y, z + 1) || terrainAt(x, y, z - 1));
                RuinRules.Act act = cut && !terrace ? RuinRules.Act.REMOVE : RuinRules.razeAct(ruinSeed, x, y, z, f, y - b, RuinRules.RUINED, RuinRules.Climate.TEMPERATE, terrace, hanging);
                if (act == RuinRules.Act.REMOVE && RuinRules.structural(f)) cut = true;
                // doors, lanterns, beds: gone even at the foot (the plan's own list); everything else follows the model
                if (act == RuinRules.Act.REMOVE || scorch(o.state).equals(AIR)) ops.remove(k);
                else scorchOp(k, o);
            }
        }
    }

    /** terrain (not cut by the plan, not water) carries a block placed at (x, y, z)? */
    private boolean terrainAt(int x, int y, int z) {
        return !ops.containsKey(key(x, y, z)) && y <= gl(x, z) && !wet(x, z);
    }

    /** seed of the ruin model's damage field (mixed with the village centre in illagerRazed): the same plan razes the same way */
    long ruinSeed = 0x52414345L;

    private static final java.util.regex.Pattern NO_CARRY = java.util.regex.Pattern.compile("carpet|banner|torch|lantern|chain|sign|campfire|vine|button|pot$|_door|trapdoor");

    /** may this op's block carry another on top of it? (air, carpets, torches... do not) */
    static boolean carries(String state) { return !state.equals(AIR) && !NO_CARRY.matcher(state).find(); }

    /**
     * Support pass over the razed plan (nothing floats), the Lib's connection rule ({@code RuinRules.prune}): every carrying block of {@code eval} (op keys)
     * must be 26-connected (the way the floating-fragment metric counts) to terrain, a column op (foundation / post, which fill down to real ground when
     * placed) or a carrying block outside {@code eval}. Blocks that fail are removed from the plan. Carpets, torches, banners and the like neither carry nor
     * connect. Returns how many blocks were removed.
     */
    int supportPass(Set<Long> eval) {
        if (eval.isEmpty()) return 0;
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        for (long k : eval) {
            int x = net.minecraft.core.BlockPos.getX(k), y = net.minecraft.core.BlockPos.getY(k), z = net.minecraft.core.BlockPos.getZ(k);
            x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y); z0 = Math.min(z0, z); z1 = Math.max(z1, z);
        }
        return RuinRules.prune(new RuinRules.Voxels() {
            public boolean fabric(int x, int y, int z) {
                long k = key(x, y, z); Op o = ops.get(k);
                return o != null && o.kind == 0 && carries(o.state) && eval.contains(k);
            }
            public boolean anchor(int x, int y, int z) {
                long k = key(x, y, z); Op o = ops.get(k);
                if (o == null) return terrainAt(x, y, z);
                return o.kind != 0 || (carries(o.state) && !eval.contains(k));
            }
            public void remove(int x, int y, int z) { ops.remove(key(x, y, z)); }
        }, x0, y0, z0, x1, y1, z1);
    }

    Set<Long> boxColumns(Rec p, int margin) {
        Set<Long> out = new HashSet<>();
        for (long k : ops.keySet()) {
            int x = net.minecraft.core.BlockPos.getX(k), y = net.minecraft.core.BlockPos.getY(k), z = net.minecraft.core.BlockPos.getZ(k);
            if (x >= p.x0 - margin && x <= p.x1 + margin && z >= p.z0 - margin && z <= p.z1 + margin && y >= p.y0 - 2) out.add(k);
        }
        return out;
    }

    /** the gorge village after illagers took the crossing (gorge only). */
    boolean illagerRazed() {
        if (gInfo == null) return false;
        int ax = gInfo[0], az = gInfo[1], gx = gInfo[2], gz = gInfo[3], sA = gInfo[4], sB = gInfo[5], D = gInfo[6], fl = gInfo[7], sg = gInfo[8], sr = gInfo[9];
        ruinSeed ^= ((long) cx * 0x9E3779B97F4A7C15L) ^ ((long) cz * 0xC2B2AE3D27D4EB4FL);
        int lo = Math.min(sA, sB), hi = Math.max(sA, sB), m = (lo + hi) / 2, w = Math.max(3, (hi - lo) / 4);
        // bridge: middle blown out back to the original terrain, scorched stubs at both ends
        int[][] torn = new int[2][11];           // how far each row of the deck is torn back, on either side: a ragged edge, and no column left standing by itself beyond it
        for (int[] t : torn) for (int k = 0; k < 11; k++) t[k] = w + rng.nextInt(3) - 1;
        for (int s = lo - 3; s <= hi + 3; s++) for (int u = -5; u <= 5; u++) {
            int xx = gx + ax * s - az * u, zz = gz + az * s + ax * u;
            boolean blow = Math.abs(s - m) <= torn[s < m ? 0 : 1][u + 5];
            for (Long k : new ArrayList<>(ops.keySet())) {
                int kx = net.minecraft.core.BlockPos.getX(k), kz = net.minecraft.core.BlockPos.getZ(k), ky = net.minecraft.core.BlockPos.getY(k);
                if (kx != xx || kz != zz || ky < fl - 1) continue;
                Op o = ops.get(k);
                if (blow) ops.remove(k);
                else if (ky > D && rng.nextDouble() < 0.28 && o.state.contains("stairs")) ops.put(k, new Op(AIR, 0));
                else scorchOp(k, o);
            }
            if (blow) streets.remove(xz(xx, zz));
        }
        for (int s : new int[]{m - w - 2, m + w + 2}) for (int u = -2; u <= 2; u++)
            for (int y = D + 1; y <= D + 2; y++) put(gx + ax * s - az * u, y, gz + az * s + ax * u, B("spruce_fence"));
        for (int i = 0; i < 14; i++) {
            int s = m - w - 2 + rng.nextInt(2 * w + 5), u = rng.nextInt(9) - 4;
            int xx = gx + ax * s - az * u, zz = gz + az * s + ax * u;
            if (wet(xx, zz)) continue;
            propFoot(xx, zz, gl(xx, zz));
            put(xx, gl(xx, zz) + 1, zz, B(pick(new String[]{"dark_oak_planks", "cobblestone", "spruce_fence", "dark_oak_log"})));
        }
        notes.add("bridge blown: s " + (m - w) + ".." + (m + w) + " of " + lo + ".." + hi);
        for (Rec p : new ArrayList<>(pieces)) {
            if (p.kind.equals("house") || p.kind.equals("mill") || p.kind.equals("tower")) razePiece(p);
        }
        int lost = 0;
        for (Rec p : new ArrayList<>(pieces))
            if (p.kind.equals("house") || p.kind.equals("mill") || p.kind.equals("tower")) lost += supportPass(boxColumns(p, 1));
        Map<Long, Op> before = new HashMap<>(ops);   // the camp props below are checked against what stands now
        // illager camp at the main bridgehead: palisade across the shelf (the street cells are the gate), tents, campfire, stores
        int s = sr + sg * 8, n = 0, hr = gInfo[10];
        for (int u = -10; u <= 10; u++) {
            int xx = gx + ax * s - az * u, zz = gz + az * s + ax * u;
            if (streets.containsKey(xz(xx, zz)) || wet(xx, zz) || !inside(xx, zz, 1) || Math.abs(gl(xx, zz) - hr) > 6) continue;
            int y = gl(xx, zz) + 1;
            if (at(xx, y, zz) != null && !at(xx, y, zz).equals(AIR)) continue;
            boolean pst = u % 2 == 0;
            if (pst) post(xx, zz, y + 3, "spruce_log");   // footing + logs, resolved on the real ground when placed
            else { propFoot(xx, zz, y - 1); for (int k = 0; k < 2; k++) put(xx, y + k, zz, B("spruce_fence")); }
            n++;
        }
        for (int i = 0; i < 2; i++) {
            int side = i == 0 ? -1 : 1, mnx = Integer.MAX_VALUE, mnz = Integer.MAX_VALUE;
            for (int k = 1; k <= 4; k++) for (int u : new int[]{2, 3, 4}) {
                int xx = gx + ax * (sr + sg * k) - az * side * u, zz = gz + az * (sr + sg * k) + ax * side * u;
                mnx = Math.min(mnx, xx); mnz = Math.min(mnz, zz);
            }
            tent(mnx, mnz, D + 1, ax != 0, i == 0 ? "gray" : "brown");
        }
        { int cfx = gx + ax * (sr + sg * 5) + az * 3, cfz = gz + az * (sr + sg * 5) - ax * 3; propFoot(cfx, cfz, D); put(cfx, D + 1, cfz, B("campfire")); }
        int[][] st = {{6, -3, 0}, {5, 3, 0}, {6, 3, 1}};
        for (int[] q : st) { int qx = gx + ax * (sr + sg * q[0]) - az * q[1], qz = gz + az * (sr + sg * q[0]) + ax * q[1]; propFoot(qx, qz, D); put(qx, D + 1, qz, B(q[2] == 0 ? "barrel" : "hay_block")); }
        Set<Long> props = new HashSet<>();
        for (Map.Entry<Long, Op> e : ops.entrySet()) if (!e.getValue().equals(before.get(e.getKey()))) props.add(e.getKey());
        lost += supportPass(props);
        Set<Long> everything = new HashSet<>();   // and once over the whole razed plan: nothing anywhere hangs
        for (Map.Entry<Long, Op> e : ops.entrySet()) if (e.getValue().kind == 0) everything.add(e.getKey());
        lost += supportPass(everything);
        notes.add("camp: palisade " + n + " cells, 2 tents; support pass dropped " + lost + " unsupported blocks");
        return true;
    }
}
