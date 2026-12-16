# Modrinth listing: Tradewind: Rugged Cliff Villages

## Description (markdown body)

Villages for the places where the ground will not sit still.

**Rugged Cliff Villages** adds villages that are built into steep terrain, for worlds with tall mountains and deep gorges (made with Tectonic-style terrain in mind). A small planner finds a real rugged site, lays out a plaza, houses and streets, and joins them with bridges and stairs, with stone and timber supports down to the ground.

## Village types
- **Gorge village.** Houses on both rims of a canyon, joined by a bridge.
- **Waterfall mill.** A village beside a waterfall, with a mill at the falls.
- **Cliff village.** Houses on stilts and platforms down a cliff face.
- **Terraced village.** Houses stepped up a hillside on terraces.
- **Razed gorge village.** The gorge village after a raid: the bridge blown out mid-span, razed houses and a palisade camp (off by default).

## Config
Off by default. In `config/tradewind_cliff_villages-common.toml` set `ruggedVillages = true`. Also `ruggedVillageChance`, `ruggedIllagerRazed`, `ruggedSupportBuiltCap` and `ruggedSupportFillDepth`.

## Requirements
- Minecraft 1.21.1, NeoForge 21.1 or newer, [Tradewind Lib](https://modrinth.com/mod/tradewind-lib).
- Install on both client and server.

## Good to know
- Villages generate only on terrain that is steep enough; on flat worlds nothing happens.
- Source: https://github.com/connerkward/rugged-cliff-villages (MIT).
- Cliff and gorge villages used to ship inside [Tradewind: River and Canal Villages](https://modrinth.com/mod/river-and-canal-villages). Structure ids are unchanged, so existing worlds keep loading.
