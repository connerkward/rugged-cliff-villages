package io.github.connerkward.cliffvillages;

import java.io.*;
import java.nio.file.*;

/** Writes a plan's ops and piece list as JSON for tools/rugged-villages/planview.py (scratch renders of the planner output). */
final class PlanDump {
    static void write(RuggedPlan p, String name) {
        String dir = java.util.Optional.ofNullable(System.getenv("RUGGED_OUT")).orElse("/tmp");
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(Path.of(dir, name + ".json")))) {
            w.println("{\"ops\":[");
            boolean first = true;
            for (var e : p.ops.entrySet()) {
                long k = e.getKey();
                w.print((first ? "" : ",") + "[" + net.minecraft.core.BlockPos.getX(k) + "," + net.minecraft.core.BlockPos.getY(k) + "," + net.minecraft.core.BlockPos.getZ(k) + ",\"" + e.getValue().state() + "\"," + e.getValue().kind() + "]\n");
                first = false;
            }
            w.println("],\"pieces\":[");
            first = true;
            for (var r : p.pieces) {
                w.print((first ? "" : ",") + "{\"kind\":\"" + r.kind() + "\",\"bbox\":[" + r.x0() + "," + r.y0() + "," + r.z0() + "," + r.x1() + "," + r.y1() + "," + r.z1() + "],\"door\":[" + r.doorX() + "," + r.doorY() + "," + r.doorZ() + "]}\n");
                first = false;
            }
            w.println("],\"notes\":\"" + p.notes.toString().replace("\"", "'") + "\"}");
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
}
