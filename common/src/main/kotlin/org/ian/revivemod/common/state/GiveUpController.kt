package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.model.DownedStage

/**
 * Pure Kotlin state tracking an active "Give Up" key-hold gesture while downed.
 */
data class GiveUpState(
    val holding: Boolean = false,
    val startedFromStage: DownedStage = DownedStage.ALIVE,
    val holdTicks: Int = 0,
    val requiredTicks: Int = 60
) {
    val progress: Double
        get() = if (!holding || requiredTicks <= 0) 0.0 else (holdTicks.toDouble() / requiredTicks.toDouble()).coerceIn(0.0, 1.0)

    companion object {
        val IDLE = GiveUpState()
    }
}

data class GiveUpTickResult(
    val state: GiveUpState,
    val targetNextStage: DownedStage?,
    val steppedToNextStage: Boolean = false,
    val triggeredDeath: Boolean = false
)

/**
 * Pure Kotlin controller for the hold-to-give-up mechanic:
 * - Holding from `LIGHT`: 3s -> `MEDIUM`, +3s -> `SEVERE`, +3s -> `DEAD` (total 9s).
 * - Holding from `MEDIUM`: 3s -> `SEVERE`, +3s -> `DEAD` (total 6s).
 * - Holding from `SEVERE`: 6s -> `DEAD` (uses `giveUpSevereDirectSeconds`).
 * - Releasing the key resets hold progress immediately without reverting already lost stages.
 */
object GiveUpController {

    fun requiredTicksForStep(
        currentStage: DownedStage,
        startedFromStage: DownedStage,
        config: ReviveConfigData
    ): Int {
        val seconds = when (currentStage) {
            DownedStage.LIGHT -> config.giveUpLightToMediumSeconds
            DownedStage.MEDIUM -> config.giveUpMediumToSevereSeconds
            DownedStage.SEVERE -> if (startedFromStage == DownedStage.SEVERE) {
                config.giveUpSevereDirectSeconds
            } else {
                config.giveUpSevereToDeathSeconds
            }
            DownedStage.ALIVE -> 0.0
        }
        return (seconds * 20.0).toInt().coerceAtLeast(1)
    }

    fun tick(
        current: GiveUpState,
        currentStage: DownedStage,
        holdingKey: Boolean,
        config: ReviveConfigData
    ): GiveUpTickResult {
        if (!config.enableGiveUp || !currentStage.isDowned || !holdingKey) {
            return GiveUpTickResult(
                state = GiveUpState.IDLE,
                targetNextStage = null
            )
        }

        val originStage = if (current.holding && current.startedFromStage.isDowned) {
            current.startedFromStage
        } else {
            currentStage
        }
        val reqTicks = requiredTicksForStep(currentStage, originStage, config)
        val nextTarget = config.nextStageAfter(currentStage)
        val nextHold = current.holdTicks + 1

        if (nextHold >= reqTicks) {
            if (nextTarget == null) {
                return GiveUpTickResult(
                    state = GiveUpState.IDLE,
                    targetNextStage = null,
                    triggeredDeath = true
                )
            }
            val nextReq = requiredTicksForStep(nextTarget, originStage, config)
            return GiveUpTickResult(
                state = GiveUpState(
                    holding = true,
                    startedFromStage = originStage,
                    holdTicks = 0,
                    requiredTicks = nextReq
                ),
                targetNextStage = nextTarget,
                steppedToNextStage = true
            )
        }

        return GiveUpTickResult(
            state = GiveUpState(
                holding = true,
                startedFromStage = originStage,
                holdTicks = nextHold,
                requiredTicks = reqTicks
            ),
            targetNextStage = nextTarget
        )
    }
}
