package io.github.connerkward.cliffvillages;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePieceAccessor;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.structures.MineshaftPieces;
import net.minecraft.world.level.levelgen.structure.structures.MineshaftStructure;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code tradewind_cliff_villages:mine_workings} (MM-404): the mineshaft under a mining town, built from vanilla's own pieces round the chamber where the
 * town's stair and shaft come out ({@link MineDeep}). Its structure set has the mining towns' placement, so it is asked for the same chunks, and it starts
 * exactly where a town with a way down does. A structure of its own, so that roads, streams and village checks do not take 160 blocks of galleries for town.
 */
public final class MineWorkings extends Structure {
    public static final MapCodec<MineWorkings> CODEC = simpleCodec(MineWorkings::new);
    /** vanilla's pieces are laid out from y 50; rock kept over every gallery */
    static final int VANILLA_Y = 50, COVER = 8, LOWEST = -59, GRID = 16;

    private final RuggedStructure town;

    public MineWorkings(StructureSettings settings) { super(settings); this.town = new RuggedStructure(settings, "mine"); }

    @Override public StructureType<?> type() { return CliffVillages.WORKINGS.get(); }

    @Override
    protected Optional<GenerationStub> findGenerationPoint(GenerationContext ctx) {
        if (!CliffVillages.workingsOn() || HeightMode.mode(ctx.heightAccessor()) != 0) return Optional.empty();
        RuggedPlan p = town.mineTown(ctx);
        if (p == null || p.mine == null || p.mine.deep == null || p.mine.deep.room == null) return Optional.empty();
        int[] c = p.centre != null ? p.centre : new int[]{ctx.chunkPos().getMiddleBlockX(), 64, ctx.chunkPos().getMiddleBlockZ()};
        return Optional.of(new GenerationStub(new BlockPos(c[0], c[1], c[2]), b -> {
            List<StructurePiece> pieces = lay(p, new RuggedStructure.Noise(ctx), ctx.chunkPos(), ctx.random());
            pieces.forEach(b::addPiece);
            CliffVillages.LOG.info("[canaltowns] mine workings at chunk {}: {} pieces round {},{},{}", ctx.chunkPos(), pieces.size(), p.mine.deep.room[0], p.mine.deep.room[1], p.mine.deep.room[2]);
        }));
    }

    static List<StructurePiece> lay(RuggedPlan p, RuggedPlan.Terrain land, ChunkPos start, RandomSource random) {
        int[] room = p.mine.deep.room;
        String biome = land.biome(room[0], room[2]);
        var type = biome.contains("badlands") ? MineshaftStructure.Type.MESA : MineshaftStructure.Type.NORMAL;
        int dy = room[1] - VANILLA_Y;
        List<BoundingBox> keep = new ArrayList<>();        // the town's shaft and stair, and everything it builds in the ground
        for (RuggedPlan.Rec r : p.pieces) keep.add(new BoundingBox(r.x0() - 1, r.y0() - 3, r.z0() - 1, r.x1() + 1, r.y1() + 1, r.z1() + 1));
        Galleries g = new Galleries(land, start, keep, dy);
        MineshaftPieces.MineShaftRoom first = new MineshaftPieces.MineShaftRoom(0, random, room[0], room[2], type);
        g.addPiece(first);
        first.addChildren(first, g, random);
        for (StructurePiece s : g.pieces) s.move(0, dy, 0);
        return g.pieces;
    }

    /** Collects vanilla's pieces and answers "occupied" for ground they may not use; vanilla then tries a shorter gallery or none. */
    static final class Galleries implements StructurePieceAccessor {
        final List<StructurePiece> pieces = new ArrayList<>();
        private final RuggedPlan.Terrain land;
        private final ChunkPos start;
        private final List<BoundingBox> keep;
        private final int dy;
        private final Map<Long, Integer> ground = new HashMap<>();

        Galleries(RuggedPlan.Terrain land, ChunkPos start, List<BoundingBox> keep, int dy) { this.land = land; this.start = start; this.keep = keep; this.dy = dy; }

        @Override public void addPiece(StructurePiece piece) { pieces.add(piece); }

        @Override public StructurePiece findCollisionPiece(BoundingBox box) {
            StructurePiece hit = StructurePiece.findCollisionPiece(pieces, box);
            return hit != null ? hit : allowed(box) ? null : pieces.get(0);
        }

        boolean allowed(BoundingBox b) {
            // pieces past 8 chunks from the start chunk are never placed
            if (b.minX() >> 4 < start.x - 8 || b.maxX() >> 4 > start.x + 8 || b.minZ() >> 4 < start.z - 8 || b.maxZ() >> 4 > start.z + 8) return false;
            if (b.minY() + dy < LOWEST) return false;
            BoundingBox real = new BoundingBox(b.minX(), b.minY() + dy, b.minZ(), b.maxX(), b.maxY() + dy, b.maxZ());
            for (BoundingBox k : keep) if (k.intersects(real)) return false;
            for (int gx = Math.floorDiv(b.minX(), GRID); gx <= Math.floorDiv(b.maxX(), GRID) + 1; gx++) for (int gz = Math.floorDiv(b.minZ(), GRID); gz <= Math.floorDiv(b.maxZ(), GRID) + 1; gz++)
                if (groundAt(gx, gz) - COVER < real.maxY()) return false;
            return true;
        }

        private int groundAt(int gx, int gz) { return ground.computeIfAbsent(RuggedPlan.xz(gx, gz), k -> land.ground(gx * GRID, gz * GRID)); }
    }
}
