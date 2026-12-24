# Changelog

Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Jar name: `cliff-villages-neoforge-1.21.1-<version>.jar`.

## [1.4.30]

- The bridge of a gorge village has its roof only over the gap itself. Before, it was roofed from rim to rim, a tunnel of up to 78 blocks even over a shallow valley. The approaches are an open stone deck with parapets. New land only.
- The blown-up bridge of the razed gorge village has no loose blocks hanging in its gap.

## [1.4.27]

- With Rope Unify 1.2.0 installed, a mining town has an ore line where its hill has room: a station, a cable down to an ore tower, and a tunnel with a track from the station to the town's mine. New land only.

## [1.4.26]

- Illagers now hold some razed villages and played-out mining towns, with a camp nearby.
- Every mining town has a mineshaft under it, reached from the adit and the shaft.
- Village stone walls use shared palettes: no terracotta, and only jungle villages change, to mossy stone.

## [1.4.22]

- Everything in the mod now generates by default: rugged villages, mining towns and the razed gorge village. A world that already has a config file keeps its own settings (`ruggedVillages`, `mineTowns`, `ruggedIllagerRazed`), so switch them on there if you want them. Only new chunks are affected.

## [1.4.19]

- New: gunpowder mining towns on hillsides, with a headframe, a deep shaft, a flume and a powder magazine. Some are played out and abandoned. Off by default.
- Waterfall villages are only built at real waterfalls, and the mill has a working water wheel when Create is installed.
- Houses and platforms no longer hang half in the air.
- Rugged villages as a whole are still off by default; switch them on in the config.
- Needs Tradewind Lib 0.7.28 or newer.

## [1.0.2]

### Added
- `razedCliffVillages` (default true): rugged villages take part in Tradewind Lib's razed-village feature. Needs Tradewind Lib 0.5.0. The illager-razed gorge village keeps its own flag, `ruggedIllagerRazed`.

## [1.0.1]

### Changed
- Hand placement (`/canaltowns place`) is now detected through Tradewind Lib's `TradewindLib.forcedPlacement()` instead of a thread name. Needs Tradewind Lib 0.4.0 (mod id `tradewind_lib`).

## [1.0.0]

First release as its own mod, for Minecraft 1.21.1 on NeoForge. Needs Tradewind Lib 0.3.0. The rugged villages were part of River and Canal Villages (`tradewind_canal_villages`) until its 0.6.0.

### Added
- Gorge, waterfall mill, cliff and terraced rugged villages and the illager-razed gorge village (`tradewind_cliff_villages:rugged_*`; all structure, structure-set and piece ids unchanged).
- Config `config/tradewind_cliff_villages-common.toml`: the `ruggedVillages`, `ruggedVillageChance`, `ruggedIllagerRazed` and `ruggedSupport*` keys that were in the canal-towns config.
