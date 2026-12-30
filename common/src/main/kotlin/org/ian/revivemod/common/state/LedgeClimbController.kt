package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.BoundingBox3d
import org.ian.revivemod.common.math.DownedBoundingBoxCalculator
import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.ClimbDirection
import org.ian.revivemod.common.model.ClimbHitboxPhase
import org.ian.revivemod.common.model.ClimbState
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import kotlin.math.abs

enum class LedgeClimbPhase {
    IDLE,
    PULLING_UP,
    COMMITTED,
    CANCEL_DROPPING
}

/**
 * Pure Kotlin state for the dedicated-key 3-direction (`FORWARD`, `LEFT`, `RIGHT`) 1-block ledge climb
 * with 3-phase dynamic hitbox (`0..15%` -> `15..65%` vertical `0.6x1.25x0.6` -> `65..100%` PRONE on top),
 * CRAMPED pit-exit climbing, 55% commit point, and rapid drop-back on early cancel.
 */
data class LedgeClimbState(
    val phase: LedgeClimbPhase = LedgeClimbPhase.IDLE,
    val direction: ClimbDirection = ClimbDirection.FORWARD,
    val progress: Double = 0.0,
    val cancelDropProgress: Double = 0.0,
    val cancelledFromProgress: Double = 0.0,
    val startX: Double = 0.0,
    val startY: Double = 0.0,
    val startZ: Double = 0.0,
    val targetX: Double = 0.0,
    val targetY: Double = 0.0,
    val targetZ: Double = 0.0,
    val dirX: Double = 0.0,
    val dirZ: Double = 0.0,
    val fromCramped: Boolean = false
) {
    val active: Boolean get() = phase != LedgeClimbPhase.IDLE
    val isCommitted: Boolean get() = phase == LedgeClimbPhase.COMMITTED
    val isCancelDropping: Boolean get() = phase == LedgeClimbPhase.CANCEL_DROPPING

    val hitboxPhase: ClimbHitboxPhase
        get() = LedgeClimbController.resolveHitboxPhase(
            progress = if (isCancelDropping) cancelledFromProgress * (1.0 - cancelDropProgress) else progress,
            active = active
        )

    fun toClimbState(): ClimbState = if (!active) {
        ClimbState.IDLE
    } else {
        ClimbState(
            active = true,
            progress = progress,
            startY = startY,
            targetY = targetY,
            dirX = dirX,
            dirZ = dirZ,
            graceTicksRemaining = 0,
            direction = direction,
            committed = isCommitted,
            cancelDropping = isCancelDropping,
            cancelDropProgress = cancelDropProgress,
            cancelledFromProgress = cancelledFromProgress,
            fromCramped = fromCramped,
            hitboxPhase = hitboxPhase
        )
    }

    companion object {
        val IDLE = LedgeClimbState()
    }
}

/**
 * Output of a single [LedgeClimbController.tick] evaluation.
 */
data class LedgeClimbTickResult(
    val state: LedgeClimbState,
    val desiredX: Double? = null,
    val desiredY: Double? = null,
    val desiredZ: Double? = null,
    val started: Boolean = false,
    val justCommitted: Boolean = false,
    val completed: Boolean = false,
    val cancelDropStarted: Boolean = false,
    val cancelled: Boolean = false
)

/**
 * Pure Kotlin controller for dedicated-key 1-block ledge climbing (Phase 4.9):
 *
 * - **Allowed Postures:** `PRONE` and `CRAMPED` (exiting 1-block pits directly to `PRONE` on top!)
 *   in enabled stages (`LIGHT` if `allowClimbInLightProne`, `MEDIUM` if `allowClimbInMedium`; never `SEVERE`).
 * - **3-Phase Dynamic Hitbox:**
 *   - Phase 1 (`0% -> 15%`): `PREPARE_LYING` (ground approach & planting hands on upper edge).
 *   - Phase 2 (`15% -> 65%`, commit at `55%`): `WALL_COMPACT_VERTICAL` (`0.60 x 1.25 x 0.60`) hugging the vertical block face.
 *   - Phase 3 (`65% -> 100%`): `TOP_SETTLE_PRONE` (`1.65 x 0.60 x 0.50`) settling flush on top of the block.
 */
object LedgeClimbController {
    const val DEFAULT_COMMIT_THRESHOLD: Double = 0.55
    const val PHASE1_PREPARE_END: Double = 0.15
    const val PHASE2_WALL_END: Double = 0.65
    const val WALL_COMPACT_WIDTH: Double = 0.60
    const val WALL_COMPACT_HEIGHT: Double = 1.25

    const val CANCEL_DROP_DURATION_TICKS: Int = 6
    const val MAX_LEDGE_HEIGHT: Double = 1.05
    const val MIN_LEDGE_HEIGHT: Double = 0.20
    const val TOP_SETTLE_CLEARANCE: Double = 0.04

    fun canStartClimb(
        stage: DownedStage,
        posture: DownedPosture,
        config: ReviveConfigData
    ): Boolean {
        if (posture != DownedPosture.PRONE && posture != DownedPosture.CRAMPED) return false
        return when (stage) {
            DownedStage.LIGHT -> config.allowClimbInLightProne
            DownedStage.MEDIUM -> config.allowClimbInMedium
            DownedStage.SEVERE, DownedStage.ALIVE -> false
        }
    }

    /** Consolidated alias used across server movement validation and climb initiation. */
    fun canClimb(
        stage: DownedStage,
        posture: DownedPosture,
        config: ReviveConfigData
    ): Boolean = canStartClimb(stage, posture, config)

    fun resolveHitboxPhase(progress: Double, active: Boolean): ClimbHitboxPhase {
        if (!active) return ClimbHitboxPhase.PREPARE_LYING
        val p = progress.coerceIn(0.0, 1.0)
        return when {
            p < PHASE1_PREPARE_END -> ClimbHitboxPhase.PREPARE_LYING
            p < PHASE2_WALL_END -> ClimbHitboxPhase.WALL_COMPACT_VERTICAL
            else -> ClimbHitboxPhase.TOP_SETTLE_PRONE
        }
    }

    /**
     * Computes the active 3-phase climb bounding box:
     * - Phase 1 (`0..15%`): full lying box (or compact `CRAMPED` box if climbing out of a 1x1 pit).
     * - Phase 2 (`15..65%`): vertical compact box (`0.60 x 1.25 x 0.60`) hugging the block face.
     * - Phase 3 (`65..100%`): full `PRONE` box (`1.65 x 0.60 x 0.50`) on top (caller checks collisions before expanding!).
     */
    fun hitboxForPhase(
        centerX: Double,
        centerY: Double,
        centerZ: Double,
        bodyYaw: Double,
        phase: ClimbHitboxPhase,
        fromCramped: Boolean = false,
        scale: Double = 1.0
    ): BoundingBox3d {
        val s = ScaleAwareMetrics.clampScale(scale)
        return when (phase) {
            ClimbHitboxPhase.PREPARE_LYING -> if (fromCramped) {
                DownedBoundingBoxCalculator.calculateCramped(centerX, centerY, centerZ, bodyYaw, scale = s)
            } else {
                DownedBoundingBoxCalculator.calculate(centerX, centerY, centerZ, bodyYaw, scale = s)
            }

            ClimbHitboxPhase.WALL_COMPACT_VERTICAL -> {
                val half = WALL_COMPACT_WIDTH * s * 0.5
                BoundingBox3d(
                    minX = centerX - half,
                    minY = centerY,
                    minZ = centerZ - half,
                    maxX = centerX + half,
                    maxY = centerY + WALL_COMPACT_HEIGHT * s,
                    maxZ = centerZ + half,
                    alignedAxis = DownedBoundingBoxCalculator.axisForYaw(bodyYaw)
                )
            }

            ClimbHitboxPhase.TOP_SETTLE_PRONE ->
                DownedBoundingBoxCalculator.calculate(centerX, centerY, centerZ, bodyYaw, scale = s)
        }
    }

    /**
     * Classifies look direction relative to [bodyYawDegrees] into 3 climbable cones (`FORWARD`, `LEFT`, `RIGHT`),
     * returning `null` if looking backward toward the feet (`|relYaw| > 135°`).
     * When starting from `CRAMPED` (inside a 1x1 pit), any look direction maps cleanly to `FORWARD` along `lookYaw`!
     */
    fun resolveClimbDirection(
        bodyYawDegrees: Double,
        lookYawDegrees: Double,
        posture: DownedPosture = DownedPosture.PRONE
    ): ClimbDirection? {
        if (posture == DownedPosture.CRAMPED) {
            return ClimbDirection.FORWARD
        }
        val relYaw = Vec3d.normalizeYawDegrees(lookYawDegrees - bodyYawDegrees)
        return when {
            abs(relYaw) <= 45.0 -> ClimbDirection.FORWARD
            relYaw < -45.0 && relYaw >= -135.0 -> ClimbDirection.LEFT
            relYaw > 45.0 && relYaw <= 135.0 -> ClimbDirection.RIGHT
            else -> null
        }
    }

    fun worldDirectionFor(
        bodyYawDegrees: Double,
        direction: ClimbDirection,
        lookYawDegrees: Double = bodyYawDegrees,
        posture: DownedPosture = DownedPosture.PRONE
    ): Vec3d {
        if (posture == DownedPosture.CRAMPED) {
            return Vec3d.fromYawDegrees(lookYawDegrees)
        }
        val forward = Vec3d.fromYawDegrees(bodyYawDegrees)
        return when (direction) {
            ClimbDirection.FORWARD -> forward
            ClimbDirection.RIGHT -> forward.horizontalRight()
            ClimbDirection.LEFT -> -forward.horizontalRight()
        }
    }

    fun tick(
        current: LedgeClimbState,
        stage: DownedStage,
        posture: DownedPosture,
        bodyYawDegrees: Double,
        lookYawDegrees: Double,
        holdingClimbKey: Boolean,
        hasValidLedge: Boolean,
        ledgeHeight: Double,
        hasTopHeadroom: Boolean,
        currentX: Double,
        currentY: Double,
        currentZ: Double,
        targetTopX: Double,
        targetTopZ: Double,
        config: ReviveConfigData,
        interrupted: Boolean = false,
        climbSpeedMultiplier: Double = 1.0
    ): LedgeClimbTickResult {
        val commitThreshold = config.climbCommitThreshold.coerceIn(0.30, 0.85)
        val climbMult = climbSpeedMultiplier.coerceIn(0.25, 3.0)

        if (interrupted || !canStartClimb(stage, posture, config)) {
            return if (current.active) {
                LedgeClimbTickResult(state = LedgeClimbState.IDLE, cancelled = true)
            } else {
                LedgeClimbTickResult(state = LedgeClimbState.IDLE)
            }
        }

        return when (current.phase) {
            LedgeClimbPhase.IDLE -> {
                if (!holdingClimbKey || !hasValidLedge || !hasTopHeadroom) {
                    return LedgeClimbTickResult(state = LedgeClimbState.IDLE)
                }
                if (ledgeHeight < MIN_LEDGE_HEIGHT || ledgeHeight > MAX_LEDGE_HEIGHT) {
                    return LedgeClimbTickResult(state = LedgeClimbState.IDLE)
                }
                val direction = resolveClimbDirection(bodyYawDegrees, lookYawDegrees, posture)
                    ?: return LedgeClimbTickResult(state = LedgeClimbState.IDLE)
                val worldDir = worldDirectionFor(bodyYawDegrees, direction, lookYawDegrees, posture)
                val durationTicks = config.climbDurationTicks.coerceAtLeast(6)
                val firstProgress = (climbMult / durationTicks.toDouble()).coerceAtMost(1.0)
                val startedState = LedgeClimbState(
                    phase = LedgeClimbPhase.PULLING_UP,
                    direction = direction,
                    progress = firstProgress,
                    startX = currentX,
                    startY = currentY,
                    startZ = currentZ,
                    targetX = targetTopX,
                    targetY = currentY + ledgeHeight + TOP_SETTLE_CLEARANCE,
                    targetZ = targetTopZ,
                    dirX = worldDir.x,
                    dirZ = worldDir.z,
                    fromCramped = posture == DownedPosture.CRAMPED
                )
                val (dx, dy, dz) = interpolateClimbPosition(startedState, commitThreshold)
                LedgeClimbTickResult(
                    state = startedState,
                    desiredX = dx,
                    desiredY = dy,
                    desiredZ = dz,
                    started = true
                )
            }

            LedgeClimbPhase.PULLING_UP -> {
                if (!hasTopHeadroom || !holdingClimbKey) {
                    return startCancelDrop(current, commitThreshold)
                }

                val durationTicks = config.climbDurationTicks.coerceAtLeast(6)
                val nextProgress = (current.progress + climbMult / durationTicks.toDouble()).coerceAtMost(1.0)
                val crossedCommit = nextProgress >= commitThreshold
                val nextPhase = if (crossedCommit) LedgeClimbPhase.COMMITTED else LedgeClimbPhase.PULLING_UP
                val nextState = current.copy(phase = nextPhase, progress = nextProgress)

                if (nextProgress >= 1.0 - 1e-6) {
                    return LedgeClimbTickResult(
                        state = LedgeClimbState.IDLE,
                        desiredX = current.targetX,
                        desiredY = current.targetY,
                        desiredZ = current.targetZ,
                        justCommitted = crossedCommit,
                        completed = true
                    )
                }

                val (dx, dy, dz) = interpolateClimbPosition(nextState, commitThreshold)
                LedgeClimbTickResult(
                    state = nextState,
                    desiredX = dx,
                    desiredY = dy,
                    desiredZ = dz,
                    justCommitted = crossedCommit
                )
            }

            LedgeClimbPhase.COMMITTED -> {
                val durationTicks = config.climbDurationTicks.coerceAtLeast(6)
                val nextProgress = (current.progress + (1.15 * climbMult) / durationTicks.toDouble()).coerceAtMost(1.0)
                if (nextProgress >= 1.0 - 1e-6) {
                    return LedgeClimbTickResult(
                        state = LedgeClimbState.IDLE,
                        desiredX = current.targetX,
                        desiredY = current.targetY,
                        desiredZ = current.targetZ,
                        completed = true
                    )
                }
                val nextState = current.copy(progress = nextProgress)
                val (dx, dy, dz) = interpolateClimbPosition(nextState, commitThreshold)
                LedgeClimbTickResult(
                    state = nextState,
                    desiredX = dx,
                    desiredY = dy,
                    desiredZ = dz
                )
            }

            LedgeClimbPhase.CANCEL_DROPPING -> {
                val nextDrop = (current.cancelDropProgress + 1.0 / CANCEL_DROP_DURATION_TICKS.toDouble()).coerceAtMost(1.0)
                val gravity = nextDrop * nextDrop
                val peakPos = interpolateClimbPosition(
                    current.copy(progress = current.cancelledFromProgress),
                    commitThreshold
                )
                val desiredX = peakPos.first + (current.startX - peakPos.first) * gravity
                val desiredY = peakPos.second + (current.startY - peakPos.second) * gravity
                val desiredZ = peakPos.third + (current.startZ - peakPos.third) * gravity

                if (nextDrop >= 1.0 - 1e-6) {
                    return LedgeClimbTickResult(
                        state = LedgeClimbState.IDLE,
                        desiredX = current.startX,
                        desiredY = current.startY,
                        desiredZ = current.startZ,
                        cancelled = true
                    )
                }
                LedgeClimbTickResult(
                    state = current.copy(cancelDropProgress = nextDrop),
                    desiredX = desiredX,
                    desiredY = desiredY,
                    desiredZ = desiredZ
                )
            }
        }
    }

    private fun startCancelDrop(current: LedgeClimbState, commitThreshold: Double): LedgeClimbTickResult {
        if (current.progress <= 0.08) {
            return LedgeClimbTickResult(
                state = LedgeClimbState.IDLE,
                desiredX = current.startX,
                desiredY = current.startY,
                desiredZ = current.startZ,
                cancelled = true
            )
        }
        val dropState = current.copy(
            phase = LedgeClimbPhase.CANCEL_DROPPING,
            cancelledFromProgress = current.progress,
            cancelDropProgress = 1.0 / CANCEL_DROP_DURATION_TICKS.toDouble()
        )
        val peakPos = interpolateClimbPosition(current, commitThreshold)
        val g = dropState.cancelDropProgress * dropState.cancelDropProgress
        return LedgeClimbTickResult(
            state = dropState,
            desiredX = peakPos.first + (current.startX - peakPos.first) * g,
            desiredY = peakPos.second + (current.startY - peakPos.second) * g,
            desiredZ = peakPos.third + (current.startZ - peakPos.third) * g,
            cancelDropStarted = true
        )
    }

    /**
     * Wall-hugging 3-phase trajectory synchronized with [ClimbHitboxPhase]:
     * - **0% -> 15% (`PREPARE_LYING`):** closes gap to block face on the ground (`y=0..0.04`, `xz=0..0.14`).
     * - **15% -> 65% (`WALL_COMPACT_VERTICAL`):** hugs vertical face (`xz=0.14..0.42`) while elevating torso (`y=0.04..0.82`).
     * - **65% -> 100% (`TOP_SETTLE_PRONE`):** rises to full top height (`y=0.82..1.00`) and settles onto top surface (`xz=0.42..1.00`).
     */
    fun interpolateClimbPosition(
        state: LedgeClimbState,
        commitThreshold: Double = DEFAULT_COMMIT_THRESHOLD
    ): Triple<Double, Double, Double> {
        val p = state.progress.coerceIn(0.0, 1.0)
        val yFraction: Double
        val xzFraction: Double
        when {
            p <= PHASE1_PREPARE_END -> {
                val u = p / PHASE1_PREPARE_END
                val s = u * u * (3.0 - 2.0 * u)
                yFraction = s * 0.04
                xzFraction = s * 0.14
            }
            p <= PHASE2_WALL_END -> {
                val u = (p - PHASE1_PREPARE_END) / (PHASE2_WALL_END - PHASE1_PREPARE_END)
                val s = u * u * (3.0 - 2.0 * u)
                yFraction = 0.04 + s * 0.78
                xzFraction = 0.14 + s * 0.28
            }
            else -> {
                val u = ((p - PHASE2_WALL_END) / (1.0 - PHASE2_WALL_END)).coerceIn(0.0, 1.0)
                val s = u * u * (3.0 - 2.0 * u)
                yFraction = 0.82 + s * 0.18
                xzFraction = 0.42 + s * 0.58
            }
        }
        val x = state.startX + (state.targetX - state.startX) * xzFraction
        val y = state.startY + (state.targetY - state.startY) * yFraction
        val z = state.startZ + (state.targetZ - state.startZ) * xzFraction
        return Triple(x, y, z)
    }
}
