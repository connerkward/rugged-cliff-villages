# Tradewind: Rugged Cliff Villages (NeoForge 1.21.1)

Bridge-settlement villages on rugged terrain: `tradewind_cliff_villages:rugged_gorge`, `rugged_waterfall`, `rugged_cliff`,
`rugged_terrace` and `rugged_gorge_illager_razed`. Off by default (`ruggedVillages` in the config). MIT licensed.

Mining towns, `tradewind_cliff_villages:rugged_mine` (1.3.0): headframe, adit and works on a summit, a flume and a rail incline down the
hill, the dressing floor, settling pond and powder works at the bottom, the town beside the flume, a magazine apart; a share generate played
out. Off by default (`mineTowns`; frequency `mineTownChance` / `mineMinRelief`, played-out share `mineAbandonedShare`). Create is optional:
with it the wheels and gearing are real; without it they are timber. With Streams Reflowing, tag the structure in
`streamsreflowing:always_generates` or Streams deletes towns that meet its planned water.

Build with `./gw build` (JDK 21). Put the Tradewind Lib jar (Modrinth: `tradewind-lib`, or build
github.com/connerkward/tradewind-lib) in `libs/` first. Tests: `./gw test`. The planner tests read terrain dumps from `src/test/resources/rugged/`.
Test-world commands (op 2): `/canaltowns rugged dump|scan ...`, `/canaltowns rugged minecheck <mine|mine_abandoned> <chunkX> <chunkZ> <file>`.
