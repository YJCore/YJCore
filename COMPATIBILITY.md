# YJCore Compatibility Status

This project is being refactored toward a wider compatibility range.

## Current direction
- Modern Paper/Spigot source base
- Java 8 bytecode target (`options.release = 8`)
- Runtime/API compatibility helpers in `yj.core.compat`

## Implemented compatibility helpers
- `TextCompat`
  - clickable chat
  - action bar fallback
  - inventory title fallback
  - scoreboard objective registration fallback
- `PlayerCompat`
  - main hand read/write fallback
- `HeadCompat`
  - player head material/owner fallback
- `MaterialCompat`
  - legacy/modern material name fallback
  - air-like checks

## Important truth
This is **not yet** a guaranteed single-jar 1.8.9 -> 1.21.11 solution.
A real all-version result still needs:
- more API-level review
- build validation on real server matrices
- legacy-specific behavior checks

## Phase 5 highlights
- removed remaining `.isAir()` modern usage from reviewed modules
- moved scoreboard objective creation to compatibility helper
- added `PlayerCompat.setMainHand(...)`
- switched build target toward Java 8 bytecode
- reduced direct material constant usage in Portal / EnderChest / Death


Phase 6
-------
- Added safer inventory title handling through TextCompat.createInventory(...)
- Moved Bank/Home/Death admin GUIs from title-parsing toward InventoryHolder-driven routing
- Routed more GUI creation through the compatibility text layer


## Phase 7 note
The build is now configured to use a **JDK 21 toolchain** while still emitting **Java 8 bytecode** for the plugin source. This improves compatibility with modern 1.21 API artifacts during compilation, but it is **not** by itself a guarantee of full 1.8.9 runtime support.
