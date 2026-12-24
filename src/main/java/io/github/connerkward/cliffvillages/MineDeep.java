package io.github.connerkward.cliffvillages;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The way down (MM-404): from the back of the adit a stair winds down inside the hill, from the shaft's deepest station the drift runs on, and both end
 * in one chamber, the old workings. {@link MineWorkings} puts a real mineshaft round that chamber. Everything is cut in rock at least {@link #COVER}
 * under the surface, so nothing shows from outside. A site without the room keeps the short blind adit it had.
 */
final class MineDeep {
    /** rock over the chamber */
    static final int COVER = 12;
    /** shortest adit in front of the stair */
    static final int ADIT_MIN = 4;
    /** guaranteed chamber (the mineshaft's own room is 8..13 wide from the same corner) and the floor under it */
    static final int ROOM = 8, FLOOR = 14;
    static final int LOWEST = -52;

    private final MineTown m;
    private final RuggedPlan p;
    private final Set<Long> open = new HashSet<>();
    /** floor cells: state, or null for the floor mix */
    private final Map<Long, String> floor = new LinkedHashMap<>();
    private final List<int[]> lamps = new ArrayList<>();
    private final Map<Long, String> timber = new LinkedHashMap<>();

    /** where another tunnel may leave the stair (a landing's outer walls): the wall cell's x, first air y, z, and the way out dx, dz */
    final List<int[]> mouths = new ArrayList<>();
    /** the galleries and the chamber as boxes x0, y0, z0, x1, y1, z1 */
    final List<int[]> ways = new ArrayList<>();
    private void way(int ua, int ub, int va, int vb, int y0, int y1) {
        int[] r = m.rect(ua, ub, va, vb);
        ways.add(new int[]{r[0], y0, r[1], r[0] + r[2] - 1, y1, r[1] + r[3] - 1});
    }
    private void mouth(int u, int level, int v, int du, int dv) {
        mouths.add(new int[]{m.X(u, v), level + 1, m.Z(u, v), m.dx * du + m.lx * dv, m.dz * du + m.lz * dv});
    }

    /** the chamber: world min corner and floor y; null = no way down here */
    int[] room;
    boolean byShaft;

    MineDeep(MineTown m) { this.m = m; this.p = m.p; }

    private void hole(int u, int y, int v, int high) { for (int h = 0; h < high; h++) open.add(RuggedPlan.key(m.X(u, v), y + 1 + h, m.Z(u, v))); }
    private void floor(int u, int y, int v, String s) { floor.put(RuggedPlan.key(m.X(u, v), y, m.Z(u, v)), s == null ? "" : s); }

    /** the longest adit with rock behind it for the stair well; {@link MineTown#ADIT} when there is none (a blind adit, no way down) */
    int aditLength() {
        for (int a = MineTown.ADIT; a >= ADIT_MIN; a--) {
            int us = m.u0 - a - 1;
            if (m.insideF(us - 6, 0, 4) && lowest(us - 5, us - 1, -2, 2, 1) >= m.yW + 4 && lowest(us - 6, us, -3, 3, 1) >= m.yW + 3) { well = true; return a; }
        }
        return MineTown.ADIT;
    }
    private boolean well;

    private int lowest(int ua, int ub, int va, int vb, int step) {
        int lo = Integer.MAX_VALUE;
        for (int u = Math.min(ua, ub); u <= Math.max(ua, ub); u += step) for (int v = Math.min(va, vb); v <= Math.max(va, vb); v += step) lo = Math.min(lo, m.gl(u, v));
        return lo;
    }

    /** Plans and writes the way down. False (and nothing written) when the hill has no room for it. */
    boolean build() {
        int us = m.u0 - m.adit - 1;                         // the adit's end wall = the stair well's near wall; the well is 7 x 7 outside
        if (!well) { p.notes.add("no way down: no rock over the stair"); return false; }
        int station = m.stations.isEmpty() ? Integer.MAX_VALUE : m.stations.get(m.stations.size() - 1) - 1;   // the drift's floor
        int uT = 0, vT = 0, y = Integer.MIN_VALUE;
        for (int[] c : new int[][]{{-18, 6}, {-18, -12}, {-14, 24}, {-14, -22}, {-10, 26}, {-10, -24}}) {   // chamber centre, from the well's near wall
            int u = us + c[0], v = c[1];
            if (!m.insideF(u, v, 14)) continue;
            int yy = Math.min(Math.min(station, m.yW - 24), Math.min(lowest(u - 12, u + 12, v - 12, v + 12, 4), lowest(us - 6, u, 0, v, 4)) - COVER - 10);
            if (yy > y) { y = yy; uT = u; vT = v; }        // the highest one: the shortest stair
        }
        if (y < LOWEST) { p.notes.add("no way down: no place for the workings"); return false; }

        // the chamber
        int x0 = m.X(uT, vT) - ROOM / 2, z0 = m.Z(uT, vT) - ROOM / 2;
        for (int x = x0; x < x0 + FLOOR; x++) for (int z = z0; z < z0 + FLOOR; z++) floor.put(RuggedPlan.key(x, y, z), "");
        for (int x = x0; x < x0 + ROOM; x++) for (int z = z0; z < z0 + ROOM; z++) for (int h = 1; h <= 3; h++) open.add(RuggedPlan.key(x, y + h, z));
        room = new int[]{x0, y, z0};
        ways.add(new int[]{x0 - 1, y - 1, z0 - 1, x0 + FLOOR, y + 6, z0 + FLOOR});

        // the stair: round a 3 x 3 core of rock, three steps down and a landing on every side
        for (int v = -1; v <= 0; v++) { hole(us, m.yW, v, 3); floor(us, m.yW, v, null); }
        int level = m.yW, u = us - 1, v = 0, du = 0, dv = -1, n = 0;
        hole(u, level, 0, 3); floor(u, level, 0, null);
        while (true) {
            boolean low = level == y;
            if (low && u == us - 5 && v == 0) break;       // at the bottom, on the far side: the gallery starts here
            u += du; v += dv; n++;
            boolean corner = Math.abs(v) == 2 && (u == us - 1 || u == us - 5);
            if (corner || low || n == 1) {                 // the first cell is still the gallery's floor
                hole(u, level, v, 3); floor(u, level, v, null);
                if (corner) {
                    lamps.add(new int[]{u, level + 3, v});
                    mouth(u, level, v + Integer.signum(v), 0, Integer.signum(v));
                    if (u == us - 5) mouth(us - 6, level, v, -1, 0);
                    int t = du; du = dv; dv = -t;          // (0,-1) -> (-1,0) -> (0,1) -> (1,0)
                }
            } else {
                floor(u, level, v, m.B("cobblestone_stairs", "facing", RuggedPlan.facing(-(m.dx * du + m.lx * dv), -(m.dz * du + m.lz * dv))));
                hole(u, level, v, 3);
                level--;
            }
            if (n > 2000) throw new IllegalStateException("mine stair does not end");
        }
        gallery(us - 6, 0, y, y, uT, vT);
        // the deepest drift runs on through its ore face, down a slope when the workings lie lower
        int face = m.uC - 3 - MineTown.DRIFT;
        if (station != Integer.MAX_VALUE && station - y <= face - uT - 4) { gallery(face, 11, station, y, uT, vT); byShaft = true; }

        write();
        int[] a = {m.X(us - 6, -3), m.Z(us - 6, -3)}, b = {m.X(us, 3), m.Z(us, 3)};
        p.pieces.add(new RuggedPlan.Rec("mine_stair", Math.min(a[0], b[0]), y, Math.min(a[1], b[1]), Math.max(a[0], b[0]), m.yW + 4, Math.max(a[1], b[1]), 0, 0, 0));
        m.marks.put("workings", new int[]{m.X(uT, vT), y + 1, m.Z(uT, vT)});
        p.notes.add("way down " + (m.yW - y) + " deep to the workings at y " + y + (byShaft ? ", by stair and shaft" : ", by stair only"));
        return true;
    }

    /** a gallery 3 wide from (u, v) at floor y0 to the chamber: along u first (falling to y1 on the way), then along v */
    private void gallery(int u, int v, int y0, int y1, int uT, int vT) {
        way(u, uT, v - 2, v + 2, Math.min(y0, y1) - 1, Math.max(y0, y1) + 4);
        way(uT - 2, uT + 2, v, vT, y1 - 1, y1 + 4);
        int y = y0, du = -1, n = 0;
        for (; u >= uT; u += du, n++) {
            if (y > y1 && n > 0) { for (int w = -1; w <= 1; w++) { floor(u, y, v + w, m.B("cobblestone_stairs", "facing", m.fDown)); hole(u, y, v + w, 3); } y--; continue; }
            for (int w = -1; w <= 1; w++) { hole(u, y, v + w, 3); floor(u, y, v + w, null); }
            if (n % 4 == 1) timberSet(u, y, v, true);
        }
        u = uT;
        int dv = Integer.signum(vT - v);
        for (n = 0; v != vT; v += dv, n++) {
            for (int w = -1; w <= 1; w++) { hole(u + w, y, v, 3); floor(u + w, y, v, null); }
            if (n % 4 == 3) timberSet(u, y, v, false);
        }
    }

    private void timberSet(int u, int y, int v, boolean alongU) {
        for (int w = -1; w <= 1; w++) {
            int a = alongU ? u : u + w, b = alongU ? v + w : v;
            if (w != 0) for (int h = 1; h <= 2; h++) timber.put(RuggedPlan.key(m.X(a, b), y + h, m.Z(a, b)), m.B(p.LOG, "axis", "y"));
            timber.put(RuggedPlan.key(m.X(a, b), y + 3, m.Z(a, b)), m.B(p.STRIPPED, "axis", alongU ? m.axV : m.axU));
        }
        lamps.add(new int[]{u + (alongU ? 1 : 0), y + 3, v + (alongU ? 0 : -1)});
    }

    private boolean inRoom(int x, int y, int z) { return x >= room[0] && x < room[0] + ROOM && z >= room[2] && z < room[2] + ROOM && y > room[1]; }

    private void write() {
        // lining: whatever touches the way and is not the way itself, so no cave, gravel pocket or aquifer opens into it. The chamber stays raw: it is the mineshaft's.
        Set<Long> leaky = new HashSet<>(open);         // a step is no wall: water and lava run through it, so it is lined like the open cells
        floor.forEach((k, st) -> { if (!st.isEmpty()) leaky.add(k); });
        for (long k : leaky) {
            int x = net.minecraft.core.BlockPos.getX(k), y = net.minecraft.core.BlockPos.getY(k), z = net.minecraft.core.BlockPos.getZ(k);
            if (inRoom(x, y, z)) continue;
            for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}}) {
                long q = RuggedPlan.key(x + d[0], y + d[1], z + d[2]);
                if (open.contains(q) || floor.containsKey(q) || inRoom(x + d[0], y + d[1], z + d[2])) continue;
                RuggedPlan.Op was = p.ops.get(q);
                if (was != null && was.kind() == 0) continue;      // the adit's and the drift's own blocks
                p.ops.put(q, new RuggedPlan.Op(rock(y + d[1]), 0));
            }
        }
        for (var e : floor.entrySet()) {
            long k = e.getKey();
            int x = net.minecraft.core.BlockPos.getX(k), y = net.minecraft.core.BlockPos.getY(k), z = net.minecraft.core.BlockPos.getZ(k);
            boolean stair = !e.getValue().isEmpty();
            p.ops.put(k, new RuggedPlan.Op(stair ? e.getValue() : m.B(p.pick(new String[]{"cobblestone", "gravel", "cobblestone", "andesite"})), 0));
            long under = RuggedPlan.key(x, y - 1, z);              // gravel and steps need something under them
            if (!open.contains(under) && !floor.containsKey(under)) p.ops.put(under, new RuggedPlan.Op(rock(y - 1), 0));
        }
        for (long k : open) p.ops.put(k, new RuggedPlan.Op(RuggedPlan.AIR, 0));
        timber.forEach((k, s) -> { if (open.contains(k) && !inRoom(net.minecraft.core.BlockPos.getX(k), net.minecraft.core.BlockPos.getY(k), net.minecraft.core.BlockPos.getZ(k))) p.ops.put(k, new RuggedPlan.Op(s, 0)); });
        if (!m.abandoned) for (int[] l : lamps) {
            long k = RuggedPlan.key(m.X(l[0], l[2]), l[1], m.Z(l[0], l[2])), up = RuggedPlan.key(m.X(l[0], l[2]), l[1] + 1, m.Z(l[0], l[2]));
            if (open.contains(k) && !open.contains(up) && !timber.containsKey(k) && p.ops.containsKey(up)) p.ops.put(k, new RuggedPlan.Op(m.B("lantern", "hanging", "true"), 0));
        }
    }

    private String rock(int y) { return m.B(p.pick(y < 0 ? new String[]{"cobbled_deepslate", "deepslate", "tuff"} : p.stone)); }
}
