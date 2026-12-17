package io.github.connerkward.cliffvillages;

import static org.junit.jupiter.api.Assertions.*;

import io.github.connerkward.tradewindlib.RazedTowns;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** MM-D538: the cliff villages' own flag gates the shared razed-village feature for their structures. */
class RazedCliffTest {
    @AfterEach void reset() { RazedTowns.overrideSettings(null); }

    private void share1() {
        RazedTowns.overrideSettings(new RazedTowns.Settings() {
            public boolean master() { return true; }
            public double share() { return 1.0; }
            public Pattern ids() { return Pattern.compile(".*"); }
            public double camp() { return 0; }
        });
    }

    @Test void flagOnRazesRuggedVillages() {
        share1();
        RazedTowns.registerOwner(RazedCliff.PREFIX, () -> true);
        for (int i = 0; i < 40; i++) assertTrue(RazedTowns.isRazedStart(11L, i, i, "tradewind_cliff_villages:rugged_gorge"));
        for (int i = 0; i < 40; i++) assertTrue(RazedTowns.isRazedStart(11L, i, i, "minecraft:village_plains"), "ordinary villages still follow the share");
        assertFalse(RazedTowns.isRazedStart(11L, 1, 1, "tradewind_cliff_villages:rugged_gorge_illager_razed"), "its own razed variant is left alone");
    }

    @Test void flagOffNeverRazes() {
        share1();
        RazedTowns.registerOwner(RazedCliff.PREFIX, () -> false);
        for (int i = 0; i < 40; i++) assertFalse(RazedTowns.isRazedStart(11L, i, i, "tradewind_cliff_villages:rugged_cliff"));
    }
}
