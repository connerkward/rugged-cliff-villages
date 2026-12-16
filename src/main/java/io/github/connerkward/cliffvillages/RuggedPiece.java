package io.github.connerkward.cliffvillages;

import io.github.connerkward.tradewindlib.BridgePiece;

import io.github.connerkward.tradewindlib.SupportTaper;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;

import java.util.*;

/** One chunk's share of a rugged village: the planner's ops (block state strings by position) replayed into that chunk. */
public final class RuggedPiece extends StructurePiece {
    static final int DEPTH = 48;
    final List<String> palette;
    final long[] pos;
    final int[] meta;   // paletteIndex << 2 | kind

    RuggedPiece(BoundingBox box, List<String> palette, long[] pos, int[] meta) {
        super(CliffVillages.RUGGED_PART.get(), 0, box);
        this.palette = palette; this.pos = pos; this.meta = meta;
    }

    public RuggedPiece(StructurePieceSerializationContext ctx, CompoundTag t) {
        super(CliffVillages.RUGGED_PART.get(), t);
        palette = new ArrayList<>();
        for (Tag s : t.getList("palette", Tag.TAG_STRING)) palette.add(s.getAsString());
        pos = t.getLongArray("pos"); meta = t.getIntArray("meta");
    }

    @Override
    protected void addAdditionalSaveData(StructurePieceSerializationContext ctx, CompoundTag t) {
        ListTag l = new ListTag();
        for (String s : palette) l.add(StringTag.valueOf(s));
        t.put("palette", l); t.putLongArray("pos", pos); t.putIntArray("meta", meta);
    }

    static List<RuggedPiece> fromPlan(RuggedPlan p) {
        Map<Long, List<Map.Entry<Long, RuggedPlan.Op>>> byChunk = new HashMap<>();
        for (var e : p.ops.entrySet())
            byChunk.computeIfAbsent(ChunkPos.asLong(BlockPos.getX(e.getKey()) >> 4, BlockPos.getZ(e.getKey()) >> 4), k -> new ArrayList<>()).add(e);
        List<RuggedPiece> out = new ArrayList<>();
        for (var c : byChunk.entrySet()) {
            int cx = ChunkPos.getX(c.getKey()), cz = ChunkPos.getZ(c.getKey());
            List<String> pal = new ArrayList<>(); Map<String, Integer> idx = new HashMap<>();
            long[] pos = new long[c.getValue().size()]; int[] meta = new int[pos.length];
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE, i = 0;
            for (var e : c.getValue()) {
                int y = BlockPos.getY(e.getKey());
                lo = Math.min(lo, e.getValue().kind() == 0 ? y : y - DEPTH); hi = Math.max(hi, y);
                int pi = idx.computeIfAbsent(e.getValue().state(), s -> { pal.add(s); return pal.size() - 1; });
                pos[i] = e.getKey(); meta[i++] = pi << 2 | e.getValue().kind();
            }
            out.add(new RuggedPiece(new BoundingBox(cx << 4, lo, cz << 4, (cx << 4) + 15, hi, (cz << 4) + 15), pal, pos, meta));
        }
        return out;
    }

    private static final Map<String, BlockState> PARSED = new java.util.concurrent.ConcurrentHashMap<>();

    static BlockState state(String s) {
        return PARSED.computeIfAbsent(s, k -> {
            try { return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), k, false).blockState(); }
            catch (Exception e) { return Blocks.COBBLESTONE.defaultBlockState(); }
        });
    }

    private static boolean ground(BlockState b) {
        return !(b.isAir() || b.canBeReplaced() || !b.getFluidState().isEmpty() || b.is(net.minecraft.tags.BlockTags.LEAVES) || b.is(net.minecraft.tags.BlockTags.LOGS));
    }

    private static String pickOf(String list, BlockPos p) {
        String[] a = list.split("\\|");
        return a[Math.floorMod(p.getX() * 31 + p.getY() * 17 + p.getZ() * 7, a.length)];
    }

    @Override
    public void postProcess(WorldGenLevel lv, StructureManager sm, ChunkGenerator gen, RandomSource random, BoundingBox cb, ChunkPos cp, BlockPos pivot) {
        List<BlockPos> shaped = new ArrayList<>();
        List<int[]> mounds = new ArrayList<>();
        int min = lv.getMinBuildHeight();
        for (int i = 0; i < pos.length; i++) {
            BlockPos p = BlockPos.of(pos[i]);
            if (!cb.isInside(p)) continue;
            String st = palette.get(meta[i] >> 2);
            int kind = meta[i] & 3;
            if (kind == 0) {
                BlockState b = state(st);
                if (b.isAir()) { if (!lv.getBlockState(p).is(Blocks.BEDROCK)) lv.setBlock(p, b, Block.UPDATE_CLIENTS); continue; }
                lv.setBlock(p, b, Block.UPDATE_CLIENTS);
                if (b.getBlock() == Blocks.WATER) lv.scheduleTick(p, net.minecraft.world.level.material.Fluids.WATER, 0);
                if (BridgePiece.needsShapeUpdate(b)) shaped.add(p);
            } else if (kind == 1) {
                BlockState b = state(pickOf(st, p));
                int cap = CliffVillages.supportBuiltCap(), top = p.getY(), yg = top;
                while (yg > min && top - yg < DEPTH && !ground(lv.getBlockState(new BlockPos(p.getX(), yg, p.getZ())))) yg--;
                if (!ground(lv.getBlockState(new BlockPos(p.getX(), yg, p.getZ())))) { yg = Integer.MIN_VALUE; }
                for (int y = top, n = 0; y > min && n < cap; y--, n++) {
                    BlockPos q = new BlockPos(p.getX(), y, p.getZ());
                    if (ground(lv.getBlockState(q))) break;
                    lv.setBlock(q, b, Block.UPDATE_CLIENTS);
                    if (BridgePiece.needsShapeUpdate(b)) shaped.add(q);
                }
                if (yg != Integer.MIN_VALUE && SupportTaper.moundTop(top, cap) > yg)
                    mounds.add(new int[]{p.getX(), p.getZ(), top, yg});
            } else {
                String[] parts = st.split("#");
                int yg = p.getY();
                for (int n = 0; yg > min && n < DEPTH && !ground(lv.getBlockState(new BlockPos(p.getX(), yg, p.getZ()))); yg--, n++) { }
                if (!ground(lv.getBlockState(new BlockPos(p.getX(), yg, p.getZ())))) continue;
                BlockState log = state(parts[0]);
                if (yg + 1 <= p.getY()) lv.setBlock(new BlockPos(p.getX(), yg + 1, p.getZ()), state(pickOf(parts[1], p)), Block.UPDATE_CLIENTS);
                for (int y = yg + 2; y <= p.getY(); y++) lv.setBlock(new BlockPos(p.getX(), y, p.getZ()), log, Block.UPDATE_CLIENTS);
            }
        }
        if (!mounds.isEmpty()) blend(lv, mounds);
        BridgePiece.updateNeighbourShapes(lv, shaped);
    }

    /** natural talus under the built part: surface block of the local ground, widening toward the ground, only into open cells */
    private static void blend(WorldGenLevel lv, List<int[]> mounds) {
        int cap = CliffVillages.supportBuiltCap(), maxR = 10, min = lv.getMinBuildHeight();
        for (int[] m : mounds) {
            int x = m[0], z = m[1], top = m[2], yg = m[3];
            String surf = BuiltInRegistries.BLOCK.getKey(lv.getBlockState(new BlockPos(x, yg, z)).getBlock()).toString();
            int r = SupportTaper.radius(top, cap, yg, maxR);
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                int d = Math.max(Math.abs(dx), Math.abs(dz)), ytop = SupportTaper.topAt(top, cap, d);
                BlockPos col = new BlockPos(x + dx, ytop, z + dz);
                if (!lv.ensureCanWrite(col)) continue;
                for (int y = ytop, n = 0; y > min && n < DEPTH; y--, n++) {
                    BlockPos q = new BlockPos(col.getX(), y, col.getZ());
                    if (ground(lv.getBlockState(q))) break;
                    lv.setBlock(q, state(SupportTaper.natural(surf, ytop - y)), Block.UPDATE_CLIENTS);
                }
            }
        }
    }
}
