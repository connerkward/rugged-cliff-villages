# Changelog

Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Jar name: `cliff-villages-neoforge-1.21.1-<version>.jar`.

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
