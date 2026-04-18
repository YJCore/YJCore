# YJCore

YJCore is a unified Paper plugin project that groups ranks, achievements, ender chest pages, TPA, corpses, homes, scoreboard, clan and bank systems under one core.

## Current target
- Primary runtime target: modern Paper `1.21.11` (Bukkit-style plugin structure, not `paper-plugin.yml`)
- Namespace layout:
  - `yj.core`
  - `yj.rank`
  - `yj.achievements`
  - `yj.enderchest`
  - `yj.tpa`
  - `yj.death`
  - `yj.home`
  - `yj.scoreboard`
  - `yj.clan`
  - `yj.bank`

## Admin permission
Use this permission for full administrative control across all YJCore module admin commands:

```text
yj.core.admin
```

It is also declared as `default: op` in `plugin.yml`.

## Build
This project is a Gradle plugin project with a modern Paper baseline and a Spigot build profile.

Requirements:
- Java 17+ for compiling this source baseline
- Gradle 8+
- Internet access on the build machine to download the Paper API dependency

Build command:

```bash
gradle build
```

The resulting jar will be created in:

```text
build/libs/
```

## Commands
### Core restart commands
```text
/yjcore rank restart
/yjcore achievements restart
/yjcore enderchest restart
/yjcore tpa restart
/yjcore death restart
/yjcore home restart
/yjcore scoreboard restart
/yjcore clan restart
/yjcore bank restart
```

### Language
```text
/ar
/en
```

### Rank
```text
/rank
/rank help
/rank list
/rank info <rank>
/rank set <player> <rank>
/rank reset <player>
/rank remove <player>
/rank perms add <player> <permission>
/rank perms remove <player> <permission>
/rank perms list <player>
/rank playerinfo <player>
```

### Achievements
```text
/ach
/ach type
```

### EnderChest
```text
/ec
```

### TPA
```text
/tpa <player>
```

### Death
```text
/death
```

### Home
```text
/home
/home set <name>
/home <name>
/home del <name>
/home edit <name>
```

### Scoreboard
```text
/sb on
/sb off
/sb on <player>
/sb off <player>
```

### Clan
```text
/clan create <name> <tag>
/clan invite <player>
/clan join <clan-name-or-tag>
/clan accept <player>
/clan deny <player>
/clan requests
/clan leave
/clan kick <player>
/clan disband
/clan info
/clan chat on
/clan chat off
/clan chat <message>
/clan truce <clan> <duration> <amount>
/clan truce accept
/clan truce deny
/clan truce cancel
```

### Bank
```text
/bank
/bank balance
/bank send <player> <amount>
/bank give <player> <amount>
/bank set <player> <amount>
/bank remove <player> <amount>
/bank reset <player>
/bal
/balance
/money
```

## Notes
- All chat-facing messages are centralized in `src/main/resources/Lang/ar.yml` and `src/main/resources/Lang/en.yml`.
- Scoreboard layout remains in `Scoreboard/config.yml` and is intentionally not language-switched.
- This repository is a modern Paper-first baseline. Supporting one jar cleanly across `1.8.9 -> 1.21.11` still requires a dedicated compatibility layer around NMS/version-sensitive behavior.


## Compatibility notes
- `plugin.yml` no longer pins `api-version` so the jar is not hard-refused solely because of a modern `api-version` declaration on lower servers. This helps with broader legacy loading attempts, but it does **not** magically solve API/runtime differences by itself.
- YJCore is still a **modern Paper-first** source baseline. Clean one-jar support across `1.8.9 -> 1.21.11` still requires a dedicated compatibility layer and systematic removal/replacement of version-sensitive APIs.
- Scheduled module tasks are now cancelled on module disable/restart for the modules that register repeating tasks.


### Build variants
Default (modern Paper):
```bash
gradle build
```

Modern Spigot-targeted compile:
```bash
gradle build -PuseSpigotApi=true
```

Or with the helper script:
```bash
./build.sh        # Paper
./build.sh spigot # Spigot
```


## Build note
Use **JDK 21** (or Gradle toolchain 21) to compile against modern Paper/Spigot APIs while still targeting Java 8 bytecode for the plugin source.


## Portal opening model
- Nether and End permissions control **opening** the portal, not entering it.
- The **first successful opening** must be done by a permitted rank/player or admin.
- After the Nether or End has been generated/unlocked once, later portal openings are allowed for everyone.

## Preflight sanity check
Before Gradle build, run:
```bash
python3 scripts/source_sanity.py
```
`build.sh` runs this automatically before `gradle build`.


## Preflight checks

Before building, YJCore now runs a preflight validation layer:

```bash
python3 scripts/preflight.py
```

This checks:
- source compatibility markers
- lang key consistency between `ar.yml` and `en.yml`
- lang keys referenced in Java source
- plugin.yml main class and command registrations

`build.sh` runs this automatically before Gradle.


## Build/Run readiness workflow

- Run `python3 scripts/preflight.py` before building.
- Use `./build.sh` for the default modern baseline.
- Use `/yjcore validate`, `/yjcore health`, or `/yjcore smoke` at runtime to refresh `runtime-readiness.txt`.
- Review `BUILD_READINESS.md`, `FINAL_VALIDATION.md`, and `runtime-readiness.txt` during validation.
