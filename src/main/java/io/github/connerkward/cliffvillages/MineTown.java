// Conner Ward via Opus 5.5 2026
package io.github.connerkward.cliffvillages;

import java.util.*;

/**
 * Gunpowder mining town on a hill (design docs/design/2026-12-16-gunpowder-mining-town.md, MM-329; decisions MM-D553, MM-D554).
 *
 * <p>Laid out in a frame on the hillside: u runs downhill from the summit, v across the slope. Top to bottom: the works shelf cut just under
 * the summit (adit portal in its back scarp, mine drainage spring inside the portal, small wheel in the launder driving the winding drum in the
 * hoist house and, up a line shaft, the sheave on the headframe over the mine shaft; tipple at the incline head; smithy on the town side), the
 * spoil fan tipped off the works, the flume (one launder carrying the drain water down the hill, a drop of 1 at most every 6 cells) and the rail
 * incline side by side, and at the bottom the dressing floor (large wheel in the flume's last level run, press and millstone in the shed), the
 * settling pond the line ends in and the powder works. The town lies on the other side of the flume: main street from the bottom plaza up to the
 * works yard, civic buildings along it, cottages round it, the magazine apart behind a blast mound. The road gate is the street end farthest
 * downhill.</p>
 *
 * <p>Create is a soft dependency: with it the wheels, shafts, gearboxes, cogwheels, press and millstone are real and turn; without it the same
 * places get a vanilla timber wheel and axle that stand still. Water is one source (the drain spring) plus the pond; every water block the
 * plan writes comes from {@link Flume#simulate} over the finished ops, and a plan whose simulated water leaves the trough, drop and pond cells is
 * refused. The abandoned ("played out") variant keeps the buildings, has no spring (dry troughs, still wheels), leaves chest carts on the incline,
 * webs and a spawner in the adit.</p>
 */
final class MineTown {
    final RuggedPlan p;
    final RuggedPlan.Terrain T;
    final int sx, sz, dx, dz, lx, lz;
    final boolean abandoned, create;
    final String axU, axV, fDown, fUp, fPlusV, fMinusV;
    final String trough;               // floor / wall material of the launder

    int u0, yW, uC, uE, yE;
    /** the stair and gallery down to the mineshaft under the town (MM-404); its room is null where the hill has no place for it */
    MineDeep deep;
    int[] troughU, troughV, troughY;
    final Set<Long> troughCells = new HashSet<>();            // xz of trough cells
    final Set<Long> allowedWater = new HashSet<>();           // xyz keys where water may stand
    final List<Long> sources = new ArrayList<>();
    Map<Long, Integer> water = Map.of();
    final List<int[]> pondCells = new ArrayList<>();          // x, z
    int pondY = Integer.MIN_VALUE;
    final Map<String, int[]> marks = new LinkedHashMap<>();   // named world positions for the readback (wheels, sheave, portal)

    MineTown(RuggedPlan p, int sx, int sz, int dx, int dz, int side, boolean abandoned) {
        this.p = p; this.T = p.T; this.sx = sx; this.sz = sz; this.dx = dx; this.dz = dz;
        this.lx = -dz * side; this.lz = dx * side;
        this.abandoned = abandoned; this.create = RuggedPlan.createWheels;
        axU = dx != 0 ? "x" : "z"; axV = lx != 0 ? "x" : "z";
        fDown = RuggedPlan.facing(dx, dz); fUp = RuggedPlan.opp(fDown); fPlusV = RuggedPlan.facing(lx, lz); fMinusV = RuggedPlan.opp(fPlusV);
        String b = T.biome(sx, sz);
        trough = b.contains("desert") ? "cut_sandstone" : b.contains("badlands") ? "dark_oak_planks" : p.PLANK.replace("minecraft:", "");
    }

    // ------------------------------------------------------------------ frame
    int X(int u, int v) { return sx + dx * u + lx * v; }
    int Z(int u, int v) { return sz + dz * u + lz * v; }
    int gl(int u, int v) { return p.gl(X(u, v), Z(u, v)); }
    void put(int u, int y, int v, String s) { p.put(X(u, v), y, Z(u, v), s); }
    void op(int u, int y, int v, String s, int kind) { p.ops.put(RuggedPlan.key(X(u, v), y, Z(u, v)), new RuggedPlan.Op(s, kind)); }
    void clear(int u, int v, int y0, int y1) { p.clear(X(u, v), Z(u, v), y0, y1); }
    void block(int u, int v, int m) { p.block(X(u, v), Z(u, v), m); }
    boolean blockedF(int u, int v) { return p.isBlocked(X(u, v), Z(u, v)); }
    int uOf(int x, int z) { return (x - sx) * dx + (z - sz) * dz; }
    int vOf(int x, int z) { return (x - sx) * lx + (z - sz) * lz; }
    boolean insideF(int u, int v, int m) { return p.inside(X(u, v), Z(u, v), m); }
    String B(String n, String... kv) { return p.B(n, kv); }

    /** world rectangle {x0, z0, w, d} of the frame rectangle u0..u1, v0..v1 */
    int[] rect(int ua, int ub, int va, int vb) {
        int xa = X(ua, va), xb = X(ub, vb), za = Z(ua, va), zb = Z(ub, vb);
        return new int[]{Math.min(xa, xb), Math.min(za, zb), Math.abs(xa - xb) + 1, Math.abs(za - zb) + 1};
    }

    int[] house(int ua, int ub, int va, int vb, int fy, String door, int storeys, String kind) {
        int[] r = rect(ua, ub, va, vb);
        return p.house(r[0], r[1], r[2], r[3], fy, door, storeys, false, kind);
    }

    /** Material for a Create water wheel (the town's planks) */
    String wheel(String id, String axis) { return B(id, "axis", axis) + "#" + B("spruce_planks"); }

    // ------------------------------------------------------------------ build
    boolean build() {
        if (!works()) return false;
        shelf();
        adit();
        if (!bottom()) return false;
        hoist();
        incline();
        dump();
        if (!town()) return false;
        powderWorks();
        magazine();
        placeTrough();
        if (!pourAndCheck()) return false;
        machinery();
        deep.build();
        p.setGate(dx, dz);
        if (abandoned) abandon();
        p.notes.add((abandoned ? "abandoned " : "") + "mine town: works shelf y " + yW + " at u " + u0 + ", flume " + troughU.length + " cells down to y " + yE
                + ", " + water.size() + " water cells, " + (create ? "Create" : "vanilla") + " machinery, " + count("cottage", "store", "assay", "saloon", "boarding") + " town houses");
        return true;
    }

    String marksText() {
        StringBuilder sb = new StringBuilder();
        for (var e : marks.entrySet()) sb.append(e.getKey()).append('=').append(e.getValue()[0]).append(',').append(e.getValue()[1]).append(',').append(e.getValue()[2]).append(' ');
        return sb.toString().trim();
    }

    long count(String... kinds) { Set<String> k = Set.of(kinds); return p.pieces.stream().filter(r -> k.contains(r.kind())).count(); }

    /** the works shelf: under the summit, its back scarp covering the adit (4+ of rock over the tunnel), cut and fill each at most 10 / 12 */
    static final int SHELF_U = 13, SHELF_V0 = -12, SHELF_V1 = 14;

    boolean works() {
        int best = Integer.MAX_VALUE;
        for (int u = 4; u <= 44; u += 2) {
            List<Integer> hs = new ArrayList<>();
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE; boolean wet = false, out = false;
            for (int a = 0; a <= SHELF_U; a += 2) for (int v = SHELF_V0; v <= SHELF_V1; v += 2) {
                if (!insideF(u + a, v, 4)) { out = true; break; }
                int g = gl(u + a, v); hs.add(g); lo = Math.min(lo, g); hi = Math.max(hi, g);
                if (p.wet(X(u + a, v), Z(u + a, v))) wet = true;
            }
            if (out || wet || hs.isEmpty()) continue;
            Collections.sort(hs);
            int y = hs.get(hs.size() / 2);
            int hood = Integer.MAX_VALUE;
            for (int a = 1; a <= 10; a++) for (int v = -2; v <= 2; v++) hood = Math.min(hood, gl(u - a, v) - y);
            if (hood < 4 || hi - y > 10 || y - lo > 12) continue;
            int sc = (hi - y) + (y - lo) + Math.max(0, hood - 12);
            if (sc < best) { best = sc; u0 = u; yW = y; }
        }
        if (best == Integer.MAX_VALUE) { p.notes.add("mine: no works shelf under the summit (needs 4+ of rock over the adit, cut <= 10, fill <= 12)"); return false; }
        uC = u0 + 4;
        return true;
    }

    void shelf() {
        String[] yard = {"gravel", "cobblestone", "andesite", "gravel", "tuff"};   // no dirt: trees must not root in the yard
        for (int u = u0; u <= u0 + SHELF_U; u++) for (int v = SHELF_V0; v <= SHELF_V1; v++) {
            int x = X(u, v), z = Z(u, v), g = p.gl(x, z);
            p.found(x, z, yW - 1, null);
            p.put(x, yW, z, B(p.pick(yard)));
            p.clear(x, z, yW + 1, Math.max(g, yW) + 2);
        }
        for (int u = u0; u <= u0 + SHELF_U; u++) for (int v = SHELF_V0; v <= SHELF_V1; v++) block(u, v, 0);
        // where the shelf is built out over the slope, a 1:1 talus of the hill's rock runs down from its edge (no bare masonry cliff)
        String talus = p.joined(new String[]{"cobblestone", "andesite", "gravel", "stone", "cobblestone"});
        for (int[] e : new int[][]{{1, 0}, {0, 1}}) {                           // works side only: the town side is where the main street docks
            int ua = e[0] == 1 ? u0 + SHELF_U : u0, ub = u0 + SHELF_U, va = e[1] == 1 ? SHELF_V1 : e[1] == -1 ? SHELF_V0 : SHELF_V0, vb = e[1] == -1 ? SHELF_V0 : SHELF_V1;
            for (int u = ua; u <= ub; u++) for (int v = va; v <= vb; v++) {
                if (e[0] == 1 && v <= 5) continue;                                // the flume and incline leave the shelf here; the town side stays open
                for (int k = 1; k <= 10; k++) {
                    int tu = u + e[0] * k, tv = v + e[1] * k, top = yW - k;
                    if (!insideF(tu, tv, 2) || top <= gl(tu, tv)) break;
                    p.ops.put(RuggedPlan.key(X(tu, tv), top, Z(tu, tv)), new RuggedPlan.Op(talus, 1));
                    block(tu, tv, 0);
                }
            }
        }
        // smithy on the town side of the yard; the rest of the town side is street (the main street docks here)
        int[] door = house(u0 + 1, u0 + 6, -11, -7, yW, fDown, 1, "smithy");
        for (int u = u0; u <= u0 + SHELF_U; u++) for (int v = SHELF_V0; v <= -5; v++) {
            int x = X(u, v), z = Z(u, v);
            if (u >= u0 && u <= u0 + 7 && v >= -12 && v <= -6) continue;   // smithy and its margin
            p.blocked.remove(RuggedPlan.xz(x, z));
            p.streets.put(RuggedPlan.xz(x, z), yW);
        }
        p.streets.put(RuggedPlan.xz(door[0], door[1]), yW);
        p.blocked.remove(RuggedPlan.xz(door[0], door[1]));
        p.pieces.add(new RuggedPlan.Rec("works", Math.min(X(u0, SHELF_V0), X(u0 + SHELF_U, SHELF_V1)), yW, Math.min(Z(u0, SHELF_V0), Z(u0 + SHELF_U, SHELF_V1)),
                Math.max(X(u0, SHELF_V0), X(u0 + SHELF_U, SHELF_V1)), yW + 4, Math.max(Z(u0, SHELF_V0), Z(u0 + SHELF_U, SHELF_V1)), 0, 0, 0));
    }

    /** adit: a timbered tunnel 3 wide driven 10 into the scarp, lined where the rock is thin; the drain channel starts at the spring inside the portal */
    /** piece kinds of the town proper */
    static final Set<String> HOMES = Set.of("cottage", "store", "assay", "saloon", "boarding");
    static final int ADIT = 10;
    /** how long this town's adit is: {@link #ADIT}, or shorter where only the front of the hill has the rock for the stair behind it (MM-404) */
    int adit = ADIT;

    void adit() {
        String lining = "stone|andesite|cobblestone|stone";
        deep = new MineDeep(this);
        adit = deep.aditLength();
        for (int a = 1; a <= adit + 1; a++) {
            int u = u0 - a;
            boolean set = a % 3 == 1;
            boolean end = a == adit + 1;
            for (int v = -2; v <= 2; v++) {
                if (end) { for (int y = yW; y <= yW + 4; y++) op(u, y, v, B(p.pick(p.stone)), 0); continue; }
                op(u, yW - 1, v, B("cobblestone"), 0);
                if (Math.abs(v) == 2) {
                    for (int y = yW; y <= yW + 3; y++) put(u, y, v, set && y > yW ? B(p.LOG, "axis", "y") : B(p.pick(p.stone)));
                } else {
                    put(u, yW, v, v == 1 ? B("cobblestone") : B(p.pick(new String[]{"cobblestone", "gravel", "cobblestone"})));
                    clear(u, v, yW + 1, yW + 3);
                }
                put(u, yW + 4, v, set ? B(p.STRIPPED, "axis", axV) : B(p.pick(p.stone)));
            }
            if (set && !end && !abandoned) put(u, yW + 3, 0, B("lantern", "hanging", "true"));
        }
        // the spring: one source in the drain slot just inside the portal (Q266 C: mine drainage), visible from the yard
        put(u0 - 1, yW - 1, 1, B("cobblestone"));
        if (!abandoned) sources.add(RuggedPlan.key(X(u0 - 1, 1), yW, Z(u0 - 1, 1)));
        allowedWater.add(RuggedPlan.key(X(u0 - 1, 1), yW, Z(u0 - 1, 1)));
        put(u0 - 1, yW, 1, RuggedPlan.AIR);
        // rails along the gallery to the stope, the stope chest at the face
        for (int a = 2; a <= adit; a++) put(u0 - a, yW + 1, -1, B("rail", "shape", axU.equals("x") ? "east_west" : "north_south"));
        op(u0 - adit, yW + 1, 1, B("chest", "facing", fDown) + "#loot=minecraft:chests/abandoned_mineshaft", 3);
        put(u0 - adit + 1, yW + 1, 1, B("barrel", "facing", "up"));
        // portal frame: heavier set at the mouth
        for (int y = yW + 1; y <= yW + 3; y++) for (int v : new int[]{-2, 2}) put(u0 - 1, y, v, B(p.LOG, "axis", "y"));
        for (int v = -2; v <= 2; v++) put(u0 - 1, yW + 4, v, B(p.LOG, "axis", axV));
        int[] pc = {X(u0 - 1, 0), yW + 1, Z(u0 - 1, 0)};
        marks.put("portal", pc);
        p.pieces.add(new RuggedPlan.Rec("adit", Math.min(X(u0 - adit - 1, -2), X(u0 - 1, 2)), yW - 1, Math.min(Z(u0 - adit - 1, -2), Z(u0 - 1, 2)),
                Math.max(X(u0 - adit - 1, -2), X(u0 - 1, 2)), yW + 4, Math.max(Z(u0 - adit - 1, -2), Z(u0 - 1, 2)), pc[0], pc[1], pc[2]));
    }

    /** the bottom: where the flume line has dropped 14+ and the ground is flat enough for the dressing yard; then the trough profile */
    boolean bottom() {
        int start = u0 + SHELF_U + 16;
        uE = Integer.MIN_VALUE;
        int bestSc = Integer.MIN_VALUE;
        for (int u = start; u <= u0 + 110; u++) {
            if (!insideF(u + 10, 19, 4) || !insideF(u + 10, -6, 4)) break;
            if (!insideF(u - 10, 19, 4) || !insideF(u - 10, -6, 4)) continue;    // the whole yard and pond stay in the reference range (round 4: 72,18's pond stood 20 blocks past it, dry)
            int g = gl(u, 1);
            if (yW - g < 14) continue;
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE; boolean wet = false;
            for (int a = -7; a <= 9; a += 2) for (int v = -5; v <= 16; v += 3) {
                int h = gl(u + a, v); lo = Math.min(lo, h); hi = Math.max(hi, h);
                if (p.wet(X(u + a, v), Z(u + a, v))) wet = true;
            }
            if (wet || hi - lo > 9) continue;
            int sc = Math.min(yW - g, 36) * 4 - (hi - lo) - (u - start) / 4;   // the deepest dressing yard up to 36 below the works, flatter and nearer first
            if (uE == Integer.MIN_VALUE || sc > bestSc) { uE = u; bestSc = sc; }
        }
        if (uE == Integer.MIN_VALUE) { p.notes.add("mine: no dressing-yard site where the flume line has dropped 14+ (flat within 9, dry)"); return false; }
        int n = uE - (u0 - 1) + 1;
        troughU = new int[n]; troughV = new int[n];
        int[] target = new int[n];
        for (int i = 0; i < n; i++) {
            int u = u0 - 1 + i;
            troughU[i] = u; troughV[i] = 1;
            target[i] = u <= u0 + SHELF_U ? yW : gl(u, 1) + 1;
        }
        troughY = Flume.profile(yW, target, 6);
        if (troughY == null) { p.notes.add("mine: flume line needs a ditch deeper than " + Flume.MAX_DITCH + " or a trestle over " + Flume.MAX_TRESTLE); return false; }
        yE = troughY[n - 1];
        for (int i = 0; i < n; i++) { troughCells.add(RuggedPlan.xz(X(troughU[i], 1), Z(troughU[i], 1))); block(troughU[i], 1, 2); }
        for (int i = 0; i < n; i++) {
            allowedWater.add(RuggedPlan.key(X(troughU[i], 1), troughY[i], Z(troughU[i], 1)));
            if (i > 0 && troughY[i - 1] > troughY[i]) allowedWater.add(RuggedPlan.key(X(troughU[i], 1), troughY[i - 1], Z(troughU[i], 1)));   // the cell over the drop
        }
        // dressing yard at the water level of the last run: flush launder, pond water 1 below
        for (int u = uE - 10; u <= uE + 9; u++) for (int v = -5; v <= 18; v++) {
            if (troughCells.contains(RuggedPlan.xz(X(u, v), Z(u, v)))) continue;
            int x = X(u, v), z = Z(u, v), g = p.gl(x, z);
            p.found(x, z, yE - 1, null);
            p.put(x, yE, z, B(p.pick(new String[]{"gravel", "andesite", "cobblestone", "gravel"})));
            p.clear(x, z, yE + 1, Math.max(g, yE) + 2);
            block(u, v, 0);
        }
        // settling pond (MM-D555: larger): 7 x 9, 2 deep, its water 1 below the yard, rim flush with the yard; the line drops into it over the near rim
        pondY = yE - 1;
        for (int u = uE; u <= uE + PU + 1; u++) for (int v = PV0 - 1; v <= PV1 + 1; v++) {
            boolean in = u >= uE + 1 && u <= uE + PU && v >= PV0 && v <= PV1;
            if (u == uE && v >= 0 && v <= 2) {                      // under the trough's last cell and its walls: rim up to the trough floor
                for (int y = pondY - 2; y <= yE - 1; y++) put(u, y, v, B(p.pick(p.dress)));
                continue;
            }
            int x = X(u, v), z = Z(u, v);
            if (in) {
                put(u, pondY - 2, v, B(p.pick(p.stone)));
                for (int y = pondY - 1; y <= pondY; y++) { put(u, y, v, RuggedPlan.AIR); sources.add(RuggedPlan.key(x, y, z)); allowedWater.add(RuggedPlan.key(x, y, z)); }
                allowedWater.add(RuggedPlan.key(x, yE, z));
                put(u, yE, v, RuggedPlan.AIR);
                pondCells.add(new int[]{x, z});
            } else {
                for (int y = pondY - 2; y <= yE; y++) put(u, y, v, B(p.pick(p.dress)));
            }
        }
        tailrace();                                                  // before the pond's margin is blocked: the race leaves through it
        for (int u = uE; u <= uE + PU + 1; u++) for (int v = PV0 - 1; v <= PV1 + 1; v++) block(u, v, 7);   // rule 4: no other floor within 6 of the pond (they could sit below its water)
        p.pieces.add(new RuggedPlan.Rec("pond", Math.min(X(uE, PV0 - 1), X(uE + PU + 1, PV1 + 1)), pondY - 2, Math.min(Z(uE, PV0 - 1), Z(uE + PU + 1, PV1 + 1)),
                Math.max(X(uE, PV0 - 1), X(uE + PU + 1, PV1 + 1)), yE, Math.max(Z(uE, PV0 - 1), Z(uE + PU + 1, PV1 + 1)), 0, 0, 0));
        // dressing shed beside the wheel (wheel at uE - 3), door uphill toward the incline foot
        int[] dd = house(uE - 6, uE, 4, 10, yE, fUp, 1, "dressing");
        p.streets.put(RuggedPlan.xz(dd[0], dd[1]), yE);
        return true;
    }

    /** pond interior: u uE+1 .. uE+PU, v PV0 .. PV1 */
    static final int PU = 7, PV0 = -3, PV1 = 5;

    /** how far from the pond centre the tailrace looks for water (MM-D560 Q278 B), and how far it may run past the town's plan radius */
    static final int RACE_REACH = 64, RACE_OUT = 20, RACE_FALL = 6, CHAN_OVER = 4;

    /** tailrace (MM-D555): the overflow of the settling pond runs to a body of natural water within reach, when one lies at or below the pond */
    int[] raceX = new int[0], raceZ = new int[0], raceY = new int[0];
    int[] raceOut;                                    // the natural-water column the race empties into
    final Set<Long> raceCells = new HashSet<>();

    void tailrace() {
        int pcu = uE + 1 + PU / 2, pcv = (PV0 + PV1) / 2;
        List<int[]> cand = new ArrayList<>();                     // u, v, water y, Streams channel (1) or not, squared distance
        int channels = 0;
        for (int a = -RACE_REACH; a <= RACE_REACH; a++) for (int c = -RACE_REACH; c <= RACE_REACH; c++) {
            int u = pcu + a, v = pcv + c;
            if (!insideF(u, v, -RACE_OUT)) continue;
            int x = X(u, v), z = Z(u, v);
            // a planned Streams channel (tradewind-lib's reader of the Streams plan) the noise heights cannot see yet, or natural standing water
            int ch = T.channelY(x, z), w;
            if (ch != Integer.MIN_VALUE) { channels++; w = ch; }
            else if ((a & 1) == 0 && (c & 1) == 0 && p.wet(x, z)) w = p.wtop(x, z);
            else continue;
            if (w > pondY || w < pondY - 40) continue;
            boolean deep = ch != Integer.MIN_VALUE;                  // the race is carried through to this cell (a Streams channel's centre, or a lake cell with water all round it at 2 cells)
            if (!deep) {
                deep = true;
                for (int du = -2; du <= 2 && deep; du += 2) for (int dv = -2; dv <= 2; dv += 2)
                    if (!p.wet(X(u + du, v + dv), Z(u + du, v + dv)) || p.wtop(X(u + du, v + dv), Z(u + du, v + dv)) > pondY) { deep = false; break; }
            }
            // the noise shore is off the real one by a few blocks (round 4: three races ended on the bank 1-3 cells short): prefer a target in the open water
            cand.add(new int[]{u, v, w, ch != Integer.MIN_VALUE ? 1 : 0, a * a + c * c + (deep ? 0 : 144), deep ? 1 : 0});
        }
        if (cand.isEmpty()) { p.notes.add("tailrace: no natural water at or below the pond within " + RACE_REACH + " (" + channels + " Streams channel cells seen)"); return; }
        cand.sort(Comparator.comparingInt(t -> t[4]));
        // the nearest water first, then farther targets 6+ apart; each tried with the race leaving along u then v, and along v then u
        List<int[]> tried = new ArrayList<>();
        String why = "";
        for (int[] t : cand) {
            boolean near = false;
            for (int[] q : tried) if (Math.abs(q[0] - t[0]) + Math.abs(q[1] - t[1]) < 6) { near = true; break; }
            if (near) continue;
            tried.add(t);
            int[] tt = t;
            if (t[3] == 1) {                                        // MM-D563 Q282: carry the race into the channel, to its centre line
                int[] c = channelCentre(t[0], t[1]);
                int cy = T.channelY(X(c[0], c[1]), Z(c[0], c[1]));
                if (cy == Integer.MIN_VALUE || cy > pondY) { why = "channel centre above the pond"; continue; }
                tt = new int[]{c[0], c[1], cy, 1, t[4], 1};
            }
            for (boolean alongU : new boolean[]{true, false}) {
                why = raceTo(tt, alongU, pcu, pcv);
                if (why == null) { p.notes.add("tailrace: " + raceX.length + " cells from the pond to " + (t[3] == 1 ? "a Streams channel" : "natural water") + " at " + raceOut[0] + "," + raceOut[2] + "," + raceOut[1] + " (target " + tried.size() + ", " + channels + " Streams channel cells seen)"); return; }
            }
            if (tried.size() >= 12) break;
        }
        p.notes.add("tailrace: not joined, " + tried.size() + " water targets tried, last: " + why + " (" + channels + " Streams channel cells seen)");
    }

    /** centre of the planned Streams channel at (u, v): the midpoint of its run across whichever axis is narrower (MM-D563 Q282; the plan's cells
     *  carry no centre line, and Streams carves the real river some blocks off the plan, so the race goes at least to the middle) */
    int[] channelCentre(int u, int v) {
        int best = Integer.MAX_VALUE;
        int[] c = {u, v};
        for (int axis = 0; axis < 2; axis++) {
            int lo = 0, hi = 0;
            while (lo > -24 && inChannel(u + (axis == 0 ? lo - 1 : 0), v + (axis == 1 ? lo - 1 : 0))) lo--;
            while (hi < 24 && inChannel(u + (axis == 0 ? hi + 1 : 0), v + (axis == 1 ? hi + 1 : 0))) hi++;
            if (hi - lo < best) { best = hi - lo; c = axis == 0 ? new int[]{u + (lo + hi) / 2, v} : new int[]{u, v + (lo + hi) / 2}; }
        }
        return c;
    }
    boolean inChannel(int u, int v) { return T.channelY(X(u, v), Z(u, v)) != Integer.MIN_VALUE; }

    /** lay out one race from the pond rim to the water at {@code t}; null when placed, else why not (nothing is written then) */
    String raceTo(int[] t, boolean alongU, int pcu, int pcv) {
        int su = Integer.signum(t[0] - pcu), sv = Integer.signum(t[1] - pcv);
        if (alongU && su == 0 || !alongU && sv == 0) return "no leg along " + (alongU ? "u" : "v");
        int cu, cv;
        if (alongU) { if (su < 0) return "water up the flume"; cu = uE + PU + 1; cv = pcv; }
        else { cu = pcu; cv = sv > 0 ? PV1 + 1 : PV0 - 1; }
        List<int[]> path = new ArrayList<>();
        int[] out = null;
        for (int step = 0; step < 2 * RACE_REACH + 20; step++) {
            path.add(new int[]{cu, cv});
            int nu = cu, nv = cv;
            if (alongU && cu != t[0]) nu += su; else if (!alongU && cv != t[1]) nv += sv; else if (cu != t[0]) nu += Integer.signum(t[0] - cu); else if (cv != t[1]) nv += Integer.signum(t[1] - cv); else return "reached the target cell dry";
            int nx = X(nu, nv), nz = Z(nu, nv);
            boolean through = t[5] == 1;
            if (through && nu == t[0] && nv == t[1]) { out = new int[]{nx, nz, t[2]}; break; }     // the channel's centre line / the open-water cell
            if (!through && p.wet(nx, nz) && p.wtop(nx, nz) <= pondY) { out = new int[]{nx, nz, p.wtop(nx, nz)}; break; }
            if (!insideF(nu, nv, -RACE_OUT) || troughCells.contains(RuggedPlan.xz(nx, nz))) return "the way leaves the town or meets the flume";
            boolean inYard = nu >= uE - 10 && nu <= uE + 9 && nv >= -5 && nv <= 18, inPond = nu >= uE && nu <= uE + PU + 1 && nv >= PV0 - 1 && nv <= PV1 + 1;
            if (inPond && step > 0) return "the way crosses the pond";
            if (nu >= uE - 7 && nu <= uE + 1 && nv >= 3 && nv <= 18) return "the way meets the dressing shed";
            if (p.isBlocked(nx, nz) && !inYard && !inPond) return "the way is blocked";
            cu = nu; cv = nv;
        }
        if (out == null) return "no water reached";
        if (t[3] == 1) {
            // the Streams plan is only a plan: the river it carves lies a few blocks off it (round 4: 72,18 ended 3 short of the real water, -12,7 4 short), so
            // the race runs on past the plan's centre line, the way it was going, for up to CHAN_OVER more cells, as far as the ground allows
            int[] last = path.get(path.size() - 1);
            int du = Integer.signum(t[0] - last[0]), dv = Integer.signum(t[1] - last[1]);
            List<int[]> ext = new ArrayList<>(path);
            ext.add(new int[]{t[0], t[1]});
            int eu = t[0], ev = t[1];
            for (int k = 0; k < CHAN_OVER && (du != 0 || dv != 0); k++) {
                int nu = eu + du, nv = ev + dv;
                if (!insideF(nu, nv, -RACE_OUT) || troughCells.contains(RuggedPlan.xz(X(nu, nv), Z(nu, nv))) || p.isBlocked(X(nu, nv), Z(nu, nv))) break;
                ext.add(new int[]{nu, nv}); eu = nu; ev = nv;
            }
            if (ext.size() > path.size() + 1) {
                int[] tg = new int[ext.size()];
                for (int i = 0; i < tg.length; i++) tg[i] = Math.max(gl(ext.get(i)[0], ext.get(i)[1]) + 1, out[2]);
                if (raceProfile(pondY, tg, out[2]) != null) {
                    p.notes.add("tailrace: runs " + (ext.size() - path.size() - 1) + " cells past the planned channel's centre line");
                    path = ext;
                    out = new int[]{X(eu + du, ev + dv), Z(eu + du, ev + dv), out[2]};
                }
            }
        }
        int n = path.size();
        int[] target = new int[n];
        for (int i = 0; i < n; i++) target[i] = Math.max(gl(path.get(i)[0], path.get(i)[1]) + 1, out[2]);
        int[] y = raceProfile(pondY, target, out[2]);
        if (y == null) return "ditch deeper than " + Flume.MAX_DITCH + " or trestle over " + Flume.MAX_TRESTLE;
        int flat = 0;
        for (int i = 0; i < n; i++) if (y[i] == out[2]) flat++;
        // MM-D563 Q283: a level stretch is a still canal of source blocks, the drop into it the weir. Flowing water dies 7 cells after its last drop, so any
        // stretch of 7 or more at the water's level (round 4: 33,-11, 50,-41, 20,-14, 53,-71 ended dry on the bank) needs sources, not only one over 20
        boolean canal = flat > Flume.MAX_RUN;
        raceX = new int[n]; raceZ = new int[n]; raceY = y;
        for (int i = 0; i < n; i++) {
            raceX[i] = X(path.get(i)[0], path.get(i)[1]); raceZ[i] = Z(path.get(i)[0], path.get(i)[1]);
            raceCells.add(RuggedPlan.xz(raceX[i], raceZ[i]));
            allowedWater.add(RuggedPlan.key(raceX[i], y[i], raceZ[i]));
            if (i > 0) for (int yy = y[i] + 1; yy <= y[i - 1]; yy++) allowedWater.add(RuggedPlan.key(raceX[i], yy, raceZ[i]));   // the fall over a drop
            p.block(raceX[i], raceZ[i], 2);
        }
        int weir = -1;
        if (canal) {
            for (int i = 0; i < n; i++) if (y[i] == out[2]) { if (weir < 0) weir = i; sources.add(RuggedPlan.key(raceX[i], y[i], raceZ[i])); }
            p.notes.add("tailrace: level canal of " + flat + " cells at y " + out[2] + ", weir at " + raceX[weir] + "," + raceZ[weir] + " (drop " + (weir > 0 ? y[weir - 1] - y[weir] : 0) + ")");
        }
        for (int yy = out[2] + 1; yy <= y[n - 1]; yy++) allowedWater.add(RuggedPlan.key(out[0], yy, out[1]));   // falling into the water at the outlet
        raceOut = out;
        p.tail = new int[]{raceX[n - 1], raceY[n - 1], raceZ[n - 1]};
        return null;
    }

    /** water y along a race: never rises, never below the water it joins; follows falling ground down by up to RACE_FALL a cell (water falls
     *  straight down a drop and does not spread from the fall), a level run of at most {@link Flume#MAX_RUN} then a drop of 1; null past the ditch / trestle limits */
    static int[] raceProfile(int y0, int[] target, int floor) {
        int n = target.length;
        int[] y = new int[n];
        y[0] = y0;
        int run = 1;
        for (int i = 1; i < n; i++) {
            int yi = y[i - 1];
            if (yi > target[i]) yi = Math.max(target[i], yi - RACE_FALL);
            else if (run >= Flume.MAX_RUN) yi = yi - 1;
            yi = Math.max(yi, floor);
            run = yi < y[i - 1] ? 1 : run + 1;
            y[i] = yi;
            if (y[i] < target[i] - Flume.MAX_DITCH || y[i] - target[i] > Flume.MAX_TRESTLE) return null;
        }
        return y;
    }

    /** hoist house over the drum, headframe over the shaft (MM-D553): the launder wheel W1 drives the drum and, up a line shaft, the sheave */
    void hoist() {
        int top = yW + 16;
        house(u0 + 1, u0 + 7, 3, 7, yW, fDown, 1, "hoist");
        // headframe 5 x 5 on posts, girts every 5, deck at top - 1
        for (int u = uC - 2; u <= uC + 2; u++) for (int v = 9; v <= 13; v++) {
            boolean cu = Math.abs(u - uC) == 2, cv = v == 9 || v == 13;
            if (cu && cv) for (int y = yW + 1; y < top; y++) put(u, y, v, B(p.STRIPPED, "axis", "y"));
            else if (cu || cv) for (int y = yW + 5; y < top; y += 5) put(u, y, v, B(p.STRIPPED, "axis", cu ? axV : axU));
            else if (!(u == uC && v == 11)) put(u, top - 1, v, B(p.PLANK));
        }
        shaft();
        if (!create) {
            // the rope: chain from the sheave down into the collar, a kibble (ore bucket) at its end
            for (int y = yW - 6; y < top; y++) put(uC, y, 11, B("chain", "axis", "y"));
            put(uC, yW - 7, 11, B("barrel", "facing", "up"));
        }
        // sheave support: posts each side of the sheave on the deck
        put(uC, top, 13, B(p.LOG, "axis", "y"));
        if (!create) marks.put("sheave", new int[]{X(uC, 11), top, Z(uC, 11)});
        p.pieces.add(new RuggedPlan.Rec("headframe", Math.min(X(uC - 2, 9), X(uC + 2, 13)), yW, Math.min(Z(uC - 2, 9), Z(uC + 2, 13)), Math.max(X(uC - 2, 9), X(uC + 2, 13)), top + 2, Math.max(Z(uC - 2, 9), Z(uC + 2, 13)), 0, 0, 0));
        // tipple at the incline head: ore bin on posts, a chute (Create) or a hopper (vanilla) down to the rails
        for (int u = u0 + 9; u <= u0 + 12; u++) for (int v = 3; v <= 5; v++) {
            boolean edge = u == u0 + 9 || u == u0 + 12 || v == 3 || v == 5;
            if ((u == u0 + 9 || u == u0 + 12) && (v == 3 || v == 5)) for (int y = yW + 1; y <= yW + 5; y++) put(u, y, v, B(p.LOG, "axis", "y"));
            put(u, yW + 4, v, B(p.PLANK));
            if (edge && !((u == u0 + 9 || u == u0 + 12) && (v == 3 || v == 5))) put(u, yW + 5, v, B(p.FENCE));
        }
        put(u0 + 10, yW + 5, 4, B("barrel", "facing", "up"));
        op(u0 + 11, yW + 5, 4, B("chest", "facing", fUp) + "#loot=minecraft:chests/abandoned_mineshaft", 3);
        put(u0 + 12, yW + 3, 4, create ? B("create:chute") : B("hopper", "facing", "down"));
        put(u0 + 12, yW + 2, 4, create ? B("create:chute") : B(p.FENCE));
    }

    /** shaft bottom (its floor) and the station levels: MM-D555, a shaft cut ~100 below the collar */
    int shaftFloor;
    final List<Integer> stations = new ArrayList<>();
    static final int SHAFT_DEPTH = 100, STATION_EVERY = 24, DRIFT = 12;
    /** the Create rope pulley stopped and reversed at Offset 100 in every 1.4.1 town though the program asked for 113 (not diagnosed): the cage travels 100 */
    static final int HOIST_TRAVEL = 100;
    /** the extra raise that parks the kibble against the top each cycle (and is its rest there: ~77 s at 8 RPM) */
    static final int HOIST_HOME = 30;

    /**
     * The mine shaft under the headframe (MM-D555): 3 x 3 clear, 100 deep (never within 8 of the world floor), lined: a timber set every 4
     * (corner posts, girts round the walls), stone lining elsewhere so caves and fill never open into it; a ladder all the way down the far wall;
     * a station every 24 with a drift into the hill (rails, sets every 3, ore at the face, a chest at the deepest level).
     */
    void shaft() {
        int depth = Math.min(SHAFT_DEPTH, yW - (-64 + 8));
        shaftFloor = yW - depth;
        for (int y = shaftFloor + 1; y <= yW; y++) {
            boolean set = (yW - y) % 4 == 3;
            for (int u = uC - 2; u <= uC + 2; u++) for (int v = 9; v <= 13; v++) {
                boolean ring = Math.abs(u - uC) == 2 || v == 9 || v == 13;
                boolean corner = Math.abs(u - uC) == 1 && (v == 10 || v == 12);
                if (ring) {
                    if (y > gl(u, v) && y >= yW - 1) continue;                           // the collar above ground is the headframe's
                    put(u, y, v, set ? B(p.STRIPPED, "axis", v == 9 || v == 13 ? axU : axV) : B(p.pick(y < 0 ? new String[]{"cobbled_deepslate", "deepslate", "tuff"} : p.stone)));
                } else if (corner && y < yW - 1) put(u, y, v, B(p.LOG, "axis", "y"));
                else op(u, y, v, RuggedPlan.AIR, 0);
            }
            put(uC, y, 12, B("ladder", "facing", fMinusV));
        }
        for (int u = uC - 2; u <= uC + 2; u++) for (int v = 9; v <= 13; v++) put(u, shaftFloor, v, B(p.PLANK));
        put(uC, shaftFloor, 12, B(p.PLANK));
        marks.put("shaftfloor", new int[]{X(uC, 11), shaftFloor, Z(uC, 11)});
        // stations: a level every 24 down, the deepest one on the shaft floor
        // stations every 24 down to the cage's lowest stop (HOIST_TRAVEL below its start, 14 over the collar); the shaft runs on below as the sump
        for (int ys = yW - STATION_EVERY; ys > yW + 14 - HOIST_TRAVEL + 6 && ys >= shaftFloor + 1; ys -= STATION_EVERY) stations.add(ys);
        stations.add(Math.max(shaftFloor + 1, yW + 14 - HOIST_TRAVEL));
        String[] ores = {"coal_ore", "iron_ore", "copper_ore", "gold_ore", "redstone_ore"};
        for (int k = 0; k < stations.size(); k++) {
            int ys = stations.get(k);
            boolean deep = ys < 0;
            for (int a = 0; a <= DRIFT; a++) {
                int u = uC - 2 - a;
                boolean set = a % 3 == 1;
                for (int v = 10; v <= 12; v++) {
                    put(u, ys - 1, v, v == 11 ? B("gravel") : B(deep ? "cobbled_deepslate" : "cobblestone"));
                    for (int y = ys; y <= ys + 2; y++) {
                        if (set && v != 11 && y < ys + 2) put(u, y, v, B(p.LOG, "axis", "y"));
                        else if (set && y == ys + 2) put(u, y, v, B(p.STRIPPED, "axis", axV));
                        else op(u, y, v, RuggedPlan.AIR, 0);
                    }
                    put(u, ys + 3, v, B(deep ? "cobbled_deepslate" : p.pick(p.stone)));   // a roof even where a cave crosses
                }
                for (int y = ys - 1; y <= ys + 3; y++) for (int v : new int[]{9, 13}) put(u, y, v, B(deep ? "cobbled_deepslate" : p.pick(p.stone)));
                if (a >= 1 && a < DRIFT) put(u, ys, 11, B("rail", "shape", axU.equals("x") ? "east_west" : "north_south"));
                if (!abandoned && a % 6 == 4) put(u, ys + 2, 11, B("lantern", "hanging", "true"));
            }
            int face = uC - 3 - DRIFT;
            for (int v = 9; v <= 13; v++) for (int y = ys - 1; y <= ys + 3; y++) put(face, y, v, B((deep ? "deepslate_" : "") + ores[Math.floorMod(v * 7 + y * 3 + k, ores.length)]));
            // the station: the drift opens into the shaft; landing plank across the ladder side
            for (int y = ys; y <= ys + 2; y++) op(uC - 2, y, 11, RuggedPlan.AIR, 0);
            // landing: off the ladder (uC, v 12) onto planks round the corner post to the drift mouth, clear of the kibble's path (uC, v 11)
            for (int y = ys; y <= ys + 2; y++) op(uC - 1, y, 12, RuggedPlan.AIR, 0);
            put(uC - 1, ys - 1, 12, B(p.PLANK));
            put(uC - 1, ys - 1, 11, B(p.PLANK));
            if (k == stations.size() - 1) op(uC - 2 - DRIFT, ys, 10, B("chest", "facing", fDown) + "#loot=minecraft:chests/abandoned_mineshaft", 3);
            else if (k == 0) op(uC - 4, ys, 11, B("rail", "shape", axU.equals("x") ? "east_west" : "north_south") + "#cart=minecraft:chests/abandoned_mineshaft", 3);
        }
        p.pieces.add(new RuggedPlan.Rec("shaft", Math.min(X(uC - 3 - DRIFT, 9), X(uC + 2, 13)), shaftFloor, Math.min(Z(uC - 3 - DRIFT, 9), Z(uC + 2, 13)),
                Math.max(X(uC - 3 - DRIFT, 9), X(uC + 2, 13)), yW, Math.max(Z(uC - 3 - DRIFT, 9), Z(uC + 2, 13)), 0, 0, 0));
        p.notes.add("shaft " + depth + " deep to y " + shaftFloor + ", " + stations.size() + " stations");
    }

    /**
     * Ropeway cable from the tipple to the ore bin (MM-D553 soft compat). ON since MM-330: the 2026-12-16 spike saw "no ropeway:line after load" because
     * RuggedPiece.ropeLine passed absolute eye coordinates (Ropeway wants them relative to each anchor block's corner), so the entity sat ~200 blocks away.
     * Fixed and verified through generation and a full restart; see docs/research/ropeway-integration.md.
     */
    static final boolean ROPEWAY_LINES = true;

    /** rail incline beside the flume (v 4) from the tipple to the ore bin above the dressing shed; rails descend at most 1 per block */
    int inclineFoot;
    void incline() {
        inclineFoot = uE - 11;
        int h = yW, prevH = yW;
        String flat = axU.equals("x") ? "east_west" : "north_south";
        for (int u = u0 + 12, i = 0; u <= inclineFoot; u++, i++) {
            int g = gl(u, 4);
            prevH = h;
            if (u > u0 + SHELF_U && g < h) h--;
            int x = X(u, 4), z = Z(u, 4);
            if (u > u0 + SHELF_U) {
                p.clear(x, z, h + 1, Math.max(g, h) + 3);
                if (g < h - 1) {
                    p.put(x, h, z, B(p.PLANK));
                    p.put(x, h - 1, z, B(p.STRIPPED, "axis", axV));
                    if (i % 3 == 0) p.post(x, z, h - 2, p.LOG);
                } else {
                    p.found(x, z, h - 1, null);
                    p.put(x, h, z, B("gravel"));
                }
            }
            boolean gap = abandoned && i % 7 == 5;
            String shape = h < prevH ? "ascending_" + fUp : flat;
            String rail = u <= u0 + SHELF_U + 1 && h == prevH ? B("powered_rail", "shape", flat, "powered", "false") : B("rail", "shape", shape);
            boolean cart = !gap && (u == u0 + SHELF_U || u == inclineFoot || abandoned && u == (u0 + SHELF_U + inclineFoot) / 2);
            if (cart) op(u, h + 1, 4, rail + "#cart=minecraft:chests/abandoned_mineshaft", 3);
            else if (!gap) put(u, h + 1, 4, rail);
            block(u, 4, 1);
        }
        // ore bin at the foot
        for (int v = 3; v <= 5; v++) {
            put(inclineFoot + 1, h, v, B(p.PLANK));
            put(inclineFoot + 1, h + 1, v, v == 4 ? B("barrel", "facing", "up") : B(p.PLANK));
            put(inclineFoot + 1, h + 2, v, B(p.FENCE));
        }
        if (ROPEWAY_LINES && RuggedPlan.ropeway) {   // Ropeway soft compat: a cable from the tipple post to the ore bin, over the incline
            int bx = X(inclineFoot + 1, 3), bz = Z(inclineFoot + 1, 3);
            put(inclineFoot + 1, h + 3, 3, B("ropeway:anchor", "face", "floor", "facing", fUp));
            op(u0 + 9, yW + 6, 3, B("ropeway:anchor", "face", "floor", "facing", fDown) + "#ropeline=" + bx + "," + (h + 3) + "," + bz, 3);
            marks.put("ropeway", new int[]{X(u0 + 9, 3), yW + 6, Z(u0 + 9, 3)});
        }
        p.pieces.add(new RuggedPlan.Rec("incline", Math.min(X(u0 + 12, 4), X(inclineFoot, 4)), h, Math.min(Z(u0 + 12, 4), Z(inclineFoot, 4)), Math.max(X(u0 + 12, 4), X(inclineFoot, 4)), yW + 2, Math.max(Z(u0 + 12, 4), Z(inclineFoot, 4)), 0, 0, 0));
    }

    /** spoil fan tipped off the works, down the slope beside the headframe: a 1:1 cone of the hill's own waste rock, never under a street or house */
    void dump() {
        String[] spoil = T.biome(sx, sz).contains("badlands") ? new String[]{"red_sand", "terracotta", "gravel", "coarse_dirt"}
                : new String[]{"gravel", "andesite", "tuff", "cobblestone", "gravel"};
        int n = 0;
        for (int k = 1; k <= 12; k++) for (int v = 8; v <= 16; v++) {
            int u = u0 + SHELF_U + k;
            if (!insideF(u, v, 3) || blockedF(u, v)) continue;
            int top = yW - k - Math.abs(v - 12) / 2;
            if (top <= gl(u, v)) continue;
            p.ops.put(RuggedPlan.key(X(u, v), top, Z(u, v)), new RuggedPlan.Op(p.joined(spoil), 1));
            block(u, v, 0); n++;
        }
        p.notes.add("spoil fan " + n + " columns");
    }

    // ------------------------------------------------------------------ the town
    boolean town() {
        final int side = 1;
        RuggedPlan.Sides townSide = (x, z) -> vOf((int) Math.round(x), (int) Math.round(z)) <= -6;
        int[] b = null;
        for (int[] t : new int[][]{{-14, 16, 2}, {-20, 20, 3}, {-28, 26, 3}}) {
            b = p.shelf(X(uE - 6, t[0]), Z(uE - 6, t[0]), t[1], 0, null, t[2], (x, z) -> vOf(x, z) > -8 || p.isBlocked(x, z));
            if (b != null) break;
        }
        if (b == null) { p.notes.add("mine: no plaza site on the town side at the bottom"); return false; }
        int ph = p.plaza(b[0], b[1], 3, true);
        // the town bell (MM-D624: a mining town is a village): the meeting point villagers gather at and the shift bell, hung under the well roof (no street cell loses headroom). Bounty boards and the
        // village sweeps find a village's centre by this POI.
        p.put(b[0], ph + 2, b[1], B("bell", "attachment", "ceiling", "facing", "north"));
        Map<Long, Integer> yardGoal = new HashMap<>();
        for (int u = u0; u <= u0 + SHELF_U; u++) for (int v = SHELF_V0; v <= -5; v++) { Integer h = p.streets.get(RuggedPlan.xz(X(u, v), Z(u, v))); if (h != null) yardGoal.put(RuggedPlan.xz(X(u, v), Z(u, v)), h); }
        // the main street climbs from the plaza to the works yard
        List<RuggedPlan.Cell> main = null;
        for (int[] sp : new int[][]{{3, 0}, {0, 3}, {-3, 0}, {0, -3}}) {
            int s0x = b[0] + sp[0], s0z = b[1] + sp[1];
            Integer h = p.streets.get(RuggedPlan.xz(s0x, s0z));
            if (h == null) continue;
            p.streets.remove(RuggedPlan.xz(s0x, s0z));
            main = p.route(s0x, s0z, h, 4, 5, 1.6, 200000, yardGoal);
            p.streets.put(RuggedPlan.xz(s0x, s0z), h);
            if (main != null) break;
        }
        if (main == null) { p.notes.add("mine: no main street from the plaza up to the works yard"); return false; }
        p.lay(main, 3, "street");
        p.notes.add("main street " + main.size() + " cells, plaza " + b[0] + "," + b[1] + " y " + ph);
        // civic row along the middle of the main street, cottages round its upper and lower thirds and the plaza
        RuggedPlan.Cell mid = main.get(main.size() / 2);
        for (String kind : new String[]{"store", "assay", "saloon", "boarding"})
            p.placeHouses(p.candidates(mid.x(), mid.z(), 5, 22, 400, false, 6, townSide), 1, new int[]{mid.x(), mid.z()}, kind);
        for (double f : new double[]{0.2, 0.75}) {
            RuggedPlan.Cell a = main.get((int) (main.size() * f));
            p.placeHouses(p.candidates(a.x(), a.z(), 5, 26, 500, false, 6, townSide), 4, new int[]{a.x(), a.z()}, "cottage");
        }
        p.placeHouses(p.candidates(b[0], b[1], 6, 26, 500, false, 6, townSide), 4, b, "cottage");
        if (count("cottage", "store", "assay", "saloon", "boarding") < 4) { p.notes.add("mine: fewer than 4 town houses fit"); return false; }
        return true;
    }

    /** powder works beyond the dressing shed (Q267: shown with workshops and stores; no recipe chain in v1) */
    void powderWorks() {
        int ua = uE - 6, ub = uE - 1, va = 13, vb = 17;            // 2 clear of the dressing shed: the roofs do not touch
        for (int u = ua - 1; u <= ub + 1; u++) for (int v = va - 1; v <= vb + 1; v++) if (!insideF(u, v, 2)) return;
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int u = ua; u <= ub; u++) for (int v = va; v <= vb; v++) { lo = Math.min(lo, gl(u, v)); hi = Math.max(hi, gl(u, v)); }
        if (yE - lo > 10) { p.notes.add("no powder works: ground under it more than 10 below the yard"); return; }
        house(ua, ub, va, vb, yE, fMinusV, 1, "powder");
    }

    /** the powder magazine's centre, for the tests (no earth traverse: MM-403, Conner 2026-12-18) */
    int[] magC;
    /** look of the magazine (MM-D589): "A" octagonal, pyramidal roof, corner buttresses; "B" round, conical roof, side buttresses,
     *  "AB" alternates by start (side-by-side renders). Both: rubble stone, steep deepslate roof, lobby porch, round vent over the door */
    static String magStyle = System.getProperty("cliffvillages.magazineStyle", "B");

    private static final int MR = 5;                       // magazine radius (cells), wall height 6, steep roof, lobby on the door side
    private double mm(boolean oct, int s, int t) { return oct ? Math.max(Math.max(Math.abs(s), Math.abs(t)), (Math.abs(s) + Math.abs(t)) / 1.6) : Math.hypot(s, t) / 1.12; }
    private boolean mIn(boolean oct, int s, int t) { return mm(oct, s, t) <= MR + 0.01; }
    private static int hash(int a, int b, int c) { return Math.floorMod((a * 73856093) ^ (b * 19349663) ^ (c * 83492791), 1000); }

    /** magazine (MM-D589, a landmark): an octagonal or round stone store ~13 across on a rise 24+ from every house, stepped buttresses, steep slate roof,
     *  lobby porch, a lightning-rod mast, on its own path (no earth walls, MM-403). Played-out towns: it has blown up (crater, stubs, debris) */
    void magazine() {
        List<RuggedPlan.Rec> homes = p.pieces.stream().filter(r -> Set.of("cottage", "store", "assay", "saloon", "boarding", "smithy").contains(r.kind())).toList();
        // MM-D594: the powder is processed at the bottom, so the magazine stands on the bottom shelf near the powder works / dressing yard (the works buildings are not
        // houses: the 24-from-houses rule is kept for cottages, stores, assay, saloon, boarding and smithy, the works may stand close); else anywhere as before
        RuggedPlan.Rec proc = p.pieces.stream().filter(r -> r.kind().equals("powder")).findFirst().orElse(p.pieces.stream().filter(r -> r.kind().equals("dressing")).findFirst().orElse(null));
        int[] best = null; double bestSc = -1e9;
        boolean bottom = false;
        for (int pass = 0; pass < 2 && best == null; pass++) {
            bottom = pass == 0 && proc != null;
            if (pass == 0 && proc == null) continue;
            for (int u = bottom ? uE : u0 + 4; u <= uE + (bottom ? 34 : 12); u += 3) for (int v = -44; v <= 34; v += 3) {
                if (!insideF(u, v, 12)) continue;
                boolean free = true;
                for (int a = -10; a <= 10 && free; a++) for (int c = -10; c <= 10; c++) if (blockedF(u + a, v + c) || p.streets.containsKey(RuggedPlan.xz(X(u + a, v + c), Z(u + a, v + c))) || p.wet(X(u + a, v + c), Z(u + a, v + c))) { free = false; break; }
                if (!free || p.slope3(X(u, v), Z(u, v)) > 4) continue;
                double dmin = 1e9;
                int x = X(u, v), z = Z(u, v);
                for (RuggedPlan.Rec r : homes) dmin = Math.min(dmin, Math.hypot(Math.max(0, Math.max(r.x0() - 9 - x, x - 9 - r.x1())), Math.max(0, Math.max(r.z0() - 9 - z, z - 9 - r.z1()))));
                if (dmin < 25) continue;
                double sc;
                if (bottom) {
                    double dp = Math.hypot((proc.x0() + proc.x1()) / 2.0 - x, (proc.z0() + proc.z1()) / 2.0 - z);
                    if (dp < 16) continue;
                    sc = -Math.abs(dp - 22) - p.slope3(x, z);          // near the powder works, close enough to take the neighbours with it
                } else {
                    double ring = 0; int rn = 0;
                    for (int k = 0; k < 16; k++) { double an = k * Math.PI / 8; ring += p.gl(x + (int) Math.round(18 * Math.cos(an)), z + (int) Math.round(18 * Math.sin(an))); rn++; }
                    double rise = Math.max(-3, Math.min(10, p.gl(x, z) - ring / rn));
                    sc = -Math.abs(dmin - 30) - p.slope3(x, z) + 0.8 * rise;
                }
                if (sc > bestSc) { bestSc = sc; best = new int[]{u, v}; }
            }
        }
        if (best == null) { p.notes.add("no magazine site 24+ from every house"); return; }
        int mu = best[0], mv = best[1], fy = gl(mu, mv);
        int mx = X(mu, mv), mz = Z(mu, mv);
        // the door faces the cardinal direction farthest in angle from every house, so it faces away from the town
        int ox = 1, oz = 0; double bestAng = -1;
        if (bottom) { ox = dx; oz = dz; bestAng = 9; }                       // MM-D594: the door faces down the hill
        else for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            double mn = Math.PI;
            for (RuggedPlan.Rec r : homes) {
                double ex = (r.x0() + r.x1()) / 2.0 - mx, ez = (r.z0() + r.z1()) / 2.0 - mz;
                mn = Math.min(mn, Math.acos(Math.max(-1, Math.min(1, (ex * d[0] + ez * d[1]) / Math.hypot(ex, ez)))));
            }
            if (mn > bestAng) { bestAng = mn; ox = d[0]; oz = d[1]; }
        }
        final int fox = ox, foz = oz, px = Math.abs(oz), pz = Math.abs(ox);
        final boolean oct = magStyle.equals("A") || magStyle.equals("AB") && ((mx >> 4) + (mz >> 4) & 1) == 0;
        boolean warm = p.wood.equals("acacia");
        String[] rubble = warm ? new String[]{"sandstone", "cut_sandstone", "terracotta", "sandstone"} : new String[]{"cobblestone", "stone_bricks", "mossy_cobblestone", "andesite", "stone_bricks"};
        java.util.function.IntBinaryOperator wx = (s, t) -> mx + s * fox + t * px, wz = (s, t) -> mz + s * foz + t * pz;
        String fOut = RuggedPlan.facing(ox, oz);
        int wallTop = fy + 5;
        int ridge;
        if (abandoned) ridge = blownMagazine(mx, mz, fy, ox, oz, px, pz, oct, rubble);
        else ridge = buildMagazine(mx, mz, fy, ox, oz, px, pz, oct, rubble, wallTop);
        for (int s = -13; s <= 13; s++) for (int t = -13; t <= 13; t++) if (mm(oct, s, t) <= 12.5 && !(s > 8 && Math.abs(t) <= 1)) p.block(wx.applyAsInt(s, t), wz.applyAsInt(s, t));
        magC = new int[]{mx, mz};
        int fx = mx + 10 * ox, fz = mz + 10 * oz;
        p.blocked.remove(RuggedPlan.xz(fx, fz));
        List<RuggedPlan.Cell> path = p.route(fx, fz, fy - 1, 4, 5, null, 120000, null);
        String nm = (abandoned ? "blown " : "") + "magazine " + (oct ? "A" : "B");
        if (path != null) { p.lay(path, 1, "street"); p.notes.add(nm + " at " + mx + "," + mz + ", path " + path.size()); }
        else p.notes.add(nm + " at " + mx + "," + mz + " (no path)");
        p.pieces.add(new RuggedPlan.Rec("magazine", mx - 9, fy - 1, mz - 9, mx + 9, ridge + 7, mz + 9, mx + 5 * ox, fy, mz + 5 * oz));
    }

    private String rub(String[] rubble, int x, int y, int z) { return B(rubble[hash(x, y, z) % rubble.length]); }

    /** the standing magazine; returns the y of its apex */
    int buildMagazine(int mx, int mz, int fy, int ox, int oz, int px, int pz, boolean oct, String[] rubble, int wallTop) {
        final int fox = ox, foz = oz;
        int apex = wallTop + 1 + (int) Math.floor(MR * 1.4);
        String fOut = RuggedPlan.facing(ox, oz);
        for (int s = -MR - 1; s <= MR + 1; s++) for (int t = -MR - 1; t <= MR + 1; t++) {
            if (!mIn(oct, s, t)) continue;
            int x = mx + s * ox + t * px, z = mz + s * oz + t * pz;
            boolean wall = !mIn(oct, s + 1, t) || !mIn(oct, s - 1, t) || !mIn(oct, s, t + 1) || !mIn(oct, s, t - 1);
            p.found(x, z, fy - 2, null);
            p.put(x, fy - 1, z, rub(rubble, x, fy - 1, z));
            p.clear(x, z, fy, fy + 26);
            for (int y = fy; y <= wallTop; y++) p.put(x, y, z, wall ? rub(rubble, x, y, z) : RuggedPlan.AIR);
            double m = mm(oct, s, t);
            int top = wallTop + 1 + (int) Math.floor((MR - m) * 1.4);
            for (int y = wallTop + 1; y < top; y++) p.put(x, y, z, B("deepslate_tiles"));
            String in = Math.abs(s) >= Math.abs(t) ? RuggedPlan.facing(-Integer.signum(s) , 0) : RuggedPlan.facing(0, -Integer.signum(t));
            if (s == 0 && t == 0) p.put(x, top, z, B("deepslate_tiles"));
            else p.put(x, top, z, B("deepslate_tile_stairs", "facing", in, "half", "bottom"));
            if (wall && y0(fy)) {
                // tiny high vents under the eaves, low vents at the base
                if (hash(x, 1, z) % 4 == 0) p.put(x, wallTop, z, B("iron_bars"));
                if (hash(x, 2, z) % 5 == 0) p.put(x, fy, z, B("iron_bars"));
            }
        }
        // stepped buttresses: corners of the octagon (A), the sides and back and flanking the door (B)
        int[][] anchors = oct ? new int[][]{{4, 4}, {4, -4}, {-4, 4}, {-4, -4}, {-5, 0}, {0, 5}, {0, -5}} : new int[][]{{0, 5}, {0, -5}, {-5, 0}, {3, 4}, {3, -4}, {-3, 4}, {-3, -4}};
        for (int[] a : anchors) {
            int[] st = null;
            for (int[] d : new int[][]{{Integer.signum(a[0]), 0}, {0, Integer.signum(a[1])}, {Integer.signum(a[0]), 0}}) if ((d[0] != 0 || d[1] != 0) && !mIn(oct, a[0] + d[0], a[1] + d[1])) { st = d; break; }
            if (st == null) continue;
            String inw = RuggedPlan.facing(-st[0] * ox + -st[1] * 0, 0);
            // world inward direction of the step (local step -> world): s component along door axis, t along the perpendicular
            int wxd = st[0] * ox + st[1] * px, wzd = st[0] * oz + st[1] * pz;
            String inward = RuggedPlan.facing(-wxd, -wzd);
            int c1x = mx + (a[0] + st[0]) * ox + (a[1] + st[1]) * px, c1z = mz + (a[0] + st[0]) * oz + (a[1] + st[1]) * pz;
            int c2x = mx + (a[0] + 2 * st[0]) * ox + (a[1] + 2 * st[1]) * px, c2z = mz + (a[0] + 2 * st[0]) * oz + (a[1] + 2 * st[1]) * pz;
            p.found(c1x, c1z, fy - 2, null); p.found(c2x, c2z, fy - 2, null);
            for (int y = fy; y <= fy + 3; y++) p.put(c1x, y, c1z, rub(rubble, c1x, y, c1z));
            p.put(c1x, fy + 4, c1z, B("stone_brick_stairs", "facing", inward, "half", "bottom"));
            for (int y = fy; y <= fy + 1; y++) p.put(c2x, y, c2z, rub(rubble, c2x, y, c2z));
            p.put(c2x, fy + 2, c2z, B("stone_brick_stairs", "facing", inward, "half", "bottom"));
        }
        // lobby porch on the door side: side walls, slab roof, steps; heavy iron door in the wall behind it, round vent above
        for (int s = MR + 1; s <= MR + 3; s++) for (int t = -2; t <= 2; t++) {
            int x = mx + s * ox + t * px, z = mz + s * oz + t * pz;
            p.found(x, z, fy - 2, null);
            p.put(x, fy - 1, z, rub(rubble, x, fy - 1, z));
            p.clear(x, z, fy, fy + 8);
            boolean side = Math.abs(t) == 2;
            for (int y = fy; y <= fy + 3; y++) p.put(x, y, z, side ? rub(rubble, x, y, z) : (s == MR + 3 && y == fy + 3 && Math.abs(t) <= 1 ? rub(rubble, x, y, z) : RuggedPlan.AIR));
            p.put(x, fy + 4, z, B("deepslate_tile_slab", "type", "bottom"));
        }
        for (int t = -1; t <= 1; t++) p.put(mx + (MR + 4) * ox + t * px, fy - 1, mz + (MR + 4) * oz + t * pz, B("stone_brick_stairs", "facing", RuggedPlan.opp(fOut), "half", "bottom"));
        int dX = mx + MR * ox, dZ = mz + MR * oz;
        p.put(dX, fy, dZ, B("iron_door", "facing", RuggedPlan.opp(fOut), "half", "lower"));
        p.put(dX, fy + 1, dZ, B("iron_door", "facing", RuggedPlan.opp(fOut), "half", "upper"));
        p.put(dX + ox + px, fy + 1, dZ + oz + pz, B("stone_button", "face", "wall", "facing", fOut));
        p.put(dX, fy + 4, dZ, B("iron_bars"));                                          // the round vent: bars in a ring of dark stone
        for (int[] d : new int[][]{{0, 1}, {0, -1}}) p.put(dX + d[1] * px, fy + 4, dZ + d[1] * pz, B("polished_blackstone"));
        p.put(dX, fy + 3, dZ, B("polished_blackstone")); p.put(dX, fy + 5, dZ, B("polished_blackstone"));
        // the powder
        for (int s = -3; s <= 0; s++) for (int t = -3; t <= 3; t++)
            if (Math.floorMod(s + t, 2) == 0 && mm(oct, s, t) <= 3.4)
                p.ops.put(RuggedPlan.key(mx + s * ox + t * px, fy, mz + s * oz + t * pz), new RuggedPlan.Op(B("barrel", "facing", "up") + "#loot=tradewind_cliff_villages:chests/mine_magazine", 3));
        // lightning-rod mast, continuous from the apex (no flag: no static flags in generated structures, MM-D589)
        for (int y = apex + 1; y <= apex + 6; y++) p.put(mx, y, mz, B("cobblestone_wall"));
        p.put(mx, apex + 7, mz, B("lightning_rod", "facing", "up"));
        return apex + 7;
    }
    private static boolean y0(int fy) { return true; }

    /** the blown magazine of a played-out town: a crater, ragged stub walls, thrown stone, scorched ground; the nearest houses are damaged in {@link #blast} */
    int blownMagazine(int mx, int mz, int fy, int ox, int oz, int px, int pz, boolean oct, String[] rubble) {
        for (int s = -MR - 1; s <= MR + 1; s++) for (int t = -MR - 1; t <= MR + 1; t++) {
            if (!mIn(oct, s, t)) continue;
            int x = mx + s * ox + t * px, z = mz + s * oz + t * pz;
            double r = Math.hypot(s, t);
            int d = r <= 4 ? 1 + (int) Math.round(2 * (1 - r / 4)) : 0;
            p.found(x, z, fy - 2 - d, null);
            p.put(x, fy - 1 - d, z, B(hash(x, 3, z) % 3 == 0 ? "blackstone" : hash(x, 3, z) % 3 == 1 ? "coal_block" : "coarse_dirt"));
            p.clear(x, z, fy - d, fy + 26);
            boolean wall = !mIn(oct, s + 1, t) || !mIn(oct, s - 1, t) || !mIn(oct, s, t + 1) || !mIn(oct, s, t - 1);
            if (wall) { int h = hash(x, 4, z) % 4; for (int y = fy - d; y < fy + h; y++) p.put(x, y, z, hash(x, y, z) % 3 == 0 ? B("blackstone") : rub(rubble, x, y, z)); }
        }
        Random r = new Random(mx * 31L + mz);
        for (int k = 0; k < 60; k++) {                                                   // stone thrown outward
            double an = r.nextDouble() * Math.PI * 2, rad = 6 + r.nextDouble() * 18;
            int x = mx + (int) Math.round(rad * Math.cos(an)), z = mz + (int) Math.round(rad * Math.sin(an));
            if (p.isBlocked(x, z) || p.streets.containsKey(RuggedPlan.xz(x, z)) || p.wet(x, z)) continue;
            String[] deb = {"cobblestone", "stone_bricks", "cracked_stone_bricks", "blackstone", "coal_block", "mossy_cobblestone"};
            p.put(x, p.gl(x, z) + 1, z, B(deb[r.nextInt(deb.length)]));
        }
        for (int a = -16; a <= 16; a++) for (int c = -16; c <= 16; c++) {                 // scorched ground, thinning with distance
            double dist = Math.hypot(a, c);
            int x = mx + a, z = mz + c;
            if (dist <= 6 || dist > 16 || hash(x, 5, z) / 1000.0 > 0.8 * (1 - dist / 16)) continue;
            if (p.isBlocked(x, z) || p.streets.containsKey(RuggedPlan.xz(x, z)) || p.wet(x, z)) continue;
            int h = hash(x, 6, z) % 10;
            p.put(x, p.gl(x, z), z, B(h < 4 ? "blackstone" : h < 8 ? "coarse_dirt" : h < 9 ? "coal_block" : "soul_soil"));
        }
        return fy + 4;
    }

    /** the blast's reach on the town, decided with the layout: houses within 46 of the magazine lose roof and wall blocks on the side facing it,
     *  less the farther they stand, and timbers lie about; called from {@link #abandon} after the played-out decay */
    int blast(List<RuggedPlan.Rec> houses) {
        if (magC == null) return 0;
        int cut = 0;
        List<RuggedPlan.Rec> byDist = new ArrayList<>(houses);
        byDist.sort(Comparator.comparingDouble(h -> Math.hypot((h.x0() + h.x1()) / 2.0 - magC[0], (h.z0() + h.z1()) / 2.0 - magC[1])));
        for (RuggedPlan.Rec h : houses) {
            boolean wrecked = byDist.indexOf(h) < 2 && Math.hypot((h.x0() + h.x1()) / 2.0 - magC[0], (h.z0() + h.z1()) / 2.0 - magC[1]) < 40;
            double hx = (h.x0() + h.x1()) / 2.0, hz = (h.z0() + h.z1()) / 2.0;
            double d = Math.hypot(hx - magC[0], hz - magC[1]);
            if (d > 46 || h.doorY() == 0) continue;
            double inten = Math.max(0.2, Math.min(1, 1 - (d - 24) / 24));
            double ux = (magC[0] - hx) / d, uz = (magC[1] - hz) / d, half = Math.max(h.x1() - h.x0(), h.z1() - h.z0()) / 2.0 + 1;
            for (int x = h.x0(); x <= h.x1(); x++) for (int z = h.z0(); z <= h.z1(); z++) for (int y = h.doorY() + 1; y <= h.y1() + 2; y++) {
                long k = RuggedPlan.key(x, y, z);
                RuggedPlan.Op o = p.ops.get(k);
                if (o == null || o.kind() != 0 || o.state().equals(RuggedPlan.AIR)) continue;
                double f = Math.max(0, Math.min(1, 0.5 + 0.5 * ((x - hx) * ux + (z - hz) * uz) / half));
                double pr = inten * (0.1 + 0.95 * f) * (y >= h.doorY() + 3 ? 1.25 : 1.0);
                if (wrecked) pr = Math.min(1, 0.25 + 1.0 * f) * (y >= h.doorY() + 3 ? 1.0 : 0.9);     // the two nearest buildings are half gone, blast side to the floor
                if (hash(x, y, z) / 1000.0 < pr) { p.ops.put(k, new RuggedPlan.Op(RuggedPlan.AIR, 0)); cut++; }
            }
            // timbers and stone flung about on the blast side
            Random r = new Random(h.x0() * 131L + h.z0());
            for (int n = 0; n < (wrecked ? 14 : inten > 0.5 ? 6 : 3); n++) {
                int x = (int) Math.round(hx + ux * (half + 1 + r.nextInt(5)) + (r.nextInt(7) - 3)), z = (int) Math.round(hz + uz * (half + 1 + r.nextInt(5)) + (r.nextInt(7) - 3));
                if (p.streets.containsKey(RuggedPlan.xz(x, z)) || p.wet(x, z) || p.at(x, p.gl(x, z) + 1, z) != null) continue;
                p.put(x, p.gl(x, z) + 1, z, n % 2 == 0 ? B(p.STRIPPED, "axis", r.nextBoolean() ? "x" : "z") : B(n % 3 == 0 ? "blackstone" : "cobblestone"));
            }
        }
        return cut;
    }

    // ------------------------------------------------------------------ water
    /** launder: floor under every cell, walls at the water level on every side that is not the line (2 high where a drop lands), trestle where it is high */
    void placeTrough() {
        int n = troughU.length;
        int[] xs = new int[n], zs = new int[n];
        boolean[] shelfCell = new boolean[n];
        for (int i = 0; i < n; i++) { xs[i] = X(troughU[i], 1); zs[i] = Z(troughU[i], 1); shelfCell[i] = troughU[i] >= u0 && troughU[i] <= u0 + SHELF_U; }
        Set<Long> pond = new HashSet<>();
        for (int[] pc : pondCells) pond.add(RuggedPlan.xz(pc[0], pc[1]));
        layLine(xs, zs, troughY, shelfCell, troughCells, pond, true);
        if (raceX.length > 0) {
            Set<Long> skip = new HashSet<>(pond);
            skip.add(RuggedPlan.xz(raceOut[0], raceOut[1]));
            layLine(raceX, raceZ, raceY, new boolean[raceX.length], raceCells, skip, false);
        }
    }

    /** one open launder or ditch: floor under each cell, walls on the sides that are not the line or {@code open}, trestle posts where the ground falls away */
    void layLine(int[] xs, int[] zs, int[] ys, boolean[] shelfCell, Set<Long> line, Set<Long> open, boolean sluiceEnd) {
        int n = xs.length;
        for (int i = 0; i < n; i++) {
            int x = xs[i], z = zs[i], y = ys[i], g = p.gl(x, z);
            boolean landing = i > 0 && ys[i - 1] > y;
            int yTop = landing ? y + 1 : y;
            boolean sluice = sluiceEnd && i >= n - 2;
            p.put(x, y - 1, z, B(sluice ? "gravel" : trough));
            if (sluice) p.put(x, y - 2, z, B(trough));
            for (int yy = y; yy <= yTop; yy++) p.put(x, yy, z, RuggedPlan.AIR);
            if (shelfCell[i]) p.clear(x, z, yTop + 1, Math.max(yTop + 1, yW + 2));
            else if (!sluiceEnd || uOf(x, z) >= u0) p.clear(x, z, yTop + 1, Math.max(g, yTop) + 2);
            for (int[] d : RuggedSites.D4) {
                int nx = x + d[0], nz = z + d[1];
                long nk = RuggedPlan.xz(nx, nz);
                if (line.contains(nk) || open.contains(nk)) continue;
                for (int yy = y; yy <= yTop; yy++) p.put(nx, yy, nz, B(trough));
                int gn = p.gl(nx, nz);
                if (gn < y - 1) {
                    p.put(nx, y - 1, nz, B(trough));
                    if (i % 4 == 0) p.post(nx, nz, y - 2, p.LOG);
                }
            }
            if (g < y - 2 && i % 4 == 2) p.post(x, z, y - 2, p.LOG);
        }
    }

    /** natural water the tailrace empties into: the simulated pour stops there, and the plan writes no water over it */
    boolean sink(int x, int y, int z) {
        return raceOut != null && p.wet(x, z) && y <= p.wtop(x, z) && y > p.gl(x, z) && !p.ops.containsKey(RuggedPlan.key(x, y, z));
    }

    /** one simulated pour over the finished plan; the plan is refused if any water would stand outside the trough, drop and pond cells */
    boolean pourAndCheck() {
        water = Flume.simulate(sources, Flume.ofPlan(p), this::sink, 6000);
        List<Long> esc = new ArrayList<>();
        int sunk = 0;
        for (long k : water.keySet()) {
            int x = net.minecraft.core.BlockPos.getX(k), y = net.minecraft.core.BlockPos.getY(k), z = net.minecraft.core.BlockPos.getZ(k);
            if (sink(x, y, z)) { sunk++; continue; }
            if (!allowedWater.contains(k)) esc.add(k);
        }
        if (!esc.isEmpty()) {
            long k = esc.get(0);
            p.notes.add("mine: flow test, " + esc.size() + " water cells outside the trough, first at " + net.minecraft.core.BlockPos.getX(k) + "," + net.minecraft.core.BlockPos.getY(k) + "," + net.minecraft.core.BlockPos.getZ(k));
            return false;
        }
        if (raceOut != null && sunk == 0) p.notes.add("tailrace: the pour never reached the natural water");
        water.keySet().removeIf(k -> sink(net.minecraft.core.BlockPos.getX(k), net.minecraft.core.BlockPos.getY(k), net.minecraft.core.BlockPos.getZ(k)));
        for (var e : water.entrySet()) p.ops.put(e.getKey(), new RuggedPlan.Op(Flume.state(e.getValue()), 0));
        return true;
    }

    /** wheels and gearing; Create when it is loaded, a still timber wheel and axle when it is not */
    void machinery() {
        int n = troughU.length;
        // W1: small wheel over the launder in front of the hoist house (water at yW), axle across into the house
        int w1 = uC - (u0 - 1);
        int y1 = troughY[w1] + 1;
        marks.put("wheel1", new int[]{X(uC, 1), y1, Z(uC, 1)});
        int top = yW + 16;
        if (create) {
            op(uC, y1, 1, B("create:water_wheel", "facing", fPlusV) + "#" + B("spruce_planks"), 3);   // the small wheel is directional (facing), the large one has an axis
            put(uC, y1, 2, B("create:shaft", "axis", axV));
            put(uC, y1, 3, B("create:andesite_encased_shaft", "axis", axV));
            put(uC, y1, 4, B("create:shaft", "axis", axV));
            put(uC, y1, 5, B("create:large_cogwheel", "axis", axV));      // the winding drum
            for (int u = uC - 1; u <= uC + 1; u++) put(u, y1 - 1, 5, RuggedPlan.AIR);   // drum pit
            put(uC, y1, 6, B("create:shaft", "axis", axV));
            put(uC, y1, 7, B("create:andesite_encased_shaft", "axis", axV));
            put(uC, y1, 8, B("create:shaft", "axis", axV));
            put(uC, y1, 9, B("create:gearbox", "axis", axU));
            // MM-D555 working hoist: up the line shaft to a gearbox on the deck, a sequenced gearshift (down D, wait, up D, wait) and the rope pulley
            // over the shaft; a pulse timer beside the gearshift restarts the sequence, so the kibble runs between the collar and the shaft floor
            for (int y = y1 + 1; y < top - 1; y++) put(uC, y, 9, B("create:shaft", "axis", "y"));
            put(uC, top - 1, 9, B("create:gearbox", "axis", axU));
            int d = Math.min(HOIST_TRAVEL, top - 2 - (shaftFloor + 1));   // the cage stops level with the deepest station
            // which modifier lowers the kibble: the drive's sense at the pulley follows the launder's flow, so it flips with the frame. Measured in the
            // 1.4.0 test world: pulley Speed -8 where side * (lx + lz) > 0, +8 where < 0; BACK lowers at +8. Lowering first means no idle half cycle.
            String down = (dx * lz - dz * lx) * (lx + lz) > 0 ? "FORWARD" : "BACK", up = down.equals("BACK") ? "FORWARD" : "BACK";
            // program (MM-D560 Q277 A): lower d, wait 5 s, raise d, then raise 30 more, which stalls against the top: every cycle ends with the kibble
            // home under the pulley, so a restart mid-trip (which leaves the pulley's offset and the program out of step) corrects itself within one cycle
            op(uC, top - 1, 10, B("create:sequenced_gearshift", "axis", axV, "vertical", "false") + "#nbt={Instructions:[{Type:\"TURN_DISTANCE\",Modifier:\"" + down + "\",Value:" + d
                    + "},{Type:\"DELAY\",Modifier:\"FORWARD\",Value:100},{Type:\"TURN_DISTANCE\",Modifier:\"" + up + "\",Value:" + d
                    + "},{Type:\"TURN_DISTANCE\",Modifier:\"" + up + "\",Value:" + HOIST_HOME + "},{Type:\"END\",Modifier:\"FORWARD\",Value:0}]}", 3);
            put(uC, top - 1, 11, B("create:rope_pulley", "axis", axV));
            put(uC, top - 2, 11, B("barrel", "facing", "up"));                   // the kibble the pulley lowers
            put(uC, top, 10, B(p.PLANK));
            if (!abandoned) {
                put(uC + 1, top - 2, 10, B(p.PLANK));
                put(uC + 1, top - 1, 10, B("create:pulse_timer", "facing", fDown));
            }
            marks.put("pulley", new int[]{X(uC, 11), top - 1, Z(uC, 11)});
        } else {
            put(uC, y1, 1, B(p.LOG, "axis", axV));
            for (int a = -1; a <= 1; a++) for (int b = 0; b <= 1; b++) if (a != 0 || b != 0) put(uC + a, y1 + b, 1, b == 1 && a == 0 ? B(p.STRIPPED, "axis", axV) : B("spruce_slab", "type", b == 0 ? "top" : "bottom"));
            for (int v = 2; v <= 8; v++) put(uC, y1, v, v == 5 ? B(p.STRIPPED, "axis", axV) : B(p.LOG, "axis", axV));
            for (int a = -1; a <= 1; a += 2) put(uC + a, y1, 5, B(p.STRIPPED, "axis", axV));
            // timber sheave: a ring of radius 2 with fence spokes on a log axle, standing on the deck
            for (int a = -2; a <= 2; a++) for (int b = -2; b <= 2; b++) {
                double dd = Math.hypot(a, b);
                if (dd >= 1.5 && dd <= 2.5) put(uC + a, top + 1 + b, 11, B(p.STRIPPED, "axis", axV));
                else if (dd < 1.5 && (a == 0 || b == 0)) put(uC + a, top + 1 + b, 11, B(p.FENCE));
            }
            put(uC, top + 1, 11, B(p.LOG, "axis", axV));
            for (int v = 10; v <= 12; v += 2) put(uC, top + 1, v, B(p.LOG, "axis", axV));
            for (int v = 10; v <= 12; v += 2) for (int y = top; y <= top; y++) put(uC, y, v, B(p.FENCE));
        }
        // W2: large wheel in the last level run, axle into the dressing shed: stamp (press over a depot) and millstone
        int uW = uE - 3, i2 = uW - (u0 - 1), y2 = troughY[i2] + 2;
        marks.put("wheel2", new int[]{X(uW, 1), y2, Z(uW, 1)});
        if (create) {
            op(uW, y2, 1, wheel("create:large_water_wheel", axV), 3);
            put(uW, y2, 2, B("create:shaft", "axis", axV));
            put(uW, y2, 3, B("create:shaft", "axis", axV));
            put(uW, y2, 4, B("create:andesite_encased_shaft", "axis", axV));
            put(uW, y2, 5, B("create:shaft", "axis", axV));
            put(uW, y2, 6, B("create:mechanical_press", "facing", fPlusV));
            put(uW, y2 - 2, 6, B("create:depot"));
            put(uW, y2, 7, B("create:shaft", "axis", axV));
            put(uW, y2, 8, B("create:gearbox", "axis", axU));
            put(uW, y2 + 1, 8, B("create:millstone"));
            marks.put("millstone", new int[]{X(uW, 8), y2 + 1, Z(uW, 8)});
        } else {
            for (int a = -2; a <= 2; a++) for (int b = -2; b <= 2; b++) {
                double dd = Math.hypot(a, b);
                int yy = y2 + b;
                if (yy <= troughY[i2] || allowedWater.contains(RuggedPlan.key(X(uW + a, 1), yy, Z(uW + a, 1)))) continue;   // the lower rim is the water; never over a water cell
                if (dd >= 1.5 && dd <= 2.5) put(uW + a, yy, 1, B(p.STRIPPED, "axis", axV));
                else if (dd < 1.5 && (a == 0 || b == 0)) put(uW + a, yy, 1, B(p.FENCE));
            }
            put(uW, y2, 1, B(p.LOG, "axis", axV));
            for (int v = 2; v <= 5; v++) put(uW, y2, v, B(p.LOG, "axis", axV));
            put(uW, y2 - 2 + 1, 6, B("grindstone", "face", "floor", "facing", fDown));
            put(uW + 1, y2 - 1, 6, B("stonecutter", "facing", fDown));
            put(uW, y2 - 1, 8, B("cauldron"));
        }
        furnish();
        // leat (Q266 C): a planned Streams channel above the works within 96 would feed the head box; reported, not yet built (v1)
        int leat = 0;
        for (int a = -96; a <= 96 && leat == 0; a += 8) for (int c = -96; c <= 96; c += 8) {
            int cy = T.channelY(X(uC, 1) + a, Z(uC, 1) + c);
            if (cy != Integer.MIN_VALUE && cy >= yW + 1 + (Math.abs(a) + Math.abs(c)) / 6) { leat = 1; p.notes.add("leat: Streams channel at " + (X(uC, 1) + a) + "," + (Z(uC, 1) + c) + " y " + cy + " qualifies (not built in v1)"); break; }
        }
        if (leat == 0) p.notes.add("leat: no Streams channel above the works within 96");
    }

    /** role props inside the buildings: along the walls, never within 2 of the door */
    void furnish() {
        Map<String, String[]> props = new HashMap<>();
        String chest = "chest#loot=tradewind_cliff_villages:chests/mine_store";
        props.put("store", new String[]{"barrel", chest, "barrel", "crafting_table", "barrel"});
        props.put("assay", new String[]{"brewing_stand", "furnace", "chest#loot=minecraft:chests/abandoned_mineshaft", "cauldron", "lectern"});
        props.put("saloon", new String[]{"barrel", "barrel", "spruce_stairs", "barrel", "jukebox"});
        props.put("boarding", new String[]{"red_bed", "chest#loot=tradewind_cliff_villages:chests/mine_store", "red_bed", "barrel"});
        props.put("cottage", new String[]{"red_bed", "barrel", "furnace"});
        props.put("smithy", new String[]{"blast_furnace", "anvil", "grindstone", "smithing_table", "chest#loot=minecraft:chests/abandoned_mineshaft"});
        props.put("hoist", new String[]{"barrel", "barrel"});
        props.put("dressing", new String[]{"barrel", "cauldron", "barrel"});
        props.put("powder", new String[]{"barrel#loot=tradewind_cliff_villages:chests/mine_magazine", "cauldron", "barrel#loot=tradewind_cliff_villages:chests/mine_magazine", "barrel", "crafting_table", "barrel"});
        for (RuggedPlan.Rec r : p.pieces) {
            String[] pr = props.get(r.kind());
            if (pr == null || r.doorY() == 0) continue;
            int fy = r.doorY(), k = 0;
            for (int x = r.x0() + 1; x < r.x1() && k < pr.length; x++) for (int z = r.z0() + 1; z < r.z1() && k < pr.length; z++) {
                boolean wall = x == r.x0() + 1 || x == r.x1() - 1 || z == r.z0() + 1 || z == r.z1() - 1;
                if (!wall || Math.abs(x - r.doorX()) + Math.abs(z - r.doorZ()) <= 2) continue;
                String cur = p.at(x, fy, z);
                if (cur != null && !cur.equals(RuggedPlan.AIR)) continue;
                if ((x + z) % 2 != 0) continue;
                String s = pr[k++];
                String[] parts = s.split("#");
                String st = parts[0].endsWith("_bed") ? null : parts[0].equals("spruce_stairs") ? B("spruce_stairs", "facing", "north") : parts[0].equals("anvil") || parts[0].equals("grindstone")
                        ? B(parts[0], parts[0].equals("grindstone") ? "face" : "facing", parts[0].equals("grindstone") ? "floor" : "north") : B(parts[0]);
                if (st == null) { put2(x, fy, z, "red_bed"); continue; }
                if (parts.length > 1) p.ops.put(RuggedPlan.key(x, fy, z), new RuggedPlan.Op(st + "#" + parts[1], 3));
                else p.put(x, fy, z, st);
            }
        }
    }

    /** a bed needs two cells: foot here, head on the free neighbour along x or z */
    void put2(int x, int y, int z, String bed) {
        for (int[] d : RuggedSites.D4) {
            String c = p.at(x + d[0], y, z + d[1]);
            if (c != null && !c.equals(RuggedPlan.AIR)) continue;
            String f = RuggedPlan.facing(d[0], d[1]);
            p.put(x, y, z, B(bed, "facing", f, "part", "foot"));
            p.put(x + d[0], y, z + d[1], B(bed, "facing", f, "part", "head"));
            return;
        }
    }

    // ------------------------------------------------------------------ played out (Q269 B; MM-D555: decayed, not razed)
    static final Set<String> HOUSES = Set.of("cottage", "store", "assay", "saloon", "boarding", "smithy", "hoist", "dressing", "powder");

    void abandon() {
        Random r = new Random(sx * 31L + sz);
        long seed = p.ruinSeed ^ (sx * 0x9E3779B97F4A7C15L) ^ (sz * 0xC2B2AE3D27D4EB4FL);
        int webs = 0, doors = 0, lights = 0;
        for (var e : new ArrayList<>(p.ops.entrySet())) {
            String s = e.getValue().state();
            if (e.getValue().kind() != 0) continue;
            if (s.startsWith("minecraft:lantern")) { p.ops.put(e.getKey(), new RuggedPlan.Op(RuggedPlan.AIR, 0)); lights++; }
            else if (s.contains("_door[") && !s.contains("iron_door") && r.nextDouble() < 0.5) { p.ops.put(e.getKey(), new RuggedPlan.Op(RuggedPlan.AIR, 0)); doors++; }
        }
        // the buildings: the Lib ruin model's material rules at a played-out (not razed) strength -- part of each roof and some wall blocks gone,
        // cobble mossy, stone brick mossy or cracked; then the support pass drops whatever that left hanging
        int decayed = 0;
        List<RuggedPlan.Rec> houses = p.pieces.stream().filter(h -> HOUSES.contains(h.kind())).toList();
        for (RuggedPlan.Rec h : houses) decayed += decay(h, seed);
        int blasted = blast(houses);
        p.notes.add("blast: " + blasted + " house blocks cut");
        int fallen = 0, moss = 0, vines = 0;
        for (RuggedPlan.Rec h : houses) {
            int fy = h.doorY();
            if (fy == 0) continue;
            // a collapsed roof timber lying across the floor, moss carpet in the damp
            int len = Math.min(3, Math.max(h.x1() - h.x0(), h.z1() - h.z0()) - 2);
            boolean alongX = h.x1() - h.x0() >= h.z1() - h.z0();
            int fx = (h.x0() + h.x1()) / 2 - (alongX ? len / 2 : 0), fz = (h.z0() + h.z1()) / 2 - (alongX ? 0 : len / 2);
            boolean free = true;
            for (int k = 0; k < len; k++) { String c = p.at(fx + (alongX ? k : 0), fy, fz + (alongX ? 0 : k)); if (c != null && !c.equals(RuggedPlan.AIR)) free = false; }
            if (free && len >= 2 && r.nextDouble() < 0.7) {
                for (int k = 0; k < len; k++) put0(fx + (alongX ? k : 0), fy, fz + (alongX ? 0 : k), B(p.STRIPPED, "axis", alongX ? "x" : "z"));
                fallen++;
            }
            for (int x = h.x0() + 1; x < h.x1(); x++) for (int z = h.z0() + 1; z < h.z1(); z++) {
                String c = p.at(x, fy, z), below = p.at(x, fy - 1, z);
                if ((c == null || c.equals(RuggedPlan.AIR)) && below != null && RuggedPlan.carries(below) && r.nextDouble() < 0.18) { put0(x, fy, z, B("moss_carpet")); moss++; }
            }
            // corner webs high in the room
            for (int[] c : new int[][]{{h.x0() + 1, h.z0() + 1}, {h.x1() - 1, h.z1() - 1}, {h.x0() + 1, h.z1() - 1}, {h.x1() - 1, h.z0() + 1}}) {
                String cur = p.at(c[0], fy + 2, c[1]);
                if ((cur == null || cur.equals(RuggedPlan.AIR)) && r.nextDouble() < 0.6) { put0(c[0], fy + 2, c[1], B("cobweb")); webs++; }
            }
        }
        // vines down the outside of the walls that still stand, hanging from their top
        for (RuggedPlan.Rec h : houses) {
            if (h.doorY() == 0) continue;
            for (int x = h.x0(); x <= h.x1(); x++) for (int z = h.z0(); z <= h.z1(); z++) {
                if (x != h.x0() && x != h.x1() && z != h.z0() && z != h.z1()) continue;
                for (int[] d : RuggedSites.D4) {
                    int ox = x + d[0], oz = z + d[1];
                    if (ox >= h.x0() && ox <= h.x1() && oz >= h.z0() && oz <= h.z1()) continue;
                    if (io.github.connerkward.tradewindlib.RuinRules.unit(seed, x, 7, z, d[0] * 3 + d[1]) > 0.22) continue;
                    String toward = RuggedPlan.facing(-d[0], -d[1]);
                    int yTop = h.doorY() + 3;
                    for (int y = yTop; y >= h.doorY(); y--) {
                        String wall = p.at(x, y, z), out = p.at(ox, y, oz);
                        boolean wallSolid = wall != null && RuggedPlan.carries(wall) && Flume.holds(wall);
                        boolean outOpen = out == null ? y > p.gl(ox, oz) && !p.wet(ox, oz) : out.equals(RuggedPlan.AIR);
                        if (!wallSolid || !outOpen || p.streets.containsKey(RuggedPlan.xz(ox, oz)) && y <= p.streets.get(RuggedPlan.xz(ox, oz)) + 2) {
                            if (y < yTop) break; else continue;
                        }
                        put0(ox, y, oz, B("vine", toward, "true"));
                        vines++;
                    }
                }
            }
        }
        // webs under the adit roof, a spawner at the stope: mobs in the gallery
        for (int a = 2; a <= adit; a += 2) for (int v : new int[]{-1, 1}) if (r.nextDouble() < 0.6) { put(u0 - a, yW + 3, v, B("cobweb")); webs++; }
        op(u0 - adit + 2, yW + 1, 0, B("spawner") + "#spawner=minecraft:zombie", 3);
        // the yards gone to weeds: dead bushes on coarse dirt, mossy cobble
        int bushes = 0;
        for (int[] yd : new int[][]{{u0, u0 + SHELF_U, SHELF_V0, SHELF_V1, yW}, {uE - 10, uE + 9, -5, 18, yE}}) {
            for (int u = yd[0]; u <= yd[1]; u++) for (int v = yd[2]; v <= yd[3]; v++) {
                int x = X(u, v), z = Z(u, v), y = yd[4];
                String c = p.at(x, y, z), up = p.at(x, y + 1, z);
                if (c == null || up == null || !up.equals(RuggedPlan.AIR) || p.streets.containsKey(RuggedPlan.xz(x, z))) continue;
                if (c.startsWith("minecraft:cobblestone") && r.nextDouble() < 0.45) p.put(x, y, z, B("mossy_cobblestone"));
                else if ((c.startsWith("minecraft:gravel") || c.startsWith("minecraft:andesite")) && r.nextDouble() < 0.07) {
                    p.put(x, y, z, B("coarse_dirt")); p.put(x, y + 1, z, B("dead_bush")); bushes++;
                }
            }
        }
        // the incline: rails pulled up in stretches; a chest cart spilled off the rails at the foot with its ore on the ground
        int pulled = 0;
        for (var e : new ArrayList<>(p.ops.entrySet())) {
            String s = e.getValue().state();
            if (e.getValue().kind() != 0 || !(s.startsWith("minecraft:rail") || s.startsWith("minecraft:powered_rail"))) continue;
            int x = net.minecraft.core.BlockPos.getX(e.getKey()), z = net.minecraft.core.BlockPos.getZ(e.getKey()), y = net.minecraft.core.BlockPos.getY(e.getKey());
            if (y < yW - 10 && uOf(x, z) <= uC - 2) continue;                   // the mine levels keep their track
            if (io.github.connerkward.tradewindlib.RuinRules.unit(seed, x / 3, y, z / 3, 21) < 0.3) { p.ops.put(e.getKey(), new RuggedPlan.Op(RuggedPlan.AIR, 0)); pulled++; }
        }
        int spilled = 0;
        for (int k = 0; k < 6; k++) {
            int u = inclineFoot - 2 - r.nextInt(5), v = 6 + r.nextInt(3);
            int x = X(u, v), z = Z(u, v), g = p.gl(x, z);
            if (p.isBlocked(x, z) && !p.streets.containsKey(RuggedPlan.xz(x, z)) || p.wet(x, z) || p.at(x, g + 1, z) != null) continue;
            if (spilled == 0) p.ops.put(RuggedPlan.key(x, g + 1, z), new RuggedPlan.Op(RuggedPlan.AIR + "#cart=minecraft:chests/abandoned_mineshaft", 3));
            else { p.propFoot(x, z, g); p.put(x, g + 1, z, B(new String[]{"raw_iron_block", "coal_ore", "gravel", "iron_ore", "coarse_dirt"}[r.nextInt(5)])); }
            spilled++;
        }
        // the dry launder: a few wall boards fallen out
        int boards = 0;
        for (int i = 0; i < troughU.length; i++) for (int v : new int[]{0, 2}) {
            long k = RuggedPlan.key(X(troughU[i], v), troughY[i], Z(troughU[i], v));
            RuggedPlan.Op o = p.ops.get(k);
            if (o != null && o.kind() == 0 && o.state().contains(trough) && io.github.connerkward.tradewindlib.RuinRules.unit(seed, troughU[i], troughY[i], v, 31) < 0.12) { p.ops.put(k, new RuggedPlan.Op(RuggedPlan.AIR, 0)); boards++; }
        }
        // the headframe: a couple of girts down, lying at its foot; rungs missing from the ladder
        int girts = 0;
        for (int y = yW + 5; y < yW + 16; y += 5) for (int v : new int[]{9, 13}) {
            if (io.github.connerkward.tradewindlib.RuinRules.unit(seed, uC, y, v, 41) > 0.35) continue;
            for (int u = uC - 1; u <= uC + 1; u++) {
                RuggedPlan.Op o = p.ops.get(RuggedPlan.key(X(u, v), y, Z(u, v)));
                if (o != null && o.state().contains("stripped") && !(u == uC && v == 9)) p.ops.put(RuggedPlan.key(X(u, v), y, Z(u, v)), new RuggedPlan.Op(RuggedPlan.AIR, 0));
            }
            int lv = v == 9 ? 8 : 14 + girts;                                 // the fallen girt lies on the yard beside the headframe
            boolean free = true;
            for (int u = uC - 1; u <= uC + 1; u++) { String c = p.at(X(u, lv), yW + 1, Z(u, lv)); if (c != null && !c.equals(RuggedPlan.AIR) || !insideF(u, lv, 1)) free = false; }
            if (free && lv <= SHELF_V1) for (int u = uC - 1; u <= uC + 1; u++) put(u, yW + 1, lv, B(p.STRIPPED, "axis", axU));
            girts++;
        }
        int rungs = 0;
        for (int y = shaftFloor + 1; y <= yW; y++) if (io.github.connerkward.tradewindlib.RuinRules.unit(seed, uC, y, 12, 51) < 0.12) { put(uC, y, 12, RuggedPlan.AIR); rungs++; }
        // nothing hangs: the support pass over the whole town above the mine levels
        Set<Long> all = new HashSet<>();
        for (var e : p.ops.entrySet()) if (e.getValue().kind() == 0 && net.minecraft.core.BlockPos.getY(e.getKey()) >= yE - 4) all.add(e.getKey());
        int lost = p.supportPass(all);
        p.notes.add("played out: spring dry, " + lights + " lights out, " + doors + " doors gone, " + decayed + " blocks decayed, " + fallen + " fallen timbers, " + moss + " moss, "
                + vines + " vines, " + webs + " webs, " + bushes + " dead bushes, " + pulled + " rails pulled, " + boards + " launder boards out, " + girts + " girts down, "
                + rungs + " rungs gone, spilled cart " + spilled + ", support pass dropped " + lost);
    }

    /** a plain block on an empty or air cell (never over a planned block) */
    void put0(int x, int y, int z, String s) { p.put(x, y, z, s); }

    /** the ruin model over one building box at played-out strength; returns how many blocks it changed */
    int decay(RuggedPlan.Rec h, long seed) {
        int n = 0;
        double loss = 0.5 * io.github.connerkward.tradewindlib.RuinRules.roofLoss(seed, h.x0(), h.y0(), h.z0(), io.github.connerkward.tradewindlib.RuinRules.RUINED);
        for (int x = h.x0(); x <= h.x1(); x++) for (int z = h.z0(); z <= h.z1(); z++) {
            int topY = Integer.MIN_VALUE;
            for (int y = h.y1() + 4; y >= h.y0(); y--) { RuggedPlan.Op o = p.ops.get(RuggedPlan.key(x, y, z)); if (o != null && o.kind() == 0 && !o.state().equals(RuggedPlan.AIR)) { topY = y; break; } }
            if (topY == Integer.MIN_VALUE) continue;
            for (int y = h.y0(); y <= topY; y++) {
                long k = RuggedPlan.key(x, y, z);
                RuggedPlan.Op o = p.ops.get(k);
                if (o == null || o.kind() != 0 || o.state().equals(RuggedPlan.AIR) || o.state().startsWith("create:")) continue;
                String id = o.state().contains("[") ? o.state().substring(0, o.state().indexOf('[')) : o.state();
                String path = id.substring(id.indexOf(':') + 1);
                switch (io.github.connerkward.tradewindlib.RuinRules.act(seed, x, y, z, io.github.connerkward.tradewindlib.RuinRules.family(id), topY - y, y - h.y0(), loss, io.github.connerkward.tradewindlib.RuinRules.RUINED)) {
                    case REMOVE -> { p.ops.put(k, new RuggedPlan.Op(RuggedPlan.AIR, 0)); n++; }
                    case MOSSY -> { String m = io.github.connerkward.tradewindlib.RuinRules.mossyOf(path); if (m != null) { p.ops.put(k, new RuggedPlan.Op(o.state().replace(path, m), 0)); n++; } }
                    case CRACKED -> { String c = io.github.connerkward.tradewindlib.RuinRules.crackedOf(path); if (c != null) { p.ops.put(k, new RuggedPlan.Op(o.state().replace(path, c), 0)); n++; } }
                    default -> { }
                }
            }
        }
        return n;
    }
}
