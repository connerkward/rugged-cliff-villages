package io.github.connerkward.cliffvillages;

import net.minecraft.world.level.levelgen.structure.StructurePiece;

import java.util.ArrayList;
import java.util.List;

/**
 * Read-only road hooks for caravan-roads (read by reflection, same contract as canal-towns' and ports-mod's {@code TownRoads}: the signatures are the contract,
 * no cliff-villages type appears in them). Pure reads of the piece's stored data, safe on a planner thread.
 */
public final class TownRoads {
    private TownRoads() {}

    /** The road gates of a rugged village piece: {@code {x, z, outX, outZ, halfWidth, floorY}}, (x, z) the street cell a road docks on, (outX, outZ) the unit step from inside to outside. Empty for other pieces. */
    public static List<int[]> gates(StructurePiece p) {
        List<int[]> out = new ArrayList<>();
        if (!(p instanceof RuggedPiece r)) return out;
        for (int i = 0; i + 5 < r.gates.length; i += 6) out.add(new int[]{r.gates[i], r.gates[i + 1], r.gates[i + 2], r.gates[i + 3], r.gates[i + 4], r.gates[i + 5]});
        return out;
    }

    /** Every street column of a rugged village piece as {@code x, z} pairs. Empty for any other piece. */
    public static int[] walkColumns(StructurePiece p) {
        return p instanceof RuggedPiece r ? r.walk.clone() : new int[0];
    }

    /** True for a piece of a played-out mining town (the abandoned variant): its additions (port, mills) are ruined or skipped. False for every other piece. */
    public static boolean abandoned(StructurePiece p) {
        return p instanceof RuggedPiece r && r.abandoned;
    }
}
