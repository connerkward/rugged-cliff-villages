// Conner Ward via Sonnet 5.5 2026
package io.github.connerkward.cliffvillages;

import java.util.*;

/**
 * Placement-time end of a mining town's tailrace (MM-D580 Q288 A). The plan only knows the noise terrain and Streams' plan, and the real shore or
 * river lies a few blocks off both (round 4). When the piece that holds the race's last cell is placed, the water really standing in that chunk
 * (Streams' lakes step has run by then) is read and the race is dug on, as a walled canal of source blocks, to the nearest real water within
 * {@link #REACH}. Pure rules over a {@link World}, so the unit tests run it on synthetic ground and the flow simulator can check it for leaks.
 */
final class RaceDig {
    private RaceDig() {}

    static final int REACH = 12;
    static final int AIR = 0, SOLID = 1, SOURCE = 2;

    interface World {
        /** top y of real water in the column at or below {@code from}, down to {@code from - 9}; Integer.MIN_VALUE when none (water the plan itself placed does not count) */
        int waterTop(int x, int z, int from);
        boolean solid(int x, int y, int z);
        boolean water(int x, int y, int z);
        boolean inside(int x, int z);               // the columns this call may write (the chunk being placed)
    }

    /** one block to write: {x, y, z, AIR | SOLID | SOURCE} */
    record Result(List<int[]> ops, int[] target, int cells) {}

    /** avoid: boxes {x0, z0, x1, z1} (buildings, the pond) that neither a target nor a dug cell may come within 2 of */
    static Result plan(World w, int tx, int ty, int tz, List<int[]> avoid) {
        int bx = 0, bz = 0, by = Integer.MIN_VALUE;
        double best = Double.MAX_VALUE;
        for (int x = tx - REACH; x <= tx + REACH; x++) for (int z = tz - REACH; z <= tz + REACH; z++) {
            if (!w.inside(x, z) || near(avoid, x, z, 2)) continue;
            double d = Math.hypot(x - tx, z - tz);
            if (d < 2 || d >= best) continue;
            int yw = w.waterTop(x, z, ty + 1);
            if (yw == Integer.MIN_VALUE) continue;
            best = d; bx = x; bz = z; by = yw;
        }
        if (by == Integer.MIN_VALUE) return null;
        for (boolean xFirst : new boolean[]{true, false}) {
            List<int[]> path = new ArrayList<>();
            int cx = tx, cz = tz;
            boolean ok = true;
            while (Math.abs(cx - bx) + Math.abs(cz - bz) > 1) {
                if (xFirst ? cx != bx : cz == bz) cx += Integer.signum(bx - cx); else cz += Integer.signum(bz - cz);
                if (!w.inside(cx, cz) || near(avoid, cx, cz, 2) || w.water(cx, ty, cz) && w.waterTop(cx, cz, ty + 1) != Integer.MIN_VALUE) { ok = false; break; }
                path.add(new int[]{cx, cz});
            }
            if (!ok) continue;
            return build(w, path, ty, by, bx, bz);
        }
        return null;
    }

    private static Result build(World w, List<int[]> path, int ty, int yw, int bx, int bz) {
        List<int[]> ops = new ArrayList<>();
        Set<Long> cells = new HashSet<>();
        for (int[] c : path) cells.add(key(c[0], c[1]));
        int n = path.size();
        int[] lv = new int[n];
        for (int i = 0; i < n; i++) lv[i] = yw >= ty ? ty : Math.max(yw, ty - i);
        for (int i = 0; i < n; i++) {
            int x = path.get(i)[0], z = path.get(i)[1];
            // a column of source blocks from this cell's level up to the previous cell's, so the line is joined cell to cell the moment it is placed
            // (a diagonal step waits for a fluid tick); the last cell is carried down to the real water's top
            int top = i == 0 ? lv[0] : lv[i - 1], bottom = i == n - 1 ? Math.min(lv[i], yw) : lv[i];
            for (int y = top + 1; y <= top + 2; y++) ops.add(new int[]{x, y, z, AIR});
            if (!w.solid(x, bottom - 1, z)) ops.add(new int[]{x, bottom - 1, z, SOLID});
            for (int y = bottom; y <= top; y++) ops.add(new int[]{x, y, z, SOURCE});
            for (int[] d : RuggedSites.D4) {
                int nx = x + d[0], nz = z + d[1];
                if (cells.contains(key(nx, nz)) || nx == bx && nz == bz || !w.inside(nx, nz)) continue;
                for (int y = bottom; y <= top + 1; y++) if (!w.solid(nx, y, nz) && !w.water(nx, y, nz)) ops.add(new int[]{nx, y, nz, SOLID});
            }
        }
        return new Result(ops, new int[]{bx, yw, bz}, path.size());
    }

    static boolean near(List<int[]> avoid, int x, int z, int m) {
        for (int[] b : avoid) if (x >= b[0] - m && x <= b[2] + m && z >= b[1] - m && z <= b[3] + m) return true;
        return false;
    }
    private static long key(int x, int z) { return ((long) x << 32) ^ (z & 0xffffffffL); }
}
