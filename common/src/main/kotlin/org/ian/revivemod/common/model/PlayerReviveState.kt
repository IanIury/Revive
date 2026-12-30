package org.ian.revivemod.common.model

import org.ian.revivemod.common.damage.DamageLedger
import org.ian.revivemod.common.forensics.EmbeddedProjectile
import org.ian.revivemod.common.forensics.ForensicEventRecord
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.PendingTraumaTrigger

/**
 * Full persistent and network-synchronized revive state of a single player.
 */
data class PlayerReviveState(
    val stage: DownedStage = DownedStage.ALIVE,
    val posture: DownedPosture = DownedPosture.SUPINE,
    val remainingStageTicks: Int = 0,
    val maxStageTicks: Int = 0,
    val stageTimerAccumulator: Double = 0.0,
    val activeTimerReduction: Double = 0.0,
    val traumaDurationReductionApplied: Double = 0.0,
    val canExitCramped: Boolean = false,
    val canClimbFromCramped: Boolean = false,
    val fallDirection: Vec3d = Vec3d.ZERO,
    val bodyYaw: Double = 0.0,
    val fall: FallTransitionState = FallTransitionState.NONE,
    val dropBack: DropBackState = DropBackState.NONE,
    val roll: RollState = RollState.IDLE,
    val climb: ClimbState = ClimbState.IDLE,
    val tightTurnActive: Boolean = false,
    val checkpointProgress: Double = 0.0,
    val checkpointReached: Boolean = false,
    val selfStandingUp: Boolean = false,
    val lastTransitionTick: Long = -1L,
    val trauma: TraumaState = TraumaState.NONE,
    val activeTraumas: ActiveTraumas = ActiveTraumas.EMPTY,
    val pendingTraumaRegion: BodyRegion = BodyRegion.TORSO,
    val pendingTraumaTriggers: List<PendingTraumaTrigger> = emptyList(),
    val extraTraumaSeverityBonus: Int = 0,
    val relapse: RelapseState = RelapseState.NONE,
    val incidentLog: DownedIncidentLog = DownedIncidentLog.EMPTY,
    val damageLedger: DamageLedger = DamageLedger.EMPTY,
    val embeddedProjectiles: List<EmbeddedProjectile> = emptyList(),
    val forensicEvents: List<ForensicEventRecord> = emptyList(),
    /** Phase 7.5A: True when the player's equipped Life Vest has been inflated in water (keeps floating even in SEVERE). */
    val lifeVestInflated: Boolean = false,
    /** Phase 7.8: Admin RP override that completely freezes the downed countdown/escalation timer without needing a helper. */
    val timerFrozen: Boolean = false
) {
    fun addEmbeddedProjectile(proj: EmbeddedProjectile): PlayerReviveState {
        val next = (embeddedProjectiles + proj).takeLast(EmbeddedProjectile.MAX_EMBEDDED_PER_BODY)
        return copy(embeddedProjectiles = next)
    }

    fun recordForensicEvent(event: ForensicEventRecord): PlayerReviveState =
        copy(forensicEvents = (forensicEvents + event).takeLast(12))
    /** Returns [activeTraumas], transparently promoting a legacy single [trauma] if present. */
    fun resolvedActiveTraumas(): ActiveTraumas = when {
        activeTraumas.hasAny -> activeTraumas
        trauma.active -> ActiveTraumas.fromLegacyTraumaState(trauma)
        else -> ActiveTraumas.EMPTY
    }

    val hasAnyTrauma: Boolean
        get() = activeTraumas.hasAny || trauma.active

    val isDowned: Boolean
        get() = stage.isDowned

    val isFalling: Boolean
        get() = fall.active

    val fallProgress: Double
        get() = fall.progress

    val isDroppingBack: Boolean
        get() = dropBack.active

    val isRolling: Boolean
        get() = roll.active

    val rollProgress: Double
        get() = roll.progress

    val rollCooldownTicks: Int
        get() = roll.cooldownTicks

    val isClimbing: Boolean
        get() = climb.active

    val isHalfKneeling: Boolean
        get() = isDowned && posture == DownedPosture.HALF_KNEELING

    val isCramped: Boolean
        get() = isDowned && posture == DownedPosture.CRAMPED

    val stageProgressRatio: Double
        get() = when {
            !isDowned -> 1.0
            maxStageTicks <= 0 -> 0.0
            else -> (remainingStageTicks.toDouble() / maxStageTicks.toDouble()).coerceIn(0.0, 1.0)
        }

    companion object {
        val INITIAL = PlayerReviveState()

        fun initial(): PlayerReviveState = INITIAL
    }
}
