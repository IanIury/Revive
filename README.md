# Revive Mod (NeoForge 1.21.1)

A tactical downed-state, rescue, trauma, carry, and forensic corpse mod for **Minecraft 1.21.1 (NeoForge)** written in Kotlin.

Instead of instant death on lethal damage, players drop into a directional three-stage downed state with articulated body animations, posture-aware movement and combat, realistic carrying, persistent offline downed bodies, native decomposing corpses with forensic autopsy reports, and an in-game configuration and roleplay control suite.

![Revive Mod Hero Banner](docs/images/hero_banner.png)
<!-- Capture: Wide cinematic shot of two allies reviving a downed player in a forest clearing at dusk, with an active crimson Distress Flare rising in the background and the Dark Glass Medical HUD visible. -->

---

## Requirements & Compatibility

- **Minecraft:** `1.21.1`
- **Mod Loader:** **NeoForge** (`21.1+`)
- **Required Dependency:** **[Kotlin for Forge](https://www.curseforge.com/minecraft/mc-mods/kotlin-for-forge)** (`5.3.0+`)

**No other mods are required.** Revive Mod works standalone out of the box and automatically integrates with optional mods when present:

| Optional Mod | Integration Behavior |
| :--- | :--- |
| **Curios API** | Unlocks dedicated Curios slots (`charm`, `bracelet`, `body`, `necklace`) for optional ReviveMod artifacts and equipment, preserves Curios items inside native corpses with an expandable Curios drawer in the corpse UI, and restores them on resurrection. |
| **Customizable Player Models (CPM)** | Auto-detects custom player models and routes downed/carry/revive poses through a vanilla model bridge (`AUTO`, `ALWAYS_VANILLA_MODEL_BRIDGE`, or `FORCE_ARTICULATED_RIG` in client config). |
| **EasyKeybind** | Registers a radial-menu suppressor strictly during active Self-Revive QTEs while keeping radial menus functional everywhere else. |
| **First-Person Model** | Automatically detects the mod and defers native first-person downed/carried body rendering to avoid duplicate meshes. |
| **Corpse (henkelmax)** | Automatically disables Revive Mod's native corpse entity when the external `corpse` mod is detected (configurable). |
| **Iris / Shaders & Sound Physics Remastered** | Safely disables the optional `Severe` post-processing shader when an Iris shader pack is active and falls back cleanly from OpenAL EFX audio muffling when Sound Physics Remastered is loaded. |

---

## Core Mechanics

### 1. Directional Knockdown & Three Severity Stages

When a player receives lethal damage (excluding unblockable bypass sources like `/kill` or void damage), Revive Mod calculates the fall vector from the player's look direction, velocity, and damage origin:

- **Frontal hit** drops the player onto their back (**Supine**).
- **Rear hit** drops the player face-down (**Prone**).
- **Lateral hit** drops the player into **Prone** when moving forward or **Supine** when moving backward, with organic lateral knockdown transitions tailored to the pre-fall state (`Standing`, `Sprinting`, `Crouching`, `Swimming`, `Crawling`, `Elytra Gliding`).

| Stage | Mobility & Combat | Immersion & Consequences |
| :--- | :--- | :--- |
| **Light** | Full posture control (`Supine` <-> `Prone`), tactical Back Crawl and Prone low-crawl, 1-block ledge climbing, downed swimming, optional melee & shield defense (`Supine`), and **50% Half-Kneeling checkpoint** during revives. | Optional trauma on repeated downs. Relapse window (default 60s) escalates repeated knockdowns faster. |
| **Medium** | Slower crawl speed, 1-block climbing, no melee/shield (items tagged `revivemod:usable_while_downed` such as the Distress Flare remain usable). | Inflicts configurable localized trauma; mobs ignore downed players when configured. |
| **Severe** | Completely immobile and unconscious (`bodyYaw` and hitbox locked). | Pulsing heartbeat vignette, heavy eyelids near bleedout, optional post-shader desaturation/blur, muffled world audio, and severe trauma upon revival. |

![Directional Knockdown and Stages](docs/images/downed_stages_showcase.gif)
<!-- Capture: Short GIF showing a frontal hit dropping the player into Supine with shield raised, turning over ([R]) into Prone, climbing a 1-block ledge ([Space]), and the Dark Glass Medical HUD stage ring. -->

### 2. Postures, Physics & Downed Movement

- **Postures:** `Supine` (on back), `Prone` (face-down), `Cramped` (automatic compact fetal posture inside 1×1 pits to prevent wall suffocation, with `[R]` exit and pit-exit climbing when space opens), and `Half-Kneeling` (50% Light revive checkpoint allowing slow self-standup or dropping back with `Shift`).
- **Back Crawl (`Light + Supine`):** Camera-independent pulsed leg-push crawl using `W`/`S` while keeping arms free for sword or shield defense.
- **Tactical Prone Crawl & Tight Corners:** Alternating military low-crawl rhythm with an adaptive hitbox (`1.65 × 0.6 × 0.5` lying, automatically compressing around 1-block L-corners while actively crawling).
- **3-Direction 1-Block Ledge Climb (`[Space]`):** Climb forward, left, or right onto 1-block ledges (including out of `Cramped` 1-block holes) using a synchronized 3-phase dynamic hitbox with a 55% commit threshold.
- **Downed Swimming:** Swim horizontally in `Light + Prone`, ascend/float with `Space`, and descend with `Shift`; heavy armor increases sink rate unless wearing a **Life Vest**.
- **Scale-Aware Physics (`Attributes.SCALE`):** Hitboxes, camera eye heights, carry offsets, revive reach, and scale-difference revive animations (`Similar`, `Small Helping Large`, `Large Helping Small`) adapt automatically to player scale.

### 3. Cooperative Revive, Self-Revive QTE & Give Up

- **Cooperative Revive (Hold Right-Click or `[V]`):** Supports multiple helpers simultaneously (with configurable speed bonus per extra helper), synchronized articulated animations (`Hand Pull`, `Side Arm Lift`, `Heavy Two-Hand Lift`, `Dual Assist`, `Two-Hand Braced Lift`, `Gentle Pickup & Dust`), safe ledge/pillar placement (`IN_PLACE_SAFE`), and optional main-hand item/tool speed penalties.
- **Self-Revive QTE (`[V]` while downed):** Configurable timing challenge (`SINGLEPLAYER_ONLY` by default, or `ALWAYS` / `DISABLED`) with multi-stage moving cursor, target zone scaling via `self_revive_window_bonus`, and `Luck` miss-save chance.
- **Give Up (Hold `[G]`):** Allows voluntarily escalating `Light -> Medium -> Severe -> Death` when no rescue is coming (configurable per stage).
- **Offline Downed Persistence:** If a player disconnects while downed, an `OfflineDownedEntity` holding their skin, stage, and inventory snapshot remains in the world so allies can revive or carry them before they log back in.

### 4. Six-Region Trauma System & First Aid Manual

Damage is tracked by category (`Physical`, `Poison`, `Fire`, `Fall`, `Explosion`, `Magic`, `Other`) and mapped onto **6 anatomical regions**: `Head`, `Torso`, `Left Arm`, `Right Arm`, `Left Leg`, and `Right Leg`.

- **Stackable Injuries:** Traumas apply region-appropriate NeoForge attribute penalties (e.g., movement speed on leg fractures, attack/mining speed on arm injuries, fatigue sway on head trauma) and reduce future base downed time (worst trauma per region, capped at 50% total reduction).
- **Luck & Unluck Integration:** Positive `generic.luck` lowers trauma chance and can save failed QTE presses; negative luck increases aggravation risk, extends trauma duration, and weakens treatments.
- **Targeted Recovery:** Sleeping/resting in bed and using cause-matched items (milk/honey for poison, water/fire-resistance for burns, golden apples/healing potions for physical trauma) accelerate recovery.
- **6-Part Silhouette HUD & First Aid Manual (`[H]` or item):** Displays active injuries on a minimalist corner silhouette (hidden when healthy) and provides an in-game Dark Glass Medical Manual listing current traumas, recovery timers, and treatment hints.

![Medical Manual and Trauma Silhouette](docs/images/medical_manual_and_hud.png)
<!-- Capture: Screenshot of the Dark Glass Medical Manual open on the "My Status" tab with 2-3 active localized traumas highlighted on the 6-part body silhouette. -->

---

## Carrying & Native Corpse System

### Carrying Allies & Corpses (`[C]` to Pick Up / Drop, `[X]` to Swap Mode)

| Carry Mode | Eligible Targets | Movement & Combat | Bleedout Timer |
| :--- | :--- | :--- | :--- |
| **Princess Carry** (In Arms) | Any downed stage (`Light`, `Medium`, `Severe`), offline downed bodies, and corpses. | Faster carry / optional sprint, wide doorway collision check, no melee/shield. Hold `Shift + Right-Click` to stabilize (`0.25x` timer + revive speed discount). | Slower (configurable) |
| **Piggyback** (On Back) | Conscious downed players (`Light` / `Medium`) only. Auto-switches or drops if escalating to `Severe`. | Reduced walk speed, no sprint, carrier **can attack** (configurable). | Normal (`1.0x`) |

- **Body Weight & Charged Throw (`Shift + Hold [C]`):** Effective weight combines `revivemod:body_weight` and equipped armor points, affecting carry speed and charged throw trajectory (modified by Strength/Weakness and the **Rescue Harness**).
- **Tactical Helpers:** Voluntarily setting down a `Light` player transitions them into `Half-Kneeling` (50% checkpoint), and a second ally can provide cooperative assist on the move.

![Carry Modes Showcase](docs/images/carry_modes.png)
<!-- Capture: Side-by-side composite or 3rd-person screenshot showing Princess Carry (left) and Piggyback (right) with articulated limb poses and the Carry HUD indicator. -->

### Native Forensic Corpse (`PlayerCorpseEntity`)

When a player dies (including empty-inventory deaths, governed by configurable caps), a `PlayerCorpseEntity` spawns in the exact death posture and yaw:

- **Structured 72-Slot Inventory:** Preserves Armor (4), Offhand (1), Hotbar (9, highlighting and rendering the live `selectedHotbarSlot` item in the corpse's main hand), Main Inventory (27), Curios (12, in an expandable side drawer when Curios is installed), and Extra Drops (19), with one-click **Take All** and configurable item deposit.
- **Progressive 5-Stage Decomposition:** Over configurable Minecraft days (`Fresh -> Early -> Advanced -> Decayed -> Skeleton`), the corpse skin erodes via a cached texture pipeline to reveal an internal articulated skeleton while keeping equipped armor and embedded arrows attached.
- **Forensic Autopsy Report:** Records weapon/cause classification (`Bladed Sword`, `Blunt Impact`, `Piercing Projectile`, `Explosive Blast`, `Thermal Burn`, `Toxic Poison`, etc.), incident timeline, and embedded projectiles. Detail degrades realistically at `>= 50%` (soft-tissue causes become vague) and `>= 75%` (only skeletal/structural evidence remains — unless wearing a **Dog Tag**).
- **Anti-Spam, Anti-Dupe & GM3 Resurrection:** Caps empty corpses per player and repeated-item corpse spam with a smooth dust-dissolution animation. Supports Spectator (`GM3`) resurrection directly back onto the corpse with safe inventory merging.

![Corpse Decomposition and Autopsy UI](docs/images/corpse_decomposition_and_ui.png)
<!-- Capture: Split screenshot showing (left) a corpse transitioning from Fresh to Skeleton with an embedded arrow and held hotbar item, and (right) the Dark Glass Corpse Inventory & Autopsy Report screen. -->

---

## Items, Artifacts & Enchantments

### Core Items

| Item | Registry ID | Purpose |
| :--- | :--- | :--- |
| **First Aid Manual** | `revivemod:medical_manual` | Opens the Dark Glass Medical Manual (active traumas, treatment guide, survival reference). |
| **Emergency Distress Flare** | `revivemod:distress_flare` | Usable while standing or downed in `Light`/`Medium`. **3 modes:** (1) Aim up (`pitch < -35°`) in open sky for a `+500`-block sky beacon visible up to `1000` blocks + ground flare; (2) Aim in caves, horizontally, or underwater to fire a ballistic sticky flare adhering to walls/ceilings/floors + ground flare; (3) `Shift + Right-Click` to drop a lit ground/water flare. Emits vanilla-compatible dynamic light (`Blocks.LIGHT` level 13, waterlogged underwater) and uses 3-tier distance LOD (`0–64m`, `64–200m`, `200–1000m` with 0 particles). |
| **Life Vest** | `revivemod:life_vest` | Keeps downed players buoyant in water and auto-inflates when configured (even if unconscious in `Severe`). |
| **Dog Tag** | `revivemod:dog_tag` | Preserves victim identity in forensic autopsy reports even at `>= 75%` skeletal decomposition. |
| **Rescue Harness** | `revivemod:rescue_harness` | Reduces carry weight penalties and improves carrying/throw ergonomics. |
| **RP Scene Admin Clipboard** | `revivemod:rp_scene_clipboard` | Creative/OP (`level 2+`) tool: Right-click any downed player, offline body, or corpse to open live scene control screens; `Shift + Right-Click` in air to open the mod Config GUI. |

![Emergency Distress Flare at Night](docs/images/distress_flare_night.png)
<!-- Capture: Nighttime scene showing both a high-altitude crimson Sky Beacon rising into the sky and a sticky cave/ground flare illuminating nearby blocks with dynamic light. -->

### Optional Curios Artifacts

Visible in Creative tabs by default only when **Curios API** is installed (can be switched to `ALWAYS_ENABLED` or `DISABLED` in config):

| Artifact | Preferred Slot | Bonuses |
| :--- | :--- | :--- |
| **Stasis Hourglass** (`stasis_hourglass`) | `charm` | `+0.20` Downed Timer Resistance |
| **Last Breath Charm** (`last_breath_charm`) | `charm` | `+25%` Downed Duration Multiplier, `+4.0` Downed Health Bonus |
| **Medic Insignia** (`medic_insignia`) | `charm` | `+30%` Revive Speed Multiplier, `+25%` Treatment Efficacy Multiplier |
| **Willpower Talisman** (`willpower_talisman`) | `charm` | `+25%` Self-Revive QTE Window Bonus, `+15%` Trauma Resistance |
| **Tactical Bracers** (`tactical_bracers`) | `bracelet` | `+30%` Downed Crawl Speed, `+35%` Downed Climb Speed |

### Data-Driven Armor Enchantments (1.21.1)

| Enchantment | Max Level | Slots | Effect per Level |
| :--- | :---: | :--- | :--- |
| **Resilience** (`revivemod:resilience`) | III | Any Armor | `+0.12` Trauma Resistance, `-0.08` Trauma Duration Multiplier |
| **Steadfast** (`revivemod:steadfast`) | III | Chestplate | `+0.10` Downed Timer Resistance |
| **Swift Rescue** (`revivemod:swift_rescue`) | II | Chestplate / Boots | `+0.15` Revive Speed Multiplier |

---

## Default Keybinds

All gameplay keybinds use `KeyConflictContext.IN_GAME` and can be rebound in Minecraft Controls under **Revive Mod**:

| Action | Default Key |
| :--- | :---: |
| Turn Over (`Supine` <-> `Prone` / Exit `Cramped`) | `R` |
| Revive Ally / Self-Revive QTE | `V` (or Hold Right-Click on ally) |
| 1-Block Ledge Climb (Downed) | `Space` |
| Open Medical Manual / Inspect Trauma | `H` |
| Give Up (Hold) | `G` |
| Pick Up / Drop / Charged Throw (`Shift + Hold`) | `C` |
| Swap Carry Mode (`Princess Carry` <-> `Piggyback`) | `X` |

---

## Admin, RP & Modpack Tools

### In-Game Configuration GUI & Presets

Accessible from NeoForge **Mods -> Revive Mod -> Config** or via `/revivemod config gui` (and `Shift + Right-Click` with the RP Scene Clipboard):

- Organized into **7 searchable categories** (`Overview`, `Stages & Movement`, `Revive & Scale`, `Traumas & Luck`, `Carry & Weight`, `Corpse & Forensics`, `Client & Interface`) with responsive layout across `guiScale` `1..4+`.
- **4 Built-in Server Presets:** `Balanced Default`, `RP Hardcore`, `Dungeon Fast`, and `Casual (No Punishment)`.
- **Safe Permission Model:** Client settings are always editable locally; Server settings can be edited live with instant network sync in Singleplayer or by `OP level 2+` admins (read-only for non-OP multiplayer players).
- **RP Privacy Controls:** Configure `chatDownedAlertsAudience` / `chatTimelineHoverAudience` (`ALL`, `ADMINS_ONLY`, `NONE`) and `chatForensicDetailLevel` / `corpseAutopsyDetailLevel` (`FULL`, `FORENSIC_ANONYMOUS`, `NONE`).

![In-Game Configuration GUI](docs/images/config_gui.png)
<!-- Capture: Screenshot of the Dark Glass ReviveConfigScreen showing the 7 category tabs, search bar, preset dropdown, and featured toggle cards. -->

### Commands (`/revivemod`)

| Command | Permission | Description |
| :--- | :---: | :--- |
| `/revivemod status [player] [gui]` | Self: All / Other: OP 2 | Displays stage, posture, timer, active traumas, and modified attributes in chat (with clickable `[Open Panel]`) or opens `ReviveStatusScreen`. |
| `/revivemod admin inspect [player]` | OP 2 | Opens the RP Scene Control GUI for the target player, aimed offline body, or aimed corpse (stage, timer freeze/slider, trauma editor, decomposition slider, skin nick, forensic cause, resurrect, or dissolve/destroy). |
| `/revivemod sendhelp <player> [skinNick]` | OP 2 | Spawns an invulnerable **Guardian Rescuer** NPC (with optional player skin) that runs to the downed player, aligns to the revive slot, revives them, and flees out of sight before despawning. |
| `/revivemod stage <player> <alive\|light\|medium\|severe>` | OP 2 | Sets a player's downed stage directly (alias: `/revivemod setstage <stage> [player]`). |
| `/revivemod posture <supine\|prone\|cramped\|half_kneeling> [player]` | OP 2 | Forces a downed posture. |
| `/revivemod reset [player]` | OP 2 | Restores a player to healthy `ALIVE` state and clears active traumas. |
| `/revivemod trauma <list\|add\|clear> ...` | OP 2 | Inspects, adds, or clears localized traumas on a player. |
| `/revivemod corpse resurrect <player> [force]` | OP 2 | Resurrects a Spectator (`GM3`) player directly onto their most recent corpse, restoring structured inventory. |
| `/revivemod corpse spawnstaged <name> <supine\|prone\|cramped> [decomp]` | OP 2 | Spawns a frozen, non-despawning staged RP corpse at the executor's position. |
| `/revivemod cleanup <offline\|corpses\|all> [radius]` | OP 2 | Safely removes orphan offline bodies, corpses, or rescuers. |
| `/revivemod config [gui\|show\|<key> <value>]` | OP 2 | Opens the Config GUI or inspects/edits server config keys from chat/console. |

### Custom Player Attributes (`/attribute`)

All attributes are registered on `minecraft:player` under the `revivemod:` namespace and synced to clients:

| Attribute ID | Default | Range | Effect |
| :--- | :---: | :---: | :--- |
| `revivemod:downed_duration_multiplier` | `1.0` | `0.1 .. 5.0` | Multiplies base stage duration when entering downed stages. |
| `revivemod:downed_timer_resistance` | `0.0` | `-2.0 .. 0.85` | Scales bleedout speed (`clamp(1.0 - val, 0.15, 3.0)` — never infinitely freezes). |
| `revivemod:revive_speed_multiplier` | `1.0` | `0.1 .. 5.0` | Multiplies how fast this player revives others. |
| `revivemod:revived_speed_multiplier` | `1.0` | `0.1 .. 5.0` | Multiplies how fast allies revive this player. |
| `revivemod:trauma_duration_multiplier` | `1.0` | `0.1 .. 5.0` | Multiplies recovery duration of newly inflicted traumas. |
| `revivemod:trauma_resistance` | `0.0` | `-1.0 .. 1.0` | Direct resistance against trauma infliction (combines with `generic.luck`). |
| `revivemod:treatment_efficacy_multiplier` | `1.0` | `0.2 .. 3.0` | Multiplies item treatment efficacy and bed-rest trauma recovery speed. |
| `revivemod:downed_crawl_speed_multiplier` | `1.0` | `0.1 .. 3.0` | Multiplies `Prone` crawl speed and `Supine` Back Crawl impulse. |
| `revivemod:downed_climb_speed_multiplier` | `1.0` | `0.25 .. 3.0` | Multiplies 1-block ledge climb speed while downed. |
| `revivemod:downed_health_bonus` | `0.0` | `-4.0 .. 20.0` | Adds/subtracts entry health per downed stage (minimum floor `1.0` HP). |
| `revivemod:self_revive_window_bonus` | `0.0` | `-0.5 .. 1.0` | Scales the target zone width in the Self-Revive QTE. |
| `revivemod:body_weight` | `1.0` | `0.3 .. 3.0` | Physical body weight affecting carrier speed and charged throw distance. |

---

## Developer Guide & Public API (v1.0)

Revive Mod is structured as a multi-module Gradle project to keep domain logic portable and unit-tested:

- **`:common`** — Pure Kotlin domain logic with zero `net.minecraft.*` or `net.neoforged.*` imports (`DownedStateMachine`, `FallDirectionCalculator`, `ArticulatedPoseSynthesizer`, `HeadRotationClamp`, `DownedCameraCalculator`, `CarryManager`, `TraumaRegistry`, `AutopsyReportBuilder`, `FlareShotBehavior`, etc.) backed by **185 JUnit 5 unit tests**.
- **`:neoforge-1.21.1`** — NeoForge 1.21.1 adapter with strict `Dist.CLIENT` isolation and zero hard dependencies on optional mods.

### Building from Source

```bash
./gradlew build :common:test
```

### Public API v1.0 (Zero-Mixin Addon Support)

External mods (such as Medical RP, Investigation/Mystery RP, Magic, or Dungeon addons) can integrate cleanly without Mixins using `org.ian.revivemod.neoforge.api`:

#### Service Entry Points
- **`ReviveModApi.get()`** — Query downed state/stage/progress, programmatically advance revive progress (`advanceReviveProgress`), revive immediately (`revivePlayer`), or force downed stages (`setDownedStage`).
- **`ReviveTraumaApi`** — Register custom `TraumaDefinition` entries, add/cure localized traumas, and hook specialist treatment permission checks.
- **`ReviveForensicsApi.get()`** — Register custom `DamageSource` forensic classifiers and append extra evidence lines to `AutopsyReportBuilder` outputs.
- **`ReviveCorpseApi`** — Resurrect Spectator (`GM3`) players onto corpses (`resurrectPlayerFromCorpse`), lock corpses for medical/surgical procedures, and inspect stored structured items.
- **`ReviveCorpseSceneApi`** — Spawn staged RP corpses (`spawnStagedCorpse`) with custom skin/profile, posture, frozen decomposition, embedded arrows, and custom evidence NBT.

#### NeoForge Event Bus (`NeoForge.EVENT_BUS` — `org.ian.revivemod.neoforge.api.event`)
- **Downed Lifecycle:** `PlayerDownedPreEvent` *(cancellable)*, `PlayerDownedPostEvent`, `StageEscalatedPreEvent` *(cancellable)*, `DownedTimerTickEvent` *(mutate `speedMultiplier`)*.
- **Revive Lifecycle:** `ReviveStartEvent` *(cancellable)*, `ReviveTickEvent` *(mutate `speedMultiplier`)*, `ReviveCompleteEvent`.
- **Trauma Lifecycle:** `TraumaAppliedPreEvent` *(cancellable)*, `TraumaTreatedPreEvent` *(cancellable)*.
- **Crime Scene, Carry & Corpse Lifecycle:** `DownedMovementTraceEvent` *(throttled every 0.75 blocks for blood/drag trails)*, `CarryLifecycleEvent`, `CorpseSpawnedEvent`, `CorpseDissolvingEvent`, `CorpseResurrectPreEvent` *(cancellable)*.

```kotlin
// Example: Require a custom Medic role to revive SEVERE players on NeoForge.EVENT_BUS
NeoForge.EVENT_BUS.addListener { event: ReviveStartEvent ->
    if (event.targetStage == DownedStage.SEVERE && !isMedic(event.helper)) {
        event.isCanceled = true
    }
}
```

---

## License

Licensed under the **MIT License**.
