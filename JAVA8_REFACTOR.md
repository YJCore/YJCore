# Java 8 Refactor Progress

## Done so far
- removed `record`
- removed `var`
- removed major `switch ->` usages
- replaced many `List.of / Map.of / toList / isBlank / repeat` style usages
- added `Legacy` utility helpers
- started API compatibility abstraction layer

## Phase 5 done
- build target moved to Java 8 bytecode
- `PlayerCompat.setMainHand(...)` added
- `TextCompat.registerSidebarObjective(...)` added for old/new scoreboard API handling
- `MaterialCompat.isAirLike(...)` now used in reviewed modules
- reviewed modules:
  - Death
  - EnderChest
  - Scoreboard
  - Portal

## Still needed
- deeper API audit across all modules
- actual build/test on legacy servers
- more legacy material/data handling where visuals matter


Phase 6
-------
- Added safer inventory title handling through TextCompat.createInventory(...)
- Moved Bank/Home/Death admin GUIs from title-parsing toward InventoryHolder-driven routing
- Routed more GUI creation through the compatibility text layer
