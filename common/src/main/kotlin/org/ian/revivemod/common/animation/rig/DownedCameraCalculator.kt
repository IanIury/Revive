package org.ian.revivemod.common.animation.rig

import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.PreFallState

/**
 * Pure Kotlin calculator computing the first-person camera eye offset `(x, y, z)` relative to
 * the downed player's entity feet `(entity.x, entity.y, entity.z)` so the first-person camera
 * sits cleanly at the articulated rig's actual head position across `SUPINE`, `PRONE`,
 * `HALF_KNEELING`, `CRAMPED`, fall transitions, and revive lifting.
 *
 * Designed to also align cleanly with future first-person full-body rendering without placing
 * the camera inside the torso.
 */
object DownedCameraCalculator {
    const val STANDING_EYE_HEIGHT: Double = 1.62
    const val SUPINE_HEAD_FORWARD: Double = 0.65
    const val SUPINE_EYE_HEIGHT: Double = 0.34
    const val PRONE_HEAD_FORWARD: Double = 0.68
    const val PRONE_EYE_HEIGHT: Double = 0.38
    const val HALF_KNEELING_HEAD_FORWARD: Double = 0.22
    const val HALF_KNEELING_EYE_HEIGHT: Double = 1.24
    const val CRAMPED_HEAD_FORWARD: Double = 0.22
    const val CRAMPED_EYE_HEIGHT: Double = 0.96

    fun calculateHeadOffset(
        posture: DownedPosture,
        bodyYawDegrees: Double,
        fallProgress: Float = 1.0f,
        reviveProgress: Float = 0.0f,
        scale: Double = 1.0,
        preFallState: PreFallState = PreFallState.STANDING
    ): Vec3d {
        val s = scale.coerceAtLeast(ScaleAwareMetrics.ABSOLUTE_MIN_SAFE_SCALE)
        val forward = Vec3d.fromYawDegrees(bodyYawDegrees)

        val (settledForward, settledY) = when (posture) {
            DownedPosture.SUPINE -> (SUPINE_HEAD_FORWARD * s) to (SUPINE_EYE_HEIGHT * s)
            DownedPosture.PRONE -> (PRONE_HEAD_FORWARD * s) to (PRONE_EYE_HEIGHT * s)
            DownedPosture.HALF_KNEELING -> (HALF_KNEELING_HEAD_FORWARD * s) to (HALF_KNEELING_EYE_HEIGHT * s)
            DownedPosture.CRAMPED -> (CRAMPED_HEAD_FORWARD * s) to (CRAMPED_EYE_HEIGHT * s)
        }
        val standingEye = STANDING_EYE_HEIGHT * s
        val startEye = when (preFallState) {
            PreFallState.STANDING, PreFallState.SPRINTING -> standingEye
            PreFallState.CROUCHING -> 1.27 * s
            PreFallState.SWIMMING, PreFallState.CRAWLING -> 0.42 * s
            PreFallState.ELYTRA_GLIDING -> 0.65 * s
        }
        val startForward = if (preFallState.isAlreadyLow) settledForward * 0.65 else 0.0

        // Interpolate smoothly from actual pre-fall eye height during initial knockdown fall
        val fallT = RigEasing.easeInOutCubic(fallProgress.coerceIn(0f, 1f)).toDouble()
        var currentForward = startForward + (settledForward - startForward) * fallT
        var currentY = startEye + (settledY - startEye) * fallT

        // Interpolate smoothly back toward standing eye height while being revived
        val revT = RigEasing.easeInOutCubic(reviveProgress.coerceIn(0f, 1f)).toDouble()
        if (revT > 0.0) {
            currentForward *= (1.0 - revT)
            currentY += (standingEye - currentY) * revT
        }

        return Vec3d(
            x = forward.x * currentForward,
            y = currentY,
            z = forward.z * currentForward
        )
    }
}
