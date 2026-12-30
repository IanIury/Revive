package org.ian.revivemod.common.revive

import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.math.ScaleRatioTier
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage

/**
 * Synchronized revive animation variants chosen from downed stage, posture, helper count, and scale ratio.
 */
enum class ReviveAnimationType(val serializedName: String) {
    /** 1 helper pulling a LIGHT + SUPINE player up by the hand. */
    HAND_PULL("hand_pull"),

    /** 1 helper positioned at the side lifting a LIGHT + PRONE player by the arm/shoulder. */
    SIDE_ARM_LIFT("side_arm_lift"),

    /** 1 helper performing a heavy two-handed two-phase lift on a MEDIUM or SEVERE player. */
    HEAVY_TWO_HAND_LIFT("heavy_two_hand_lift"),

    /** 2 or more helpers positioned on left and right lifting the downed player together. */
    DUAL_ASSIST("dual_assist"),

    /** Phase 5.9: Small helper (`ratio < 0.75`) bracing wide with both hands using full body weight to lift a larger ally. */
    TWO_HAND_BRACED_LIFT("two_hand_braced_lift"),

    /** Phase 5.9: Large helper (`ratio > 1.35`) effortlessly lifting a smaller ally (`0..55%`) and gently dusting their shoulders (`55..100%`). */
    GENTLE_PICKUP_AND_DUST("gentle_pickup_and_dust");

    companion object {
        fun resolve(
            stage: DownedStage,
            posture: DownedPosture,
            helperCount: Int
        ): ReviveAnimationType = when {
            helperCount >= 2 -> DUAL_ASSIST
            stage == DownedStage.LIGHT && posture == DownedPosture.PRONE -> SIDE_ARM_LIFT
            stage == DownedStage.LIGHT -> HAND_PULL
            stage == DownedStage.MEDIUM || stage == DownedStage.SEVERE -> HEAVY_TWO_HAND_LIFT
            posture == DownedPosture.PRONE -> SIDE_ARM_LIFT
            else -> HAND_PULL
        }

        fun resolveWithScale(
            stage: DownedStage,
            posture: DownedPosture,
            helperCount: Int,
            helperScale: Double,
            downedScale: Double
        ): ReviveAnimationType = when (ScaleAwareMetrics.classifyRatio(helperScale, downedScale)) {
            ScaleRatioTier.SMALL_HELPING_LARGE -> TWO_HAND_BRACED_LIFT
            ScaleRatioTier.LARGE_HELPING_SMALL -> GENTLE_PICKUP_AND_DUST
            ScaleRatioTier.SIMILAR -> resolve(stage, posture, helperCount)
        }

        fun fromName(name: String): ReviveAnimationType? = when (name.lowercase()) {
            "hand_pull", "handpull" -> HAND_PULL
            "side_arm_lift", "side_lift", "side" -> SIDE_ARM_LIFT
            "heavy_two_hand_lift", "heavy_lift", "heavy", "shoulder_support", "shoulder" -> HEAVY_TWO_HAND_LIFT
            "dual_assist", "dual" -> DUAL_ASSIST
            "two_hand_braced_lift", "braced_lift", "braced" -> TWO_HAND_BRACED_LIFT
            "gentle_pickup_and_dust", "gentle_pickup", "dust" -> GENTLE_PICKUP_AND_DUST
            else -> entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        }
    }
}
