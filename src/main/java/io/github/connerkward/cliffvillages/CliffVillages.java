package io.github.connerkward.cliffvillages;

import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

/**
 * Rugged cliff villages: bridge-settlement villages on real rugged terrain (gorge, waterfall mill, cliff stilt, terraced hillside).
 * Split out of Tradewind: River and Canal Villages; every registry id (structure type, piece, structures, structure sets) is unchanged
 * so existing worlds keep loading.
 */
@Mod(CliffVillages.MODID)
public final class CliffVillages {
    public static final String MODID = "tradewind_cliff_villages";
    public static final Logger LOG = LogUtils.getLogger();
    static final DeferredRegister<StructureType<?>> TYPES = DeferredRegister.create(Registries.STRUCTURE_TYPE, MODID);
    static final DeferredRegister<StructurePieceType> PIECES = DeferredRegister.create(Registries.STRUCTURE_PIECE, MODID);

    public static final DeferredHolder<StructureType<?>, StructureType<RuggedStructure>> RUGGED =
            TYPES.register("rugged_village", () -> () -> RuggedStructure.CODEC);
    public static final DeferredHolder<StructurePieceType, StructurePieceType> RUGGED_PART =
            PIECES.register("rugged_part", () -> (StructurePieceType) RuggedPiece::new);
    public static final DeferredHolder<StructureType<?>, StructureType<MineWorkings>> WORKINGS =
            TYPES.register("mine_workings", () -> () -> MineWorkings.CODEC);

    public static final DeferredHolder<StructureType<?>, StructureType<MineLine>> MINE_LINE =
            TYPES.register("mine_line", () -> () -> MineLine.CODEC);

    static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();
    /** Rugged bridge-settlement villages (RuggedStructure). On by default since 1.4.21: the mod is these villages (MM-382). */
    public static final ModConfigSpec.BooleanValue RUGGED_VILLAGES = B
            .comment("Generate rugged bridge villages (gorge, waterfall mill, cliff stilt, terraced hillside) on real rugged terrain in new chunks. false = never.")
            .define("ruggedVillages", true);
    public static final ModConfigSpec.DoubleValue RUGGED_CHANCE = B
            .comment("Chance a rugged-village set cell tries a site (0..1); the terrain test runs after the roll.")
            .defineInRange("ruggedVillageChance", 0.7, 0.0, 1.0);
    public static final ModConfigSpec.BooleanValue RUGGED_RAZED = B
            .comment("Also generate the illager-razed gorge village (bridge blown mid-span, razed houses, palisade camp). Needs ruggedVillages. false = never.")
            .define("ruggedIllagerRazed", true);
    public static final ModConfigSpec.BooleanValue RAZED = B
            .comment("Razed villages (Tradewind Lib): a share of rugged villages generate razed (charred, collapsed houses, no villagers, looted chests; the share is Tradewind Lib's).",
                     "false = rugged villages are never razed this way (the illager-razed gorge village has its own flag above).")
            .define("razedCliffVillages", true);
    public static final ModConfigSpec.IntValue SUPPORT_BUILT_CAP = B
            .comment("Rugged villages: tallest built (masonry) part of a support column, in blocks below the floor it carries.",
                     "Below it the column continues as natural terrain blocks shaped as a sloped mound.")
            .defineInRange("ruggedSupportBuiltCap", 10, 1, 64);
    public static final ModConfigSpec.IntValue SUPPORT_FILL_DEPTH = B
            .comment("Rugged villages: deepest total drop a lot's foundation may span (built + natural); deeper lots are rejected.")
            .defineInRange("ruggedSupportFillDepth", 24, 1, 96);
    /** Gunpowder mining towns (MineTown, MM-329). Loosened for testing (MM-D554 Q265): common, any hill with the relief; reduce with the chance / relief below. */
    public static final ModConfigSpec.BooleanValue MINE_TOWNS = B
            .comment("Generate mining towns on hills: works and headframe on the crest, flume and incline down the slope, ore works and town below. false = never.")
            .define("mineTowns", true);
    public static final ModConfigSpec.DoubleValue MINE_CHANCE = B
            .comment("Chance a mining-town set cell tries a site (0..1); the terrain test runs after the roll. 1.0 = as often as the terrain allows (testing).")
            .defineInRange("mineTownChance", 1.0, 0.0, 1.0);
    public static final ModConfigSpec.IntValue MINE_RELIEF = B
            .comment("Least drop, in blocks, from the summit to 60 blocks downhill for a mining town. Higher = rarer, steeper sites.")
            .defineInRange("mineMinRelief", 20, 8, 80);
    public static final ModConfigSpec.DoubleValue MINE_ABANDONED = B
            .comment("Share of mining towns that generate played out: buildings intact, troughs dry, wheels still, carts left, mobs in the gallery.")
            .defineInRange("mineAbandonedShare", 0.3, 0.0, 1.0);
    public static final ModConfigSpec.BooleanValue MINE_IGNORE_SPACING = B
            .comment("Mining towns ignore the Lib's major-structure spacing (never dropped for a nearby village or town, never drop one). On while testing (MM-D555 Q270); needs Tradewind Lib 0.7.8+.")
            .define("mineIgnoreMajorSpacing", true);
    public static final ModConfigSpec.BooleanValue MINE_WORKINGS = B
            .comment("Put a mineshaft under every mining town that has a way down to it (a stair behind the adit, the drift at the bottom of the shaft). false = the way ends in an empty chamber.")
            .define("mineWorkings", true);
    public static final ModConfigSpec.BooleanValue MINE_LINES = B
            .comment("Give mining towns an ore line where the hill has room: a cable down another side of the hill, reached from the town's mine by a tunnel. Needs Rope Unify and Ropeway. false = never.")
            .define("mineLines", true);
    static final ModConfigSpec SPEC = B.build();

    /** Hand placement (River and Canal Villages' /canaltowns place ...) runs on a thread of this name and ignores the worldgen flags and chances. */
    static boolean forced() { return io.github.connerkward.tradewindlib.TradewindLib.forcedPlacement(); }

    public CliffVillages(IEventBus modBus, ModContainer container) {
        TYPES.register(modBus);
        PIECES.register(modBus);
        container.registerConfig(ModConfig.Type.COMMON, SPEC);
        RuggedPlan.createWheels = net.neoforged.fml.ModList.get().isLoaded("create");   // optional: without Create the mill keeps its log-and-fence wheel
        RuggedPlan.ropeway = net.neoforged.fml.ModList.get().isLoaded("ropeway");
        io.github.connerkward.tradewindlib.RazedTowns.registerOwner(RazedCliff.PREFIX, () -> RAZED.get());
        // mining towns are never razed by the Lib overlay: their abandoned form is the played-out variant (MM-D554 Q269 B, not A)
        io.github.connerkward.tradewindlib.RazedTowns.registerOwner(RazedCliff.PREFIX + "rugged_mine", () -> false);
        // the mineshaft under a mining town is no village: never charred, never given a camp
        io.github.connerkward.tradewindlib.RazedTowns.registerOwner(RazedCliff.PREFIX + "mine_workings", () -> false);
        io.github.connerkward.tradewindlib.RazedTowns.registerOwner(RazedCliff.PREFIX + "mine_line", () -> false);
        exemptMinesFromSpacing();
        NeoForge.EVENT_BUS.register(RuggedCommand.class);
    }

    /** MM-D555 Q270: no proximity limit for mining towns while testing. By reflection: Lib builds before 0.7.8 have no exemption and keep spacing them. */
    private static void exemptMinesFromSpacing() {
        try {
            Class.forName("io.github.connerkward.tradewindlib.MajorMatcher").getMethod("exempt", String.class, java.util.function.BooleanSupplier.class)
                    .invoke(null, MODID + ":rugged_mine", (java.util.function.BooleanSupplier) () -> MINE_IGNORE_SPACING.get());
            Class.forName("io.github.connerkward.tradewindlib.MajorMatcher").getMethod("exempt", String.class, java.util.function.BooleanSupplier.class)
                    .invoke(null, MODID + ":mine_workings", (java.util.function.BooleanSupplier) () -> true);   // part of the town above, all of it underground
            Class.forName("io.github.connerkward.tradewindlib.MajorMatcher").getMethod("exempt", String.class, java.util.function.BooleanSupplier.class)
                    .invoke(null, MODID + ":mine_line", (java.util.function.BooleanSupplier) () -> true);   // part of the town too
        } catch (ReflectiveOperationException e) {
            LOG.warn("[canaltowns] Tradewind Lib has no major-spacing exemption (needs 0.7.8+): mining towns stay subject to majorStructureSpacing");
        }
    }

    public static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath(MODID, path); }
    public static ResourceLocation hid(String path) { return id(path); }

    /** Rugged villages on/off; the razed variant needs its own flag too. Hand placement ignores both. */
    static boolean ruggedOn(boolean razed) {
        if (forced()) return true;
        try { return RUGGED_VILLAGES.get() && (!razed || RUGGED_RAZED.get()); } catch (IllegalStateException e) { return false; }
    }
    static double ruggedChance() {
        if (forced()) return 1.0;
        try { return RUGGED_CHANCE.get(); } catch (IllegalStateException e) { return 0.7; }
    }
    static boolean mineOn() { if (forced()) return true; try { return MINE_TOWNS.get(); } catch (IllegalStateException e) { return false; } }
    static boolean workingsOn() { try { return MINE_TOWNS.get() && MINE_WORKINGS.get(); } catch (IllegalStateException e) { return false; } }
    static boolean linesOn() { try { return MINE_TOWNS.get() && MINE_LINES.get(); } catch (IllegalStateException e) { return false; } }
    static double mineChance() { if (forced()) return 1.0; try { return MINE_CHANCE.get(); } catch (IllegalStateException e) { return 1.0; } }
    static int mineRelief() { try { return MINE_RELIEF.get(); } catch (IllegalStateException e) { return 20; } }
    static double mineAbandoned() { try { return MINE_ABANDONED.get(); } catch (IllegalStateException e) { return 0.3; } }
    static int supportBuiltCap() { try { return SUPPORT_BUILT_CAP.get(); } catch (IllegalStateException e) { return 6; } }
    static int supportFillDepth() { try { return SUPPORT_FILL_DEPTH.get(); } catch (IllegalStateException e) { return 24; } }
}
