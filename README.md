# Tradewind: Rugged Cliff Villages (NeoForge 1.21.1)

Bridge-settlement villages on rugged terrain: `tradewind_cliff_villages:rugged_gorge`, `rugged_waterfall`, `rugged_cliff`,
`rugged_terrace` and `rugged_gorge_illager_razed`. On by default since 1.4.21 (`ruggedVillages` in the config); the illager-razed one has its own switch (`ruggedIllagerRazed`). MIT licensed.

Mining towns, `tradewind_cliff_villages:rugged_mine` (1.3.0): headframe, adit and works on a summit, a flume and a rail incline down the
hill, the dressing floor, settling pond and powder works at the bottom, the town beside the flume, a magazine apart; a share generate played
out. On by default since 1.4.22 (`mineTowns`; frequency `mineTownChance` / `mineMinRelief`, played-out share `mineAbandonedShare`). Create is optional:
with it the wheels and gearing are real; without it they are timber. With Streams Reflowing, tag the structure in
`streamsreflowing:always_generates` or Streams deletes towns that meet its planned water.

With Rope Unify a mining town has an ore line where the hill has room (1.4.27, `mine_line`, off: `mineLines`): it starts with the town like the
workings, and a tunnel leaves the stair by one of its landings.

Under a mining town lies a mineshaft you can walk to (1.4.23): a stair winds down behind the adit, and the drift at the bottom of the shaft runs on to
the same chamber. The mineshaft is vanilla's own, laid out as `tradewind_cliff_villages:mine_workings` (off: `mineWorkings`); its galleries keep 8 blocks of
rock over them and stay clear of the town. A hill without the rock for the stair keeps a short blind adit. New chunks only.

Build with `./gw build` (JDK 21). Put the Tradewind Lib jar (Modrinth: `tradewind-lib`, or build
github.com/connerkward/tradewind-lib) in `libs/` first. Tests: `./gw test`. The planner tests read terrain dumps from `src/test/resources/rugged/`.
Test-world commands (op 2): `/canaltowns rugged dump|scan ...`, `/canaltowns rugged minecheck <mine|mine_abandoned> <chunkX> <chunkZ> <file>`.
