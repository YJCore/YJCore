# YJCore Complete Implementation Guide

## 1) Purpose of this file
This file is the strict source of truth for the YJCore project. Follow it exactly. Do not simplify, reinterpret, partially implement, or skip sections. If the current codebase behaves differently from this guide, update the codebase to match this guide unless a real blocker prevents it.

The goal is to keep YJCore as one integrated Minecraft plugin with tightly connected modules, consistent GUI patterns, consistent configs, and a clean structure that remains easy to extend later.

This guide is intentionally detailed because previous implementations were incomplete, shallow, or drifted away from the agreed design.

---

## 2) Global project identity
- Project name: `YJCore`
- Primary Java packages:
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
  - `yj.portal`
- Admin permission:
  - `yj.core.admin`

### Important permission rule
Administrative commands and administrative GUIs may be usable by:
- `yj.core.admin`
- or `op`

### Important exception
This admin bypass rule does **not** apply to the **Portal first-open gameplay logic**. For opening Nether/End for the first time, even OP must respect the configured Portal access rules.

---

## 3) General rules for all code changes
1. Do not create a second project.
2. Modify the current YJCore project directly.
3. Do not overwrite user configs if they already exist.
4. Only create missing configs/files.
5. If defaults are missing inside an existing config, merge missing keys without destroying custom values.
6. Keep the code modular and readable.
7. Prefer helpers/services over scattered duplicated logic.
8. Any behavior/UI/message change must live in the plugin itself, not be a one-off manual post-install tweak.
9. The final artifact must behave correctly after build, restart, and fresh server setup.
10. Default language must be English.

---

## 4) Language and message rules
### Default language
- The default language for players with no explicit language choice must be English.
- `/en` sets English for that player.
- `/ar` sets Arabic for that player.

### Language files
All chat/system/admin/player-visible messages must come from:
- `Lang/en.yml`
- `Lang/ar.yml`

Do not add new hardcoded messages unless absolutely unavoidable for a technical reason.

### Message color rules
When the system performs actions, use consistent meaning:
- Green message: successful enable/select/save/assign/accept
- Red message: disable/deselect/remove/deny/reset/failure where appropriate
- Reset messages must explicitly name what got reset

Examples:
- `Enabled successfully: Nether opening for rank Netherite`
- `Disabled successfully: End opening for rank Netherite`
- `Reset level 1 ranks`
- `Reset achievement rewards for Ice Bucket Challenge`

This rule applies to every module wherever practical.

---

## 5) Global GUI rules
All administrative GUIs must follow one consistent interaction system.

### Mandatory GUI interaction rules
- Right click = enable / select / enter / assign
- Left click = disable / deselect / reset / remove
- Selected or enabled entries must show **Glow**
- Unselected or disabled entries must show **no Glow**
- Every admin GUI must contain a **Back** button to the correct previous GUI
- Do not use hidden cycling behavior if a selector GUI would be clearer

### Selector GUIs
If a field has many possible values, do **not** rely only on:
- next / previous cycling
- chat input

Use a selector GUI instead whenever possible.

Examples:
- Rank selector GUI
- Family selector GUI
- Subtype selector GUI
- Target selector GUI
- Reward type selector GUI

### Result feedback
Every successful click action must send a clear message using the global message color rules.

---

## 6) Config system requirements
Every module that needs configuration must have a config file and must bootstrap correctly.

### Required module configs
The following modules must have working `config.yml` support:
- Rank
- Achievements
- EnderChest
- TPA
- Death
- Home
- Scoreboard
- Clan
- Bank
- Portal

### File creation rule
If a config or bundled file is missing:
- create it

If it already exists:
- do not overwrite it
- do not delete it
- do not recreate it unnecessarily

If keys are missing:
- merge missing defaults only

### Strong requirement
Do not regress into a state where the plugin recreates starter files on every restart.

---

## 7) Rank module — full required behavior
Rank is the backbone of the plugin. It controls name color, chat color, tag color, tab color, hierarchy, inheritance, and several permission-style behaviors.

### Rank file location
- `plugins/YJCore/Rank/Ranks/*.yml`

### Player-specific rank/extra files
- `plugins/YJCore/Rank/Players/<playername>.yml`
- File names must use player names, not UUID names

### Rank defaults rule
The old starter ranks must not be recreated anymore:
- `Default.yml`
- `VIP.yml`

If `Rank/Ranks/` is completely empty on first boot only, create these starter ranks instead:
- Copper
- Iron
- Gold
- Diamond
- Emerald
- Netherite

If the folder is **not** empty:
- do not create any starter ranks
- do not overwrite the user's existing rank files

### Rank config
Create and use:
- `plugins/YJCore/Rank/config.yml`

This file must contain general rank and chat settings, including at minimum:
- `chat.enabled`
- `chat.format`
- `chat.clan-format`
- `chat.empty-clan`
- `chat.default-message-color`
- `chat.strip-disallowed-codes`

### Rank chat system
The chat format must be globally defined from `Rank/config.yml`, not duplicated inside every rank.

Example style:
- `{clan}{prefix}{player}&8 » {message}`

### Rank file fields
Every rank file should support fields like:
- `weight`
- `default`
- `name`
- `name-color`
- `chat-color`
- `tag-color`
- `tab-color`
- `prefix`
- `suffix`
- `chat.allow-colors`
- `chat.allow-formatting`
- `permissions`

### Latest required starter rank values
Use these starter values if you must generate starter ranks from an empty folder:

#### Copper
- weight: 0
- default: true
- name: `&6Copper`
- name-color: `&6`
- chat-color: `&f`
- tag-color: `&6`
- tab-color: `&6`
- prefix: `''`
- suffix: `''`
- chat.allow-colors: false
- chat.allow-formatting: false
- permissions: []

#### Iron
- weight: 10
- default: false
- name: `&7Iron`
- name-color: `&7`
- chat-color: `&f`
- tag-color: `&7`
- tab-color: `&7`
- prefix: `''`
- suffix: `''`
- chat.allow-colors: false
- chat.allow-formatting: false
- permissions: []

#### Gold
- weight: 20
- default: false
- name: `&eGold`
- name-color: `&e`
- chat-color: `&f`
- tag-color: `&e`
- tab-color: `&e`
- prefix: `''`
- suffix: `''`
- chat.allow-colors: false
- chat.allow-formatting: false
- permissions: []

#### Diamond
- weight: 30
- default: false
- name: `&bDiamond`
- name-color: `&b`
- chat-color: `&f`
- tag-color: `&b`
- tab-color: `&b`
- prefix: `''`
- suffix: `''`
- chat.allow-colors: true
- chat.allow-formatting: true
- permissions: []

#### Emerald
- weight: 40
- default: false
- name: `&aEmerald`
- name-color: `&a`
- chat-color: `&f`
- tag-color: `&a`
- tab-color: `&a`
- prefix: `''`
- suffix: `''`
- chat.allow-colors: true
- chat.allow-formatting: true
- permissions: []

#### Netherite
- weight: 50
- default: false
- name: `&5Netherite`
- name-color: `&5`
- chat-color: `&f`
- tag-color: `&5`
- tab-color: `&5`
- prefix: `''`
- suffix: `''`
- chat.allow-colors: true
- chat.allow-formatting: true
- permissions: []

### Very important rank visual rules
The rank visual settings must apply consistently to:
1. Chat name color
2. Clan chat name color
3. Tab list player name color
4. Name tag / name above head / visible in-world player display name where applicable
5. Tag color

The user reported that tab and overhead display are still showing normal/default colors. Fix this.

If the plugin currently only colors chat but not tab or nametag, extend the rank display support so that:
- `name-color`
- `tag-color`
- `tab-color`
actually affect in-game presentation as expected

This is required behavior, not optional.

### Rank restart behavior
`/yjcore rank restart` must:
- reload rank config
- reload rank files
- reload any display/chat settings
- not recreate starter files if ranks already exist

---

## 8) Achievements module — complete required behavior
This is one of the biggest modules and must not be implemented in a shallow way.

### Core structure
- Types = category/grouping only
- Achievement = a grouped objective
- Tasks = required tasks inside the achievement
- All tasks inside an achievement are required unless explicitly designed otherwise
- Rewards can exist both on tasks and achievements

### Achievement status visuals
Every type, achievement, and task must support distinct item appearances for states such as:
- available
- completed
- claimable
- locked

This is mandatory. The user explicitly said shape/item changes must exist and be editable.

### Families
Do not limit the system to 5 families if the design called for more.
At minimum, the family system must support a broad and extensible set, including at least:
- Combat
- Damage
- Movement
- Survival
- Block
- Collection
- Farming
- Crafting
- Usage
- Streak
- Rank
- Adventure

If you combine some internally, the UI still needs to expose the design in a way that feels complete and not artificially limited.

### Combat must not be too shallow
Combat must not stop at only:
- monsters
- players

It must also account for cases like:
- animals
- specific mob categories
- specific named entities if supported
- rank-related PvP targets where relevant

### Target selection
Target selection is currently broken according to the user. Fix it.
Target selection must use selector GUIs where appropriate.
Examples:
- monster list
- animal list
- player
- rank list
- block list
- item list

### Family selection
Do not use only right/left cycling.
Pressing family should open a **family selector GUI**.

### Subtype selection
Do not use only next/previous.
Pressing subtype should open a **subtype selector GUI** appropriate to the current family.

### Rank access selection
Do not rely only on chat input.
Pressing rank access should open a dedicated GUI that supports:
- all
- exact
- higher
- lower
- range
- multi

And if specific ranks are required, selection should happen through rank GUIs, not raw typing whenever possible.

### Editable shape and type
The user explicitly said they currently cannot change:
- the achievement shape/item
- the task shape/item
- the type

Fix this. Shape and type customization must be real and not fake.

### Rewards system — mandatory redesign
Rewards must support multiple reward entries, not just a single reward.
Each task and each achievement must support a reward list.

Supported reward types must include at least:
- rank
- permission
- money
- command
- item

### Reward editor behavior
- Right click on a reward entry = choose reward type in a selector GUI
- Left click on a reward entry = open value/content GUI for the already selected type

Examples:
- Reward type = Rank
  - left click opens rank selector GUI
- Reward type = Money
  - left click opens money editor GUI or structured amount editor
- Reward type = Permission
  - left click may use chat input only if GUI selection is not practical
- Reward type = Command
  - left click may use structured text entry if needed

Do not collapse everything into chat input.

### Messages for selectors/editors
Use clear green/red success feedback per the global rules.

---

## 9) EnderChest module — complete required behavior
### Opening rule
Players open their personal EnderChest extension through the actual EnderChest block.

### Storage model
- 3 pages
- 27 storage slots per page
- plus a control row

### Page availability
- Level 1 = page 1 only
- Level 2 = pages 1 and 2
- Level 3 = pages 1, 2, and 3

### `/ec` admin behavior
- Right click on a level = manage ranks assigned to that level
- Left click on a level = reset all ranks from that level

### Page restriction messaging
Do not tell the player only:
- you need level 2
- you need level 3

Instead tell them the actual required rank or ranks.
The user explicitly asked that the message mention rank names instead of vague level-only wording.

### GUI rules
- Selected assigned ranks glow
- back buttons exist
- right click selects
- left click deselects/reset

---

## 10) Death / Corpses module — updated required behavior
The current click-to-recover behavior is no longer the preferred final design.

### New required recovery behavior
Instead of requiring manual click on the corpse head, do this:
- when the corpse exists and the player comes within **10 blocks** of their own corpse
- automatically restore:
  - all stored items
  - XP
  - level
- then remove:
  - corpse head/entity
  - hologram
  - tracking compass

### Why
The user said the corpse head can be unreliable and they prefer auto recovery when close enough.

### Compass is mandatory
The compass/tracking issue is not solved until:
- player always gets the tracking compass when a corpse is created
- `/death back` also preserves or re-gives the tracking compass if needed
- the compass continues working until recovery/removal

### Death prompt
On successful corpse creation, the player should still receive a clickable prompt like:
- Accept
- Deny
for going to the corpse location

### Corpse protection
The corpse must be protected from:
- breaking
- explosions
- fire
- lava burn if relevant
- water disruption
- piston/movement griefing
- other obvious destruction vectors

The user explicitly complained that the corpse head disappears or is too fragile. Fix this robustly.

---

## 11) Clan module — required behavior
### Friendly-fire hazard protection
Protection must be strong enough that if a hazard comes from the same clan, or from a clan with an active truce where that protection should apply, then members do not suffer lingering burn damage.

Handle at least:
- fire
- lava
- burn tick
- fire tick
- combustion
- lingering hazard cases where the player leaves the fire but continues burning

Desired effect:
- as if the player has effective burn prevention against same-clan or truce hazards

### Clan chat
Clan chat must display the player name in the color of their current rank.
This must use the same rank color logic as the rank module.

---

## 12) Bank module — number formatting
Money display must be human-friendly:
- 1 to 999 = unchanged plain number
- 1000+ = compact notation
Examples:
- 1K
- 15K
- 1.2M
- 3B

Apply this consistently to:
- bank balance display
- scoreboard money
- money-related messages where appropriate

Use one shared formatter utility, not scattered duplicated formatting code.

---

## 13) Portal module — strict first-open access
### Core rule
Portal access controls who may open Nether or End **for the first time**.
This is not an entry permission after the world has already been opened/generated.

### Strict no-OP bypass for first unlock
Even OP must not be able to bypass the first-unlock rule.
Only explicit Portal access rules count:
- rank access
- player access

### Admin GUI rule
`/portal` itself may still be administered by:
- `yj.core.admin`
- or `op`

But gameplay first-unlock must not ignore the Portal access settings.

### Nether
- first real portal activation that causes Nether opening/generation requires access
- after the world is unlocked/generated once, subsequent portal creation is allowed for everyone

### End
- placing the final eye to open End for the first time requires access
- after End is unlocked/generated once, later usage is allowed for everyone

### Current bug to fix
The user observed that the portal still opened naturally despite being configured as blocked. Fix this completely.

---

## 14) Home module
Keep existing intended behavior:
- `/home set <name>`
- `/home <name>`
- `/home del <name>`
- `/home edit <name>`
- `/home` for admin GUI

If a player falls above the new limit after rank downgrade:
- using old homes stays allowed
- deleting stays allowed
- creating new homes is blocked when above limit
- editing depends on config setting

---

## 15) TPA module
Keep simple:
- `/tpa <player>`
- clickable accept/deny
- timeout 60 seconds
- cooldown 60 seconds

---

## 16) Scoreboard module
Keep core structure:
- server title at top
- Name
- Clan
- Money
- K/D
- Death
- Kill

K/D, Death, Kill are PvP-based where previously agreed.
Use compact bank formatting for money.

---

## 17) Full reset requirements for the test server
A safe reset process must exist for the test server so the server can be cleaned without losing rank work.

### Reset must remove
- generated worlds
- generated Nether/End worlds
- plugin runtime data for modules like:
  - achievements progress
  - bank balances if reset is intended for test
  - clan data
  - corpse data
  - home data
  - portal unlock state
  - pending requests
  - scoreboard runtime stats
  - other generated module state

### Reset must preserve
- `Rank/Ranks/`
- `Rank/config.yml`
- ideally `Rank/Players/` if desired
- any core rank files the user explicitly wants to keep

A reset script may be used, but it must be safe and not delete the rank files.

---

## 18) Build, config, and startup expectations
By the end of implementation:
- the project should remain buildable
- the plugin should remain loadable on the modern test server baseline
- configs should bootstrap without overwriting user values
- starter ranks should only be created when appropriate
- default language should be English

---

## 19) Acceptance criteria
The work is not done until all of the following are true.

### Rank
- `Rank/config.yml` exists and is used
- no Default/VIP regeneration
- Copper/Iron/Gold/Diamond/Emerald/Netherite starters only when ranks folder is empty
- chat, tab, tag, and visible player naming/color behavior reflect rank configuration

### Achievements
- family selector GUI works
- subtype selector GUI works
- target selector GUI works
- rank access selector GUI works
- state item customization exists and is real
- reward list supports multiple rewards
- reward type/value editing follows right click / left click rules
- families are not artificially limited to an incomplete set

### EnderChest
- right click level = manage ranks
- left click level = reset ranks
- required rank message mentions actual rank names

### Death
- compass is always given when corpse is created
- `/death back` preserves tracking
- auto-recover happens within 10 blocks
- corpse is protected from destruction vectors

### Clan
- fire/lava/friendly hazard protection works cleanly
- clan chat player name uses rank color

### Bank
- compact formatting works

### Portal
- no OP bypass for first unlock
- blocked first-open remains blocked until explicit permission exists

### Reset
- worlds are cleaned
- module runtime data is cleaned
- ranks remain intact

---

## 20) Forbidden shortcuts
Do not do the following:
- do not replace complex selectors with chat input unless there is no practical alternative
- do not claim a feature is finished if it is still partial
- do not keep portal first-open bypass for OP
- do not keep only 5 achievement families if the design calls for more
- do not use vague EnderChest level-only messages when rank names are required
- do not leave corpse protection incomplete
- do not ignore tab/name-tag visual color requirements
- do not recreate starter files on every restart

---

## 21) What Codex should output at the end
Return only:
1. modified files
2. what was fixed
3. remaining real blockers if any
4. whether the project is:
   - source-clean
   - build-ready
   - run-ready

No extra theory. No unrelated proposals.
