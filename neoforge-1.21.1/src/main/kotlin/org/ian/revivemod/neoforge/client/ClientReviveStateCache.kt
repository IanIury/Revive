package org.ian.revivemod.neoforge.client

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.flare.ActiveFlare
import org.ian.revivemod.common.model.ClimbDirection
import org.ian.revivemod.common.model.ClimbState
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.FallTransitionType
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.model.PreFallState
import org.ian.revivemod.common.state.BackCrawlState
import org.ian.revivemod.common.state.GiveUpState
import org.ian.revivemod.common.state.LedgeClimbState
import org.ian.revivemod.common.state.ProneCrawlState
import org.ian.revivemod.common.state.QteAttemptOutcome
import org.ian.revivemod.common.state.SelfReviveQteController
import org.ian.revivemod.common.state.SelfReviveQteState
import org.ian.revivemod.neoforge.network.SyncCarrySessionPayload
import org.ian.revivemod.neoforge.network.SyncCorpseForensicsPayload
import org.ian.revivemod.neoforge.network.SyncDebugPosePayload
import org.ian.revivemod.neoforge.network.SyncReviveSessionPayload
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class ClientRollClock(
    val serverStartTick: Long,
    val clientStartGameTime: Long,
    val durationTicks: Int,
    val fromPosture: DownedPosture,
    val targetPosture: DownedPosture
)

data class ClientFallClock(
    val serverStartTick: Long,
    val clientStartGameTime: Long,
    val durationTicks: Int,
    val transitionType: FallTransitionType = FallTransitionType.BACKWARD_DROP,
    val preFallState: PreFallState = PreFallState.STANDING,
    val initialYawDegrees: Double = 0.0
)

/**
 * Smooth frame-rate-independent progress clock for Carry pickup & swap transitions so the carried
 * player's 1st-person camera and coupled rig move at full FPS without 20Hz tick stair-stepping.
 */
data class ClientCarryProgressClock(
    var prevPickup: Double,
    var targetPickup: Double,
    var prevSwap: Double,
    var targetSwap: Double,
    var lastUpdateNanos: Long
) {
    fun smoothedPickup(nowNanos: Long = System.nanoTime()): Double {
        if (targetPickup >= 0.999) return 1.0
        val t = ((nowNanos - lastUpdateNanos) / 50_000_000.0).coerceIn(0.0, 1.0)
        return prevPickup + (targetPickup - prevPickup) * t
    }

    fun smoothedSwap(nowNanos: Long = System.nanoTime()): Double {
        if (targetSwap >= 0.999) return 1.0
        val t = ((nowNanos - lastUpdateNanos) / 50_000_000.0).coerceIn(0.0, 1.0)
        return prevSwap + (targetSwap - prevSwap) * t
    }
}

data class ClientDropBackClock(
    val serverStartTick: Long,
    val clientStartGameTime: Long,
    val durationTicks: Int,
    val fromProgress: Double
)

data class ClientCorpseDissolveClock(
    val clientStartGameTime: Long,
    val durationTicks: Int,
    val decompStageOrdinal: Int,
    var lastParticleTick: Long = -1L
)

/**
 * Client-side cache of synchronized [PlayerReviveState], active revive sessions,
 * continuous roll/fall/drop-back clocks, debug pose previews, synchronized server [ReviveConfigData],
 * and local prediction state. Never resets revive progress to 0% on local cancel/resume.
 */
object ClientReviveStateCache {
    private val states = ConcurrentHashMap<Int, PlayerReviveState>()
    private val sessionsByTarget = ConcurrentHashMap<UUID, SyncReviveSessionPayload>()
    private val carrySessionsByCarrier = ConcurrentHashMap<UUID, SyncCarrySessionPayload>()
    private val carryProgressClocks = ConcurrentHashMap<UUID, ClientCarryProgressClock>()
    private val lastTargetProgress = ConcurrentHashMap<UUID, Double>()
    private val debugPoses = ConcurrentHashMap<Int, SyncDebugPosePayload>()
    private val rollClocks = ConcurrentHashMap<Int, ClientRollClock>()
    private val fallClocks = ConcurrentHashMap<Int, ClientFallClock>()
    private val dropBackClocks = ConcurrentHashMap<Int, ClientDropBackClock>()
    private val corpseDissolveClocks = ConcurrentHashMap<Int, ClientCorpseDissolveClock>()
    private val activeFlares = ConcurrentHashMap<UUID, ActiveFlare>()
    private val corpseForensics = ConcurrentHashMap<Int, SyncCorpseForensicsPayload>()

    fun putCorpseForensics(payload: SyncCorpseForensicsPayload) {
        corpseForensics[payload.corpseEntityId] = payload
    }

    fun getCorpseForensics(entityId: Int): SyncCorpseForensicsPayload? = corpseForensics[entityId]

    fun removeCorpseForensics(entityId: Int) {
        corpseForensics.remove(entityId)
    }

    fun updateTimerDelta(
        entityId: Int,
        remainingStageTicks: Int,
        maxStageTicks: Int,
        activeTimerReduction: Double
    ): PlayerReviveState? {
        val prev = states[entityId] ?: return null
        val updated = prev.copy(
            remainingStageTicks = remainingStageTicks,
            maxStageTicks = maxStageTicks,
            activeTimerReduction = activeTimerReduction
        )
        states[entityId] = updated
        return updated
    }

    fun putActiveFlare(flare: ActiveFlare) {
        activeFlares[flare.id] = flare
    }

    fun removeActiveFlare(id: UUID) {
        activeFlares.remove(id)
    }

    fun getActiveFlares(): Collection<ActiveFlare> = activeFlares.values

    fun startCorpseDissolve(entityId: Int, clientGameTime: Long, durationTicks: Int, decompStageOrdinal: Int) {
        corpseDissolveClocks[entityId] = ClientCorpseDissolveClock(
            clientStartGameTime = clientGameTime,
            durationTicks = durationTicks.coerceAtLeast(1),
            decompStageOrdinal = decompStageOrdinal
        )
    }

    fun getCorpseDissolve(entityId: Int): ClientCorpseDissolveClock? = corpseDissolveClocks[entityId]

    fun removeCorpseDissolve(entityId: Int) {
        corpseDissolveClocks.remove(entityId)
    }

    @Volatile
    var syncedConfig: ReviveConfigData = ReviveConfigData.DEFAULT

    @Volatile
    var lastDesiredMoveX: Double = 0.0

    @Volatile
    var lastDesiredMoveZ: Double = 0.0

    /** Pure W/S forward-backward impulse (`zza`), ignoring A/D strafe for camera-independent Back Crawl. */
    @Volatile
    var lastForwardImpulse: Double = 0.0

    /** Phase 7.5A: Captured Space/Shift inputs while downed in water for DownedWaterController. */
    @Volatile
    var lastWaterHoldingUp: Boolean = false

    @Volatile
    var lastWaterHoldingDown: Boolean = false

    @Volatile
    var canInflateLifeVestNow: Boolean = false

    @Volatile
    var localClimbState: ClimbState = ClimbState.IDLE

    @Volatile
    var localLedgeClimbState: LedgeClimbState = LedgeClimbState.IDLE

    @Volatile
    var availableLedgeDirection: ClimbDirection? = null

    @Volatile
    var localBackCrawlState: BackCrawlState = BackCrawlState.IDLE

    @Volatile
    var localProneCrawlState: ProneCrawlState = ProneCrawlState.IDLE

    /** Phase 4.9: Local Give Up hold state for responsive Dark Glass HUD progress bar. */
    @Volatile
    var localGiveUpState: GiveUpState = GiveUpState.IDLE

    @Volatile
    var localGiveUpNextStage: DownedStage? = null

    /** Phase 4.9/4.98: Local Self-Revive QTE state synchronized with monotonic nanosecond clock. */
    @Volatile
    var localQteState: SelfReviveQteState = SelfReviveQteState.IDLE

    @Volatile
    var localQteStageStartNanos: Long = 0L

    @Volatile
    var localQteFlashOutcome: QteAttemptOutcome = QteAttemptOutcome.NONE

    @Volatile
    var localQteFlashUntilNanos: Long = 0L

    @Volatile
    var localQteLastSnapshot: SelfReviveQteState = SelfReviveQteState.IDLE

    fun currentLocalQteCursorPos(nowNanos: Long = System.nanoTime()): Double {
        val qte = localQteState
        if (!qte.active) return qte.cursorPos
        val elapsedSec = ((nowNanos - localQteStageStartNanos) / 1_000_000_000.0).coerceAtLeast(0.0)
        return SelfReviveQteController.evaluateCursorPos(qte, elapsedSec)
    }

    fun applySyncedQte(
        state: SelfReviveQteState,
        outcome: QteAttemptOutcome,
        nowNanos: Long = System.nanoTime()
    ) {
        if (state.active) {
            localQteState = state
            localQteStageStartNanos = nowNanos
            localQteLastSnapshot = state
        } else {
            if (localQteState.active) {
                localQteLastSnapshot = localQteState.copy(cursorPos = currentLocalQteCursorPos(nowNanos))
            }
            localQteState = SelfReviveQteState.IDLE
            localQteStageStartNanos = 0L
        }
        if (outcome != QteAttemptOutcome.NONE) {
            localQteFlashOutcome = outcome
            val flashDurationMs = when (outcome) {
                QteAttemptOutcome.HIT_STAGE -> 260L
                QteAttemptOutcome.LUCK_SAVED -> 450L
                QteAttemptOutcome.FAILED_ESCALATED -> 420L
                QteAttemptOutcome.SUCCESS_REVIVED -> 320L
                QteAttemptOutcome.NONE -> 0L
            }
            localQteFlashUntilNanos = nowNanos + flashDurationMs * 1_000_000L
        }
    }

    /** True when the player is in CRAMPED and adjacent space is clear enough to unfold to PRONE with [R]. */
    @Volatile
    var canExitCrampedNow: Boolean = false

    /** True when in singleplayer or alone on the server (used for SINGLEPLAYER_ONLY Self-Revive QTE mode). */
    @Volatile
    var localIsSoloWorld: Boolean = false

    /** Client gameTime until which the brief `100% Reanimado!` confirmation badge stays visible (~1.5s = 30 ticks). */
    @Volatile
    var reviveSuccessBannerUntilTick: Long = -1L

    /** Phase 5.8: Local charged carry-throw UI indicator (`Shift + Hold C`). */
    @Volatile
    var localChargingThrow: Boolean = false

    @Volatile
    var localThrowCharge: Float = 0f

    fun put(entityId: Int, state: PlayerReviveState, clientGameTime: Long = 0L) {
        states[entityId] = state

        // Continuous roll clock (never reset while same serverStartTick is active)
        if (state.isDowned && state.roll.active && state.roll.durationTicks > 0) {
            val existing = rollClocks[entityId]
            if (existing == null || existing.serverStartTick != state.roll.startTick) {
                rollClocks[entityId] = ClientRollClock(
                    serverStartTick = state.roll.startTick,
                    clientStartGameTime = clientGameTime - state.roll.elapsedTicks.toLong(),
                    durationTicks = state.roll.durationTicks,
                    fromPosture = state.roll.fromPosture,
                    targetPosture = state.roll.targetPosture
                )
            }
        } else {
            rollClocks.remove(entityId)
        }

        // Continuous fall clock (carrying contextual FallTransitionType, PreFallState, and initialYawDegrees)
        if (state.isDowned && state.fall.active && state.fall.durationTicks > 0) {
            val existing = fallClocks[entityId]
            if (existing == null || existing.serverStartTick != state.fall.startTick) {
                fallClocks[entityId] = ClientFallClock(
                    serverStartTick = state.fall.startTick,
                    clientStartGameTime = clientGameTime - state.fall.elapsedTicks.toLong(),
                    durationTicks = state.fall.durationTicks,
                    transitionType = state.fall.transitionType,
                    preFallState = state.fall.preFallState,
                    initialYawDegrees = state.fall.initialYawDegrees
                )
            }
        } else {
            fallClocks.remove(entityId)
        }

        // Continuous fast drop-back clock
        if (state.isDowned && state.dropBack.active && state.dropBack.durationTicks > 0) {
            val existing = dropBackClocks[entityId]
            if (existing == null || existing.serverStartTick != state.dropBack.startTick) {
                dropBackClocks[entityId] = ClientDropBackClock(
                    serverStartTick = state.dropBack.startTick,
                    clientStartGameTime = clientGameTime - state.dropBack.elapsedTicks.toLong(),
                    durationTicks = state.dropBack.durationTicks,
                    fromProgress = state.dropBack.fromProgress
                )
            }
        } else {
            dropBackClocks.remove(entityId)
        }
    }

    fun get(entityId: Int): PlayerReviveState =
        states[entityId] ?: PlayerReviveState.initial()

    fun getRollClock(entityId: Int): ClientRollClock? = rollClocks[entityId]

    fun getFallClock(entityId: Int): ClientFallClock? = fallClocks[entityId]

    fun getDropBackClock(entityId: Int): ClientDropBackClock? = dropBackClocks[entityId]

    fun remove(entityId: Int) {
        states.remove(entityId)
        debugPoses.remove(entityId)
        rollClocks.remove(entityId)
        fallClocks.remove(entityId)
        dropBackClocks.remove(entityId)
        corpseDissolveClocks.remove(entityId)
        corpseForensics.remove(entityId)
    }

    fun putSession(
        payload: SyncReviveSessionPayload,
        clientGameTime: Long = 0L,
        localPlayerEntityId: Int = -1
    ) {
        if (payload.removed) {
            val prevSession = sessionsByTarget.remove(payload.targetUuid)
            lastTargetProgress.remove(payload.targetUuid)
            if (payload.completedSuccess && localPlayerEntityId >= 0) {
                val localWasParticipant = payload.targetEntityId == localPlayerEntityId ||
                    (prevSession != null && (prevSession.targetEntityId == localPlayerEntityId ||
                        localPlayerEntityId in prevSession.helperEntityIds))
                if (localWasParticipant) {
                    reviveSuccessBannerUntilTick = clientGameTime + 30L
                }
            }
        } else {
            // Guard against 0% progress flicker when resuming an already-progressed session
            val prev = lastTargetProgress[payload.targetUuid] ?: 0.0
            val resolvedProgress = if (payload.progress <= 0.001 && prev > 0.05) prev else payload.progress
            val sanitized = if (resolvedProgress != payload.progress) payload.copy(progress = resolvedProgress) else payload
            sessionsByTarget[payload.targetUuid] = sanitized
            lastTargetProgress[payload.targetUuid] = sanitized.progress
        }
    }

    /** Defensive cleanup when a target entity (e.g. `OfflineDownedEntity`) leaves the client level. */
    fun removeSessionByTargetEntityId(entityId: Int): Boolean {
        val matchingKey = sessionsByTarget.entries.firstOrNull { it.value.targetEntityId == entityId }?.key ?: return false
        sessionsByTarget.remove(matchingKey)
        lastTargetProgress.remove(matchingKey)
        return true
    }

    /**
     * Immediately detaches [helperEntityId] from local helper slots for 0-delay movement release,
     * while preserving the target session's `progress` until the server sends the authoritative
     * transition (`HALF_KNEELING` / `DropBackState` / `removed`) — zero 0% flicker!
     */
    fun detachHelperLocally(helperEntityId: Int) {
        for ((targetUuid, session) in sessionsByTarget) {
            if (session.helperSlots.any { it.entityId == helperEntityId }) {
                val remaining = session.helperSlots.filterNot { it.entityId == helperEntityId }
                sessionsByTarget[targetUuid] = session.copy(helperSlots = remaining)
            }
        }
    }

    fun getSessionByTarget(targetUuid: UUID): SyncReviveSessionPayload? =
        sessionsByTarget[targetUuid]

    fun getSessionByTargetEntityId(entityId: Int): SyncReviveSessionPayload? =
        sessionsByTarget.values.firstOrNull { it.targetEntityId == entityId }

    fun getSessionForHelper(helperUuid: UUID): SyncReviveSessionPayload? =
        sessionsByTarget.values.firstOrNull { helperUuid in it.helperUuids }

    fun getSessionForHelperEntityId(entityId: Int): SyncReviveSessionPayload? =
        sessionsByTarget.values.firstOrNull { entityId in it.helperEntityIds }

    fun putDebugPose(payload: SyncDebugPosePayload) {
        if (payload.active) {
            debugPoses[payload.entityId] = payload
        } else {
            debugPoses.remove(payload.entityId)
        }
    }

    fun getDebugPose(entityId: Int): SyncDebugPosePayload? = debugPoses[entityId]

    fun putCarrySession(payload: SyncCarrySessionPayload) {
        if (payload.removed) {
            carrySessionsByCarrier.remove(payload.carrierUuid)
            carryProgressClocks.remove(payload.carrierUuid)
            carrySessionsByCarrier.entries.removeIf { it.value.carriedUuid == payload.carriedUuid }
        } else {
            val prev = carrySessionsByCarrier[payload.carrierUuid]
            val now = System.nanoTime()
            val prevPick = prev?.pickupProgress ?: payload.pickupProgress
            val prevSwap = if (prev != null && prev.mode == payload.mode) prev.swapProgress else 0.0
            carryProgressClocks[payload.carrierUuid] = ClientCarryProgressClock(
                prevPickup = if (payload.pickupProgress < prevPick) payload.pickupProgress else prevPick,
                targetPickup = payload.pickupProgress,
                prevSwap = if (payload.swapProgress < prevSwap) payload.swapProgress else prevSwap,
                targetSwap = payload.swapProgress,
                lastUpdateNanos = now
            )
            carrySessionsByCarrier[payload.carrierUuid] = payload
        }
    }

    fun getSmoothedCarryProgress(session: SyncCarrySessionPayload): Pair<Double, Double> {
        val clock = carryProgressClocks[session.carrierUuid] ?: return session.pickupProgress to session.swapProgress
        val now = System.nanoTime()
        return clock.smoothedPickup(now) to clock.smoothedSwap(now)
    }

    fun getCarryByCarrierEntityId(entityId: Int): SyncCarrySessionPayload? =
        carrySessionsByCarrier.values.firstOrNull { !it.removed && it.carrierEntityId == entityId }

    fun getCarryByCarriedEntityId(entityId: Int): SyncCarrySessionPayload? =
        carrySessionsByCarrier.values.firstOrNull { !it.removed && it.carriedEntityId == entityId }

    fun allActiveCarrySessions(): Collection<SyncCarrySessionPayload> =
        carrySessionsByCarrier.values

    fun isInAnyCarrySession(entityId: Int): Boolean =
        carrySessionsByCarrier.values.any { !it.removed && (it.carrierEntityId == entityId || it.carriedEntityId == entityId) }

    fun removeCarryByEntityId(entityId: Int) {
        carrySessionsByCarrier.entries.removeIf {
            it.value.carrierEntityId == entityId || it.value.carriedEntityId == entityId
        }
    }

    fun clear() {
        states.clear()
        sessionsByTarget.clear()
        carrySessionsByCarrier.clear()
        carryProgressClocks.clear()
        lastTargetProgress.clear()
        debugPoses.clear()
        rollClocks.clear()
        fallClocks.clear()
        dropBackClocks.clear()
        corpseDissolveClocks.clear()
        activeFlares.clear()
        corpseForensics.clear()
        syncedConfig = ReviveConfigData.DEFAULT
        lastDesiredMoveX = 0.0
        lastDesiredMoveZ = 0.0
        lastForwardImpulse = 0.0
        lastWaterHoldingUp = false
        lastWaterHoldingDown = false
        canInflateLifeVestNow = false
        localClimbState = ClimbState.IDLE
        localLedgeClimbState = LedgeClimbState.IDLE
        availableLedgeDirection = null
        localBackCrawlState = BackCrawlState.IDLE
        localProneCrawlState = ProneCrawlState.IDLE
        localGiveUpState = GiveUpState.IDLE
        localGiveUpNextStage = null
        localQteState = SelfReviveQteState.IDLE
        localQteStageStartNanos = 0L
        localQteFlashOutcome = QteAttemptOutcome.NONE
        localQteFlashUntilNanos = 0L
        localQteLastSnapshot = SelfReviveQteState.IDLE
        canExitCrampedNow = false
        localIsSoloWorld = false
        reviveSuccessBannerUntilTick = -1L
        localChargingThrow = false
        localThrowCharge = 0f
    }
}
