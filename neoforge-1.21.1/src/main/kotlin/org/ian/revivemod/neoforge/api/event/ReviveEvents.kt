package org.ian.revivemod.neoforge.api.event

import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.Event
import net.neoforged.bus.api.ICancellableEvent
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.forensics.ForensicWeaponClass
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.trauma.ActiveTraumaEntry
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity

/**
 * Base class for all ReviveMod v1.0 public lifecycle & crime-scene events posted on `NeoForge.EVENT_BUS`.
 * Allows Medical RP, Investigation/Mystery RP, Magic, and Dungeon addons to extend ReviveMod with ZERO Mixins.
 */
sealed class ReviveModEvent : Event()

/**
 * Fired BEFORE lethal damage puts [player] into a downed state.
 * Canceling this event prevents ReviveMod from downing the player (e.g. automatic defibrillator / totem mod).
 * Listeners may mutate [targetStage], [entryHealth], and [weaponClass].
 */
class PlayerDownedPreEvent(
    val player: ServerPlayer,
    val source: DamageSource,
    var targetStage: DownedStage,
    var entryHealth: Float,
    var weaponClass: ForensicWeaponClass
) : ReviveModEvent(), ICancellableEvent

/**
 * Fired AFTER [player] has entered a downed state (ideal for crime-scene blood pools / initial clues).
 */
class PlayerDownedPostEvent(
    val player: ServerPlayer,
    val source: DamageSource,
    val stage: DownedStage,
    val posture: DownedPosture,
    val hitRegion: BodyRegion,
    val weaponClass: ForensicWeaponClass,
    val position: Vec3
) : ReviveModEvent()

/**
 * Fired BEFORE a downed player escalates from [fromStage] to [toStage] (by damage, timeout, or give-up).
 * Canceling prevents escalation (e.g. active life-support / stabilization device).
 */
class StageEscalatedPreEvent(
    val player: ServerPlayer,
    val fromStage: DownedStage,
    var toStage: DownedStage,
    val byTimeout: Boolean,
    val source: DamageSource?
) : ReviveModEvent(), ICancellableEvent

/**
 * Fired on downed server ticks so medical devices / IV drips / drugs can dynamically scale bleedout speed
 * via [speedMultiplier] without mutating permanent player attributes.
 */
class DownedTimerTickEvent(
    val player: ServerPlayer,
    val stage: DownedStage,
    var speedMultiplier: Double
) : ReviveModEvent()

/**
 * Fired when [helper] attempts to start reviving [target].
 * Canceling blocks revive start (e.g. Medical RP mod requiring a Medic profession or defibrillator for `SEVERE`).
 */
class ReviveStartEvent(
    val target: LivingEntity,
    val helper: ServerPlayer,
    val targetStage: DownedStage
) : ReviveModEvent(), ICancellableEvent

/**
 * Fired while an active revive session progresses (`LIFTING` phase).
 * Listeners can scale [speedMultiplier] dynamically (e.g. surgical minigame / medical kit bonus).
 */
class ReviveTickEvent(
    val target: LivingEntity,
    val helpers: List<ServerPlayer>,
    val targetStage: DownedStage,
    val progress: Double,
    var speedMultiplier: Double
) : ReviveModEvent()

/**
 * Fired after a revive completes and [target] returns to `ALIVE`.
 */
class ReviveCompleteEvent(
    val target: LivingEntity,
    val helpers: List<ServerPlayer>,
    val revivedFromStage: DownedStage,
    val restoredHealth: Float
) : ReviveModEvent()

/**
 * Fired BEFORE a trauma is added or stacked onto [player].
 * Canceling prevents the trauma; listeners may mutate [definitionId], [severity], [region], and [durationTicks].
 */
class TraumaAppliedPreEvent(
    val player: ServerPlayer,
    var definitionId: String,
    var severity: TraumaSeverity,
    var region: BodyRegion,
    var durationTicks: Int
) : ReviveModEvent(), ICancellableEvent

/**
 * Fired BEFORE a medical treatment is applied to [trauma] on [patient] (by self, [healer], item, or bed).
 * Canceling blocks the treatment; listeners may adjust [reductionFraction].
 */
class TraumaTreatedPreEvent(
    val patient: ServerPlayer,
    val healer: ServerPlayer?,
    val trauma: ActiveTraumaEntry,
    val treatmentId: ResourceLocation,
    val toolStack: ItemStack,
    var reductionFraction: Double
) : ReviveModEvent(), ICancellableEvent

/**
 * Fired BEFORE a Spectator (GM3) [target] is resurrected back into [corpse].
 * Canceling blocks resurrection; listeners may adjust [initialStage] and [bypassChecks].
 */
class CorpseResurrectPreEvent(
    val corpse: PlayerCorpseEntity,
    val target: ServerPlayer,
    val executor: ServerPlayer?,
    var initialStage: DownedStage,
    var bypassChecks: Boolean
) : ReviveModEvent(), ICancellableEvent

/**
 * Crime-scene trace event fired (throttled every >= 0.75 blocks moved) while a downed player drags,
 * crawls, or climbs, enabling Investigation mods to leave blood trails or drag marks automatically.
 */
class DownedMovementTraceEvent(
    val player: ServerPlayer,
    val stage: DownedStage,
    val posture: DownedPosture,
    val fromPos: Vec3,
    val toPos: Vec3
) : ReviveModEvent()

/**
 * Crime-scene & rescue event fired whenever a carry session starts, swaps mode, drops, or throws.
 */
class CarryLifecycleEvent(
    val carrier: ServerPlayer,
    val carried: LivingEntity,
    val action: Action,
    val mode: CarryMode,
    val position: Vec3
) : ReviveModEvent() {
    enum class Action {
        PICKED_UP,
        MODE_SWAPPED,
        DROPPED,
        THROWN
    }
}

/**
 * Fired when a [PlayerCorpseEntity] spawns in the world (either from real death or via `ReviveCorpseSceneApi`).
 */
class CorpseSpawnedEvent(
    val corpse: PlayerCorpseEntity,
    val deadPlayer: ServerPlayer?,
    val isStagedScene: Boolean
) : ReviveModEvent()

/**
 * Fired right before a [PlayerCorpseEntity] begins dust dissolution (expiration, empty cap, or anti-spam).
 */
class CorpseDissolvingEvent(
    val corpse: PlayerCorpseEntity,
    val reason: String
) : ReviveModEvent()
