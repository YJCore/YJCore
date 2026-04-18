# YJCore review notes

## High-impact fixes applied
- Module repeating tasks are now cancelled on module disable/restart in Bank, Scoreboard, Death and Clan.
- `plugin.yml` no longer hard-pins `api-version`, which avoids hard refusal solely due to a modern `api-version` declaration on lower servers.
- Build script and Gradle config now support a modern Paper default build and a modern Spigot build profile via `-PuseSpigotApi=true`.
- Admin umbrella permission remains `yj.core.admin`.

## Important reality
A single jar cleanly supporting `1.8.9 -> 1.21.11` on both Paper and Spigot still needs a dedicated compatibility layer and systematic removal of version-sensitive APIs and mechanics. The current project is much better prepared, but this point is not honestly solved yet.
