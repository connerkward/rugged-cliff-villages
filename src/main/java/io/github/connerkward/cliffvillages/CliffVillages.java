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

    static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();
    /** Rugged bridge-settlement villages (RuggedStructure). Off by default. */
    public static final ModConfigSpec.BooleanValue RUGGED_VILLAGES = B
            .comment("Generate rugged bridge villages (gorge, waterfall mill, cliff stilt, terraced hillside) on real rugged terrain in new chunks. false = never.")
            .define("ruggedVillages", false);
    public static final ModConfigSpec.DoubleValue RUGGED_CHANCE = B
            .comment("Chance a rugged-village set cell tries a site (0..1); the terrain test runs after the roll.")
            .defineInRange("ruggedVillageChance", 0.7, 0.0, 1.0);
    public static final ModConfigSpec.BooleanValue RUGGED_RAZED = B
            .comment("Also generate the illager-razed gorge village (bridge blown mid-span, razed houses, palisade camp). Needs ruggedVillages. false = never.")
            .define("ruggedIllagerRazed", false);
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
    static final ModConfigSpec SPEC = B.build();

    /** Hand placement (River and Canal Villages' /canaltowns place ...) runs on a thread of this name and ignores the worldgen flags and chances. */
    static boolean forced() { return io.github.connerkward.tradewindlib.TradewindLib.forcedPlacement(); }

    public CliffVillages(IEventBus modBus, ModContainer container) {
        TYPES.register(modBus);
        PIECES.register(modBus);
        container.registerConfig(ModConfig.Type.COMMON, SPEC);
        io.github.connerkward.tradewindlib.RazedTowns.registerOwner(RazedCliff.PREFIX, () -> RAZED.get());
        NeoForge.EVENT_BUS.register(RuggedCommand.class);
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
    static int supportBuiltCap() { try { return SUPPORT_BUILT_CAP.get(); } catch (IllegalStateException e) { return 6; } }
    static int supportFillDepth() { try { return SUPPORT_FILL_DEPTH.get(); } catch (IllegalStateException e) { return 24; } }
}
