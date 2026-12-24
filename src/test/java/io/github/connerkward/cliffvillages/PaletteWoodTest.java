package io.github.connerkward.cliffvillages;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** MM-341: the rugged village wood family now comes from Tradewind Lib's palette table; it must equal what the hard-coded switch gave, so no generated village changes. */
class PaletteWoodTest {
    @Test void woodFamilyMatchesTheOldLiterals() {
        assertEquals("spruce", RuggedPlan.woodOf(RuggedPlan.Climate.COLD));
        assertEquals("oak", RuggedPlan.woodOf(RuggedPlan.Climate.TEMPERATE));
        assertEquals("acacia", RuggedPlan.woodOf(RuggedPlan.Climate.WARM));
        assertEquals("jungle", RuggedPlan.woodOf(RuggedPlan.Climate.JUNGLE));
    }

    @Test void everyClimateStyleExistsInTheLib() {
        for (RuggedPlan.Climate c : RuggedPlan.Climate.values())
            assertFalse(io.github.connerkward.tradewindlib.Palettes.roles(RuggedPlan.styleOf(c)).isEmpty(), "lib has no palette for " + c);
    }

    /** Every climate but jungle keeps the stones it had; jungle takes mossy cobblestone (Conner 2026-12-17: use the lib for palettes). */
    @Test void stonesComeFromTheLib() {
        for (RuggedPlan.Climate c : new RuggedPlan.Climate[]{RuggedPlan.Climate.COLD, RuggedPlan.Climate.TEMPERATE, RuggedPlan.Climate.WARM}) {
            assertArrayEquals(new String[]{"cobblestone", "cobblestone", "mossy_cobblestone", "stone_bricks", "andesite"}, RuggedPlan.stoneOf(c));
            assertArrayEquals(new String[]{"cobblestone_stairs", "cobblestone_stairs", "mossy_cobblestone_stairs", "stone_brick_stairs"}, RuggedPlan.stepOf(c));
        }
        assertEquals("andesite", RuggedPlan.stoneOf(RuggedPlan.Climate.WARM)[4], "no terracotta in stone walls");
        assertEquals("mossy_cobblestone", RuggedPlan.stoneOf(RuggedPlan.Climate.JUNGLE)[0]);
    }
}
