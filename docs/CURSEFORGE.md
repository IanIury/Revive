# Revive Mod — Tactical Downed State, Carrying, Traumas & Forensic Corpses

**Revive Mod** overhauls death and rescue in **Minecraft 1.21.1 (NeoForge)** with a three-stage directional downed system, articulated body animations, tactical crawling and climbing, cooperative revives, ally carrying, localized 6-part injuries, and native decomposing corpses with forensic autopsy reports.

[Revive Mod Showcase](video/hero.mp4)
<!-- Capture: Wide cinematic shot of two allies reviving a downed player at dusk with a crimson Distress Flare rising in the sky and the Dark Glass HUD visible. -->

---

## Quick Requirements

* **Minecraft 1.21.1** on **NeoForge** (`21.1+`)
* **Required Dependency:** **Kotlin for Forge** (`5.3.0+`)
* **No other mods are required!** Works standalone in Singleplayer, LAN, and Dedicated Servers.

---

## Key Features

### 1. Three-Stage Directional Downed System
When you take lethal damage, you fall based on the direction of the blow and your movement (front hits drop you onto your back; rear hits drop you face-down; side hits roll organically from standing, sprinting, crouching, swimming, or Elytra gliding):

* **Light Stage:** Switch between **Supine** (on your back) and **Prone** (face-down) with `[R]`, defend yourself with sword and shield while on your back, perform pulsed **Back Crawl** (`W`/`S`) or tactical **Prone** low-crawling, climb **1-block ledges** (`[Space]`), and swim in water (`Space` to surface, `Shift` to dive). Reaching **50% revive progress** unlocks the **Half-Kneeling** checkpoint!
* **Medium Stage:** Crawling slows down and weapons are locked, while emergency items like the **Distress Flare** stay usable.
* **Severe Stage:** Unconscious and immobile with accelerating heartbeat audio, pulsing crimson vignette, heavy closing eyelids near bleedout, and muffled world sound.
* **Cramped Posture (1×1 Pits):** Falling inside tight 1×1 holes automatically curls the body into a compact seated posture to prevent wall suffocation, with `[R]` unfold and 1-block climb-out as soon as space opens.
* **Self-Revive QTE & Give Up:** Singleplayer worlds (or servers that enable it) can trigger a timing-based **Self-Revive QTE** (`[V]`). Hold `[G]` to voluntarily **Give Up** when rescue isn't possible.
* **Offline Downed Bodies:** Disconnecting while downed leaves a persistent body in the world so teammates can still revive or carry you to safety.

![Downed Movement, Climbing, and HUD](docs/images/downed_stages_showcase.gif)
<!-- Capture: Short GIF showing Supine shield defense, turning over ([R]) into Prone, climbing a 1-block ledge ([Space]), and the minimalist Dark Glass Medical HUD. -->

---

### 2. Cooperative Reviving & Scale Support
* Hold **Right-Click** or **`[V]`** near a downed teammate to revive them with synchronized articulated animations (`Hand Pull`, `Side Arm Lift`, `Heavy Two-Hand Lift`, and `Dual Assist` with multiple helpers).
* **Multiple helpers** speed up revives together; holding heavy tools/items in hand adds a configurable realism penalty.
* **Safe Ledge & Pillar Placement:** Reviving on cliff edges, bridges, or 1×1 pillars never shoves either player into holes.
* **Full `Attributes.SCALE` Support:** Works seamlessly with tiny and giant player scales—including dedicated animations when a small player braces to lift a giant or a giant gently lifts and dusts off a small ally!

---

### 3. Six-Region Trauma System & First Aid Manual
Surviving serious downs can leave localized injuries across **6 body parts** (**Head**, **Torso**, **Left Arm**, **Right Arm**, **Left Leg**, **Right Leg**) based on the dominant damage cause (`Physical`, `Poison`, `Fire`, `Fall`, `Explosion`, `Magic`):

* Injuries apply realistic debuffs (such as reduced movement on leg fractures or slower attacks on arm injuries) and shorten future downed timers up to a configurable cap.
* **Luck & Unluck** matter: positive Luck reduces trauma chance and can save a missed Self-Revive QTE; Bad Luck increases aggravation risk and weakens treatments.
* **Heal Smarter:** Sleep or rest in a bed, or apply cause-matched treatments (milk/honey for poison, water/fire-resistance for burns, healing potions/golden apples for physical trauma).
* Press **`[H]`** or use the **First Aid Manual** to inspect your 6-part body silhouette, active injuries, and recovery hints.

![First Aid Manual and 6-Part Trauma Silhouette](docs/images/medical_manual_and_hud.png)
<!-- Capture: Screenshot of the Dark Glass Medical Manual showing the 6-part body silhouette with active localized traumas and treatment tips. -->

---

### 4. Carry Downed Allies & Corpses
Press **`[C]`** to pick up or gently set down a downed player, offline body, or corpse; press **`[X]`** to switch carry modes:

* **Princess Carry (In Arms):** Works on any downed stage (`Light`, `Medium`, `Severe`) and corpses. Allows faster movement/sprinting (configurable), slows the carried player's bleedout timer, checks wide doorways, and lets you hold **`Shift + Right-Click`** to crouch-stabilize them on the move.
* **Piggyback (On Back):** Available for conscious allies (`Light`/`Medium`) so they hold onto your shoulders—leaving your hands free to fight while carrying them!
* **Weight & Charged Throw (`Shift + Hold [C]`):** Equipped armor and `revivemod:body_weight` affect carrying speed and throw distance.

![Princess Carry and Piggyback](docs/images/carry_modes.png)
<!-- Capture: Side-by-side 3rd-person screenshot showing Princess Carry on the left and Piggyback on the right. -->

---

### 5. Native Decomposing Corpses & Forensics
On final death, a native **Player Corpse** spawns in the exact death posture and yaw:

* **Structured 72-Slot Loot UI:** Preserves Armor, Offhand, Hotbar (displaying the held hotbar item right in the corpse's hand!), Main Inventory, Extra Drops, and an expandable **Curios** side drawer—complete with **Take All** and optional item deposit.
* **5-Stage Decomposition:** Over configurable Minecraft days (`Fresh -> Early -> Advanced -> Decayed -> Skeleton`), skin erodes to reveal an internal articulated skeleton while armor and embedded arrows remain visible.
* **Forensic Autopsy Report:** Shows weapon/damage classification, embedded arrows, and incident timeline—degrading naturally at `50%` and `75%` decay (wear a **Dog Tag** to preserve identity even as a skeleton!).
* **Anti-Spam & Spectator Resurrection:** Automatically dissolves excess empty or duplicate-item corpses in dust particles and supports **Spectator (`GM3`) resurrection** straight back into the corpse.

![Corpse Decomposition and Autopsy UI](docs/images/corpse_decomposition_and_ui.png)
<!-- Capture: Split screenshot showing a corpse decomposing into a skeleton with an embedded arrow (left) and the Dark Glass Corpse Loot & Autopsy GUI (right). -->

---

## Items, Gear & Enchantments

### Survival & Rescue Items
* **First Aid Manual:** Opens the Dark Glass Medical Manual.
* **Emergency Distress Flare:** Usable even while downed in `Light` or `Medium`!
  * *Aim up in open sky:* Fires a **+500-block crimson sky beacon** visible up to **1,000 blocks away** (with 3-tier distance LOD for high FPS) and drops a lit ground flare beside you.
  * *Aim in caves, horizontally, or underwater:* Fires a **sticky ballistic flare** that sticks to walls, ceilings, or floors and lights the area with vanilla-compatible dynamic light (`Blocks.LIGHT` level 13, waterlogged underwater).
  * *`Shift + Right-Click`:* Drops only a lit ground/water flare beside you.
* **Life Vest:** Keeps downed players buoyant in water and can auto-inflate even when unconscious.
* **Dog Tag:** Preserves victim identity in corpse autopsy reports through advanced decomposition.
* **Rescue Harness:** Reduces carry weight penalties and improves carry/throw performance.
* **RP Scene Admin Clipboard (Creative / OP):** Right-click any downed player, offline body, or corpse for instant RP scene control (`Shift + Right-Click` in air for the Config GUI).

![Distress Flare Sky Beacon and Cave Sticky Flare](docs/images/distress_flare_night.png)
<!-- Capture: Nighttime screenshot showing a tall crimson Sky Beacon in the distance and a sticky flare illuminating a cave wall or shoreline. -->

### Optional Curios Artifacts
Automatically appear when **Curios API** is installed (configurable to `ALWAYS_ENABLED` or `DISABLED`):
* **Stasis Hourglass** *(Charm):* Slows bleedout timer (`+0.20` Timer Resistance).
* **Last Breath Charm** *(Charm):* Longer downed duration (`+25%`) and extra downed health (`+4.0`).
* **Medic Insignia** *(Charm):* Faster revives (`+30%`) and stronger treatments (`+25%`).
* **Willpower Talisman** *(Charm):* Wider Self-Revive QTE zone (`+25%`) and `+15%` Trauma Resistance.
* **Tactical Bracers** *(Bracelet):* Faster crawling (`+30%`) and 1-block climbing (`+35%`) while downed.

### Armor Enchantments
* **Resilience (I–III — Any Armor):** Increases trauma resistance and reduces trauma recovery time.
* **Steadfast (I–III — Chestplate):** Slows bleedout timer while downed.
* **Swift Rescue (I–II — Chestplate / Boots):** Speeds up reviving downed allies.

---

## Made for Modpacks & Roleplay Servers

### In-Game Config GUI & Instant Presets
Open **Mods -> Revive Mod -> Config** or run `/revivemod config gui` to configure every system across **7 searchable categories** with live server synchronization (OP level 2+ / Singleplayer; read-only preview for regular players):

* **Balanced Default** — Full tactical experience tuned for survival multiplayer.
* **RP Hardcore** — Anonymous forensic reports (`?`), local radius chat alerts, tougher traumas, no Self-Revive QTE, wide doorway carry collision.
* **Dungeon Fast** — Faster revives, shorter timers, strong co-op helper speed bonus.
* **Casual (No Punishment)** — Classic downed/revive gameplay without post-revive trauma penalties.

![Revive Mod In-Game Config GUI](docs/images/config_gui.png)
<!-- Capture: Screenshot of the Dark Glass Config GUI showing categories, search bar, preset selector, and featured toggle switches. -->

### Essential Admin & RP Commands (`/revivemod`)
* `/revivemod status [player] [gui]` — View detailed medical status in chat or open the Dark Glass Status Panel (players can always check their own status).
* `/revivemod admin inspect [player]` — Open the RP Scene Control screen for a player, offline body, or corpse (stage, freeze/set timer, add/edit traumas, decomposition slider, skin nick, forensic cause, resurrect, or dissolve/destroy).
* `/revivemod sendhelp <player> [skinNick]` — Dispatch an invulnerable **Guardian Rescuer** NPC (with optional player skin) to run in, revive the downed player, and flee out of sight.
* `/revivemod stage <player> <alive|light|medium|severe>` / `posture` / `reset` / `trauma` — Full state control.
* `/revivemod corpse resurrect <player> [force]` — Resurrect a Spectator (`GM3`) player back into their corpse.
* `/revivemod corpse spawnstaged <name> <supine|prone|cramped> [decomp]` — Place a frozen RP crime-scene corpse.
* `/revivemod cleanup <offline|corpses|all> [radius]` — Clean up orphan bodies or corpses.

### Custom Player Attributes (`/attribute`)
Ready for RPG classes, custom gear, Curios, and datapacks on `minecraft:player`:
* `revivemod:downed_duration_multiplier` (`1.0`, `0.1..5.0`)
* `revivemod:downed_timer_resistance` (`0.0`, `-2.0..0.85`)
* `revivemod:revive_speed_multiplier` (`1.0`, `0.1..5.0`)
* `revivemod:revived_speed_multiplier` (`1.0`, `0.1..5.0`)
* `revivemod:trauma_duration_multiplier` (`1.0`, `0.1..5.0`)
* `revivemod:trauma_resistance` (`0.0`, `-1.0..1.0`)
* `revivemod:treatment_efficacy_multiplier` (`1.0`, `0.2..3.0`)
* `revivemod:downed_crawl_speed_multiplier` (`1.0`, `0.1..3.0`)
* `revivemod:downed_climb_speed_multiplier` (`1.0`, `0.25..3.0`)
* `revivemod:downed_health_bonus` (`0.0`, `-4.0..20.0`)
* `revivemod:self_revive_window_bonus` (`0.0`, `-0.5..1.0`)
* `revivemod:body_weight` (`1.0`, `0.3..3.0`)

---

## Optional Mod Compatibility

All integrations are **100% optional** and activate automatically when detected:

* **Curios API** — Enables optional artifacts, Curios equipment slots, and the expandable Curios drawer in corpses.
* **Customizable Player Models (CPM)** — Automatic vanilla-model animation bridge (configurable in Client settings).
* **EasyKeybind** — Prevents radial menu conflicts during active Self-Revive QTEs while keeping radials working everywhere else.
* **First-Person Model** — Avoids duplicate first-person body meshes automatically.
* **Corpse (henkelmax)** — Auto-disables Revive Mod's native corpse if you prefer using the external Corpse mod.
* **Iris Shaders & Sound Physics Remastered** — Safe automatic fallbacks for `Severe` vision shader and audio muffling.
* **Addon Ready (Public API v1.0):** Exposes `NeoForge.EVENT_BUS` lifecycle/crime-scene events and public APIs (`ReviveModApi`, `ReviveTraumaApi`, `ReviveForensicsApi`, `ReviveCorpseApi`, `ReviveCorpseSceneApi`) for Medical and Investigation RP addons with zero Mixins.

---

## Default Controls

* **`[R]`** — Turn Over (`Supine` <-> `Prone`) / Exit `Cramped`
* **`[V]`** *(or Hold Right-Click)* — Revive Ally / Start & Hit Self-Revive QTE
* **`[Space]`** — Climb 1-Block Ledge while downed / Surface in water
* **`[H]`** — Open First Aid Manual / Inspect Traumas
* **`[G]`** *(Hold)* — Give Up
* **`[C]`** — Pick Up / Set Down (`Shift + Hold [C]` to Charge & Throw)
* **`[X]`** — Swap Carry Mode (`Princess Carry` <-> `Piggyback`)

---

*Built with Kotlin for NeoForge 1.21.1 • MIT License • Full developer documentation available on GitHub.*
