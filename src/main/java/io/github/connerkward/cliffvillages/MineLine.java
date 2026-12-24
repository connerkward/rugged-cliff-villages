package io.github.connerkward.cliffvillages;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureType;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.IntBinaryOperator;

/**
 * {@code tradewind_cliff_villages:mine_line} (MM-173, Conner 2026-12-24): an ore line for a mining town, down another side of its hill, with a tunnel from the stair
 * behind the adit. Rope Unify plans and builds it; without that mod, or without room on the hill, the town has none. Starts where the town does, as
 * {@link MineWorkings} does, and is a structure of its own for the same reason.
 */
public final class MineLine extends Structure {
    public static final MapCodec<MineLine> CODEC = simpleCodec(MineLine::new);
    private static final Method BUILD = find();
    private final RuggedStructure town;

    public MineLine(StructureSettings settings) { super(settings); this.town = new RuggedStructure(settings, "mine"); }

    private static Method find() {
        if (!net.neoforged.fml.ModList.get().isLoaded("tradewind_ropeway_carts")) return null;
        try {
            return Class.forName("io.github.connerkward.ropeunify.oreline.OreLines").getMethod("fromMine", net.minecraft.world.level.levelgen.RandomState.class, IntBinaryOperator.class, int.class, int.class, int.class, int[][].class,
                    BiPredicate.class, int[][].class, String.class, boolean.class, long.class);
        } catch (ReflectiveOperationException e) {
            CliffVillages.LOG.warn("[canaltowns] Rope Unify is older than 1.2.0: mining towns get no ore line");
            return null;
        }
    }

    @Override public StructureType<?> type() { return CliffVillages.MINE_LINE.get(); }

    @Override
    protected Optional<GenerationStub> findGenerationPoint(GenerationContext ctx) {
        if (BUILD == null || !CliffVillages.linesOn() || HeightMode.mode(ctx.heightAccessor()) != 0) return Optional.empty();
        RuggedPlan p = town.mineTown(ctx);
        if (p == null || p.mine == null || p.mine.deep == null || p.mine.deep.mouths.isEmpty()) return Optional.empty();
        long t = System.nanoTime();
        RuggedStructure.Noise land = new RuggedStructure.Noise(ctx);
        Set<Long> taken = taken(p, land);
        StructurePiece line;
        try {
            line = (StructurePiece) BUILD.invoke(null, ctx.randomState(), (IntBinaryOperator) land::ground, ctx.chunkGenerator().getSeaLevel(), ctx.chunkPos().x, ctx.chunkPos().z,
                    p.mine.deep.mouths.toArray(int[][]::new), (BiPredicate<Integer, Integer>) (x, z) -> taken.contains(RuggedPlan.xz(x, z)), solid(p), p.wood, !p.mine.abandoned, ctx.random().nextLong());
        } catch (ReflectiveOperationException e) { throw new IllegalStateException("ore line", e); }
        CliffVillages.LOG.info("[canaltowns] mine town at chunk {}: ore line {} ({} ms)", ctx.chunkPos(), line == null ? "none, no room on the hill" : line.getBoundingBox(), (System.nanoTime() - t) / 1_000_000);
        if (line == null) return Optional.empty();
        int[] c = p.centre != null ? p.centre : new int[]{ctx.chunkPos().getMiddleBlockX(), 64, ctx.chunkPos().getMiddleBlockZ()};
        return Optional.of(new GenerationStub(new BlockPos(c[0], c[1], c[2]), b -> b.addPiece(line)));
    }

    /** columns where the town shows on the surface, or keeps the ground free */
    static Set<Long> taken(RuggedPlan p, RuggedPlan.Terrain land) {
        Set<Long> out = new HashSet<>(p.streets.keySet());
        for (long k : p.ops.keySet()) {
            int x = BlockPos.getX(k), z = BlockPos.getZ(k);
            if (BlockPos.getY(k) >= land.ground(x, z) - 3) out.add(RuggedPlan.xz(x, z));
        }
        for (int i = 0; i < p.mine.raceX.length; i++) out.add(RuggedPlan.xz(p.mine.raceX[i], p.mine.raceZ[i]));
        return out;
    }

    /** what a tunnel must keep out of: everything the town builds, its stair, shaft, galleries and chamber */
    static int[][] solid(RuggedPlan p) {
        List<int[]> out = new ArrayList<>(p.mine.deep.ways);
        for (RuggedPlan.Rec r : p.pieces) out.add(new int[]{r.x0(), r.y0() - 3, r.z0(), r.x1(), r.y1(), r.z1()});
        return out.toArray(int[][]::new);
    }
}
