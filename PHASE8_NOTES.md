# Phase 8 Notes

This phase focused on deeper compatibility and readiness cleanup.

## Changes
- Added `yj.core.compat.EntityCompat` with a fallback path for resolving entities by UUID on servers where `Bukkit#getEntity(UUID)` is unavailable.
- Switched `DeathModule` hologram lookup to `EntityCompat`.
- Reduced direct `Material.*` usage in `Bank`, `Home`, and several `Achievements` GUI paths by using `MaterialCompat` helpers.
- Continued reducing reliance on hardcoded modern material names in GUI-heavy modules.

## Why it matters
- Older Bukkit/Spigot lines can fail on direct API assumptions even when Java syntax is compatible.
- Entity lookup and material names are frequent break points across large version spans.
