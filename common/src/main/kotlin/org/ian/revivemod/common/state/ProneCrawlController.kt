package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage

/**
 * Pure state tracking the tactical military low-crawl rhythm in `PRONE`:
 * crisp alternating arm/knee pull strokes followed by a very brief micro-pause.
 */
data class ProneCrawlState(
    val active: Boolean = false,
    val phaseTicks: Int = 0,
    val rightArmLeading: Boolean = true,
    val isPulling: Boolean = false,
    val strokeProgress: Float = 0f
) {
    companion object {
        val IDLE = ProneCrawlState()
    }
}

data class ProneCrawlTickResult(
    val state: ProneCrawlState,
    val velocity: MovementVector,
    val strokeStarted: Boolean = false
)

/**
 * Pure Kotlin controller for military tactical `PRONE` crawling (`LIGHT` / `MEDIUM`):
 * - Replaces uniform sliding with a crisp rhythmic pull stroke (`PULL_TICKS = 6`, peak `~1.30x` easeOut)
 *   followed by a very short recovery micro-pause (`PAUSE_TICKS = 3`, glide `~0.30x`), alternating
 *   contralateral limbs (right arm + left knee, then left arm + right knee).
 * - Preserves full forward speed along `bodyYaw` and `proneSideBackSpeedFactor` sideways/backward.
 */
object ProneCrawlController {
    const val PULL_TICKS: Int = 6
    const val PAUSE_TICKS: Int = 3
    const val CYCLE_TICKS: Int = PULL_TICKS + PAUSE_TICKS

    fun tick(
        current: ProneCrawlState,
        stage: DownedStage,
        posture: DownedPosture,
        bodyYaw: Double,
        desiredMoveX: Double,
        desiredMoveZ: Double,
        config: ReviveConfigData,
        isBlocked: Boolean = false,
        crawlSpeedMultiplier: Double = 1.0
    ): ProneCrawlTickResult {
        if (posture != DownedPosture.PRONE || stage == DownedStage.SEVERE || stage == DownedStage.ALIVE || isBlocked) {
            return ProneCrawlTickResult(ProneCrawlState.IDLE, MovementVector.ZERO)
        }

        val baseVec = DownedMovementCalculator.calculate(
            stage = stage,
            posture = posture,
            bodyYaw = bodyYaw,
            desiredMoveX = desiredMoveX,
            desiredMoveZ = desiredMoveZ,
            config = config,
            isRolling = false,
            crawlSpeedMultiplier = crawlSpeedMultiplier
        )

        if (baseVec.isNearZero()) {
            return ProneCrawlTickResult(
                state = ProneCrawlState(active = false, rightArmLeading = current.rightArmLeading),
                velocity = MovementVector.ZERO
            )
        }

        val nextPhaseTicks: Int
        val nextRightLead: Boolean
        val strokeStarted: Boolean
        if (!current.active) {
            nextPhaseTicks = 0
            nextRightLead = current.rightArmLeading
            strokeStarted = true
        } else {
            val adv = current.phaseTicks + 1
            if (adv >= CYCLE_TICKS) {
                nextPhaseTicks = 0
                nextRightLead = !current.rightArmLeading
                strokeStarted = true
            } else {
                nextPhaseTicks = adv
                nextRightLead = current.rightArmLeading
                strokeStarted = false
            }
        }

        val isPulling = nextPhaseTicks < PULL_TICKS
        val strokeProgress: Float
        val rhythmMultiplier: Double
        if (isPulling) {
            val t = (nextPhaseTicks + 1).toDouble() / PULL_TICKS.toDouble()
            strokeProgress = t.toFloat()
            // Strong brisk pull peaking early (~1.38x) and tapering cleanly to ~0.92x (average ~1.18x across pull)
            rhythmMultiplier = 1.38 - 0.46 * (t * t)
        } else {
            val t = (nextPhaseTicks - PULL_TICKS + 1).toDouble() / PAUSE_TICKS.toDouble()
            strokeProgress = t.toFloat()
            // Brief recovery micro-pause as opposite elbow/knee plants (~0.32x -> 0.22x)
            rhythmMultiplier = 0.34 - 0.12 * t
        }

        val velocity = MovementVector.of(baseVec.x * rhythmMultiplier, baseVec.z * rhythmMultiplier)
        val nextState = ProneCrawlState(
            active = true,
            phaseTicks = nextPhaseTicks,
            rightArmLeading = nextRightLead,
            isPulling = isPulling,
            strokeProgress = strokeProgress
        )
        return ProneCrawlTickResult(
            state = nextState,
            velocity = velocity,
            strokeStarted = strokeStarted
        )
    }

    /** Peak velocity factor used for server-side anti-rubberbanding allowance. */
    const val PEAK_SPEED_FACTOR: Double = 1.45
}
