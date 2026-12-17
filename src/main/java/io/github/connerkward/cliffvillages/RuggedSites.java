package io.github.connerkward.cliffvillages;

import io.github.connerkward.tradewindlib.Site;

import java.util.*;

/**
 * Site finders for the rugged villages, a translation of tools/rugged-villages/sites.py to a live heightmap (noise only, no chunk
 * loads). One window around the structure-set chunk is scanned; the best candidates of the variant's kind are returned, best first.
 * The finders only nominate (x, z); {@link RuggedPlan} re-derives the exact crossing / fall / edge from the terrain and may refuse a
 * site, so {@link RuggedPlan#plan} walks the list.
 */
final class RuggedSites {
    private RuggedSites() {}

    record Site(int x, int z, RuggedPlan.Fall fall, double score) {}

    /** the n best sites at least {@code sep} blocks apart: the planner may refuse the first, so it is offered several */
    static List<Site> top(List<Site> all, int n, int sep) {
        List<Site> sorted = new ArrayList<>(all);
        sorted.sort(Comparator.comparingDouble((Site s) -> -s.score));
        List<Site> out = new ArrayList<>();
        for (Site s : sorted) {
            boolean far = true;
            for (Site o : out) if (Math.abs(o.x - s.x) < sep && Math.abs(o.z - s.z) < sep) { far = false; break; }
            if (far) { out.add(s); if (out.size() >= n) break; }
        }
        return out;
    }

    /**
     * Cheap relief prefilter for real generation (APPROXIMATION, rugged only): every finder needs a drop of at least 9 (gorge, cliff,
     * made fall: 12 / 12 / 9; terrace: relief 35; a natural fall: water surfaces 4 apart), so a window whose 24-block-stride samples
     * differ by less than that (stride 24) cannot hold a site. Reads at most (2r/24+1)^2 x 4 grid samples (324 for the terrace window) instead of the
     * finder's ~900-1800 on flat terrain. A feature narrower than the stride can be missed; a feature of the stated size is not.
     */
    static boolean reliefPossible(RuggedPlan.Terrain T, String variant, int cx, int cz) {
        if (variant.equals("waterfall")) return true;                      // the Streams plan decides, not relief
        String base = variant.equals("gorge_illager_razed") ? "gorge" : variant;
        if (base.startsWith("mine")) base = "mine";
        int r = switch (base) { case "gorge" -> 72; case "terrace" -> 96; case "mine" -> 72; default -> 60; };
        int need = switch (base) { case "waterfall" -> 4; case "terrace" -> 35; case "mine" -> mineMinRelief; default -> 9; };
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int dz = -r; dz <= r; dz += 24) for (int dx = -r; dx <= r; dx += 24) {
            int x = cx + dx, z = cz + dz, g = T.ground(x, z);
            lo = Math.min(lo, g); hi = Math.max(hi, g);
            if (T.wet(x, z)) { int w = T.wtop(x, z); lo = Math.min(lo, w); hi = Math.max(hi, w); }
        }
        return hi - lo >= need;
    }

    /**
     * Relief prefilter + planner on a budgeted terrain: the site search of a start, shared with the major-spacing rival test (pure; RuggedSiteExistsTest).
     * Null = no site, also when the budget runs out ({@code bud.over}). {@code why} collects the planner's refusals.
     */
    static RuggedPlan search(RuggedBudget bud, String variant, String planVariant, int cx, int cz, long seed, List<String> why) {
        try { return reliefPossible(bud, variant, cx, cz) ? RuggedPlan.plan(bud, planVariant, cx, cz, seed, why) : null; }
        catch (RuggedBudget.Exceeded e) { bud.over = true; return null; }
    }

    static final int[][] D4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** gorge: a floor cell with walls rising >= 12 on both sides along an axis, rim to rim 12..60, rims within 10, wall slope >= 0.5 */
    static List<Site> gorges(RuggedPlan.Terrain T, int cx, int cz, int win) {
        List<Site> all = new ArrayList<>();
        for (int dz = -win; dz <= win; dz += 4) for (int dx = -win; dx <= win; dx += 4) {
            int x = cx + dx, z = cz + dz;
            int g = T.ground(x, z);
            for (int[] ax : new int[][]{{1, 0}, {0, 1}}) {
                int[] L = side(T, x, z, ax, -1, g), R = side(T, x, z, ax, 1, g);
                if (L == null || R == null) continue;
                int width = L[0] + R[0], hL = L[1], hR = R[1], depth = Math.min(hL, hR) - g;
                if (depth < 12 || width < 12 || width > 60 || Math.abs(hL - hR) > 10) continue;   // nominate liberally: the planner's own arch test decides
                if ((hL - g) / (double) Math.max(L[0], 1) < 0.5 || (hR - g) / (double) Math.max(R[0], 1) < 0.5) continue;
                double sc = depth + (T.wet(x, z) ? 10 : 0) - Math.abs(width - 32) * 0.3 - Math.abs(hL - hR);
                all.add(new Site(x, z, null, sc));
            }
        }
        return top(all, 4, 24);
    }

    /** distance to the first cell within 3 of the highest ground in 40 blocks, and that height */
    private static int[] side(RuggedPlan.Terrain T, int x, int z, int[] ax, int sg, int g) {
        int hmax = Integer.MIN_VALUE;
        for (int k = 4; k <= 40; k += 4) hmax = Math.max(hmax, T.ground(x + sg * ax[0] * k, z + sg * ax[1] * k));
        for (int k = 4; k <= 40; k += 4) if (T.ground(x + sg * ax[0] * k, z + sg * ax[1] * k) >= hmax - 3) return new int[]{k - 2, hmax};   // grid is 4 apart: the wall starts mid-step
        return null;
    }

    /** radius of the window around the structure-set cell that is searched for a planned fall (doc 4.2: 96, was 48; 128 since phase 2: the 48 high cascade at 2328,-303 lies 96.3 blocks from its cell centre, just outside 96) */
    static final int FALL_WINDOW = 128;

    /**
     * waterfall, sited only from the Streams plan (MM-D546): every planned fall (cascade rule: 8+ of drop within 24 blocks of channel, each step 2+) in the window
     * whose lip is above sea level and that has flat dry land below it (rule G5). There is no other source: no noise-water reading (it cannot see Streams) and no
     * fall the village makes itself. With no plan, or no fall, the result is empty and the structure set falls through to another entry.
     */
    static List<Site> waterfalls(RuggedPlan.Terrain T, int cx, int cz, int win) { return waterfalls(T, cx, cz, win, null); }

    /** {@code why} (may be null) receives one line per planned fall that was refused, with the rule and the numbers */
    static List<Site> waterfalls(RuggedPlan.Terrain T, int cx, int cz, int win, List<String> why) {
        List<Site> all = new ArrayList<>();
        for (var f : T.plannedFalls(cx - win, cz - win, cx + win, cz + win)) {
            int top = (int) Math.round(f.top()), bottom = (int) Math.round(f.bottom());
            if (SeaGate.seaFall(top, T.seaLevel())) { if (why != null) why.add("fall " + Math.round(f.x()) + "," + Math.round(f.z()) + " drop " + (top - bottom) + ": sea gate"); continue; }
            double dx = f.x() - f.fx(), dz = f.z() - f.fz();                           // foot -> lip: upstream
            int upx = Math.abs(dx) >= Math.abs(dz) ? (int) Math.signum(dx) : 0, upz = upx == 0 ? (int) Math.signum(dz) : 0;
            if (upx == 0 && upz == 0) continue;
            int lx = (int) Math.round(f.x()), lz = (int) Math.round(f.z()), fx = (int) Math.round(f.fx()), fz = (int) Math.round(f.fz());
            int flat = flatBelow(T, fx, fz, -upx, -upz, bottom);                       // G5: dry flat land downstream of the foot
            if (flat < MIN_FLAT) { if (why != null) why.add("fall " + lx + "," + lz + " drop " + (top - bottom) + " pool " + bottom + ": G5 flat land below " + flat + " of " + MIN_FLAT + " cells " + flatDetail(T, fx, fz, -upx, -upz, bottom)); continue; }
            double sc = Math.min(top - bottom, 24) * 2 + flat * 0.5 + f.halfWidth() * 2;
            all.add(new Site(lx, lz, new RuggedPlan.Fall(lx, lz, top, bottom, top - bottom, upx, upz, f.halfWidth()), sc));
        }
        return top(all, 4, 24);
    }

    /** diagnostic only: how the 63 cells below the foot failed (wet / too high / too low) */
    static String flatDetail(RuggedPlan.Terrain T, int fx, int fz, int dx, int dz, int bottom) {
        int wet = 0, hi = 0, lo = 0;
        for (int a = -12; a <= 12; a += 4) for (int b = 12; b <= 44; b += 4) {
            int px = fx + dx * b - dz * a, pz = fz + dz * b + dx * a;
            if (T.wet(px, pz)) { wet++; continue; }
            int d = T.ground(px, pz) - (bottom + 2);
            if (d > 6) hi++; else if (d < -6) lo++;
        }
        return "(wet " + wet + ", more than 6 above " + hi + ", more than 6 below " + lo + ")";
    }

    /** G5: grid cells (4 apart) 12..44 blocks downstream of the foot, within 12 laterally, that are dry and within 6 of the pool level: at least {@value #MIN_FLAT} of 63 (about 16 x 12 columns) */
    static final int MIN_FLAT = 12;
    static int flatBelow(RuggedPlan.Terrain T, int fx, int fz, int dx, int dz, int bottom) {
        int n = 0;
        for (int a = -12; a <= 12; a += 4) for (int b = 12; b <= 44; b += 4) {
            int px = fx + dx * b - dz * a, pz = fz + dz * b + dx * a;
            if (!T.wet(px, pz) && Math.abs(T.ground(px, pz) - (bottom + 2)) <= 6) n++;
        }
        return n;
    }

    /** cliff: dry columns whose ground falls >= 8 in the next 4 blocks (the sample step) and >= 12 within 8; best is the densest face with the tallest drop */
    static List<Site> cliffs(RuggedPlan.Terrain T, int cx, int cz, int win) {
        Map<Long, Integer> face = new HashMap<>();
        for (int z = cz - win; z <= cz + win; z += 4) for (int x = cx - win; x <= cx + win; x += 4) {
            if (T.wet(x, z)) continue;
            int f = 0, g = T.ground(x, z);
            for (int[] d : D4) {
                int n4x = x + d[0] * 4, n4z = z + d[1] * 4, n8x = x + d[0] * 8, n8z = z + d[1] * 8;
                if (T.wet(n4x, n4z)) continue;
                int d4 = g - T.ground(n4x, n4z), d8 = g - T.ground(n8x, n8z);
                if (d4 >= 8 && d8 >= 12) f = Math.max(f, d8);
            }
            if (f > 0) face.put(RuggedPlan.xz(x, z), f);
        }
        List<Site> all = new ArrayList<>();
        for (var e : face.entrySet()) {
            int x = (int) (e.getKey() >> 32), z = (int) (long) e.getKey(), n = 0;
            for (int a = -16; a <= 16; a += 4) for (int b = -16; b <= 16; b += 4) if (face.containsKey(RuggedPlan.xz(x + a, z + b))) n++;
            if (n < 8) continue;                              // a face >= 30 long
            all.add(new Site(x, z, null, n * 0.4 + e.getValue() * 2));
        }
        return top(all, 4, 24);
    }

    /** terraces: a 96 x 96 window, relief >= 35, most cells sloped 0.25..1.2 (steep hillside, not a wall), little water */
    static List<Site> terraces(RuggedPlan.Terrain T, int cx, int cz, int win) {
        List<Site> all = new ArrayList<>();
        for (int oz = -24; oz <= 24; oz += 24) for (int ox = -24; ox <= 24; ox += 24) {
            int x0 = cx + ox, z0 = cz + oz, n = 0, mid = 0, steep = 0, wetN = 0, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (int z = -48; z < 48; z += 4) for (int x = -48; x < 48; x += 4) {
                int px = x0 + x, pz = z0 + z, g = T.ground(px, pz);
                n++;
                if (T.wet(px, pz)) wetN++;
                lo = Math.min(lo, g); hi = Math.max(hi, g);
                int sl = Math.max(Math.abs(T.ground(px + 4, pz) - g), Math.abs(T.ground(px, pz + 4) - g));   // rise over 4 blocks
                if (sl >= 1 && sl <= 5) mid++;                          // 0.25..1.2 per block
                if (sl >= 12) steep++;
            }
            int relief = hi - lo;
            if (wetN > 0.05 * n || relief < 35 || mid < 0.5 * n) continue;
            all.add(new Site(x0, z0, null, relief + 30.0 * mid / n - 200.0 * steep / n));
        }
        return top(all, 3, 16);
    }

    /** minimum drop from a summit to 60 blocks downhill for a mining town (config mineMinRelief; loosened for testing, MM-D554 Q265) */
    static volatile int mineMinRelief = 20;

    /**
     * mining town (design 2026-12-16 s5.1, loosened by MM-D554 Q265): a summit (no ground 12 blocks round it more than 1 higher) with a downhill
     * direction that falls {@link #mineMinRelief}+ in 60 blocks, dry along the line, no single 12-block step over 14 (a slope, not a wall).
     * The site's {@code fall} field carries the downhill direction in upx / upz and the relief in drop.
     */
    static List<Site> mines(RuggedPlan.Terrain T, int cx, int cz, int win) {
        List<Site> all = new ArrayList<>();
        int[][] D8 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int dz = -win; dz <= win; dz += 12) for (int dx = -win; dx <= win; dx += 12) {
            int x = cx + dx, z = cz + dz;
            if (T.wet(x, z)) continue;
            int g = T.ground(x, z);
            boolean top = true;
            for (int[] d : D8) if (T.ground(x + d[0] * 12, z + d[1] * 12) > g + 1) { top = false; break; }
            if (!top) continue;
            for (int[] d : D4) {
                int relief = g - T.ground(x + d[0] * 60, z + d[1] * 60);
                if (relief < mineMinRelief) continue;
                boolean ok = true; int prev = g;
                for (int k = 12; k <= 84 && ok; k += 12) {
                    int px = x + d[0] * k, pz = z + d[1] * k, h = T.ground(px, pz);
                    if (T.wet(px, pz) || prev - h > 14) ok = false;
                    prev = h;
                }
                if (!ok) continue;
                all.add(new Site(x, z, new RuggedPlan.Fall(x, z, g, g - relief, relief, d[0], d[1]), relief + Math.min(relief, 40) * 0.5));
            }
        }
        return top(all, 4, 24);
    }
}
