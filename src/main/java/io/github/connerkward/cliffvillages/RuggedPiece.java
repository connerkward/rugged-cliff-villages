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
    /** street columns of this piece as x, z pairs, and its road gates as {x, z, outX, outZ, halfWidth, floorY} (read by caravan-roads through {@link TownRoads}) */
    final int[] walk, gates;
    /** set on the piece that holds the tailrace's last cell: {x, y, z} then building boxes {x0, z0, x1, z1}... the dig keeps clear of (RaceDig) */
    int[] tail = new int[0];
    /** a played-out mining town (MineTown abandoned): read by ports and others through {@link TownRoads#abandoned}; saved only when true, so older worlds read false */
    boolean abandoned;

    RuggedPiece(BoundingBox box, List<String> palette, long[] pos, int[] meta, int[] walk, int[] gates) {
        super(CliffVillages.RUGGED_PART.get(), 0, box);
        this.palette = palette; this.pos = pos; this.meta = meta; this.walk = walk; this.gates = gates;
    }

    public RuggedPiece(StructurePieceSerializationContext ctx, CompoundTag t) {
        super(CliffVillages.RUGGED_PART.get(), t);
        palette = new ArrayList<>();
        for (Tag s : t.getList("palette", Tag.TAG_STRING)) palette.add(s.getAsString());
        pos = t.getLongArray("pos"); meta = t.getIntArray("meta");
        walk = t.getIntArray("walk"); gates = t.getIntArray("gates"); tail = t.getIntArray("tail"); abandoned = t.getBoolean("abandoned");
    }

    @Override
    protected void addAdditionalSaveData(StructurePieceSerializationContext ctx, CompoundTag t) {
        ListTag l = new ListTag();
        for (String s : palette) l.add(StringTag.valueOf(s));
        t.put("palette", l); t.putLongArray("pos", pos); t.putIntArray("meta", meta); t.putIntArray("walk", walk); t.putIntArray("gates", gates); t.putIntArray("tail", tail); if (abandoned) t.putBoolean("abandoned", true);
    }

    /** One piece per cluster of ops (see {@link RuggedPlan#clusters}), its box hugging what is built: Streams yields its carve to every piece box +-3 (S4), so a whole-chunk box would dry the stream. */
    static List<RuggedPiece> fromPlan(RuggedPlan p) {
        List<RuggedPiece> out = new ArrayList<>();
        boolean tailTaken = false;
        for (List<Long> cl : RuggedPlan.clusters(p.ops.keySet())) {
            List<String> pal = new ArrayList<>(); Map<String, Integer> idx = new HashMap<>();
            long[] pos = new long[cl.size()]; int[] meta = new int[pos.length];
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE, i = 0, x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
            for (long k : cl) {
                RuggedPlan.Op op = p.ops.get(k);
                int y = BlockPos.getY(k), x = BlockPos.getX(k), z = BlockPos.getZ(k);
                x0 = Math.min(x0, x); x1 = Math.max(x1, x); z0 = Math.min(z0, z); z1 = Math.max(z1, z);
                lo = Math.min(lo, op.kind() == 0 || op.kind() == 3 ? y : y - DEPTH); hi = Math.max(hi, y);
                int pi = idx.computeIfAbsent(op.state(), s -> { pal.add(s); return pal.size() - 1; });
                pos[i] = k; meta[i++] = pi << 2 | op.kind();
            }
            int[] walk = new int[0], gates = new int[0];
            int wn = 0;
            for (var e : p.streets.entrySet()) {          // street columns inside this piece's box (a column in two boxes is listed twice: harmless)
                int sx = (int) (e.getKey() >> 32), sz = (int) (long) e.getKey();
                if (sx < x0 || sx > x1 || sz < z0 || sz > z1) continue;
                if (wn + 2 > walk.length) walk = java.util.Arrays.copyOf(walk, Math.max(64, walk.length * 2));
                walk[wn++] = sx; walk[wn++] = sz;
            }
            walk = java.util.Arrays.copyOf(walk, wn);
            if (p.gate != null && p.gate[0] >= x0 && p.gate[0] <= x1 && p.gate[1] >= z0 && p.gate[1] <= z1) gates = new int[]{p.gate[0], p.gate[1], p.gate[2], p.gate[3], 1, p.gate[4]};
            RuggedPiece rp = new RuggedPiece(new BoundingBox(x0, lo, z0, x1, hi, z1), pal, pos, meta, walk, gates);
            rp.abandoned = p.abandonedTown();
            if (p.tail != null && !tailTaken && p.tail[0] >= x0 && p.tail[0] <= x1 && p.tail[2] >= z0 && p.tail[2] <= z1 && p.tail[1] >= lo && p.tail[1] <= hi) {
                tailTaken = true;
                List<Integer> t = new ArrayList<>(List.of(p.tail[0], p.tail[1], p.tail[2]));
                for (RuggedPlan.Rec r : p.pieces) if (Math.abs(r.x0() - p.tail[0]) < 60 && Math.abs(r.z0() - p.tail[2]) < 60) { t.add(r.x0()); t.add(r.z0()); t.add(r.x1()); t.add(r.z1()); }
                rp.tail = t.stream().mapToInt(Integer::intValue).toArray();
            }
            out.add(rp);
        }
        return out;
    }

    private static final Map<String, BlockState> PARSED = new java.util.concurrent.ConcurrentHashMap<>();

    static BlockState state(String s) {
        return PARSED.computeIfAbsent(s, k -> {
            try { return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), k, false).blockState(); }
            catch (Exception e) { CliffVillages.LOG.warn("[canaltowns] rugged: unparsable block state {} ({}), cobblestone placed", k, e.getMessage()); return Blocks.COBBLESTONE.defaultBlockState(); }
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
        // MM-D636: a fort, lair or dungeon that shares ground with this town keeps its placement; the town's blocks (and terraforming) yield around its pieces
        List<BoundingBox> winners = io.github.connerkward.tradewindlib.StructureYield.winners(lv, sm, cp, cb, 1);
        for (int i = 0; i < pos.length; i++) {
            BlockPos p = BlockPos.of(pos[i]);
            if (!cb.isInside(p)) continue;
            if (!winners.isEmpty() && io.github.connerkward.tradewindlib.StructureYield.inside(winners, p)) continue;
            String st = palette.get(meta[i] >> 2);
            int kind = meta[i] & 3;
            if (kind == 3) {
                // block with extras: "<state>#<extra>#..."; an extra is a planks state (Create wheel Material), loot=<table> (container loot),
                // spawner=<entity id>, cart=<loot table> (a chest minecart on this rail), or nbt=<SNBT> (block-entity data)
                String[] parts = st.split("#");
                BlockState b = state(parts[0]);
                lv.setBlock(p, b, Block.UPDATE_CLIENTS);
                if (BridgePiece.needsShapeUpdate(b)) shaped.add(p);
                net.minecraft.world.level.block.entity.BlockEntity be = lv.getBlockEntity(p);
                for (int e = 1; e < parts.length; e++) extra(lv, p, be, parts[e], random);
                continue;
            }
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
        if (tail.length >= 3 && cb.isInside(new BlockPos(tail[0], tail[1], tail[2]))) digTail(lv, cb, winners);
    }

    /** MM-D580 Q288 A: dig the race on to the real water in this chunk (see {@link RaceDig}); the real water, Streams' included, exists now */
    private void digTail(WorldGenLevel lv, BoundingBox cb, List<BoundingBox> winners) {
        Set<Long> mine = new HashSet<>();
        for (long k : pos) mine.add(k);
        List<int[]> avoid = new ArrayList<>();
        for (int i = 3; i + 3 < tail.length; i += 4) avoid.add(new int[]{tail[i], tail[i + 1], tail[i + 2], tail[i + 3]});
        int lo = lv.getMinBuildHeight();
        RaceDig.World w = new RaceDig.World() {
            public int waterTop(int x, int z, int from) {
                for (int y = from; y > from - 10 && y > lo; y--) {
                    if (mine.contains(BlockPos.asLong(x, y, z))) return Integer.MIN_VALUE;
                    if (lv.getBlockState(new BlockPos(x, y, z)).getFluidState().is(net.minecraft.tags.FluidTags.WATER)) return y;
                }
                return Integer.MIN_VALUE;
            }
            public boolean solid(int x, int y, int z) { return ground(lv.getBlockState(new BlockPos(x, y, z))); }
            public boolean water(int x, int y, int z) { return lv.getBlockState(new BlockPos(x, y, z)).getFluidState().is(net.minecraft.tags.FluidTags.WATER); }
            public boolean inside(int x, int z) { return x >= cb.minX() && x <= cb.maxX() && z >= cb.minZ() && z <= cb.maxZ(); }
        };
        RaceDig.Result r = RaceDig.plan(w, tail[0], tail[1], tail[2], avoid);
        if (r == null) { CliffVillages.LOG.info("[canaltowns] tailrace end {},{},{}: no real water within {} in its chunk", tail[0], tail[1], tail[2], RaceDig.REACH); return; }
        BlockState wall = Blocks.STONE_BRICKS.defaultBlockState();
        for (int[] o : r.ops()) {
            BlockPos q = new BlockPos(o[0], o[1], o[2]);
            if (io.github.connerkward.tradewindlib.StructureYield.inside(winners, q)) continue;
            lv.setBlock(q, o[3] == RaceDig.AIR ? Blocks.AIR.defaultBlockState() : o[3] == RaceDig.SOLID ? wall : Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        CliffVillages.LOG.info("[canaltowns] tailrace end {},{},{}: dug {} cells on to real water at {},{},{}", tail[0], tail[1], tail[2], r.cells(), r.target()[0], r.target()[1], r.target()[2]);
    }

    private static void extra(WorldGenLevel lv, BlockPos p, net.minecraft.world.level.block.entity.BlockEntity be, String x, RandomSource random) {
        if (x.startsWith("loot=")) {
            if (be instanceof net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity c)
                c.setLootTable(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.LOOT_TABLE, net.minecraft.resources.ResourceLocation.parse(x.substring(5))), random.nextLong());
        } else if (x.startsWith("spawner=")) {
            if (be instanceof net.minecraft.world.level.block.entity.SpawnerBlockEntity s)
                BuiltInRegistries.ENTITY_TYPE.getOptional(net.minecraft.resources.ResourceLocation.parse(x.substring(8))).ifPresent(t -> s.setEntityId(t, random));
        } else if (x.startsWith("cart=")) {
            var cart = new net.minecraft.world.entity.vehicle.MinecartChest(lv.getLevel(), p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
            cart.setLootTable(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.LOOT_TABLE, net.minecraft.resources.ResourceLocation.parse(x.substring(5))), random.nextLong());
            lv.addFreshEntity(cart);
        } else if (x.startsWith("nbt=")) {
            // block-entity data in SNBT merged over the fresh entity (the mine hoist's gearshift program)
            if (be == null) return;
            try {
                net.minecraft.core.HolderLookup.Provider reg = lv.registryAccess();
                CompoundTag t = be.saveWithoutMetadata(reg);
                t.merge(net.minecraft.nbt.TagParser.parseTag(x.substring(4)));
                be.loadWithComponents(t, reg);
                be.setChanged();
            } catch (Exception e) {
                CliffVillages.LOG.warn("[canaltowns] block entity data at {} not applied: {}", p.toShortString(), e.toString());
            }
        } else if (x.startsWith("ropeline=")) {
            ropeLine(lv, p, x.substring(9));
        } else if (be != null) {
            net.minecraft.core.HolderLookup.Provider reg = lv.registryAccess();
            CompoundTag t = be.saveWithoutMetadata(reg);
            t.put("Material", net.minecraft.nbt.NbtUtils.writeBlockState(state(x)));
            be.loadWithComponents(t, reg);
            be.setChanged();
        }
    }

    /** attach point of a Ropeway anchor relative to its block corner: AnchorBlock.eye(state) of the placed anchor, else of a floor anchor (0.5, 0.9375, 0.5) */
    private static net.minecraft.world.phys.Vec3 anchorEye(WorldGenLevel lv, BlockPos at) {
        try {
            var state = lv.getBlockState(at);
            Class<?> ab = Class.forName("io.github.pozzitiv4ik.ropeway.v1_21_1.block.AnchorBlock");
            if (!ab.isInstance(state.getBlock())) {
                var block = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse("ropeway:anchor"));
                state = block.defaultBlockState();
                var face = block.getStateDefinition().getProperty("face");
                if (face != null) state = withValue(state, face, "floor");
            }
            return (net.minecraft.world.phys.Vec3) ab.getMethod("eye", net.minecraft.world.level.block.state.BlockState.class).invoke(null, state);
        } catch (Throwable t) {
            return new net.minecraft.world.phys.Vec3(0.5, 0.9375, 0.5);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static net.minecraft.world.level.block.state.BlockState withValue(net.minecraft.world.level.block.state.BlockState st,
                                                                              net.minecraft.world.level.block.state.properties.Property prop, String name) {
        java.util.Optional<?> v = prop.getValue(name);
        return v.isPresent() ? st.setValue(prop, (Comparable) v.get()) : st;
    }

    /**
     * Soft compat with Ropeway (MM-D553): a cable line from the anchor at {@code a} to the anchor at "x,y,z", made with Ropeway's own
     * {@code RopeLine.between} by reflection (no compile dependency) and kept in the anchor's chunk. Nothing happens when Ropeway is absent or its API moved.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void ropeLine(WorldGenLevel lv, BlockPos a, String to) {
        if (!net.neoforged.fml.ModList.get().isLoaded("ropeway")) return;
        try {
            String[] c = to.split(",");
            BlockPos b = new BlockPos(Integer.parseInt(c[0]), Integer.parseInt(c[1]), Integer.parseInt(c[2]));
            Class<?> rl = Class.forName("io.github.pozzitiv4ik.ropeway.v1_21_1.entity.RopeLine");
            Class lk = Class.forName("io.github.pozzitiv4ik.ropeway.common.LineKind");
            Object kind = Enum.valueOf(lk, "CABLE");
            double slack = lk.getField("slack").getDouble(kind);
            var m = rl.getMethod("between", net.minecraft.world.level.Level.class, BlockPos.class, net.minecraft.world.phys.Vec3.class, BlockPos.class, net.minecraft.world.phys.Vec3.class, lk, double.class);
            // eyeA/eyeB are the line's attach points RELATIVE to each anchor block's lower corner (Ropeway's LineTying passes eye.subtract(corner));
            // absolute coordinates here put the entity ~200 blocks away (endA = anchor + eye) and the line "vanishes" (MM-330, docs/research/ropeway-integration.md)
            var e = (net.minecraft.world.entity.Entity) m.invoke(null, lv.getLevel(), a, anchorEye(lv, a), b, anchorEye(lv, b), kind, slack);
            e.setPos(a.getX() + 0.5, a.getY() + 0.5, a.getZ() + 0.5);
            lv.addFreshEntity(e);
            CliffVillages.LOG.info("[canaltowns] ropeway line {} -> {}", a.toShortString(), b.toShortString());
        } catch (Throwable t) {
            CliffVillages.LOG.warn("[canaltowns] ropeway line at {} not placed: {}", a.toShortString(), t.toString());
        }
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
