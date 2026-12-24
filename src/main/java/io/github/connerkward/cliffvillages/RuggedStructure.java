package io.github.connerkward.cliffvillages;

import io.github.connerkward.tradewindlib.CoarseExistence;
import io.github.connerkward.tradewindlib.siting.SitePipeline;
import io.github.connerkward.tradewindlib.siting.Verdict;
import io.github.connerkward.tradewindlib.streams.Falls;
import io.github.connerkward.tradewindlib.streams.NoPlan;
import io.github.connerkward.tradewindlib.streams.StreamsPlan;
import io.github.connerkward.tradewindlib.streams.StreamsPlans;

import io.github.connerkward.tradewindlib.SupportTaper;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;

import java.util.*;

/**
 * {@code tradewind_cliff_villages:rugged_village}: bridge settlements on rugged real terrain (canyon, wet gorge, cliff and waterfall as one family),
 * a port of tools/rugged-villages (DECISIONS 2026-12-09). {@code variant}: gorge, waterfall, cliff, terrace, gorge_illager_razed.
 * On by default ({@code ruggedVillages}; the razed variant {@code ruggedIllagerRazed}).
 */
public final class RuggedStructure extends Structure implements CoarseExistence {
    public static final MapCodec<RuggedStructure> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            settingsCodec(i), Codec.STRING.fieldOf("variant").forGetter(s -> s.variant)).apply(i, RuggedStructure::new));

    final String variant;

    public RuggedStructure(StructureSettings settings, String variant) { super(settings); this.variant = variant; }

    @Override public StructureType<?> type() { return CliffVillages.RUGGED.get(); }

    /**
     * noise-only terrain, sampled every {@value #G} blocks and interpolated: the real noise costs ms per column with Tectonic, and a
     * village reads ~10k columns. Ground = ocean floor top, water from the world-surface heightmap; wet = the nearest sample's.
     * Footings are column ops resolved at placement, so the interpolation error never leaves a hanging block.
     */
    static final class Noise implements RuggedPlan.Terrain {
        static final int G = 4;
        final net.minecraft.world.level.chunk.ChunkGenerator gen;
        final net.minecraft.world.level.LevelHeightAccessor ha;
        final net.minecraft.world.level.levelgen.RandomState rs;
        final Map<Long, int[]> cache;
        final Map<Long, String> biomes;
        final RuggedMemo.Level memo;
        Noise(GenerationContext ctx) { this(ctx.chunkGenerator(), ctx.heightAccessor(), ctx.randomState()); }
        Noise(net.minecraft.world.level.chunk.ChunkGenerator gen, net.minecraft.world.level.LevelHeightAccessor ha, net.minecraft.world.level.levelgen.RandomState rs) {
            this.gen = gen; this.ha = ha; this.rs = rs;
            this.memo = RuggedMemo.get(rs, HeightMode.mode(ha));   // samples shared across variants and probes (same noise, same height source)
            this.cache = memo.samples; this.biomes = memo.biomes;
        }
        /**
         * {fl, sf}: the OCEAN_FLOOR_WG height is read at once (ground, biome and floor need only it); the WORLD_SURFACE_WG height (wet, wtop)
         * is filled on first use by {@link #surf}, so the dense ground/biome scans pay one getBaseHeight per column, not two. Same values as before.
         */
        private int[] samp(int gx, int gz) {
            return cache.computeIfAbsent(RuggedPlan.xz(gx, gz), k ->
                new int[]{gen.getBaseHeight(gx * G, gz * G, Heightmap.Types.OCEAN_FLOOR_WG, ha, rs) - 1, Integer.MIN_VALUE});
        }
        private int surf(int[] c, int gx, int gz) {
            int sf = c[1];
            if (sf == Integer.MIN_VALUE) { sf = gen.getBaseHeight(gx * G, gz * G, Heightmap.Types.WORLD_SURFACE_WG, ha, rs) - 1; c[1] = sf; }   // deterministic: a racing thread writes the same value
            return sf;
        }
        /** biome path of the nearest sample's column (e.g. "river", "stony_peaks") */
        @Override public String biome(int x, int z) {
            int gx = Math.floorDiv(x + G / 2, G), gz = Math.floorDiv(z + G / 2, G);
            return biomes.computeIfAbsent(RuggedPlan.xz(gx, gz), k -> {
                int y = samp(gx, gz)[0];
                var h = gen.getBiomeSource().getNoiseBiome(gx * G >> 2, y >> 2, gz * G >> 2, rs.sampler());
                String path = h.unwrapKey().map(r -> r.location().getPath()).orElse("");
                if (!path.isEmpty()) SCORES.put(path, io.github.connerkward.tradewindlib.VillageBiome.score(h));
                return path;
            });
        }
        /** biome path -> darkness score, filled as biomes are sampled (MM-D587) */
        static final Map<String, Double> SCORES = new java.util.concurrent.ConcurrentHashMap<>();
        @Override public double darkness(String biomePath) { return SCORES.getOrDefault(biomePath, Double.NaN); }
        private double lerp(int x, int z) {
            int gx = Math.floorDiv(x, G), gz = Math.floorDiv(z, G);
            double fx = (x - gx * G) / (double) G, fz = (z - gz * G) / (double) G;
            return (samp(gx, gz)[0] * (1 - fx) + samp(gx + 1, gz)[0] * fx) * (1 - fz) + (samp(gx, gz + 1)[0] * (1 - fx) + samp(gx + 1, gz + 1)[0] * fx) * fz;
        }
        private int nearFloor(int x, int z) { return samp(Math.floorDiv(x + G / 2, G), Math.floorDiv(z + G / 2, G))[0]; }
        private int nearSurf(int x, int z) {
            int gx = Math.floorDiv(x + G / 2, G), gz = Math.floorDiv(z + G / 2, G);
            return surf(samp(gx, gz), gx, gz);
        }
        int rawGround(int x, int z) { return samp(Math.floorDiv(x, G), Math.floorDiv(z, G))[0]; }
        /**
         * Streams overlay (design 2026-12-16 s2.3, "fused terrain"): a column inside a PLANNED channel is wet at the plan's water y, and its ground is the bed,
         * because the noise heights cannot see what Streams carves later. Needs the optional Streams plan; with no plan every call falls through to the noise.
         */
        private final StreamsPlan plan = StreamsPlans.current();
        private int planWater(int x, int z) {
            if (plan instanceof NoPlan) return Integer.MIN_VALUE;
            StreamsPlan.Cell c = plan.cell(x, z);
            return c == null ? Integer.MIN_VALUE : (int) Math.round(c.waterY());
        }
        @Override public int ground(int x, int z) {
            int g = (int) Math.floor(lerp(x, z) + 0.5), w = planWater(x, z);
            return w == Integer.MIN_VALUE ? g : Math.min(g, w - 1);
        }
        @Override public boolean wet(int x, int z) { if (planWater(x, z) != Integer.MIN_VALUE) return true; return nearSurf(x, z) > nearFloor(x, z); }
        @Override public int wtop(int x, int z) { int w = planWater(x, z); return w != Integer.MIN_VALUE ? w : nearSurf(x, z); }
        @Override public int channelY(int x, int z) { return planWater(x, z); }
        @Override public int seaLevel() { return gen.getSeaLevel(); }
        /** nearest sample's floor: the same sample {@link #wet} reads (ground() interpolates the 4-block grid and can disagree with it at a step) */
        @Override public int floor(int x, int z) { int w = planWater(x, z); int f = nearFloor(x, z); return w == Integer.MIN_VALUE ? f : Math.min(f, w - 1); }
        @Override public List<Falls.Fall> plannedFalls(int minX, int minZ, int maxX, int maxZ) {
            return plan.ready(minX, minZ, maxX, maxZ) ? plan.falls(minX, minZ, maxX, maxZ) : List.of();
        }
    }

    static RuggedPlan plan(RuggedPlan.Terrain T, String variant, int cx, int cz, long seed) {
        List<String> why = new ArrayList<>();
        RuggedPlan p = RuggedPlan.plan(T, variant, cx, cz, seed, why);
        if (p == null) CliffVillages.LOG.info("[canaltowns] rugged {}: {}", variant, why);
        return p;
    }

    /** true when the biome at (x, sea level, z) is #minecraft:is_ocean (covers deep ocean) */
    static boolean oceanAt(GenerationContext ctx, int x, int z, int sea) {
        return ctx.biomeSource().getNoiseBiome(x >> 2, sea >> 2, z >> 2, ctx.randomState().sampler()).is(net.minecraft.tags.BiomeTags.IS_OCEAN);
    }

    /** Hard bound on distinct 4-block grid samples (x 2 getBaseHeight) one start reads; see RuggedBudgetTest for the measured worst cases. */
    static final int MAX_SAMPLES = 6000;
    /** a mining town spans a whole hillside (summit to dressing yard, ~200 x 200): its own bound */
    static final int MAX_SAMPLES_MINE = 9000;

    boolean mine() { return variant.startsWith("mine"); }
    boolean on() { return mine() ? CliffVillages.mineOn() : CliffVillages.ruggedOn(variant.equals("gorge_illager_razed")); }
    double chance() { return mine() ? CliffVillages.mineChance() : CliffVillages.ruggedChance(); }

    /**
     * Would this start really get a village? Rival test of the major-structure spacing (Tradewind Lib RivalExistence): the switch, the roll, then the same
     * site search the start itself runs ({@link #site}), so a rugged placement counts as a rival only where a village really stands. Before 1.4.1 this was
     * the switch and the roll alone, so every rolled rugged placement in range vetoed real towns (gen8: CTOV/vanilla plains at 2464,-879 and others,
     * blockers that never generated; docs/experiments/2026-12-16-gen8-few-towns.md). Cost: the start's own bounded search ({@link #MAX_SAMPLES} grid
     * samples, flat cells ~350), memoised per chunk by the caller; the samples land in the shared {@link RuggedMemo}, so the start's own search later reads
     * them back (and a "no site" verdict is reused outright).
     */
    @Override
    public boolean coarseExists(GenerationContext ctx) {
        if (!on()) return false;
        WorldgenRandom roll = new WorldgenRandom(new LegacyRandomSource(0L));
        roll.setLargeFeatureWithSalt(ctx.seed(), ctx.chunkPos().x, ctx.chunkPos().z, 0x2a99ed + variant.hashCode());
        if (roll.nextDouble() >= chance()) return false;
        String planVariant = variant;
        if (mine()) {
            RuggedSites.mineMinRelief = CliffVillages.mineRelief();
            if (roll.nextDouble() < CliffVillages.mineAbandoned()) planVariant = "mine_abandoned";
        }
        if (variant.equals("waterfall") && !CliffVillages.forced()) {
            // no Streams plan for the window yet: the fall cannot be checked, so the rival counts (never hide a real rival); the start itself waits for the plan
            int cx = ctx.chunkPos().getMiddleBlockX(), cz = ctx.chunkPos().getMiddleBlockZ(), w = RuggedSites.FALL_WINDOW;
            if (!StreamsPlans.current().ready(cx - w, cz - w, cx + w, cz + w)) return true;
        }
        return site(ctx, planVariant, false) != null;
    }

    @Override
    protected Optional<GenerationStub> findGenerationPoint(GenerationContext ctx) {
        if (!on()) return Optional.empty();
        WorldgenRandom roll = new WorldgenRandom(new LegacyRandomSource(0L));
        roll.setLargeFeatureWithSalt(ctx.seed(), ctx.chunkPos().x, ctx.chunkPos().z, 0x2a99ed + variant.hashCode());
        if (roll.nextDouble() >= chance()) return Optional.empty();
        String planVariant = variant;
        if (mine()) {
            RuggedSites.mineMinRelief = CliffVillages.mineRelief();
            if (roll.nextDouble() < CliffVillages.mineAbandoned()) planVariant = "mine_abandoned";
        }
        // Country Roads' oracle (FastHeights active): no highland village is announced. A rugged site is pure terrain (a gorge, fall, face or
        // slope), so there is no biome-only answer to give; the oracle scan must cost 0 height samples. The mining town is #minecraft:village (MM-D624) and answers
        // the oracle with a cheap stub below; the other rugged villages are not in the tag, so roads never targeted them (they are placed by their own structure set).
        if (HeightMode.mode(ctx.heightAccessor()) != 0) {
            // MM-D624: a mining town is a village (#minecraft:village), so the oracle must be able to announce it. Its cheap test runs on predicted terrain, where the real
            // site search (thousands of height samples) is too dear, so it answers on the checks that need none: the switch, the roll, the sea gate and the biome, with
            // a placeholder piece for the start's box. Caravan Roads (oracleRunsRealGenerate) then runs the real Structure.generate on real heights before it accepts the
            // start, and that result is memoised (RuggedMemo) for the world's own generation. The other rugged villages are not in the tag and stay out of the oracle.
            if (!mine()) return Optional.empty();
            int px = ctx.chunkPos().getMiddleBlockX(), pz = ctx.chunkPos().getMiddleBlockZ(), sea0 = ctx.chunkGenerator().getSeaLevel();
            if (!CliffVillages.forced() && oceanAt(ctx, px, pz, sea0)) return Optional.empty();
            BoundingBox box = new BoundingBox(px - 40, sea0, pz - 40, px + 40, sea0 + 40, pz + 40);
            RuggedPiece ph = new RuggedPiece(box, List.of(), new long[0], new int[0], new int[0], new int[0]);
            return Optional.of(new GenerationStub(new BlockPos(px, sea0, pz), b -> b.addPiece(ph)));
        }
        RuggedPlan p = mine() ? mineTown(ctx) : site(ctx, planVariant, true);
        if (p == null) return Optional.empty();
        if (mine()) planVariant = p.abandonedTown() ? "mine_abandoned" : "mine";
        List<RuggedPiece> pieces = RuggedPiece.fromPlan(p);
        if (pieces.isEmpty()) return Optional.empty();
        CliffVillages.LOG.info("[canaltowns] rugged {} at chunk {}: {} pieces; {}", planVariant, ctx.chunkPos(), pieces.size(), p.notes);
        if (p.mine != null) CliffVillages.LOG.info("[canaltowns] mine town {} at chunk {}: gate {} marks {}", planVariant, ctx.chunkPos(),
                p.gate == null ? "none" : p.gate[0] + "," + p.gate[4] + "," + p.gate[1], p.mine.marksText());
        int[] c = p.centre != null ? p.centre : new int[]{ctx.chunkPos().getMiddleBlockX(), 64, ctx.chunkPos().getMiddleBlockZ()};
        List<net.minecraft.world.level.levelgen.structure.StructurePiece> squatters = p.abandonedTown() ? squatters(ctx, p) : List.of();
        return Optional.of(new GenerationStub(new BlockPos(c[0], c[1], c[2]), b -> { pieces.forEach(b::addPiece); squatters.forEach(b::addPiece); }));
    }

    /** MM-401: illagers move into some played-out mining towns, as they do into razed villages (same share, Tradewind Lib): a camp beside the houses, a few in the streets. */
    private static List<net.minecraft.world.level.levelgen.structure.StructurePiece> squatters(GenerationContext ctx, RuggedPlan p) {
        List<BoundingBox> all = new ArrayList<>(), homes = new ArrayList<>();
        for (RuggedPlan.Rec r : p.pieces) {
            BoundingBox box = new BoundingBox(r.x0(), r.y0(), r.z0(), r.x1(), r.y1(), r.z1());
            all.add(box);
            if (MineTown.HOMES.contains(r.kind())) homes.add(box);
        }
        return BoundingBox.encapsulatingBoxes(homes).map(town -> io.github.connerkward.tradewindlib.IllagerHold.pieces(town, all, ctx.chunkGenerator(), ctx.randomState(),
                ctx.structureTemplateManager(), ctx.seed(), ctx.chunkPos(), ctx.heightAccessor())).orElse(List.of());
    }

    /** The mining town that starts in this chunk, with the switch, the roll and the powder-snow rule applied; null = none. {@link MineWorkings} asks the same question. */
    RuggedPlan mineTown(GenerationContext ctx) {
        if (!on()) return null;
        if (CliffVillages.forced()) return planMine(ctx);
        var mines = RuggedMemo.get(ctx.randomState(), HeightMode.mode(ctx.heightAccessor())).mines;
        Optional<RuggedPlan> known = mines.get(ctx.chunkPos().toLong());
        if (known == null) mines.put(ctx.chunkPos().toLong(), known = Optional.ofNullable(planMine(ctx)));
        return known.orElse(null);
    }

    private RuggedPlan planMine(GenerationContext ctx) {
        WorldgenRandom roll = new WorldgenRandom(new LegacyRandomSource(0L));
        roll.setLargeFeatureWithSalt(ctx.seed(), ctx.chunkPos().x, ctx.chunkPos().z, 0x2a99ed + variant.hashCode());
        if (roll.nextDouble() >= chance()) return null;
        RuggedSites.mineMinRelief = CliffVillages.mineRelief();
        String planVariant = roll.nextDouble() < CliffVillages.mineAbandoned() ? "mine_abandoned" : "mine";
        RuggedPlan p = site(ctx, planVariant, true);
        // MM-402 (Conner 2026-12-21): a mining town whose footprint would get powder snow is built played-out (mine_abandoned), not lived in
        if (p == null || planVariant.equals("mine_abandoned") || CliffVillages.forced()) return p;
        List<int[]> boxes = new ArrayList<>();
        for (RuggedPlan.Rec r : p.pieces) boxes.add(new int[]{r.x0(), r.z0(), r.x1(), r.z1()});
        if (!io.github.connerkward.tradewindlib.PowderSnow.affected(boxes, ctx.chunkGenerator(), ctx.randomState(), ctx.heightAccessor())) return p;
        RuggedPlan q = site(ctx, "mine_abandoned", true);
        CliffVillages.LOG.info("[canaltowns] mine town at chunk {} would stand on powder snow: {}", ctx.chunkPos(), q != null ? "built played-out (mine_abandoned)" : "no site as mine_abandoned, none built");
        return q;
    }

    /** The river plan covers everything a site search reads round (x, z), or there are no planned rivers at all. */
    @Override
    public boolean settled(GenerationContext ctx) { return riversKnown(ctx.chunkPos().getMiddleBlockX(), ctx.chunkPos().getMiddleBlockZ()); }

    static boolean riversKnown(int x, int z) {
        StreamsPlan sp = StreamsPlans.current();
        return sp instanceof NoPlan || sp.ready(x - RIVER_REACH, z - RIVER_REACH, x + RIVER_REACH, z + RIVER_REACH);
    }
    private static final int RIVER_REACH = 240;

    /**
     * The site search shared by the start ({@code real}) and the rival test: sea gate (cheap half), the waterfall's S3 stream-want, the relief
     * prefilter, the bounded planner and the footprint sea gate. Null = no village here. {@code planVariant} is the rolled variant (mine_abandoned).
     */
    private RuggedPlan site(GenerationContext ctx, String planVariant, boolean real) {
        int cx = ctx.chunkPos().getMiddleBlockX(), cz = ctx.chunkPos().getMiddleBlockZ();
        long seed = ctx.seed() ^ ctx.chunkPos().toLong() * 0x9E3779B97F4A7C15L;
        int sea = ctx.chunkGenerator().getSeaLevel();
        // the rival test logs at debug: latest.log keeps one line per real start
        java.util.function.Consumer<String> log = real ? CliffVillages.LOG::info : CliffVillages.LOG::debug;
        // MM-D533 sea gate, cheap half: no rugged village from an ocean start chunk (a waterfall was nominated on the shore of the sea)
        if (!CliffVillages.forced() && oceanAt(ctx, cx, cz, sea)) return null;
        if (variant.equals("waterfall") && !CliffVillages.forced()) {
            // S3 stream-want (strict): a waterfall village needs a planned Streams fall within reach; without one it does not start (no fake fall, no consolation structure)
            StreamsPlan sp = StreamsPlans.current();
            int w = RuggedSites.FALL_WINDOW;
            Verdict v = SitePipeline.run("tradewind_cliff_villages:rugged_waterfall", ctx.chunkPos().toString(), List.of(SitePipeline.Rule.strict("S3 stream-want", () ->
                    !sp.ready(cx - w, cz - w, cx + w, cz + w) ? Verdict.unknown("S3 stream-want", "no Streams plan for the window (" + sp.name() + ")")
                    : sp.falls(cx - w, cz - w, cx + w, cz + w).isEmpty() ? Verdict.fail("S3 stream-want", "no planned fall (8+ drop within 24 blocks of channel, steps of 2+) within " + w + " blocks")
                    : Verdict.PASS)), log);
            if (v instanceof Verdict.Fail) return null;
        }
        long t0 = System.currentTimeMillis();
        SupportTaper.fillDepth = CliffVillages.supportFillDepth();
        Noise noise = new Noise(ctx);
        String vkey = variant + "@" + ctx.chunkPos().toLong();
        if (noise.memo.noSite.containsKey(vkey)) return null;
        // the same answer from an earlier session or another variant's search; never on Country Roads' predicted heights
        var none = HeightMode.mode(ctx.heightAccessor()) != 0 || CliffVillages.forced() ? null
                : io.github.connerkward.tradewindlib.WorldFacts.of(ctx.randomState()).table("no site " + variant + "/" + planVariant);
        if (none != null && none.get(ctx.chunkPos().toLong()) == 1) return null;
        int budget = mine() ? MAX_SAMPLES_MINE : MAX_SAMPLES;
        RuggedBudget bud = new RuggedBudget(noise, budget);
        List<String> refusals = new ArrayList<>();
        boolean rivers = riversKnown(cx, cz);   // asked first: the plan can come in while the search runs on what it had
        RuggedPlan p = RuggedSites.search(bud, variant, planVariant, cx, cz, seed, refusals);
        if (p == null && !refusals.isEmpty()) log.accept("[canaltowns] rugged " + planVariant + ": " + refusals);
        if (bud.over) log.accept("[canaltowns] rugged " + variant + " at chunk " + ctx.chunkPos() + ": over " + budget + " grid samples, no site");
        // "No site" is remembered only when it was found with the rivers known: Streams plans a place when its first chunk starts, and road planning asks long before (MM-383)
        if (p == null) { noise.memo.trim(); if (rivers) { noise.memo.noSite.put(vkey, Boolean.TRUE); if (none != null) none.put(ctx.chunkPos().toLong(), 1); } }
        log.accept("[canaltowns] rugged " + variant + " at chunk " + ctx.chunkPos() + ": " + (p == null ? "no site" : "planned") + " (" + (System.currentTimeMillis() - t0)
                + " ms, " + bud.samples() + " columns)" + (real ? "" : " [rival test]"));
        if (p == null) return null;
        if (!CliffVillages.forced()) {
            int[] pc = p.centre != null ? p.centre : new int[]{cx, 64, cz};
            String why = SeaGate.reject(p, noise, sea, oceanAt(ctx, pc[0], pc[2], sea));
            if (why != null) {
                log.accept("[canaltowns] rugged " + variant + " at chunk " + ctx.chunkPos() + ": sea gate, " + why);
                return null;
            }
        }
        return p;
    }
}
