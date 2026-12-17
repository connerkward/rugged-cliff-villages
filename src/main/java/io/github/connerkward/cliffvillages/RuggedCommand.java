package io.github.connerkward.cliffvillages;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Test-world tools for the rugged villages (op 2): {@code /canaltowns rugged dump <x> <z> <r> <file>} writes the noise terrain
 * (ground, water top, biome every 4 blocks) as CSV, {@code /canaltowns rugged scan <variant> <x> <z>} runs the site finder + planner at that
 * point without placing anything and reports the site and the time. Background threads, nothing on the server thread but the reply.
 */
public final class RuggedCommand {
    private RuggedCommand() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent e) {
        var variants = (com.mojang.brigadier.suggestion.SuggestionProvider<net.minecraft.commands.CommandSourceStack>) (c, b) ->
                net.minecraft.commands.SharedSuggestionProvider.suggest(List.of("gorge", "waterfall", "cliff", "terrace", "gorge_illager_razed", "mine", "mine_abandoned"), b);
        e.getDispatcher().register(Commands.literal("canaltowns").requires(s -> s.hasPermission(2))
                .then(Commands.literal("rugged")
                        .then(Commands.literal("dump").then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                                .then(Commands.argument("r", IntegerArgumentType.integer(8, 1200)).then(Commands.argument("file", StringArgumentType.greedyString())
                                        .executes(RuggedCommand::dump))))))
                        .then(Commands.literal("scan").then(Commands.argument("variant", StringArgumentType.word()).suggests(variants)
                                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                                        .executes(RuggedCommand::scan)))))
                        .then(Commands.literal("minecheck").then(Commands.argument("variant", StringArgumentType.word()).suggests(variants)
                                .then(Commands.argument("chunkX", IntegerArgumentType.integer()).then(Commands.argument("chunkZ", IntegerArgumentType.integer())
                                        .then(Commands.argument("file", StringArgumentType.greedyString()).executes(RuggedCommand::mineCheck))))))));
    }

    private static int dump(com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        int x0 = IntegerArgumentType.getInteger(c, "x"), z0 = IntegerArgumentType.getInteger(c, "z"), r = IntegerArgumentType.getInteger(c, "r");
        Path file = Path.of(StringArgumentType.getString(c, "file"));
        var src = c.getSource();
        Thread t = new Thread(() -> {
            long t0 = System.currentTimeMillis();
            var gen = level.getChunkSource().getGenerator();
            RuggedStructure.Noise n = new RuggedStructure.Noise(gen, level, level.getChunkSource().randomState());
            try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(file))) {
                w.println("# x,z,ground,wtop,biome; step " + RuggedStructure.Noise.G);
                for (int z = z0 - r; z <= z0 + r; z += RuggedStructure.Noise.G) for (int x = x0 - r; x <= x0 + r; x += RuggedStructure.Noise.G)
                    w.println(x + "," + z + "," + n.rawGround(x, z) + "," + n.wtop(x, z) + "," + n.biome(x, z));
            } catch (Exception ex) { level.getServer().execute(() -> src.sendFailure(Component.literal("dump failed " + ex))); return; }
            long ms = System.currentTimeMillis() - t0;
            level.getServer().execute(() -> src.sendSystemMessage(Component.literal("dumped " + file + " in " + ms + " ms")));
        }, "rugged-dump");
        t.setDaemon(true); t.start();
        return 1;
    }

    /**
     * {@code /canaltowns rugged minecheck <mine|mine_abandoned> <chunkX> <chunkZ> <file>}: re-plans the mining town of that start chunk with the
     * worldgen seed and writes what the readback needs as JSON: water cells the plan allows, building boxes, trough cells, wheel / sheave marks.
     */
    private static int mineCheck(com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        String variant = StringArgumentType.getString(c, "variant");
        int qx = IntegerArgumentType.getInteger(c, "chunkX"), qz = IntegerArgumentType.getInteger(c, "chunkZ");
        Path file = Path.of(StringArgumentType.getString(c, "file"));
        var src = c.getSource();
        Thread t = new Thread(() -> {
            var cp = new net.minecraft.world.level.ChunkPos(qx, qz);
            long seed = level.getSeed() ^ cp.toLong() * 0x9E3779B97F4A7C15L;
            RuggedSites.mineMinRelief = CliffVillages.mineRelief();
            RuggedStructure.Noise n = new RuggedStructure.Noise(level.getChunkSource().getGenerator(), level, level.getChunkSource().randomState());
            RuggedPlan p = RuggedStructure.plan(n, variant, cp.getMiddleBlockX(), cp.getMiddleBlockZ(), seed);
            String msg;
            if (p == null || p.mine == null) msg = "minecheck " + qx + "," + qz + ": no town";
            else try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(file))) {
                MineTown m = p.mine;
                StringBuilder sb = new StringBuilder("{\"allowed\":[");
                int i = 0;
                for (long k : m.allowedWater) sb.append(i++ > 0 ? "," : "").append('[').append(net.minecraft.core.BlockPos.getX(k)).append(',').append(net.minecraft.core.BlockPos.getY(k)).append(',').append(net.minecraft.core.BlockPos.getZ(k)).append(']');
                sb.append("],\"water\":[");
                i = 0;
                for (long k : m.water.keySet()) sb.append(i++ > 0 ? "," : "").append('[').append(net.minecraft.core.BlockPos.getX(k)).append(',').append(net.minecraft.core.BlockPos.getY(k)).append(',').append(net.minecraft.core.BlockPos.getZ(k)).append(']');
                sb.append("],\"pieces\":[");
                i = 0;
                for (RuggedPlan.Rec r : p.pieces) sb.append(i++ > 0 ? "," : "").append("[\"").append(r.kind()).append("\",").append(r.x0()).append(',').append(r.y0()).append(',').append(r.z0()).append(',').append(r.x1()).append(',').append(r.y1()).append(',').append(r.z1()).append(',').append(r.doorY()).append(']');
                sb.append("],\"marks\":{");
                i = 0;
                for (var e : m.marks.entrySet()) sb.append(i++ > 0 ? "," : "").append('"').append(e.getKey()).append("\":[").append(e.getValue()[0]).append(',').append(e.getValue()[1]).append(',').append(e.getValue()[2]).append(']');
                sb.append("},\"gate\":").append(p.gate == null ? "null" : "[" + p.gate[0] + "," + p.gate[4] + "," + p.gate[1] + "]");
                sb.append(",\"centre\":[").append(p.centre[0]).append(',').append(p.centre[1]).append(',').append(p.centre[2]).append("],\"R\":").append(p.R)
                  .append(",\"cx\":").append(p.cx).append(",\"cz\":").append(p.cz).append(",\"notes\":\"").append(String.join("; ", p.notes).replace("\"", "'")).append("\"}");
                w.println(sb);
                msg = "minecheck " + qx + "," + qz + ": wrote " + file;
            } catch (Exception ex) { msg = "minecheck failed " + ex; }
            String fm = msg;
            CliffVillages.LOG.info("[canaltowns] {}", fm);
            level.getServer().execute(() -> src.sendSystemMessage(Component.literal(fm)));
        }, "rugged-minecheck");
        t.setDaemon(true); t.start();
        return 1;
    }

    private static int scan(com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        String variant = StringArgumentType.getString(c, "variant");
        int x = IntegerArgumentType.getInteger(c, "x"), z = IntegerArgumentType.getInteger(c, "z");
        var src = c.getSource();
        Thread t = new Thread(() -> {
            long t0 = System.currentTimeMillis();
            var gen = level.getChunkSource().getGenerator();
            RuggedStructure.Noise n = new RuggedStructure.Noise(gen, level, level.getChunkSource().randomState());
            RuggedPlan p;
            try { p = RuggedStructure.plan(n, variant, x, z, level.getSeed() ^ 0x5eedL); } catch (RuntimeException ex) { ex.printStackTrace(); level.getServer().execute(() -> src.sendFailure(Component.literal("scan failed " + ex))); return; }
            long ms = System.currentTimeMillis() - t0;
            String msg = "scan " + variant + " " + x + "," + z + ": " + (p == null ? "no site" : "planned " + p.pieces.size() + " pieces; " + p.notes) + " (" + ms + " ms, " + n.cache.size() + " columns)";
            CliffVillages.LOG.info("[canaltowns] {}", msg);
            level.getServer().execute(() -> src.sendSystemMessage(Component.literal(msg)));
        }, "rugged-scan");
        t.setDaemon(true); t.start();
        return 1;
    }
}
