package io.github.connerkward.cliffvillages;

import io.github.connerkward.tradewindlib.CoarseExistence;

import io.github.connerkward.tradewindlib.SupportTaper;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;

import java.util.*;

/**
 * {@code tradewind_cliff_villages:rugged_village}: bridge settlements on rugged real terrain (canyon, wet gorge, cliff and waterfall as one family),
 * a port of tools/rugged-villages (DECISIONS 2026-12-09). {@code variant}: gorge, waterfall, cliff, terrace, gorge_illager_razed.
 * Off by default ({@code ruggedVillages}; the razed variant also needs {@code ruggedIllagerRazed}).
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
        private int[] samp(int gx, int gz) {
            return cache.computeIfAbsent(RuggedPlan.xz(gx, gz), k -> {
                int x = gx * G, z = gz * G;
                int fl = gen.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, ha, rs) - 1;
                int sf = gen.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, ha, rs) - 1;
                return new int[]{fl, sf};
            });
        }
        /** biome path of the nearest sample's column (e.g. "river", "stony_peaks") */
        @Override public String biome(int x, int z) {
            int gx = Math.floorDiv(x + G / 2, G), gz = Math.floorDiv(z + G / 2, G);
            return biomes.computeIfAbsent(RuggedPlan.xz(gx, gz), k -> {
                int y = samp(gx, gz)[0];
                var h = gen.getBiomeSource().getNoiseBiome(gx * G >> 2, y >> 2, gz * G >> 2, rs.sampler());
                return h.unwrapKey().map(r -> r.location().getPath()).orElse("");
            });
        }
        private double lerp(int x, int z, int i) {
            int gx = Math.floorDiv(x, G), gz = Math.floorDiv(z, G);
            double fx = (x - gx * G) / (double) G, fz = (z - gz * G) / (double) G;
            return (samp(gx, gz)[i] * (1 - fx) + samp(gx + 1, gz)[i] * fx) * (1 - fz) + (samp(gx, gz + 1)[i] * (1 - fx) + samp(gx + 1, gz + 1)[i] * fx) * fz;
        }
        private int[] near(int x, int z) { return samp(Math.floorDiv(x + G / 2, G), Math.floorDiv(z + G / 2, G)); }
        int rawGround(int x, int z) { return samp(Math.floorDiv(x, G), Math.floorDiv(z, G))[0]; }
        @Override public int ground(int x, int z) { return (int) Math.floor(lerp(x, z, 0) + 0.5); }
        @Override public boolean wet(int x, int z) { int[] c = near(x, z); return c[1] > c[0]; }
        @Override public int wtop(int x, int z) { return near(x, z)[1]; }
    }

    static RuggedPlan plan(RuggedPlan.Terrain T, String variant, int cx, int cz, long seed) {
        List<String> why = new ArrayList<>();
        RuggedPlan p = RuggedPlan.plan(T, variant, cx, cz, seed, why);
        if (p == null) CliffVillages.LOG.info("[canaltowns] rugged {}: {}", variant, why);
        return p;
    }

    /** Hard bound on distinct 4-block grid samples (x 2 getBaseHeight) one start reads; see RuggedBudgetTest for the measured worst cases. */
    static final int MAX_SAMPLES = 6000;

    /** Rugged sites are pure terrain: the switch and the roll are all that is cheap. */
    @Override
    public boolean coarseExists(GenerationContext ctx) {
        if (!CliffVillages.ruggedOn(variant.equals("gorge_illager_razed"))) return false;
        WorldgenRandom roll = new WorldgenRandom(new LegacyRandomSource(0L));
        roll.setLargeFeatureWithSalt(ctx.seed(), ctx.chunkPos().x, ctx.chunkPos().z, 0x2a99ed + variant.hashCode());
        return roll.nextDouble() < CliffVillages.ruggedChance();
    }

    @Override
    protected Optional<GenerationStub> findGenerationPoint(GenerationContext ctx) {
        boolean razed = variant.equals("gorge_illager_razed");
        if (!CliffVillages.ruggedOn(razed)) return Optional.empty();
        WorldgenRandom roll = new WorldgenRandom(new LegacyRandomSource(0L));
        roll.setLargeFeatureWithSalt(ctx.seed(), ctx.chunkPos().x, ctx.chunkPos().z, 0x2a99ed + variant.hashCode());
        if (roll.nextDouble() >= CliffVillages.ruggedChance()) return Optional.empty();
        int cx = ctx.chunkPos().getMiddleBlockX(), cz = ctx.chunkPos().getMiddleBlockZ();
        long seed = ctx.seed() ^ ctx.chunkPos().toLong() * 0x9E3779B97F4A7C15L;
        // Country Roads' oracle (FastHeights active): no highland village is announced. A rugged site is pure terrain (a gorge, fall, face or
        // slope), so there is no biome-only answer to give; the oracle scan must cost 0 height samples, and these structures are not
        // #minecraft:village, so roads never targeted them (they are placed by their own structure set).
        if (HeightMode.mode(ctx.heightAccessor()) != 0) return Optional.empty();
        long t0 = System.currentTimeMillis();
        SupportTaper.fillDepth = CliffVillages.supportFillDepth();
        Noise noise = new Noise(ctx);
        String vkey = variant + "@" + ctx.chunkPos().toLong();
        if (noise.memo.noSite.containsKey(vkey)) return Optional.empty();
        RuggedBudget bud = new RuggedBudget(noise, MAX_SAMPLES);
        RuggedPlan p;
        try { p = RuggedSites.reliefPossible(bud, variant, cx, cz) ? plan(bud, variant, cx, cz, seed) : null; }
        catch (RuggedBudget.Exceeded e) {
            CliffVillages.LOG.info("[canaltowns] rugged {} at chunk {}: over {} grid samples, no site", variant, ctx.chunkPos(), MAX_SAMPLES);
            p = null;
        }
        if (p == null) { noise.memo.trim(); noise.memo.noSite.put(vkey, Boolean.TRUE); }
        CliffVillages.LOG.info("[canaltowns] rugged {} at chunk {}: {} ({} ms, {} columns)", variant, ctx.chunkPos(), p == null ? "no site" : "planned", System.currentTimeMillis() - t0, bud.samples());
        if (p == null) return Optional.empty();
        List<RuggedPiece> pieces = RuggedPiece.fromPlan(p);
        if (pieces.isEmpty()) return Optional.empty();
        CliffVillages.LOG.info("[canaltowns] rugged {} at chunk {}: {} pieces; {}", variant, ctx.chunkPos(), pieces.size(), p.notes);
        int[] c = p.centre != null ? p.centre : new int[]{cx, 64, cz};
        return Optional.of(new GenerationStub(new BlockPos(c[0], c[1], c[2]), b -> pieces.forEach(b::addPiece)));
    }
}
