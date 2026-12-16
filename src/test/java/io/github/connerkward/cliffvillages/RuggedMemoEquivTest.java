package io.github.connerkward.cliffvillages;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static org.junit.jupiter.api.Assertions.*;

/** Fresh per-probe sampling vs shared sample cache + no-site verdict memo: identical site/no-site results over many chunks and variants. */
class RuggedMemoEquivTest {
    static final int G = 4;
    static volatile long sink;
    static int[] raw(int gx, int gz) {
        long h = gx * 73856093L ^ gz * 19349663L;
        double a = 0; for (int i = 0; i < 400; i++) a += Math.sin((gx + i) * 0.07 + Math.cos(gz * 0.05 + i));   // stand-in for noise cost
        sink += (long) a;
        int fl = 64 + (int) (28 * Math.sin(gx * 0.09) * Math.cos(gz * 0.07)) + (int) ((h >>> 7) & 3);
        int sf = fl + (Math.floorMod(gx / 9 + gz / 11, 5) == 0 ? 3 : 0);
        return new int[]{fl, sf};
    }
    static final class T implements RuggedPlan.Terrain {
        final Map<Long, int[]> cache;
        T(Map<Long, int[]> c) { cache = c; }
        int[] samp(int gx, int gz) { return cache.computeIfAbsent(RuggedPlan.xz(gx, gz), k -> raw(gx, gz)); }
        double lerp(int x, int z, int i) {
            int gx = Math.floorDiv(x, G), gz = Math.floorDiv(z, G);
            double fx = (x - gx * G) / (double) G, fz = (z - gz * G) / (double) G;
            return (samp(gx, gz)[i] * (1 - fx) + samp(gx + 1, gz)[i] * fx) * (1 - fz) + (samp(gx, gz + 1)[i] * (1 - fx) + samp(gx + 1, gz + 1)[i] * fx) * fz;
        }
        int[] near(int x, int z) { return samp(Math.floorDiv(x + 2, G), Math.floorDiv(z + 2, G)); }
        public int ground(int x, int z) { return (int) Math.floor(lerp(x, z, 0) + 0.5); }
        public boolean wet(int x, int z) { int[] c = near(x, z); return c[1] > c[0]; }
        public int wtop(int x, int z) { return near(x, z)[1]; }
    }
    static String sig(RuggedPlan p) { return p == null ? "none" : p.pieces.size() + ":" + Arrays.toString(p.centre); }

    @Test void sameResultsFasterShared() {
        String[] vs = {"gorge", "waterfall", "cliff", "terrace", "gorge_illager_razed"};
        Map<Long, int[]> shared = new ConcurrentHashMap<>();
        Map<String, Boolean> noSite = new ConcurrentHashMap<>();
        long tOld = 0, tNew = 0; int sites = 0, n = 0;
        for (int c = 0; c < 60; c++) for (String v : vs) {
            int cx = (c % 10) * 16 + 8, cz = (c / 10) * 16 + 8; long seed = c * 31L;
            long t0 = System.nanoTime();
            String a = sig(RuggedPlan.plan(new T(new HashMap<>()), v, cx, cz, seed));
            long t1 = System.nanoTime();
            String key = v + "@" + c, b;
            for (int rep = 0; rep < 2; rep++) {   // second pass models a repeated probe of the same start
                if (noSite.containsKey(key)) b = "none";
                else { b = sig(RuggedPlan.plan(new T(shared), v, cx, cz, seed)); if (b.equals("none")) noSite.put(key, true); }
                assertEquals(a, b, key);
            }
            long t2 = System.nanoTime();
            tOld += (t1 - t0) * 2; tNew += t2 - t1; n++; if (!a.equals("none")) sites++;
        }
        System.out.println("RuggedMemoEquiv: " + n + " probes, " + sites + " sites, old " + tOld / 1_000_000 + " ms, new " + tNew / 1_000_000 + " ms, ratio " + String.format("%.1fx", (double) tOld / tNew));
    }
}
