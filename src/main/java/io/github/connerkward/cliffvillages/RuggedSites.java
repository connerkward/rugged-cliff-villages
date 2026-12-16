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
        String base = variant.equals("gorge_illager_razed") ? "gorge" : variant;
        int r = switch (base) { case "gorge" -> 72; case "terrace" -> 96; default -> 60; };
        int need = switch (base) { case "waterfall" -> 4; case "terrace" -> 35; default -> 9; };
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int dz = -r; dz <= r; dz += 24) for (int dx = -r; dx <= r; dx += 24) {
            int x = cx + dx, z = cz + dz, g = T.ground(x, z);
            lo = Math.min(lo, g); hi = Math.max(hi, g);
            if (T.wet(x, z)) { int w = T.wtop(x, z); lo = Math.min(lo, w); hi = Math.max(hi, w); }
        }
        return hi - lo >= need;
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

    /**
     * waterfall. Natural falls first (the world has them where a lake or spring spilled; the noise heightmap rarely does): adjacent water
     * columns whose surfaces differ by >= 4, or water beside dry ground >= 4 lower. Then falls the village makes itself
     * ({@link RuggedPlan.Fall#made}): a dry lip where level ground steps down >= 9 within 12 blocks. The planner digs a spring-fed channel
     * up from the lip and a pool at the foot, so a fresh world has a fall wherever it has a drop.
     */
    static List<Site> waterfalls(RuggedPlan.Terrain T, int cx, int cz, int win) {
        List<Site> all = new ArrayList<>();
        for (int z = cz - win; z <= cz + win; z += 2) for (int x = cx - win; x <= cx + win; x += 2) {
            if (!T.wet(x, z)) continue;
            int w = T.wtop(x, z);
            for (int[] d : D4) {
                int nx = x + d[0] * 2, nz = z + d[1] * 2;
                int drop;
                RuggedPlan.Fall f;
                if (T.wet(nx, nz)) {
                    int dd = T.wtop(nx, nz) - w;
                    if (dd < 4) continue;
                    drop = dd; f = new RuggedPlan.Fall(x, z, w + dd, w, dd, d[0], d[1]);      // the higher neighbour is upstream
                } else {
                    int dd = w - T.ground(nx, nz) - 1;
                    if (dd < 4) continue;
                    drop = dd; f = new RuggedPlan.Fall(nx, nz, w, T.ground(nx, nz) + 1, dd, -d[0], -d[1]);
                }
                all.add(new Site(f.x(), f.z(), f, 100 + drop * 2));
            }
        }
        // made falls: level head, then a step of >= 9 within 12 blocks; no water anywhere near (the channel would meet it)
        for (int z = cz - win; z <= cz + win; z += 4) for (int x = cx - win; x <= cx + win; x += 4) {
            if (wetNear(T, x, z, 8)) continue;
            int h0 = T.ground(x, z);
            for (int[] d : D4) {
                int u1 = T.ground(x - 4 * d[0], z - 4 * d[1]), u2 = T.ground(x - 8 * d[0], z - 8 * d[1]), u3 = T.ground(x - 12 * d[0], z - 12 * d[1]);
                if (u1 < h0 - 2 || u1 > h0 + 3 || u2 < h0 - 3 || u2 > h0 + 5 || u3 < h0 - 3 || u3 > h0 + 8) continue;   // a head to run a creek along
                int g4 = T.ground(x + 4 * d[0], z + 4 * d[1]), g8 = T.ground(x + 8 * d[0], z + 8 * d[1]), g12 = T.ground(x + 12 * d[0], z + 12 * d[1]);
                int low = Math.min(g8, g12), drop = h0 - low;
                if (g4 > h0 - 3 || h0 - g8 < 6 || drop < 9 || drop > 40) continue;
                int lat = 0;                                                      // the lip needs shoulders: ground beside it at the lip's level
                for (int s : new int[]{-1, 1}) { int lx = x - d[1] * 4 * s, lz = z + d[0] * 4 * s; if (T.ground(lx, lz) >= h0 - 3) lat++; }
                if (lat == 0) continue;
                // land to build on below the fall, off the slope itself
                int flat = 0;
                for (int a = -12; a <= 12; a += 4) for (int b = 12; b <= 36; b += 4) {
                    int px = x + d[0] * b - d[1] * a, pz = z + d[1] * b + d[0] * a;
                    int h = T.ground(px, pz);
                    if (Math.abs(h - low) <= 6 && !T.wet(px, pz)) flat++;
                }
                if (flat < 8) continue;
                double sc = Math.min(drop, 24) * 2 + flat * 0.5 - Math.abs(u1 - h0) - lat * -2.0;
                all.add(new Site(x, z, new RuggedPlan.Fall(x, z, h0, low, drop, -d[0], -d[1], true), sc));
            }
        }
        return top(all, 4, 24);
    }

    private static boolean wetNear(RuggedPlan.Terrain T, int x, int z, int r) {
        for (int a = -r; a <= r; a += 4) for (int b = -r; b <= r; b += 4) if (T.wet(x + a, z + b)) return true;
        return false;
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
}
