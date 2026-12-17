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
}
