package org.ian.revivemod.common.animation.rig

import org.ian.revivemod.common.math.Vec3d
import kotlin.math.PI

/**
 * Euler joint angles in radians.
 */
data class JointAngles(
    val xRot: Float = 0f,
    val yRot: Float = 0f,
    val zRot: Float = 0f
) {
    fun lerpTo(target: JointAngles, t: Float): JointAngles = JointAngles(
        xRot = RigEasing.lerp(xRot, target.xRot, t),
        yRot = RigEasing.lerp(yRot, target.yRot, t),
        zRot = RigEasing.lerp(zRot, target.zRot, t)
    )

    companion object {
        val ZERO = JointAngles()
    }
}

/**
 * Two-segment articulated limb:
 * - For arms: [upper] is shoulder rotation, [lowerBend] is elbow flexion in radians (>= 0 bends forearm forward).
 * - For legs: [upper] is hip/thigh rotation, [lowerBend] is knee flexion in radians (>= 0 bends shin backward).
 */
data class ArticulatedLimb(
    val upper: JointAngles = JointAngles.ZERO,
    val lowerBend: Float = 0f
) {
    fun lerpTo(target: ArticulatedLimb, t: Float): ArticulatedLimb = ArticulatedLimb(
        upper = upper.lerpTo(target.upper, t),
        lowerBend = RigEasing.lerp(lowerBend, target.lowerBend, t)
    )

    companion object {
        val STRAIGHT = ArticulatedLimb()
    }
}

/**
 * Two-segment articulated torso:
 * - [pitch], [yaw], [roll]: lower torso rotation from the hips.
 * - [spineBend]: additional upper-chest flexion forward (+)/backward (-) from mid-spine.
 */
data class ArticulatedTorso(
    val pitch: Float = 0f,
    val yaw: Float = 0f,
    val roll: Float = 0f,
    val spineBend: Float = 0f
) {
    fun lerpTo(target: ArticulatedTorso, t: Float): ArticulatedTorso = ArticulatedTorso(
        pitch = RigEasing.lerp(pitch, target.pitch, t),
        yaw = RigEasing.lerp(yaw, target.yaw, t),
        roll = RigEasing.lerp(roll, target.roll, t),
        spineBend = RigEasing.lerp(spineBend, target.spineBend, t)
    )

    companion object {
        val NEUTRAL = ArticulatedTorso()
    }
}

/**
 * Full articulated humanoid pose with 2-segment arms (shoulder + elbow), 2-segment legs (thigh + knee),
 * 2-segment torso (hips + spineBend), and exact [groundOffsetY] / [zOffset] ground contact placement.
 *
 * Reusable across any multi-player animation system.
 */
data class ArticulatedPose(
    val bodyPitch: Float = 0f,
    val bodyRoll: Float = 0f,
    val bodySpineSpin: Float = 0f,
    val groundOffsetY: Float = 0f,
    val zOffset: Float = 0f,
    val overrideBodyYaw: Boolean = false,
    val bodyYawDegrees: Float = 0f,
    val head: JointAngles = JointAngles.ZERO,
    val torso: ArticulatedTorso = ArticulatedTorso.NEUTRAL,
    val leftArm: ArticulatedLimb = ArticulatedLimb.STRAIGHT,
    val rightArm: ArticulatedLimb = ArticulatedLimb.STRAIGHT,
    val leftLeg: ArticulatedLimb = ArticulatedLimb.STRAIGHT,
    val rightLeg: ArticulatedLimb = ArticulatedLimb.STRAIGHT,
    val preserveRightArm: Boolean = false,
    val preserveLeftArm: Boolean = false,
    val crouchReachActive: Boolean = false
) {
    fun lerpTo(target: ArticulatedPose, t: Float): ArticulatedPose {
        val c = RigEasing.clamp01(t)
        return ArticulatedPose(
            bodyPitch = RigEasing.lerp(bodyPitch, target.bodyPitch, c),
            bodyRoll = RigEasing.lerp(bodyRoll, target.bodyRoll, c),
            bodySpineSpin = RigEasing.lerp(bodySpineSpin, target.bodySpineSpin, c),
            groundOffsetY = RigEasing.lerp(groundOffsetY, target.groundOffsetY, c),
            zOffset = RigEasing.lerp(zOffset, target.zOffset, c),
            overrideBodyYaw = target.overrideBodyYaw || overrideBodyYaw,
            bodyYawDegrees = if (overrideBodyYaw && target.overrideBodyYaw) {
                RigEasing.lerpAngleDegrees(bodyYawDegrees, target.bodyYawDegrees, c)
            } else {
                target.bodyYawDegrees
            },
            head = head.lerpTo(target.head, c),
            torso = torso.lerpTo(target.torso, c),
            leftArm = leftArm.lerpTo(target.leftArm, c),
            rightArm = rightArm.lerpTo(target.rightArm, c),
            leftLeg = leftLeg.lerpTo(target.leftLeg, c),
            rightLeg = rightLeg.lerpTo(target.rightLeg, c),
            preserveRightArm = target.preserveRightArm,
            preserveLeftArm = target.preserveLeftArm,
            crouchReachActive = target.crouchReachActive
        )
    }

    /**
     * Effective world-space facing yaw in degrees combining [bodyYawDegrees] and [bodySpineSpin].
     */
    fun effectiveFacingYawDegrees(): Float =
        Vec3d.normalizeYawDegrees(bodyYawDegrees.toDouble() + bodySpineSpin.toDouble() * (180.0 / PI)).toFloat()

    /**
     * Smoothly damps this pose toward [target] over [dtSeconds] using exponential spring smoothing.
     */
    fun dampToward(target: ArticulatedPose, dtSeconds: Float, stiffness: Float = 14f): ArticulatedPose =
        lerpTo(target, RigEasing.dampFactor(dtSeconds, stiffness))

    companion object {
        val STANDING = ArticulatedPose()
    }
}
