package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage

/**
 * Pure state tracking a single pulsed Back Crawl cycle in `LIGHT + SUPINE`.
 */
data class BackCrawlState(
    val active: Boolean = false,
    val phaseTicks: Int = 0,
    val activeLegRight: Boolean = true,
    val isPushing: Boolean = false,
    val pulseProgress: Float = 0f
) {
    companion object {
        val IDLE = BackCrawlState()
    }
}

data class BackCrawlTickResult(
    val state: BackCrawlState,
    val velocity: MovementVector,
    val pulseStarted: Boolean = false
)

/**
 * Pure Kotlin controller for tactical pulsed **Back Crawl** in `LIGHT + SUPINE`:
 * - Holding input toward the head (`bodyYaw`) triggers an `easeOut` push impulse lasting
 *   `backCrawlPushTicks` (default 9 ticks) covering `backCrawlPulseDistance` (~0.65 blocks),
 *   followed by a short recovery pause (`backCrawlPauseTicks`, default 7 ticks) while switching
 *   between left and right legs.
 * - Lateral movement remains severely restricted (`lightSupineStrafeFactor`) and feet-direction
 *   movement stays near-blocked (`lightSupineFeetFactor`).
 */
object BackCrawlController {

    /**
     * Phase 4.8 camera-independent Back Crawl driver:
     * Responds ONLY to forward/backward key axis (`W`/`S`, ignoring `A`/`D` strafe completely).
     * Both `W` (`> 0`) and `S` (`< 0`) drive the player backward toward their head (`bodyYaw`)
     * using the pulsed leg-push cycle regardless of camera look direction.
     */
    fun tickFromForwardBackwardInput(
        current: BackCrawlState,
        stage: DownedStage,
        posture: DownedPosture,
        bodyYaw: Double,
        forwardBackwardImpulse: Double,
        config: ReviveConfigData,
        isRollingOrFalling: Boolean = false,
        crawlSpeedMultiplier: Double = 1.0
    ): BackCrawlTickResult {
        val headAxis = Vec3d.fromYawDegrees(bodyYaw)
        val pushActive = kotlin.math.abs(forwardBackwardImpulse) > 0.1
        val desiredX = if (pushActive) headAxis.x else 0.0
        val desiredZ = if (pushActive) headAxis.z else 0.0
        return tick(
            current = current,
            stage = stage,
            posture = posture,
            bodyYaw = bodyYaw,
            desiredMoveX = desiredX,
            desiredMoveZ = desiredZ,
            config = config,
            isRollingOrFalling = isRollingOrFalling,
            crawlSpeedMultiplier = crawlSpeedMultiplier
        )
    }

    fun tick(
        current: BackCrawlState,
        stage: DownedStage,
        posture: DownedPosture,
        bodyYaw: Double,
        desiredMoveX: Double,
        desiredMoveZ: Double,
        config: ReviveConfigData,
        isRollingOrFalling: Boolean = false,
        crawlSpeedMultiplier: Double = 1.0
    ): BackCrawlTickResult {
        if (stage != DownedStage.LIGHT || posture != DownedPosture.SUPINE || isRollingOrFalling) {
            return BackCrawlTickResult(BackCrawlState.IDLE, MovementVector.ZERO)
        }

        val rawInput = Vec3d(desiredMoveX, 0.0, desiredMoveZ)
        val inputLen = rawInput.horizontalLength()
        val clampedInput = if (inputLen > 1.0) {
            Vec3d(desiredMoveX / inputLen, 0.0, desiredMoveZ / inputLen)
        } else {
            rawInput
        }

        val headAxis = Vec3d.fromYawDegrees(bodyYaw)
        val sideAxis = headAxis.horizontalRight()
        val headProj = clampedInput.dot(headAxis)
        val sideProj = clampedInput.dot(sideAxis)

        val speedMult = crawlSpeedMultiplier.coerceIn(0.1, 3.0)
        val pushTicks = config.backCrawlPushTicks.coerceIn(4, 25)
        val pauseTicks = config.backCrawlPauseTicks.coerceIn(2, 25)
        val totalCycleTicks = pushTicks + pauseTicks
        val pulseDistance = config.backCrawlPulseDistance.coerceIn(0.1, 1.5) * speedMult

        // Small residual strafe & feet-direction clamp (arms stay free for shield/sword)
        val baseSpeed = config.lightSupineSpeed.coerceAtLeast(0.0) * speedMult
        val strafeSpeed = sideProj * baseSpeed * config.lightSupineStrafeFactor.coerceIn(0.0, 1.0)
        val feetSpeed = if (headProj < 0.0) headProj * baseSpeed * config.lightSupineFeetFactor.coerceIn(0.0, 1.0) else 0.0

        val holdingBackTowardHead = headProj > 0.25

        if (!holdingBackTowardHead && !current.active) {
            val residual = headAxis * feetSpeed + sideAxis * strafeSpeed
            return BackCrawlTickResult(
                state = BackCrawlState.IDLE,
                velocity = MovementVector.of(residual.x, residual.z)
            )
        }

        // Advance or start pulse cycle
        val nextPhaseTicks: Int
        val nextLegRight: Boolean
        val pulseStarted: Boolean

        if (!current.active) {
            nextPhaseTicks = 0
            nextLegRight = current.activeLegRight
            pulseStarted = true
        } else {
            val advanced = current.phaseTicks + 1
            if (advanced >= totalCycleTicks) {
                if (!holdingBackTowardHead) {
                    val residual = headAxis * feetSpeed + sideAxis * strafeSpeed
                    return BackCrawlTickResult(
                        state = BackCrawlState(active = false, activeLegRight = !current.activeLegRight),
                        velocity = MovementVector.of(residual.x, residual.z)
                    )
                }
                nextPhaseTicks = 0
                nextLegRight = !current.activeLegRight
                pulseStarted = true
            } else {
                nextPhaseTicks = advanced
                nextLegRight = current.activeLegRight
                pulseStarted = false
            }
        }

        val isPushing = nextPhaseTicks < pushTicks
        val pulseProgress: Float
        val pushStepSpeed: Double

        if (isPushing) {
            // Exact easeOutQuad displacement delta: F(t) = 1 - (1 - t)^2 so sum across ticks 0..pushTicks-1 == pulseDistance!
            val t0 = nextPhaseTicks.toDouble() / pushTicks.toDouble()
            val t1 = (nextPhaseTicks + 1).toDouble() / pushTicks.toDouble()
            val f0 = 1.0 - (1.0 - t0) * (1.0 - t0)
            val f1 = 1.0 - (1.0 - t1) * (1.0 - t1)
            val scale = if (holdingBackTowardHead) headProj.coerceIn(0.5, 1.0) else 0.65
            pushStepSpeed = pulseDistance * (f1 - f0) * scale
            pulseProgress = t1.toFloat()
        } else {
            pushStepSpeed = 0.0
            pulseProgress = ((nextPhaseTicks - pushTicks + 1).toFloat() / pauseTicks.toFloat()).coerceIn(0f, 1f)
        }

        val combined = headAxis * (pushStepSpeed + feetSpeed) + sideAxis * strafeSpeed
        val nextState = BackCrawlState(
            active = true,
            phaseTicks = nextPhaseTicks,
            activeLegRight = nextLegRight,
            isPushing = isPushing,
            pulseProgress = pulseProgress
        )
        return BackCrawlTickResult(
            state = nextState,
            velocity = MovementVector.of(combined.x, combined.z),
            pulseStarted = pulseStarted
        )
    }
}
