package io.github.connerkward.cliffvillages;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;

import java.lang.reflect.Field;

/**
 * Which height source a structure-start search is running under. Country Roads' road oracle answers heights from its own
 * terrain sampler (FastHeights); results found under it are kept apart from real world-generation results so a village is
 * never built from a site found on another height source. Same logic as Tradewind: River and Canal Villages' GorgeMemo.mode.
 */
final class HeightMode {
    private HeightMode() {}
    private static final ThreadLocal<int[]> FAST_DEPTH = fastDepth();

    @SuppressWarnings("unchecked")
    private static ThreadLocal<int[]> fastDepth() {
        try {
            Class<?> c = Class.forName("io.github.profetgit.countryroads.world.FastHeights");
            Field f = c.getDeclaredField("DEPTH");
            f.setAccessible(true);
            return (ThreadLocal<int[]>) f.get(null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 0 = generator heights; 1 = FastHeights may answer (inside the oracle, level accessor); 2 = inside the oracle, other accessor. */
    static int mode(LevelHeightAccessor acc) {
        if (FAST_DEPTH == null) return 0;
        int[] d = FAST_DEPTH.get();
        if (d == null || d[0] <= 0) return 0;
        return acc instanceof ServerLevel ? 1 : 2;
    }
}
