package io.github.connerkward.cliffvillages;

import io.github.connerkward.tradewindlib.RazedTowns;

/** Razed-village rules of the rugged villages (no registry access, unit-tested). */
final class RazedCliff {
    private RazedCliff() {}

    /** Every rugged village structure id starts with this; ids that are razed already (rugged_gorge_illager_razed) are skipped by Lib. */
    static final String PREFIX = "tradewind_cliff_villages:";
}
