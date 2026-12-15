# Metro

[English](README.md) | [中文](README_zh.md)

A simple, vanilla-friendly minecart metro plugin for Bukkit, Spigot, and Paper servers (Minecraft **1.11.2 through 26.x**).

Metro v2.0 is designed around low learning cost and vanilla rail gameplay: place a sign above a rail to create a station, right-click to pick a destination and spawn a minecart, and ride. It is **not** a heavy train simulator (no timetables, dispatching, pathfinding, or multi-car trains).

## Table of Contents

1. [Overview and Highlights](#1-overview-and-highlights)
2. [Quick Start and Bidirectional / Multi-Platform Stations](#2-quick-start-and-bidirectional--multi-platform-stations)
3. [Router Guide (`[Metro:router]`)](#3-router-guide-metrorouter)
4. [Command Reference and Tab Completion](#4-command-reference-and-tab-completion)
5. [Permission Reference](#5-permission-reference)
6. [Storage Backends and Bubbler Integration](#6-storage-backends-and-bubbler-integration)
7. [Legacy Migration Guide (v1.1.x - v1.4.4)](#7-legacy-migration-guide-v11x---v144)
8. [Configuration and Localization (i18n)](#8-configuration-and-localization-i18n)
9. [Third-Party Integrations](#9-third-party-integrations)
10. [Optional Fares, Screen Doors (`[Metro:gate]`), and Signals (`[Metro:signal]`)](#10-optional-fares-screen-doors-metrogate-and-signals-metrosignal)
11. [Building from Source](#11-building-from-source)

---

## 1. Overview and Highlights

- **Wide version support (MC 1.11.2 - 26.x)**: Ships as a single **Java 8+ bytecode** JAR (`options.release = 8`), with pre-flattening block metadata (`v1_12`), Minecraft 1.20+ sign APIs (`v1_20`: `SignSide`, waxing, hanging signs, `PlayerSignOpenEvent`), Spigot 1.21.6+ native Dialogs (`v1_21_6_spigot`), and Paper 1.21.7+ native Dialogs (pure reflection / cached `MethodHandle`s) isolated behind runtime capability probes. Uses version-adapted sound keys and scoreboard tags (no `Sound` enum coupling, no `PersistentDataContainer`).
- **Tiny, zero-shaded JAR**: Nothing is shaded into the plugin JAR. Uses the server-bundled SQLite JDBC driver or the built-in pure-Java Bitcask WAL.
- **Bidirectional and multi-platform stations**: Supports classic single-track stations, dual-track upbound (`+`) / downbound (`-`) platforms, automatic platform attachment by station name, automatic arrival-only terminus platforms, and dual-track bidirectional loop lines.
- **Line-scoped smart routers**: Up to 2 rules per `[Metro:router]` sign, open-ended trailing ranges (`9-`), just-in-time switching (1-2 blocks ahead), and automatic index shifting when stations are inserted or removed.
- **Reliable cart physics and protection**: 3D swept-block traversal (no station or router skipping at high speed), read-only acceleration lookahead, idle cart timeout, stall/region watchdog, and block/explosion/piston/fluid protection for Metro signs and rails.
- **Interactive `/metro` management panel**: Players open an interactive line browser and management panel via `/metro` or `/metro admin` (and `/metro help` always prints text help). Automatically selects Paper native Dialogs (1.21.7+), Spigot native Dialogs (1.21.6+), or the universal Chest GUI (1.11.2 - 26.x, including Bedrock/Geyser) with per-control permission gating and 2-step removal confirmation.
- **Franchise ownership, managers, and creator fare revenue**: Anti-hijack line ownership guard, optional line/station/router creation costs and quotas, Residence `metro-admin` delegation plus built-in `/metro trust` / `/metro untrust` collaborators, and optional 100% creator-revenue per-line fares (`/metro fare`, no tax).
- **Per-player localization**: Ships with `en_us` and `zh_cn`, detects each player's Minecraft client locale automatically, and lets server admins add custom language files (localizes prompt, notification, and log messages only; in-world signs and entity/item NBT stay fixed in English).
- **Optional third-party integrations**: Thread-safe PlaceholderAPI (17 placeholders), Residence, WorldGuard 7, GriefPrevention, Towny, Lands, PlotSquared, CoreProtect, and WorldEdit / FastAsyncWorldEdit.
- **Optional gameplay extensions**: Configurable boarding fares (Vault economy with automatic physical item fallback and spawn-failure refunds), platform-side `[Metro:gate]` sliding glass screen doors with crash-safe block recovery, track-side `[Metro:door]` manual open/close release signs, and pure-redstone `[Metro:signal]` lever outputs.

---

## 2. Quick Start and Bidirectional / Multi-Platform Stations

### 2.0 Sign Format Quick Reference (All 5 Sign Types)

All Metro signs must be **wall signs** (or **hanging signs** on MC 1.20+ when `sign.allow-hanging-signs: true`), written on the **front** side. Headers on line 1 are case-insensitive.

| Sign Type | Where to Place | Line 1 | Line 2 | Line 3 | Line 4 |
|---|---|---|---|---|---|
| **Platform / Station** | 1 block directly above a rail | `[Metro]` | `<LineName>` | `[index]<N\|S\|E\|W>[+\|-]` | `<StationName>` |
| **Router** | 2 blocks below switch `RAIL`, shifted 1 block toward incoming cart, facing cart | `[Metro:router]` | `<LineName>` | `<rule 1>` (optional) | `<rule 2>` (optional) |
| **Screen Door Gate** (`psd.enabled: true`) | Doorframe touching glass door, within `gate-search-radius` of `[Metro]` | `[Metro:gate]` | *(optional)* `<LineName>` | *(optional)* `<Station or #index>` | *(optional)* `+\|-\|P<n>` |
| **Manual Door Release** (`psd.enabled: true`) | Track-side or platform-side doorframe touching glass door | `[Metro:door]` | *(leave blank)* | *(leave blank)* | *(leave blank)* |
| **Redstone Signal** (`psd.enabled: true`) | Mounted on a Redstone Lamp or solid wall/ceiling block with Lever/Dust/Torch/Repeater, within `signal-search-radius` of `[Metro]` | `[Metro:signal]` | *(optional)* `<LineName>` | *(optional)* `<Station or #index>` | *(optional)* `+\|-\|P<n>` |

Copy-paste examples:

```text
Classic Station:     Dual-Track Upbound:  Router:              Auto Gate (1 line):  Manual Door:         Auto Signal (1 line):
[Metro]              [Metro]              [Metro:router]       [Metro:gate]         [Metro:door]         [Metro:signal]
Line1                Line1                Line1
0E                   1E+                  1-3,9-SW
West Gate            Central Street       SE
```

> **Tip**: For `[Metro:gate]` and `[Metro:signal]`, writing only line 1 automatically binds to the nearest unambiguous platform within search radius. Only fill lines 2-4 if two platforms are equidistant or you want to target a specific line/station/platform (for classic single-track `BOTH` platforms, leave line 4 blank or write `P1` instead of `+`/`-`).

### 2.1 Creating a Station / Platform (`[Metro]`)

Place a **wall sign** (or a **hanging sign** on MC 1.20+ when `sign.allow-hanging-signs: true`) directly **1 block above a rail block**. On MC 1.20+, always write on the **front** side of the sign; once created, Metro automatically waxes the sign (when `sign.wax-signs: true`) and blocks direct edits to both front and back sides.

```text
[Metro]
<LineName>
[index]<N|S|E|W>[+|-]
<StationName>
```

| Sign Line | Meaning | Rules |
|---|---|---|
| Line 1 | Header | `[Metro]` (case-insensitive). |
| Line 2 | Line name | 1-32 characters; letters (including CJK), digits, `_`, and `-` only. No spaces, `.`, or `*`. Matched case-insensitively. If the line does not exist, it is created automatically with the player recorded as its creator (`metro.own.*`). |
| Line 3 | Platform code | `[<index>]<dir>[<bound>]`: optional 0-based station index, cardinal launch direction (`N`, `S`, `E`, `W`, case-insensitive), and optional bound suffix (none = `BOTH`, `+` = `FORWARD`, `-` = `BACKWARD`). |
| Line 4 | Station name | 1-32 non-control characters after trimming. Spaces are allowed (e.g. `Central Street`). Unique within a line by exact match. |

When a platform sign is created:

- **New station name on the line**:
  - If `<index>` is given, the station is inserted at `<index>` (clamped to `[0, n]` with a warning), shifting later stations and updating all router rules on that line automatically.
  - If `<index>` is omitted (for example `E` or `W-`), the station is appended at the end of the line.
- **Existing station name on the line**:
  - Metro **automatically attaches** the sign as an additional platform (`P2`, `P3`, ...) of that station. Station indices and router rules are left untouched. (If an index was written and differs from the station's current index, Metro warns that the existing index is kept.)
- **Rendered appearance** (fixed English in-world sign format, independent of `messages/<locale>.yml`):

```text
[Metro]
Line1 [1+]
> East Park <
Central Street
```

### 2.2 Classic Single-Track Line (`BOTH`)

On a classic single-track line, omit `+` and `-` on line 3. The direction letter specifies the direction toward **higher-index** stations; when a rider selects a lower-index destination on a `NORMAL` line, Metro launches in the opposite direction automatically.

```text
Sign at #0:          Sign at #1:          Sign at #2:
[Metro]              [Metro]              [Metro]
Line1                Line1                Line1
0E                   1E                   2E
West Gate            Central Street       East Park
```

### 2.3 Dual-Track Bidirectional / Multi-Platform Stations (`+` and `-`)

For realistic dual-track metro lines, place one platform sign on the upbound track (`+`, increasing station index) and another platform sign with the **same station name** on the downbound track (`-`, decreasing station index):

```text
Upbound track (+, Eastbound):
  [0E+ West Gate] ---------> [1E+ Central Street] ---------> [2E+ East Park] (Arrival Only)

Downbound track (-, Westbound):
  [0W- West Gate] <--------- [1W- Central Street] <--------- [2W- East Park]
  (Arrival Only)
```

Example signs for `Central Street` (station `#1`):

```text
Northbound / Upbound platform (P1):    Southbound / Downbound platform (P2):
[Metro]                                [Metro]
Line1                                  Line1
1E+                                    1W-
Central Street                         Central Street
```

(Because `Central Street` already exists after placing `1E+`, you can also omit the index on the second sign and simply write `W-`.)

Key multi-platform behaviors:

- **Per-platform destination selection**: Each platform stores its own selected destination independently. If a station is removed or the line mode changes so that the saved destination is no longer valid, the platform automatically falls back to its first valid candidate.
- **Automatic arrival-only terminus platforms**: Terminus platforms with no valid onward destinations (such as `2E+` or `0W-` on a `NORMAL` line) are computed dynamically and display `[Arrival Only]`. Clicking an arrival-only platform tells the player to use the opposite platform. If you later extend the line with station `#3`, `2E+` becomes an active departure platform automatically.
- **Stop at any platform of the destination station**: A trip targets the destination **station**, not one specific platform sign. Passing under any platform belonging to the destination station brings the cart to a smooth stop.

### 2.4 Dual-Track Bidirectional Loop Lines (`LOOP` + `+`/`-`)

Switch a line to loop mode with `/metro mode <line> loop`.

- **Inner / forward track (`+`)**: Offers stations `i+1..n-1` and then wraps `0..i-1`, always launching in `<dir>`.
- **Outer / backward track (`-`)**: Offers stations `i-1..0` and then wraps `n-1..i+1`, always launching in `<dir>`.
- Every platform on both tracks can reach every other station in the loop with no arrival-only dead ends.

### 2.5 Destination Order and Launch Direction Matrix

For station index `i` on a line with `n` stations (a station never offers itself):

| Line Mode | `BOTH` (no suffix) | `FORWARD` (`+`) | `BACKWARD` (`-`) |
|---|---|---|---|
| `NORMAL` | `i+1..n-1`, then `i-1..0` | `i+1..n-1` | `i-1..0` |
| `ONEWAY` | `i+1..n-1` | `i+1..n-1` | None (arrival-only) |
| `LOOP` | `i+1..n-1`, then `0..i-1` | `i+1..n-1`, then `0..i-1` | `i-1..0`, then `n-1..i+1` |

- **Launch direction**:
  - `FORWARD (+)` and `BACKWARD (-)`: Always launches in `<dir>`.
  - `BOTH` on `LOOP`: Always launches in `<dir>`.
  - `BOTH` on `NORMAL` or `ONEWAY`: Launches in `<dir>` when `destIndex > originIndex`, otherwise `<dir>.opposite()`.

### 2.6 Rider Controls and Cart Lifecycle

- **Cycle destination forward**: Right-click a platform sign while **holding any item** and **not sneaking**.
- **Spawn cart**: Right-click a platform sign with an **empty hand** OR while **sneaking** (including sneaking while holding an item).
- **Board and ride**: Enter the spawned minecart to depart immediately (or set `cart.auto-board: true` in `config.yml` to board automatically on spawn).
- **Announcements**: Passing intermediate stations and arriving at the destination announce once via `actionbar`, `title`, or `none` (configurable via `cart.announce-mode`) along with a bell sound (`block.note_block.bell`).
- **Automatic cleanup**: Exiting a cart ends the trip and removes the cart on the next tick. An unoccupied waiting cart is removed after `cart.idle-timeout-seconds` (default `15`s) so platforms never lock. Orphaned `metro_cart` carts are cleaned up on startup and chunk load; untagged vanilla minecarts are never touched.
- **Destroying signs**: Breaking a Metro sign (or the support block behind a wall sign, or the block above a ceiling hanging sign) requires `metro.destroy` and region protection approval. Breaking a station's last platform removes the station; removing a line's last station deletes the empty line and cascade-clears its routers. Explosions, pistons, and fluids cannot destroy protected Metro signs, their support blocks, or platform/router rails.

---

## 3. Router Guide (`[Metro:router]`)

Routers automatically switch a regular Minecraft `RAIL` junction block just before an approaching Metro cart arrives (within 1-2 blocks), directing it onto the branch leading to its destination station.

### 3.1 Placement Geometry

Place a **wall sign** (or hanging sign with a cardinal facing `N`/`S`/`E`/`W`) **2 blocks below the switch rail, shifted 1 block toward the side the cart approaches from**, facing the incoming cart.

- The switch block `*` **must** be a regular `RAIL` (not `POWERED_RAIL`, because only regular `RAIL` can curve).
- Exact coordinate relationship:
  - `signPos = railPos + (0, -2, 0) + incomingFacing`
  - `railPos = signPos + (0, +2, 0) + signFacing.opposite()`

Side view for a cart moving **East** (left -> right) toward switch rail `*` at `(x, y, z)`:

```text
Cart direction:   -----> (East)

Y   (Track):      =====*=====
Y-1 (Support):    #####B#####
Y-2 (Router):     ####<B#####

'=' = powered or normal rail    '*' = switch RAIL at (x, y, z)
'B' = solid blocks below '*'    '<' = wall sign at (x-1, y-2, z) facing West
```

- Only a router sign facing the side the cart approaches from is triggered. You can attach up to 4 router signs on the 4 cardinal sides of block `(x, y-2, z)` to handle carts arriving from different directions.
- Router signs must have a cardinal facing (`N`, `S`, `E`, `W`); diagonal sign rotations are rejected.

### 3.2 Router Sign Format

v2.0 routers are **line-scoped** and hold up to **2 rules**:

```text
[Metro:router]
<LineName>
<rule row 1>
<rule row 2>
```

- **Line 1**: `[Metro:router]` (case-insensitive).
- **Line 2**: `<LineName>` (must be an existing line). This router only affects carts riding on `<LineName>`, allowing multiple lines to share junction tracks cleanly.
- **Lines 3-4**: Up to 2 rules (leave a line blank for no rule). Rules are evaluated top-to-bottom; the **first matching rule wins**. If neither row matches, the rail is not changed.

### 3.3 Rule Syntax and Open-Ended Ranges

Each non-empty rule row has the format:

```text
[targets]<dir>
```

- **`targets`** (optional comma-separated list of 0-based station indices):
  - **Exact index**: `5` (matches station `#5`, `k >= 0`).
  - **Closed range**: `1-3` (matches `#1`, `#2`, `#3`; requires `0 <= a < b`).
  - **Open-ended trailing range (new in v2.0)**: `9-` (matches every station index `>= 9`). Allowed **only as the last item** in the target list, e.g. `1-3,5,7,9-SW`.
  - **Wildcard / match-all**: Omit `targets` (for example `SE`) to match all stations on the line. Rendered on the sign as `[*]SE` (and `[*]SE` is also accepted as input).
- **`dir`** (case-insensitive, 16 supported codes):

| Category | Codes | Resulting Rail Shape |
|---|---|---|
| Straight | `N`, `S` | `NORTH_SOUTH` |
| Straight | `E`, `W` | `EAST_WEST` |
| Curve | `NE`, `NW`, `SE`, `SW` | `NORTH_EAST`, `NORTH_WEST`, `SOUTH_EAST`, `SOUTH_WEST` |
| Ascending slope | `AN`, `AS`, `AE`, `AW` | `ASCENDING_NORTH`, `ASCENDING_SOUTH`, `ASCENDING_EAST`, `ASCENDING_WEST` |
| Descending slope | `DN`, `DS`, `DE`, `DW` | Opposite ascending shape (e.g. `DE` -> `ASCENDING_WEST`, `DN` -> `ASCENDING_SOUTH`) |

Example:

```text
[Metro:router]
Line1
1-3,5,7,9-SW
SE
```

- `Line1` carts heading to stations `#1`, `#2`, `#3`, `#5`, `#7`, or `#9` and higher switch the junction rail to `SW`.
- All other `Line1` carts switch the junction rail to `SE` (displayed as `[*]SE`).

### 3.4 Automatic Index Shifting and Lookahead Safety

- **Station inserted at index `k`**: Exact targets `>= k` increment by 1; closed ranges `[a, b]` shift to `[a+1, b+1]` if `a >= k`, or expand to `[a, b+1]` if `a < k <= b`; open ranges `a-` shift to `(a+1)-` if `k <= a`.
- **Station deleted at index `k`**: Exact `k` is removed and targets `> k` decrement by 1; closed ranges shrink/shift (collapsing to exact when `a == b`); open ranges `a-` shift to `(a-1)-` if `k < a`. If all targets in a targeted rule vanish, the row becomes **empty** (never match-all).
- Affected router signs are re-rendered automatically.
- **Just-in-time switching & read-only lookahead**: Carts only switch a router rail when 1-2 blocks away (never far ahead), while speed lookahead is strictly read-only and eases down smoothly before curves, slopes, predicted router turns, unpowered `POWERED_RAIL` brake rails, unloaded chunks, and the destination station.

---

## 4. Command Reference and Tab Completion

Running `/metro` as a player opens the interactive management panel (when `gui.enabled: true`), while console or `/metro help` always prints the localized text command overview.

### 4.1 Management Panel GUI (`/metro`, `/metro admin`)

- **`/metro`**:
  - Players who can manage at least one line or hold `metro.admin` open the **Manageable Lines** panel (with a toggle to switch to **All Lines** when `metro.info` is held).
  - Players with `metro.info` only open a read-only **All Lines** browser.
  - Console (or players when `gui.enabled: false`) receives text command help.
- **`/metro admin`**: Player-only shortcut opening the management panel directly (requires managing >= 1 line or `metro.admin`).
- **`/metro help`**: Always prints the text command list for both players and console.
- **Rendering backends (`gui.mode`)**:
  - `auto` (default): Uses Paper native Dialogs on MC `1.21.7+` (pure reflection / cached `MethodHandle`s), Spigot native Dialogs on MC `1.21.6+` (`v1_21_6_spigot`), and falls back seamlessly to the universal Chest GUI on MC `1.11.2 - 1.21.5`, Bedrock/Geyser, or any linkage failure.
  - `chest`: Forces the universal Chest GUI on every server version.
  - `dialog`: Prefers native Dialogs with automatic Chest GUI fallback when unavailable.
- **Screens & controls**:
  - **Line Browser**: Paginated line cards with mode, speed, effective fare, station/platform/router counts, `[Own]` / `[Mgr]` tags, `Manageable` / `All` filter toggle, and (when `metro.config` is held) a **Plugin Settings** button.
  - **Line Detail**: Per-control permission-gated controls for Mode (cycle or `SingleOption`), Speed (`-0.1`/`+0.1` or `NumberRange` slider), Fare (`-1`/`+1`/`Reset Default` or `Text` input), Transfer Creator (with OP-only `Server (Public)` transfer), Refresh Signs, paginated Stations view, Managers view (click-to-remove + online quick-add / `Text` input), and Remove Line -> 2-step `ConfirmRemove` confirmation screen.
  - **Plugin Settings** (strictly gated by `metro.config`): Live 3-tab global config editor (**Fare**, **Cart & General**, **PSD & Creation**) showing live Vault availability and active payment mode; saving takes effect immediately in memory and updates `config.yml` atomically while preserving comments and formatting (no `/metro reload` required).
  - Every click and dialog submission re-validates permissions through `PermissionService` and cryptographically random per-player session nonces (in native Dialogs) or anti-dupe click/drag cancellation (in Chest GUI). Inspect the active backend via `/metro debug compat`.

### 4.2 Commands

| Command | Description | Required Permission |
|---|---|---|
| `/metro` | Open the interactive management panel (or read-only line browser); prints help on console or when `gui.enabled: false`. | Manage >= 1 line, `metro.admin`, or `metro.info` |
| `/metro admin` | Player-only shortcut to open the management panel directly. | Manage >= 1 line or `metro.admin` |
| `/metro help` | Always print the localized command help list. | Any sender |
| `/metro list [own]` | List all lines (or only lines you own/manage with `own`) with `[Own]`/`[Mgr]` markers, mode, speed, and counts. | `metro.info` (or managing >= 1 line for `own`) |
| `/metro info <line> [verbose]` | Show all stations and platforms (`P1`, `P2`, ...) of `<line>` with their active destinations. Add `verbose` to show world coordinates and all routers (`R1`, `R2`, ...) with their rules. | `metro.info` (+ `metro.info.verbose` for `verbose`) |
| `/metro mode <line> [normal\|loop\|oneway]` | View current mode, or change mode and refresh affected platform signs. | View: `metro.info` or line `mode` perm. Change: `metro.mode` / `metro.mode.<line>` / `metro.edit.<line>` / `metro.own.mode` (stakeholder) |
| `/metro speed <line> [value]` | View current speed, or set cruising speed (`0.1` .. `cart.max-speed`). | View: `metro.info` or line `speed` perm. Change: `metro.speed` / `metro.speed.<line>` / `metro.edit.<line>` / `metro.own.speed` (stakeholder) |
| `/metro fare <line> [price\|default]` | View or set a per-line fare override (plain decimal up to 4 decimal places) or reset to `default`. | View: `metro.info` or line `fare` perm. Price: `metro.fare` / `metro.fare.<line>` / `metro.edit.<line>` / stakeholder with `metro.own.fare` or `fare.allow-owner-pricing`. |
| `/metro owner <line> [player\|server]` | View current line creator, transfer `creator` to another online/known-offline player or UUID, or (OP/admin) transfer to `server` (creatorless public line whose revenue always goes to the server) while keeping existing managers and admins unchanged. | View: `metro.info` or `owner` perm. Player transfer: `metro.owner` / `metro.owner.<line>` / `metro.edit.<line>` / current creator with `metro.own.owner`. Transfer to `server` or from `server`: `metro.owner` / `metro.owner.<line>` / `metro.edit.<line>` only. |
| `/metro trust <line> <player>` | Add an online player, known offline player, or UUID as a trusted manager of `<line>`. | `metro.trust` / `metro.trust.<line>` / `metro.edit.<line>` / creator or Residence-delegated admin with `metro.own.trust` |
| `/metro untrust <line> <player>` | Remove a trusted manager from `<line>`. | Same as `/metro trust` |
| `/metro update [line] [verbose]` | Reconcile and refresh signs non-destructively. Omit `<line>` to update all lines; `/metro update verbose` updates all lines with per-sign details (unless a line is literally named `verbose`). | All lines: `metro.update`. Single line: `metro.update` / `metro.update.<line>` / `metro.edit.<line>` / `metro.own.update` |
| `/metro remove line <line> [verbose]` | Remove an entire line, clearing its stations, platforms, and routers. | `metro.remove` / `metro.remove.<line>` / `metro.edit.<line>` / `metro.own.remove` |
| `/metro remove station <line> <station> [platform] [verbose]` | Remove a station (and all its platforms), or remove one specific `<platform>` (`P<n>`). Deleting the last station on a line also deletes the empty line and its routers. | `metro.remove` / `metro.remove.<line>` / `metro.edit.<line>` / `metro.own.remove` |
| `/metro remove platform <line> <station> <platform> [verbose]` | Remove a specific platform (`P<n>`) from `<station>`. Refused if it is the station's last platform (use `remove station` instead). | `metro.remove` / `metro.remove.<line>` / `metro.edit.<line>` / `metro.own.remove` |
| `/metro remove router <line> <router> [verbose]` | Remove a specific router (`R<n>`) from `<line>`. | `metro.remove` / `metro.remove.<line>` / `metro.edit.<line>` / `metro.own.remove` |
| `/metro config [list [category]\|get <key>\|set <key> <value>]` | View or modify runtime-safe global plugin settings (fare mode, Vault/item switches, cart, PSD, creation, etc.) live in-game, syncing straight to `config.yml` without reloading. | `metro.config` |
| `/metro reload` | Reload `config.yml` and `plugins/Metro/messages/*.yml` without overwriting admin files, refresh integrations, and update GUI mode live. | `metro.reload` |
| `/metro debug [on\|off\|compat\|storage]` | Show/toggle live debug logging (`on`/`off`), inspect server compatibility adapters and active GUI backend (`compat`), or inspect storage backend and entity counts (`storage`). | `metro.reload` |

### 4.3 Argument Rules and Tab Completion

- **Plain `verbose` word, no `--` flags, no `force`**: Always write `verbose` as a plain trailing word (for example `/metro update Line1 verbose`). Flag forms such as `--verbose` and `force` are not used.
- **Station selectors (`<station>`)**:
  - Quote multi-word station names using double or single quotes: `/metro remove station Line1 "Central Street"`
  - Or select by 0-based index with `#<index>`: `/metro remove station Line1 #1`
- **Platform and router tags**:
  - Platforms are addressed as `P1`, `P2`, ... (1-based; lowest free number is reused).
  - Routers are addressed as `R1`, `R2`, ... (1-based; lowest free number is reused).
- **Non-destructive sign handling**: Admin commands (`update`, `mode`, `remove`) may load chunks to update or clear affected signs, never recreate missing blocks, and clear/unwax removed signs while leaving the sign block itself intact.
- **Tab completion**: Strictly permission-filtered and prefix-filtered. Replaces only the active token, safely completes quoted multi-word station names without duplicating already-typed words, suggests `#<index>` alongside quoted names, and offers mode names, speed presets, `P<n>`, `R<n>`, and `verbose`.

---

## 5. Permission Reference

| Permission | Default | Description |
|---|---|---|
| `metro.use` | `true` | Select destinations, spawn and ride Metro carts, and use gates. |
| `metro.info` | `true` | Use `/metro list`, `/metro info`, and view line mode/speed. |
| `metro.info.verbose` | `op` | View coordinates and routers via `/metro info <line> verbose`. |
| `metro.create` | `op` | Create `[Metro]`, `[Metro:router]`, `[Metro:gate]`, `[Metro:door]`, and `[Metro:signal]` signs. |
| `metro.create.free` | `op` | Waive optional creation fees and bypass line/station creation quotas (`creation.*`). |
| `metro.destroy` | `op` | Physically break Metro signs (and bypass `integration.worldedit.protect: true`). |
| `metro.line.edit.any` | `op` | Physically edit or destroy signs on any existing Metro line regardless of creator/manager ownership. |
| `metro.edit.<lineName>` | `false` | Unified per-line edit and management node for `<lineName>` (dynamic node, case-insensitive). |
| `metro.remove` | `op` | Remove any line, station, platform, or router via `/metro remove`. |
| `metro.speed` | `op` | Change the speed of any line. |
| `metro.mode` | `op` | Change the mode of any line. |
| `metro.fare` | `op` | Configure per-line fares of any line (bypasses `fare.min-price`/`max-price`). |
| `metro.trust` | `op` | Add or remove trusted managers on any line via `/metro trust` / `/metro untrust`. |
| `metro.owner` | `op` | Transfer the creator of any line (to a player or `server` public line) via `/metro owner` or the GUI panel while keeping existing managers and admins unchanged. |
| `metro.update` | `op` | Update and reconcile any line (or all lines). |
| `metro.speed.<lineName>` | `false` | Change the speed of `<lineName>` only (dynamic node, case-insensitive). |
| `metro.mode.<lineName>` | `false` | Change the mode of `<lineName>` only (dynamic node, case-insensitive). |
| `metro.fare.<lineName>` | `false` | Configure fares on `<lineName>` only (excludes reserved line name `free` to prevent collision with `metro.fare.free`). |
| `metro.trust.<lineName>` | `false` | Manage trusted collaborators on `<lineName>` only (dynamic node, case-insensitive). |
| `metro.update.<lineName>` | `false` | Update and reconcile `<lineName>` only (dynamic node, case-insensitive). |
| `metro.remove.<lineName>` | `false` | Remove `<lineName>` or its stations/platforms/routers (dynamic node, case-insensitive). |
| `metro.own.speed` | `false` | Change the speed of lines you created, manage, or hold Residence `metro-admin` delegation for. |
| `metro.own.mode` | `false` | Change the mode of lines you created, manage, or hold Residence delegation for. |
| `metro.own.fare` | `false` | Configure per-line fares on lines you created, manage, or hold Residence delegation for (also enabled globally by `fare.allow-owner-pricing: true`). |
| `metro.own.trust` | `false` | Add or remove trusted managers on lines you created or hold Residence delegation for. |
| `metro.own.owner` | `true` | Transfer the creator of lines you created to another player (trusted managers cannot transfer ownership). |
| `metro.own.update` | `false` | Update and reconcile lines you created, manage, or hold Residence delegation for. |
| `metro.own.remove` | `false` | Remove lines, stations, platforms, and routers on lines you created, manage, or hold Residence delegation for. |
| `metro.fare.free` | `false` | Ride without paying boarding fares (when enabled). |
| `metro.config` | `op` | View and modify global Metro settings live in-game via `/metro config` and the GUI Settings screen. |
| `metro.reload` | `op` | Use `/metro reload` and `/metro debug`. |
| `metro.admin` | `op` | Parent permission granting every node above. |

### Collision-Safe Line Permission Evaluation and Anti-Hijack Ownership Guard

- **Physical line editing (anti-hijack guard)**: Adding stations, platforms, routers, gates, or signals to an **existing** line (or breaking its signs) requires both `metro.create`/`metro.destroy` AND line-edit authority: `metro.admin`, `metro.line.edit.any`, `metro.edit.<lineName>`, line creator (`creator_uuid`), trusted line manager (`/metro trust`), or Residence `metro-admin` delegation at the line's station-0 anchor.
- **Line-scoped actions (`speed`, `mode`, `update`, `remove`, `fare`, `trust`)**:

```text
metro.admin  OR  metro.<action>  OR  metro.<action>.<lineName>  OR  metro.edit.<lineName>  OR  (stakeholder AND metro.own.<action>)
```

Because line names cannot contain `.`, `*`, or spaces, `metro.<action>.<lineName>` is always a 3-segment node under the action namespace (and `metro.fare.<lineName>` explicitly excludes `free` so `metro.fare.free` can never grant management over a line named `free`). Trusted managers are also excluded from `trust`/`untrust` and `owner` transfers.

---

## 6. Storage Backends and Bubbler Integration

Metro v2.0 persists mutations at **entity/row granularity** (never full-database rewrites) through a single-threaded FIFO `PersistenceExecutor` that drains cleanly on shutdown.

### 6.1 SQLite WAL (Default)

- Config: `storage.backend: sqlite`, file `plugins/Metro/metro.db`.
- Uses the **server-bundled `org.sqlite.JDBC` driver** (zero shaded driver bytes in Metro's JAR).
- Opens with `PRAGMA journal_mode=WAL`, `PRAGMA synchronous=NORMAL` (or `FULL`), `PRAGMA foreign_keys=ON`, and `PRAGMA busy_timeout=5000`, using SQLite 3.18+ compatible SQL.
- Schema tables: `schema_meta`, `metro_lines`, `metro_stations`, `metro_platforms`, `metro_routers`, `metro_open_doors`.
- If the SQLite JDBC driver or native library is absent on a server, Metro logs a warning and **automatically falls back to Bitcask WAL**.

### 6.2 Pure-Java Bitcask WAL

- Config: `storage.backend: bitcask`, file `plugins/Metro/metro.wal`.
- 100% pure Java with zero native or external driver dependencies.
- Append-only transactional log (`MWAL` header; framed records with `magic`, `type` [`PUT`/`DEL`/`TX_BEGIN`/`TX_COMMIT`], `CRC32`, key, and value) with **group-commit** batching and **64 KB buffered I/O**, calling `FileChannel.force(true)` on every committed group and holding an exclusive `metro.wal.lock` file lock.
- Crash-safe recovery replays committed batches and truncates torn or uncommitted tails (saving a forensic `.corrupt-*` copy if bad magic or CRC is encountered).
- Automatically compacts live records into `metro.wal.compact` and swaps atomically once file size reaches `compact-min-bytes` (default `262144` bytes / 256 KB) and obsolete bytes reach `compact-dead-ratio` (default `0.5`).
- Key namespaces: `L:<uuid>`, `S:<uuid>`, `P:<uuid>`, `R:<uuid>`, `D:<worldUuid>:<x>:<y>:<z>`, `M:<name>`.

### 6.3 Record Codecs and Bubbler Fixed-Header TLV Evolution (`src/main/bubbler/metro.bb`)

Every Bitcask record value is prefixed with a 2-byte header: `codecId(1) | schemaVersion(1)`. Because decoding dispatches by `codecId`, a WAL file can safely mix or switch between codecs without migration.

- `storage.bitcask.codec: builtin` (default, `codecId = 1`): Versioned big-endian binary codec using Java `DataOutputStream` / `DataInputStream` (`BuiltinBinaryCodec`).
- `storage.bitcask.codec: bubbler` (`codecId = 2`): Compact binary struct codec (`BubblerRecordCodec`) backed by Java classes generated from `src/main/bubbler/metro.bb` using [xaxys/bubbler](https://github.com/xaxys/bubbler) v3.2.0+.
- **Forward- and backward-compatible TLV framing**: Schema v2+ Bubbler records wrap the fixed base struct in a **12-byte `BbRecordHeader`** (`schemaVersion`, `flags`, `baseSize`, `extCount`, `extBytes`) followed by **`BbExtHeader` (6-byte)** TLV extensions (`tag`, `length`, payload). Unknown extension tags are skipped cleanly by length, while legacy schema v1 Bubbler records continue to decode seamlessly.

To regenerate the Bubbler Java sources after editing `src/main/bubbler/metro.bb` (requires Bubbler v3.2.0+):

```bash
bubbler -t java -memcpy -o src/main/java src/main/bubbler/metro.bb
```

### 6.4 Automatic Cross-Backend Import

To switch between `sqlite` and `bitcask`, simply change `storage.backend` in `config.yml` and restart the server. If the selected backend is empty and the other backend file exists with data, Metro imports all records into the new backend automatically once and logs the import summary.

---

## 7. Legacy Migration Guide (v1.1.x - v1.4.4)

Metro v2.0 includes a built-in, zero-dependency migrator (`LegacyDbMigrator`) for legacy `plugins/Metro/db.bin` files created by Metro **v1.1.x through v1.4.4** (V0 and V1 Java serialization formats).

> **Note**: MapDB `db_v2.bin` files from v1.5.x are **not** supported by automatic migration.

### How Automatic Migration Works

On startup, if `plugins/Metro/db.bin` exists, `migration.enabled: true` (default), and your v2.0 storage is currently empty:

1. **Verified SHA-256 backup**: Metro copies `db.bin` to `db.bin.bak-<timestamp>`, computes and verifies its SHA-256 digest, and reads strictly from the verified backup.
2. **Allowlisted deserialization**: Reads V0 (legacy without explicit `serialVersionUID`) and V1 streams using a strict class allowlist that rejects arbitrary classes and dynamic proxies.
3. **Data normalization**:
   - `isLoop` maps to `LOOP` mode; otherwise `NORMAL`.
   - Missing, non-finite, or `<= 0` speed becomes `0.4`; positive speeds outside `[0.1, cart.max-speed]` are clamped and logged.
   - `IncDire` maps 1:1 to `launchDirection` (`NORTH -> N`, `SOUTH -> S`, `EAST -> E`, `WEST -> W`; never inverted).
   - Each valid station becomes a `MetroStation` plus one `BOTH` platform (`P1`); sign facing is resolved lazily when its chunk loads.
   - Malformed or duplicate entries are skipped individually with console warnings instead of aborting the whole migration.
4. **Atomic commit and rename**: All migrated entities plus the backup SHA-256 metadata are committed in a single atomic batch. Only after commit succeeds is `db.bin` renamed to `db.bin.migrated-<timestamp>`. Non-empty v2.0 databases are never overwritten.

### Legacy v1.4.x World Routers

In Metro v1.4.4, `[Metro:router]` signs were plain world signs and were **not** stored inside `db.bin`. After migrating to v2.0, you have two choices:

1. **Recommended**: Recreate router signs using the v2.0 format (with `<LineName>` on line 2 and up to 2 rules on lines 3-4).
2. **Lazy adoption**: Set `migration.adopt-legacy-routers: true` in `config.yml`. When a Metro cart approaches an unregistered legacy router sign, Metro automatically adopts it into the active cart's line (for v1.4.4 signs with 1-2 rules, or v1.5.x signs that already include a line name), persists it, and re-renders the sign. Legacy v1.4.4 router signs that used all 3 rule lines cannot fit into v2.0's 2-rule format and must be recreated manually.

---

## 8. Configuration and Localization (i18n)

### 8.1 Localization (`messages/<locale>.yml`)

- Bundled locales: `en_us.yml` and `zh_cn.yml`. Copied to `plugins/Metro/messages/` on startup when absent and never overwritten.
- **Per-player client locale**: With `locale.use-client-locale: true` (default), Metro detects each player's Minecraft client language via `Player#getLocale()` and updates automatically on `PlayerLocaleChangeEvent`.
- **Fallback chain**: Exact normalized code (`xx_yy`, e.g. `zh_tw`) -> language code (`xx`, e.g. `zh`) -> `locale.default` -> `en_us`.
- **Scope of localization**: `messages/<locale>.yml` translates player/console prompt, notification, command, and log messages only (console logs use `locale.default`). Persisted in-world sign text (platform, router, gate, and signal signs) and entity/item NBT (minecart custom names, scoreboard tags, and gate item fare summaries) always stay fixed in English so changing locale or editing message files never desynchronizes world data.
- **Adding custom languages**: Copy `en_us.yml` to `plugins/Metro/messages/<locale>.yml` (for example `ja_jp.yml` or `de_de.yml`, UTF-8 encoded), translate the values using `&` color codes and positional `String.format` placeholders (`%1$s`, `%2$d`), and run `/metro reload`.
  - Missing keys automatically fall back to jar defaults at runtime.
  - Set any message to `''` to silence it.
  - Invalid format templates safely fall back to `en_us` with a single console warning.

### 8.2 `config.yml` Overview

Invalid values in `config.yml` automatically fall back to their defaults with a console warning.

| Section / Key | Default | Description |
|---|---|---|
| `debug` | `false` | Verbose debug logging (also toggleable live via `/metro debug on\|off`). |
| `locale.default` | `en_us` | Default locale for console logs and player fallback (in-world signs and NBT stay fixed in English). |
| `locale.use-client-locale` | `true` | Send messages in each player's Minecraft client locale. |
| `gui.enabled` | `true` | Enable the interactive `/metro` and `/metro admin` panel for players. |
| `gui.mode` | `auto` | Panel rendering mode: `auto` (Paper Dialog 1.21.7+ / Spigot Dialog 1.21.6+ / Chest GUI), `chest`, or `dialog`. |
| `storage.backend` | `sqlite` | `sqlite` (WAL via server-bundled driver) or `bitcask` (pure-Java WAL). |
| `storage.sqlite.file` | `metro.db` | SQLite database file name inside `plugins/Metro/`. |
| `storage.sqlite.synchronous` | `NORMAL` | SQLite `PRAGMA synchronous`: `NORMAL` (fast, WAL-safe) or `FULL`. |
| `storage.sqlite.busy-timeout-ms` | `5000` | SQLite lock wait timeout in ms (`0..60000`). |
| `storage.bitcask.file` | `metro.wal` | Bitcask WAL file name inside `plugins/Metro/`. |
| `storage.bitcask.codec` | `builtin` | Record codec: `builtin` or `bubbler`. |
| `storage.bitcask.compact-min-bytes` | `262144` | Minimum WAL file size (bytes) before compaction may run. |
| `storage.bitcask.compact-dead-ratio` | `0.5` | Obsolete record ratio (`0.05..0.95`) that triggers compaction. |
| `cart.default-speed` | `0.4` | Default speed for newly created lines (`0.1 .. max-speed`). |
| `cart.max-speed` | `2.0` | Maximum allowed line speed (`0.1 .. 10.0`). |
| `cart.ascending-max-speed` | `0.6` | Speed cap while climbing ascending rails (`0.1 .. 10.0`). |
| `cart.descending-max-speed` | `1.2` | Speed cap while descending rails (`0.1 .. 10.0`). |
| `cart.adjust-length` | `12` | Lookahead blocks used to ease speed before curves/slopes (`0..64`). |
| `cart.buffer-length` | `3` | Buffer blocks before stopping at destination (`0..32`). |
| `cart.idle-timeout-seconds` | `15` | Seconds before an empty waiting cart is removed (`1..3600`). |
| `cart.stall-timeout-ticks` | `40` | Ticks a stalled cart waits before the watchdog ends the trip (`10..1200`). |
| `cart.auto-board` | `false` | Automatically seat the player into the cart on spawn. |
| `cart.announce-mode` | `actionbar` | Station pass/arrival notification style: `actionbar`, `title`, or `none`. |
| `sign.allow-hanging-signs` | `true` | Allow hanging signs on MC 1.20+ in addition to wall signs. |
| `sign.wax-signs` | `true` | Wax Metro signs on MC 1.20+ to block accidental player edits. |
| `disabled-worlds` | `[]` | List of world names where Metro signs and riding are disabled. |
| `migration.enabled` | `true` | Run automatic V0/V1 `db.bin` migration once when storage is empty. |
| `migration.adopt-legacy-routers` | `false` | Lazily adopt legacy plain-world router signs when a cart approaches. |
| `integration.*` | (see Section 9) | Per-plugin enable flags and behavior options for third-party hooks. |
| `fare.enabled` | `false` | Enable optional boarding fares (see Section 10.1). |
| `fare.mode` | `fixed` | Pricing mode: `fixed` (per ride) or `per-station` (price * stops). |
| `fare.default-price` | `0.0` | Default fare amount (`0.0` = free). |
| `fare.line-prices` | `{}` | Optional per-line price overrides (e.g. `Line1: 5.0`, `Shuttle: 0.0`). |
| `fare.use-vault` | `true` | Enable Vault economy charging (preferred over physical items when both are `true`). |
| `fare.use-item` | `false` | Enable physical item charging (used when `fare.use-vault: false`, or as fallback when Vault is unavailable). When `false` and Vault is absent/disabled, no physical item fallback occurs. |
| `fare.revenue-mode` | `server` | Vault fare revenue destination: `server` (default) or `creator` (100% full-revenue payout to private-line creator, no tax). |
| `fare.allow-owner-pricing` | `false` | Allow line creators and trusted managers to set per-line fares via `/metro fare` or the panel without `metro.fare`. |
| `fare.min-price` | `0.0` | Minimum allowed per-line fare for non-admin pricing. |
| `fare.max-price` | `0.0` | Maximum allowed per-line fare for non-admin pricing (`0.0` = unlimited). |
| `fare.item.material` | `EMERALD` | Vanilla Bukkit material used when physical item payment is active. |
| `fare.item.amount` | `1` | Items charged per unit fare (`1..2304`). |
| `creation.enabled` | `false` | Enable optional creation costs and player/line quotas (`creation.*`). |
| `creation.use-vault` | `true` | Enable Vault economy creation fees (preferred over physical items when both are `true`). |
| `creation.use-item` | `false` | Enable physical item creation fees (`creation.item.*`). When `false` and Vault is absent/disabled, no item fallback occurs. |
| `creation.cost.line` / `station` / `router` | `0.0` | Vault fees charged when creating a new line, adding a station, or placing a router. |
| `creation.item.material` / `*-amount` | `EMERALD` / `0` | Item fallback material and quantities for creation fees (`0` = free). |
| `creation.limits.max-lines-per-player` | `0` | Max lines a non-admin player may own (`0` = unlimited). |
| `creation.limits.max-stations-per-line` | `0` | Max stations per line for non-admin builders (`0` = unlimited). |
| `psd.enabled` | `false` | Enable `[Metro:gate]` screen doors and `[Metro:signal]` levers (see Sections 10.2-10.3). |
| `psd.gate-search-radius` | `8` | Max radius in blocks to bind a `[Metro:gate]` sign to a platform (`1..32`). |
| `psd.signal-search-radius` | `8` | Max radius in blocks to bind a `[Metro:signal]` sign to a platform (`1..32`). |
| `psd.max-door-blocks` | `24` | Maximum connected glass/bar blocks in one sliding screen door (`1..128`). |
| `psd.open-step-ticks` | `2` | Ticks between column waves during door open/close animations (`1..20`). |
| `psd.close-delay-ticks` | `50` | Ticks after cart departure/clearing before closing doors and unpowering signals (`0..1200`). |
| `psd.open-timeout-seconds` | `15` | Safety auto-close timeout in seconds for gate-opened screen doors (`1..300`). |
| `psd.manual-door-close-seconds` | `5` | Seconds a manually opened `[Metro:door]` stays open before closing automatically (`1..300`). |
| `psd.door-materials` | `GLASS`, `GLASS_PANE`, `*_STAINED_GLASS`, `*_STAINED_GLASS_PANE`, `TINTED_GLASS`, `IRON_BARS` | Wildcard whitelist of allowed screen door block materials. |

---

## 9. Third-Party Integrations

All integrations are optional (`softdepend`), dynamically loaded only when the target plugin is enabled, and isolated so that any hook error only disables that hook. Toggle any integration under `integration.<name>.enabled` in `config.yml`.

### 9.1 PlaceholderAPI

- Config: `integration.placeholderapi.enabled: true`
- Identifier: `metro` (`persist() = true`).
- Backed strictly by a thread-safe `RegistrySnapshot` (**100% safe to resolve asynchronously**, never touches Bukkit world or entity state).

| Placeholder | Scope | Description |
|---|---|---|
| `%metro_in_metro%` | Player | `true` if the player is currently riding a Metro cart, otherwise `false`. |
| `%metro_line%` | Player | Name of the line the player is riding (empty string if not riding). |
| `%metro_origin%` | Player | Origin station name of the active trip (empty if not riding). |
| `%metro_destination%` | Player | Destination station name of the active trip (empty if not riding). |
| `%metro_current_station%` | Player | Most recently passed / current station name (empty if none / not riding). |
| `%metro_next_station%` | Player | Next station name along the current trip (empty if none / not riding). |
| `%metro_direction%` | Player | Current travel direction short code (`N`, `S`, `E`, `W`, `NE`, `AE`, etc., or empty). |
| `%metro_speed%` | Player | Current trip line speed formatted to 2 decimals, e.g. `0.40` (empty if not riding). |
| `%metro_line_mode%` | Player | Current trip line mode: `normal`, `loop`, or `oneway` (empty if not riding). |
| `%metro_lines_count%` | Global | Total number of registered Metro lines. |
| `%metro_stations_count%` | Global | Total number of registered Metro stations. |
| `%metro_platforms_count%` | Global | Total number of registered Metro platforms. |
| `%metro_routers_count%` | Global | Total number of registered Metro routers. |
| `%metro_active_carts%` | Global | Number of currently active Metro minecarts. |
| `%metro_line_<name>_stations%` | Line | Station count of line `<name>` (case-insensitive; empty if line does not exist). |
| `%metro_line_<name>_speed%` | Line | Speed of line `<name>` formatted to 2 decimals (empty if line does not exist). |
| `%metro_line_<name>_mode%` | Line | Mode of line `<name>` (`normal`, `loop`, or `oneway`; empty if line does not exist). |

### 9.2 Region Protection Plugins

Metro checks region protection on `CREATE` (placing Metro signs), `DESTROY` (breaking Metro signs or their support blocks), `USE` (selecting destination / spawning carts), and `ENTER_REGION` (block-transition entry checks, plus optional pre-departure check when `integration.protection.check-destination-move: true`).

- **Residence** (v4 and v5/v6, version-mapped via cached `MethodHandle`s):
  - Registers custom flags `metro-use`, `metro-build`, and `metro-admin` (configurable via `integration.residence.flags`).
  - When `integration.residence.delegate-line-management: true` (default), Residence owners and players holding `metro-admin` (or Residence `admin`) at a line's station-0 anchor can collaboratively edit and manage that line without needing manual `/metro trust`.
  - When a custom flag is unset and `fallback-native: true`, falls back to Residence's native `use`, `destroy`, and `build` flags.
  - Supports claimed residences, residence ownership, **world-level (wilderness) flags**, and `resadmin` bypass (`resadmin-bypass: true`).
  - **`move: false` cart watchdog**: Metro never cancels `VehicleExitEvent`. If a rider enters or is ejected by a `move: false` Residence boundary, Metro's entry check and stall watchdog immediately stop boosting, notify the player once, end the trip, eject, and clean up the cart.
- **WorldGuard 7**:
  - Registers custom `StateFlag`s `metro-use` (default allow) and `metro-build` (default unset -> falls back to WorldGuard build test) during `onLoad()`.
  - Respects `SessionManager#hasBypass` and `Flags.ENTRY`.
  - **`entry: deny` cart watchdog**: If a cart hits or bounces off an `entry: deny` region boundary, Metro detects both the blocked entry and zero net displacement, stops boosting, notifies the player once, ejects, and removes the cart without infinite jitter.
- **GriefPrevention**: Supports both `>= 16.18` (`Claim#checkPermission`) and `< 16.18` (`allowBuild` / `allowAccess`) automatically.
- **Towny**: Maps `CREATE`, `DESTROY`, and `USE` to Towny `BUILD`, `DESTROY`, and `SWITCH` via `PlayerCacheUtil`.
- **Lands**: Registers custom `RoleFlag`s `metro_use` and `metro_build` during `onLoad()` and checks `Area#hasRoleFlag` for create, destroy, use, and entry.
- **PlotSquared** (v6/v7): Checks plot ownership, trusted/added players, denied players, and `plots.admin.*` permissions.
- **Generic fallback probe** (`integration.protection.generic-event-probe: false`): Opt-in synthetic `BlockBreakEvent` check for unsupported protection plugins. Leave `false` unless needed, because synthetic events may trigger third-party loggers or anti-cheat plugins (Metro's own break listener ignores its own probes).

### 9.3 CoreProtect

- Config: `integration.coreprotect.enabled: true`, `actor-name: '#metro'`.
- Activates when CoreProtect is enabled, its API is enabled, and `APIVersion() >= 6`.
- Prefers CoreProtect's `BlockState` overloads so `/co rollback` restores full sign text cleanly (with automatic fallback for older API v6+ builds).
- Sign updates and removals are logged as `logRemoval(oldState)` + `logPlacement(newState)` attributed to the acting player, or `#metro` for console/automated updates.
- Cart spawns are logged via `logInteraction(player, signLocation)`.
- Break protection runs at `EventPriority.HIGH` (before CoreProtect's `MONITOR`), preventing cancelled breaks from polluting audit logs.

### 9.4 WorldEdit and FastAsyncWorldEdit (FAWE)

- Config: `integration.worldedit.enabled: true`, `protect: false`.
- Hooks WorldEdit's `EditSessionEvent` (`BEFORE_CHANGE`) with a lightweight `AbstractDelegateExtent` performing an O(1), zero-allocation packed-coordinate check for non-Metro blocks.
- **Auto-sync mode (`protect: false`, default)**: Allows WorldEdit/FAWE edits and schedules a main-thread reconciliation pass after commit to remove records of destroyed Metro signs, refresh surviving signs/routers, and log a summary (works cleanly with both synchronous WorldEdit and multi-tick/async FAWE sessions).
- **Protect mode (`protect: true`)**: Blocks WorldEdit/FAWE from modifying registered Metro signs unless the actor has `metro.destroy`, warning the actor once per session.

---

## 10. Optional Fares, Screen Doors (`[Metro:gate]`), and Signals (`[Metro:signal]`)

All features in this section are **disabled by default** (`fare.enabled: false`, `psd.enabled: false`), add zero overhead when disabled, and **never alter** classic rail-above `[Metro]` sign behavior.

### 10.1 Boarding Fares (`fare.*`)

Set `fare.enabled: true` in `config.yml` to charge riders when spawning a Metro cart from a `[Metro]` platform or `[Metro:gate]` sign.

- **Pricing modes**:
  - `fare.mode: fixed`: Charges the line's price once per ride.
  - `fare.mode: per-station`: Charges `price * stops` travelled. On `LOOP` lines, `stops` follows the directed wrap-around hop count of the platform bound (`+` / `BOTH` forward, `-` backward).
- **Global and per-line pricing**: Set `fare.default-price` globally, configure static overrides under `fare.line-prices`, or set live per-line overrides with `/metro fare <line> <price|default>` (or the `/metro` panel).
- **Full-revenue creator payout (no tax)**: Set `fare.revenue-mode: creator` to pay **100%** of Vault boarding fares on player-owned lines directly to the line creator (line creators ride their own lines for free). Server/creatorless lines (created from console or transferred via `/metro owner <line> server`) are public lines whose revenue always goes to the server. Enable `fare.allow-owner-pricing: true` with `fare.min-price` / `fare.max-price` to let line owners set their own fares safely.
- **Optional creation costs and quotas (`creation.*`)**: Set `creation.enabled: true` to charge Vault money or vanilla items when creating new lines, adding stations, or placing routers, and cap lines per player (`max-lines-per-player`) or stations per line (`max-stations-per-line`). Creation fees refund automatically if placement fails; players with `metro.create.free` or `metro.admin` are exempt.
- **Independent payment toggles (`fare.use-vault` & `fare.use-item`)**:
  1. When `fare.use-vault: true` and **Vault** is enabled with an active economy provider, Metro prefers Vault (even if `fare.use-item: true`), checks balance, and withdraws currency via Vault.
  2. When `fare.use-item: true` and Vault is disabled (`fare.use-vault: false`) or unavailable, Metro charges exact vanilla stacks of `fare.item.material` (default `EMERALD`), charging `ceil(totalPrice * fare.item.amount)` items across multiple inventory slots. Renamed, enchanted, or custom-meta items are never consumed.
  3. When `fare.use-item: false` (default) and Vault is unavailable or disabled, Metro does **not** fall back to physical items — it logs a one-time warning and allows boarding free.
  4. All of these switches (plus `fare.mode`, prices, cart, PSD, and creation toggles) can be changed live in-game via `/metro config` or the **Plugin Settings** panel (`metro.config`), taking effect immediately and syncing to `config.yml`.
- **Automatic refunds & free pass**:
  - If cart spawning or `cart.auto-board` fails (for example due to region riding denial), Metro refunds the Vault money or returns the physical items automatically (dropping overflow at the player's feet only if their inventory is full).
  - Players with `metro.fare.free` ride for free without being charged.

### 10.2 Platform Screen Doors (`[Metro:gate]`) and Manual Release (`[Metro:door]`)

Set `psd.enabled: true` in `config.yml` to build modern platform-side glass screen doors without touching your existing `[Metro]` signs above the rails:

```text
  [Platform Area]               [Glass Screen Door Wall]        [Track Area]
                            +------------------------------+
   Rider -> [Metro:gate]    | Glass | Glass | Glass | Glass |   [Metro:door] (optional)
            (platform side) | Glass | Glass | Glass | Glass |    [Metro] sign
                            | Glass | Glass | Glass | Glass |    === Rail ===
                            +------------------------------+     (cart spawns here)
```

1. Keep your normal `[Metro]` platform sign above the rail.
2. Build a flat, 1-block-thick glass/iron-bar doorway bounded by solid non-door frame blocks.
3. Place a wall sign (or hanging sign on MC 1.20+) on the platform-side doorframe within `psd.gate-search-radius` (default `8` blocks) of the `[Metro]` sign:

**Zero-config auto-binding (recommended):**

```text
[Metro:gate]
```

Simply write `[Metro:gate]` on line 1 and leave lines 2-4 blank! Metro automatically binds to the strictly closest platform within `psd.gate-search-radius` (and still enforces line ownership). If other candidate platforms also exist within range, Metro still binds to the nearest one and prints a hint reminding you that lines 2-4 can be filled if a different platform was intended; if two platforms are at the exact same distance, Metro reports an ambiguity error and asks you to refine lines 2-4.

**Optional explicit binding (when disambiguating nearby lines or platforms):**

```text
[Metro:gate]
<LineName>               (optional)
<StationName or #index>  (optional)
[+ | - | P<n>]           (optional; leave blank or use P1 for classic BOTH platforms)
```

- **Door scanning**: Flood-fills connected blocks matching `psd.door-materials` strictly within a 1-block-thick vertical plane, strictly capped at `psd.max-door-blocks` (default `24`). The gate sign and its support block are always excluded so the sign can never detach.
- **Controls & animation**:
  - **Right-click holding an item (not sneaking)**: Cycles the bound platform's destination and updates both the `[Metro]` sign and the `[Metro:gate]` sign (displaying the calculated fare when fares are enabled).
  - **Right-click empty hand OR sneaking**: Runs fare checks, spawns the cart under the `[Metro]` sign behind the glass, and **slides the glass door open from the center columns outward** (`block.iron_door.open`, zero item drops, zero CoreProtect pollution).
  - **Auto-open & auto-close**: Arriving carts automatically open linked screen doors; after departure or cart clearing, doors slide shut from outer columns toward the center after `psd.close-delay-ticks` (default `50` ticks / 2.5s), backed by a safety `psd.open-timeout-seconds` auto-close timer. Passing express carts never open the door.
- **Manual / Emergency Door Release (`[Metro:door]`)**:
  - To ensure players who linger on the track side are never trapped behind closed screen doors, place a wall or hanging sign on the track-side doorframe (touching the glass door or sharing the pillar behind `[Metro:gate]`) with just:

```text
[Metro:door]
```

  - Any player with `metro.use` can right-click `[Metro:door]` to manually **open** a closed door (automatically re-closing after `psd.manual-door-close-seconds`, default `5` seconds) or **close** an already open door immediately.
  - Shares live door state cleanly with `[Metro:gate]`: if a train arrives while a door was opened manually, the door stays open until the train departs and then closes normally.
- **Crash safety & anti-grief**:
  - Every door block's exact `BlockData` is persisted (`OpenDoorRecord`) **before** being cleared to air. Even after a hard `SIGKILL` crash while doors are open, Metro restores every door block automatically on next startup (even if `psd.enabled` was later toggled off).
  - Block placement, mid-animation block breaking, pistons, explosions, and fluid flow are blocked inside open doorways. Breaking `[Metro:gate]`, `[Metro:door]`, or their support blocks requires `metro.destroy` + region protection `DESTROY`.

### 10.3 Pure-Redstone Signals (`[Metro:signal]`)

For builders who prefer custom vanilla redstone doors, arrival lamps, or note-block chimes, place a `[Metro:signal]` wall sign (or ceiling hanging sign on MC 1.20+) within `psd.signal-search-radius` (default `8` blocks) of a `[Metro]` platform sign:

```text
[Metro:signal]
<LineName>               (optional - leave lines 2-4 blank to auto-bind nearest platform)
<StationName or #index>  (optional)
[+ | - | P<n>]           (optional)
```

- When a Metro cart is **waiting** or **arrived (stopped)** at the bound platform, Metro leaves the wall block itself untouched and simulates a strongly powered support block across vanilla redstone components (held via `BlockRedstoneEvent`):
  - **Vanilla Lever**: Flips any adjacent Lever (on the sign or its support block) to `ON` (`Powerable#setPowered(true)`).
  - **Redstone Lamp & Copper Bulb**: Directly lights up the support block or any adjacent `REDSTONE_LAMP` (Observers detect state transitions), and toggles `COPPER_BULB` (MC 1.21+) on rising edges just like a vanilla T-flip-flop.
  - **Redstone Dust (`REDSTONE_WIRE`)**: Powers dust on top of or adjacent to the support block to signal strength `15`.
  - **Redstone Torch**: Inverts any standing or wall Redstone Torch mounted onto the support block to `OFF` (and re-lights it when `OFF`, notifying blocks above for torch towers).
  - **Redstone Repeater & Comparator**: Powers unlocked Repeaters and Comparators pulling signal away from the support block (driving full output strength `15` on Comparators as well).
  - **Powered / Activator Rails**: Powers adjacent `POWERED_RAIL` and `ACTIVATOR_RAIL` blocks.
  - **Doors, Trapdoors, Fence Gates & Hoppers**: Opens adjacent doors (both halves), trapdoors, and fence gates while active; locks adjacent hoppers while active.
  - **Note Blocks, Bells, Dispensers & Droppers**: Plays tuned Note Blocks, rings Bells (MC 1.14+), and fires Dispensers/Droppers once on the rising edge when a cart waits or arrives.
- After the cart departs or clears (delayed by `psd.close-delay-ticks`), Metro restores all levers and simulated components cleanly without overriding unrelated external redstone sources.
- Passing express carts **never** trigger `[Metro:signal]`.
- On startup or chunk load after a crash, any lever or simulated redstone output left stuck active is automatically reset. Removing a bound line, station, or platform automatically cleans up and clears any orphaned `[Metro:gate]` and `[Metro:signal]` signs.

---

## 11. Building from Source

Metro uses Gradle (wrapper 8.5 included) and targets **Java 8 bytecode** (`options.release = 8`). Build with JDK 8 or newer (JDK 17/18+ recommended to run the test suite and compile against WorldGuard 7 compile-only metadata).

```bash
# Linux / macOS
./gradlew clean build

# Windows
gradlew.bat clean build
```

The built plugin JAR is written to:

```text
build/libs/Metro-2.0.2.jar
```

The `build` lifecycle automatically runs:

- `compileJava` (against Spigot 1.13.2 API, `--release 8`), `compileV1_12Java` (against Spigot 1.12.2 API, `--release 8`), `compileV1_20Java` (against Spigot 1.20.1 API, `--release 8`), and `compileV1_21_6_spigotJava` (against Spigot 1.21.6 API, `--release 8`).
- `test` (full JUnit 5 test suite, including `SourceScanTest`, `MessageCatalogIntegrityTest`, and `Pre113BytecodeLinkageTest`) and `testV1_12` (pre-1.13 runtime linkage tests against Spigot 1.12.2 API).
- `verifyJar` (verifies Java 8 bytecode `major <= 52` and confirms zero shaded foreign classes in the JAR).
