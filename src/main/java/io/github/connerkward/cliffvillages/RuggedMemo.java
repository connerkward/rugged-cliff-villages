package io.github.connerkward.cliffvillages;

import net.minecraft.world.level.levelgen.RandomState;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Performance-only memo for the rugged finders: terrain grid samples shared across the four variants (and repeat probes),
 * and "no site" verdicts per (variant, chunk). Both are pure functions of the level's noise, so results are identical.
 * Keyed by the level's RandomState (weak) and the height source mode ({@link HeightMode#mode}), so Country Roads'
 * FastHeights answers never leak into real generation. Bounded: cleared when over the cap.
 */
final class RuggedMemo {
    private RuggedMemo() {}
    static final int SAMPLE_CAP = 600_000, VERDICT_CAP = 200_000;

    static final class Level {
        final Map<Long, int[]> samples = new ConcurrentHashMap<>();
        final Map<Long, String> biomes = new ConcurrentHashMap<>();
        final Map<String, Boolean> noSite = new ConcurrentHashMap<>();
        /** the last few mining towns planned: the town and the workings under it ask for the same one in turn */
        final Map<Long, java.util.Optional<RuggedPlan>> mines = Collections.synchronizedMap(new java.util.LinkedHashMap<>() {
            @Override protected boolean removeEldestEntry(Map.Entry<Long, java.util.Optional<RuggedPlan>> e) { return size() > 8; }
        });
        void trim() {
            if (samples.size() > SAMPLE_CAP) { samples.clear(); biomes.clear(); }
            if (noSite.size() > VERDICT_CAP) noSite.clear();
        }
    }

    private static final Map<RandomState, Level[]> BY_LEVEL = Collections.synchronizedMap(new WeakHashMap<>());

    static Level get(RandomState rs, int mode) {
        Level[] l;
        synchronized (BY_LEVEL) { l = BY_LEVEL.computeIfAbsent(rs, r -> new Level[3]); }
        synchronized (l) { if (l[mode] == null) l[mode] = new Level(); return l[mode]; }
    }
}
