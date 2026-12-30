package org.ian.revivemod.common.animation

import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.revive.ReviveAnimationType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Euler rotations (in radians) plus optional pivot deltas (in Minecraft model pixels, 16px = 1 block)
 * so connected limbs (legs <-> torso <-> head/arms) never visually detach when bending forward.
 */
data class PartRotation(
    val xRot: Float = 0f,
    val yRot: Float = 0f,
    val zRot: Float = 0f,
    val pivotOffsetY: Float = 0f,
    val pivotOffsetZ: Float = 0f
) {
    fun lerpTo(target: PartRotation, t: Float): PartRotation = PartRotation(
        xRot = lerp(xRot, target.xRot, t),
        yRot = lerp(yRot, target.yRot, t),
        zRot = lerp(zRot, target.zRot, t),
        pivotOffsetY = lerp(pivotOffsetY, target.pivotOffsetY, t),
        pivotOffsetZ = lerp(pivotOffsetZ, target.pivotOffsetZ, t)
    )

    companion object {
        val ZERO = PartRotation()
        private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
    }
}

/**
 * Complete procedural pose description combining global body transforms (for `PoseStack`)
 * and humanoid limb rotations + connected pivot offsets (for `PlayerModel`).
 */
data class ProceduralPose(
    val bodyPitch: Float = 0f,
    val bodyRoll: Float = 0f,
    val bodySpineSpin: Float = 0f,
    val yOffset: Float = 0f,
    val zOffset: Float = 0f,
    val overrideBodyYaw: Boolean = false,
    val bodyYawDegrees: Float = 0f,
    val head: PartRotation = PartRotation.ZERO,
    val body: PartRotation = PartRotation.ZERO,
    val leftArm: PartRotation = PartRotation.ZERO,
    val rightArm: PartRotation = PartRotation.ZERO,
    val leftLeg: PartRotation = PartRotation.ZERO,
    val rightLeg: PartRotation = PartRotation.ZERO,
    val preserveRightArm: Boolean = false,
    val preserveLeftArm: Boolean = false,
    val crouchReachActive: Boolean = false
) {
    fun lerpTo(target: ProceduralPose, t: Float): ProceduralPose {
        val clamped = t.coerceIn(0f, 1f)
        return ProceduralPose(
            bodyPitch = lerp(bodyPitch, target.bodyPitch, clamped),
            bodyRoll = lerp(bodyRoll, target.bodyRoll, clamped),
            bodySpineSpin = lerp(bodySpineSpin, target.bodySpineSpin, clamped),
            yOffset = lerp(yOffset, target.yOffset, clamped),
            zOffset = lerp(zOffset, target.zOffset, clamped),
            overrideBodyYaw = target.overrideBodyYaw || overrideBodyYaw,
            bodyYawDegrees = target.bodyYawDegrees,
            head = head.lerpTo(target.head, clamped),
            body = body.lerpTo(target.body, clamped),
            leftArm = leftArm.lerpTo(target.leftArm, clamped),
            rightArm = rightArm.lerpTo(target.rightArm, clamped),
            leftLeg = leftLeg.lerpTo(target.leftLeg, clamped),
            rightLeg = rightLeg.lerpTo(target.rightLeg, clamped),
            preserveRightArm = target.preserveRightArm,
            preserveLeftArm = target.preserveLeftArm,
            crouchReachActive = target.crouchReachActive
        )
    }

    companion object {
        val STANDING = ProceduralPose()
        private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
    }
}

/**
 * Pure Kotlin procedural pose & animation calculator for:
 * - Standing-to-downed fall transition (`fallProgress` 0.0 -> 1.0)
 * - Fast gravity drop-back (`dropBackProgress`) when a revive is cancelled below checkpoint
 * - Downed postures: `SUPINE`, `PRONE`, `CRAMPED` (1x1 pit), `HALF_KNEELING` (LIGHT 50% checkpoint)
 * - Flicker-free longitudinal spine roll (`0° -> 180°`)
 * - Stabilized 1-block climb overlay (activates smoothly only after `climbProgress > 0.08`)
 * - Synchronized multi-helper revive variants with welded torso/leg kinematics (no detached legs!)
 */
object ProceduralPoseCalculator {
    const val HALF_PI: Float = (PI / 2.0).toFloat()
    const val FULL_PI: Float = PI.toFloat()
    const val TORSO_CENTER_OFFSET: Float = 0.85f
    const val GROUND_BODY_Y_OFFSET: Float = 0.16f
    const val CROUCH_REACH_DELTA_Y_THRESHOLD: Float = 0.45f
    const val CLIMB_POSE_ACTIVATION_THRESHOLD: Float = 0.08f
    private const val TORSO_LENGTH_PX: Float = 12.0f
    private const val DEG_TO_RAD: Float = (PI / 180.0).toFloat()

    fun isCrouchReach(helperDeltaY: Float): Boolean = helperDeltaY >= CROUCH_REACH_DELTA_Y_THRESHOLD

    fun calculateDownedPose(
        stage: DownedStage,
        posture: DownedPosture,
        bodyYawDegrees: Float,
        fallProgress: Float = 1f,
        dropBackProgress: Float = 1f,
        dropBackFromProgress: Float = 0f,
        rollProgress: Float = 0f,
        rollFromPosture: DownedPosture = posture,
        rollTargetPosture: DownedPosture = posture,
        climbProgress: Float = 0f,
        checkpointProgress: Double = 0.5,
        walkDistance: Float = 0f,
        moveSpeed: Float = 0f,
        headYawOffsetDeg: Float = 0f,
        headPitchDeg: Float = 0f,
        rightArmCombatActive: Boolean = false,
        leftArmCombatActive: Boolean = false
    ): ProceduralPose {
        // Special non-lying postures: CRAMPED (1x1 pit) & HALF_KNEELING (LIGHT 50% checkpoint)
        if (posture == DownedPosture.CRAMPED) {
            return buildCrampedPose(stage, bodyYawDegrees, headYawOffsetDeg, headPitchDeg)
        }
        if (posture == DownedPosture.HALF_KNEELING) {
            return buildHalfKneelingPose(bodyYawDegrees, checkpointProgress.toFloat(), headYawOffsetDeg, headPitchDeg)
        }

        val supinePose = buildSupinePose(
            stage = stage,
            bodyYawDegrees = bodyYawDegrees,
            walkDistance = walkDistance,
            moveSpeed = moveSpeed,
            headYawOffsetDeg = headYawOffsetDeg,
            headPitchDeg = headPitchDeg,
            rightArmCombatActive = rightArmCombatActive,
            leftArmCombatActive = leftArmCombatActive
        )
        val pronePose = buildPronePose(
            stage = stage,
            bodyYawDegrees = bodyYawDegrees,
            walkDistance = walkDistance,
            moveSpeed = moveSpeed,
            headYawOffsetDeg = headYawOffsetDeg,
            headPitchDeg = headPitchDeg
        )
        val settledPose = if (posture == DownedPosture.SUPINE) supinePose else pronePose

        // 1. Initial standing-to-downed fall transition
        if (fallProgress < 0.999f) {
            return buildFallPose(
                targetPosture = posture,
                settledPose = settledPose,
                fallProgress = fallProgress.coerceIn(0f, 1f)
            )
        }

        // 2. Fast gravity drop-back when revive cancelled below checkpoint
        if (dropBackProgress < 0.999f && dropBackFromProgress > 0.05f) {
            val anim = ReviveAnimationType.resolve(stage, posture, 1)
            val elevatedStart = calculateReviveTargetPose(anim, posture, bodyYawDegrees, dropBackFromProgress)
            val gravityT = fallEase(dropBackProgress.coerceIn(0f, 1f))
            return elevatedStart.lerpTo(settledPose, gravityT).copy(
                preserveRightArm = false,
                preserveLeftArm = false
            )
        }

        // 3. Smooth 0° -> 180° longitudinal spine roll
        val basePose = when {
            rollProgress > 0f && rollFromPosture != rollTargetPosture &&
                rollFromPosture.isLyingFlat && rollTargetPosture.isLyingFlat -> {
                val t = smoothStep(rollProgress.coerceIn(0f, 1f))
                val fromPose = if (rollFromPosture == DownedPosture.SUPINE) supinePose else pronePose
                val toPose = if (rollTargetPosture == DownedPosture.SUPINE) supinePose else pronePose
                val spinAngle = if (rollFromPosture == DownedPosture.SUPINE) t * FULL_PI else -t * FULL_PI
                val midLift = sin(t * FULL_PI) * 0.10f
                val tuckedArms = PartRotation(xRot = -0.95f, zRot = 0.0f)
                val arcWeight = sin(t * FULL_PI) * 0.55f
                ProceduralPose(
                    bodyPitch = fromPose.bodyPitch,
                    bodyRoll = 0f,
                    bodySpineSpin = spinAngle,
                    yOffset = fromPose.yOffset + midLift,
                    zOffset = fromPose.zOffset,
                    overrideBodyYaw = true,
                    bodyYawDegrees = fromPose.bodyYawDegrees,
                    head = fromPose.head.lerpTo(toPose.head, t),
                    body = fromPose.body.lerpTo(toPose.body, t),
                    leftArm = fromPose.leftArm.lerpTo(toPose.leftArm, t).lerpTo(tuckedArms, arcWeight),
                    rightArm = fromPose.rightArm.lerpTo(toPose.rightArm, t).lerpTo(tuckedArms, arcWeight),
                    leftLeg = fromPose.leftLeg.lerpTo(toPose.leftLeg, t),
                    rightLeg = fromPose.rightLeg.lerpTo(toPose.rightLeg, t),
                    preserveRightArm = false,
                    preserveLeftArm = false
                )
            }

            else -> settledPose
        }

        // 4. Stabilized 1-block climb overlay (only blends in once progress > 0.08 to eliminate 3% jitter!)
        if (climbProgress > CLIMB_POSE_ACTIVATION_THRESHOLD) {
            return applyClimbOverlay(basePose, climbProgress.coerceIn(0f, 1f))
        }

        return basePose
    }

    fun calculateReviveTargetPose(
        animationType: ReviveAnimationType,
        initialPosture: DownedPosture,
        bodyYawDegrees: Float,
        progress: Float
    ): ProceduralPose {
        val p = progress.coerceIn(0f, 1f)
        val startPose = when (initialPosture) {
            DownedPosture.CRAMPED -> buildCrampedPose(DownedStage.MEDIUM, bodyYawDegrees, 0f, 0f)
            DownedPosture.HALF_KNEELING -> buildHalfKneelingPose(bodyYawDegrees, 0.5f, 0f, 0f)
            DownedPosture.SUPINE -> buildSupinePose(DownedStage.MEDIUM, bodyYawDegrees, 0f, 0f, 0f, 0f, false, false)
            DownedPosture.PRONE -> buildPronePose(DownedStage.MEDIUM, bodyYawDegrees, 0f, 0f, 0f, 0f)
        }
        val standingYaw = startPose.bodyYawDegrees
        val standingPose = ProceduralPose(
            bodyPitch = 0f,
            bodyRoll = 0f,
            bodySpineSpin = 0f,
            yOffset = 0f,
            zOffset = 0f,
            overrideBodyYaw = true,
            bodyYawDegrees = standingYaw
        )

        return when (animationType) {
            ReviveAnimationType.HAND_PULL -> {
                // Helper stands IN FRONT of the supine player:
                // 0%–25%: downed target sits torso slightly up, looks forward at helper & reaches right hand forward
                // 25%–100%: hands aligned; pulled smoothly up to full standing
                val reachPitch = lerp(startPose.bodyPitch, 0.92f, 0.45f)
                val reachPose = startPose.copy(
                    bodyPitch = reachPitch,
                    yOffset = groundYForPitch(reachPitch),
                    zOffset = centerZForPitch(reachPitch),
                    head = PartRotation(xRot = 0.62f, yRot = 0.0f),
                    rightArm = PartRotation(xRot = -1.95f, yRot = 0.05f, zRot = 0.12f),
                    leftArm = PartRotation(xRot = 0.40f, zRot = -0.35f),
                    leftLeg = PartRotation(xRot = -0.55f),
                    rightLeg = PartRotation(xRot = -0.30f)
                )
                val midRisePitch = 0.38f
                val midRisePose = ProceduralPose(
                    bodyPitch = midRisePitch,
                    yOffset = groundYForPitch(midRisePitch),
                    zOffset = centerZForPitch(midRisePitch),
                    overrideBodyYaw = true,
                    bodyYawDegrees = standingYaw,
                    head = PartRotation(xRot = 0.20f),
                    body = PartRotation(xRot = 0.16f),
                    rightArm = PartRotation(xRot = -1.65f, zRot = 0.10f),
                    leftArm = PartRotation(xRot = 0.20f, zRot = -0.25f),
                    leftLeg = PartRotation(xRot = -0.55f),
                    rightLeg = PartRotation(xRot = 0.25f)
                )
                when {
                    p <= 0.25f -> startPose.lerpTo(reachPose, smoothStep(p / 0.25f))
                    p <= 0.65f -> reachPose.lerpTo(midRisePose, smoothStep((p - 0.25f) / 0.40f))
                    else -> midRisePose.lerpTo(standingPose, smoothStep((p - 0.65f) / 0.35f))
                }
            }

            ReviveAnimationType.SIDE_ARM_LIFT -> {
                val bracePitch = startPose.bodyPitch * 0.70f
                val bracePose = ProceduralPose(
                    bodyPitch = bracePitch,
                    bodyRoll = 0.18f,
                    bodySpineSpin = -0.45f,
                    yOffset = groundYForPitch(bracePitch),
                    zOffset = centerZForPitch(bracePitch),
                    overrideBodyYaw = true,
                    bodyYawDegrees = standingYaw,
                    head = PartRotation(xRot = -0.45f, yRot = -0.30f),
                    body = PartRotation(xRot = 0.20f, yRot = -0.20f),
                    leftArm = PartRotation(xRot = -1.35f, zRot = -0.35f),
                    rightArm = PartRotation(xRot = -1.95f, yRot = -0.25f, zRot = 0.55f),
                    leftLeg = PartRotation(xRot = -0.40f),
                    rightLeg = PartRotation(xRot = 0.35f)
                )
                val kneePitch = startPose.bodyPitch * 0.22f
                val kneePose = ProceduralPose(
                    bodyPitch = kneePitch,
                    bodyRoll = 0.10f,
                    bodySpineSpin = -0.15f,
                    yOffset = groundYForPitch(kneePitch),
                    zOffset = centerZForPitch(kneePitch),
                    overrideBodyYaw = true,
                    bodyYawDegrees = standingYaw,
                    head = PartRotation(xRot = -0.15f, yRot = -0.15f),
                    body = PartRotation(xRot = 0.25f),
                    leftArm = PartRotation(xRot = -0.55f, zRot = -0.20f),
                    rightArm = PartRotation(xRot = -1.30f, zRot = 0.50f),
                    leftLeg = PartRotation(xRot = -0.50f),
                    rightLeg = PartRotation(xRot = 0.30f)
                )
                when {
                    p <= 0.35f -> startPose.lerpTo(bracePose, smoothStep(p / 0.35f))
                    p <= 0.70f -> bracePose.lerpTo(kneePose, smoothStep((p - 0.35f) / 0.35f))
                    else -> kneePose.lerpTo(standingPose, smoothStep((p - 0.70f) / 0.30f))
                }
            }

            ReviveAnimationType.HEAVY_TWO_HAND_LIFT,
            ReviveAnimationType.TWO_HAND_BRACED_LIFT -> {
                val heave1Pitch = startPose.bodyPitch * 0.55f
                val heave1Pose = ProceduralPose(
                    bodyPitch = heave1Pitch,
                    bodyRoll = -0.16f,
                    yOffset = groundYForPitch(heave1Pitch),
                    zOffset = centerZForPitch(heave1Pitch),
                    overrideBodyYaw = true,
                    bodyYawDegrees = standingYaw,
                    head = PartRotation(xRot = 0.40f, yRot = -0.20f),
                    body = PartRotation(xRot = 0.32f, zRot = -0.10f),
                    rightArm = PartRotation(xRot = -1.30f, yRot = -0.35f, zRot = 0.72f),
                    leftArm = PartRotation(xRot = 0.25f, zRot = -0.30f),
                    leftLeg = PartRotation(xRot = -0.45f),
                    rightLeg = PartRotation(xRot = 0.20f)
                )
                val heave2Pitch = startPose.bodyPitch * 0.18f
                val heave2Pose = ProceduralPose(
                    bodyPitch = heave2Pitch,
                    bodyRoll = -0.08f,
                    yOffset = groundYForPitch(heave2Pitch),
                    zOffset = centerZForPitch(heave2Pitch),
                    overrideBodyYaw = true,
                    bodyYawDegrees = standingYaw,
                    head = PartRotation(xRot = 0.22f),
                    body = PartRotation(xRot = 0.18f),
                    rightArm = PartRotation(xRot = -0.95f, zRot = 0.55f),
                    leftArm = PartRotation(xRot = 0.10f, zRot = -0.15f),
                    leftLeg = PartRotation(xRot = -0.25f),
                    rightLeg = PartRotation(xRot = 0.15f)
                )
                when {
                    p <= 0.55f -> startPose.lerpTo(heave1Pose, smoothStep(p / 0.55f))
                    p <= 0.82f -> heave1Pose.lerpTo(heave2Pose, smoothStep((p - 0.55f) / 0.27f))
                    else -> heave2Pose.lerpTo(standingPose, smoothStep((p - 0.82f) / 0.18f))
                }
            }

            ReviveAnimationType.DUAL_ASSIST,
            ReviveAnimationType.GENTLE_PICKUP_AND_DUST -> {
                val midPitch = startPose.bodyPitch * 0.35f
                val midPose = ProceduralPose(
                    bodyPitch = midPitch,
                    yOffset = groundYForPitch(midPitch),
                    zOffset = centerZForPitch(midPitch),
                    overrideBodyYaw = true,
                    bodyYawDegrees = standingYaw,
                    head = PartRotation(xRot = 0.20f),
                    body = PartRotation(xRot = 0.18f),
                    rightArm = PartRotation(xRot = -1.25f, zRot = 0.85f),
                    leftArm = PartRotation(xRot = -1.25f, zRot = -0.85f),
                    leftLeg = PartRotation(xRot = -0.35f),
                    rightLeg = PartRotation(xRot = 0.35f)
                )
                val eased = smoothStep(p)
                if (eased < 0.5f) startPose.lerpTo(midPose, eased * 2f) else midPose.lerpTo(standingPose, (eased - 0.5f) * 2f)
            }
        }
    }

    /**
     * Computes a helper's synchronized animation pose with mathematically welded torso/leg pivots
     * (`applyConnectedTorsoKinematics`) so the top of the legs NEVER detaches from the bottom of the torso.
     */
    fun calculateReviveHelperPose(
        animationType: ReviveAnimationType,
        slotIndex: Int,
        facingYawDegrees: Float,
        progress: Float,
        helperDeltaY: Float = 0f
    ): ProceduralPose {
        val p = progress.coerceIn(0f, 1f)
        val crouchReach = isCrouchReach(helperDeltaY)

        val rawPose = when (animationType) {
            ReviveAnimationType.HAND_PULL -> {
                val reachT = if (p <= 0.25f) smoothStep(p / 0.25f) else 1f
                val pullT = if (p <= 0.25f) 0f else smoothStep((p - 0.25f) / 0.75f)
                val bendDown = lerp(0.85f, 0.0f, pullT) * reachT + (1f - reachT) * 0.55f
                val pullArmPitch = if (p <= 0.25f) lerp(-0.55f, -1.50f, reachT) else lerp(-1.50f, -0.60f, pullT)
                val pullBodyX = lerp(0.68f * bendDown, -0.06f * sin(pullT * FULL_PI), pullT)
                ProceduralPose(
                    yOffset = -0.14f * bendDown,
                    overrideBodyYaw = true,
                    bodyYawDegrees = facingYawDegrees,
                    head = PartRotation(xRot = 0.48f * bendDown),
                    body = PartRotation(xRot = pullBodyX),
                    rightArm = PartRotation(xRot = pullArmPitch, yRot = lerp(-0.08f, -0.22f, pullT), zRot = 0.10f),
                    leftArm = PartRotation(xRot = lerp(-0.35f, 0.22f, pullT), zRot = -0.25f),
                    leftLeg = PartRotation(xRot = -0.38f * bendDown),
                    rightLeg = PartRotation(xRot = 0.35f * bendDown)
                )
            }

            ReviveAnimationType.SIDE_ARM_LIFT -> {
                val lift = smoothStep(p)
                val bendDown = 1f - lift
                ProceduralPose(
                    bodyRoll = 0.07f * bendDown,
                    yOffset = -0.16f * bendDown,
                    overrideBodyYaw = true,
                    bodyYawDegrees = facingYawDegrees,
                    head = PartRotation(xRot = 0.42f * bendDown, yRot = -0.12f * bendDown),
                    body = PartRotation(xRot = 0.65f * bendDown, zRot = 0.06f * bendDown),
                    leftArm = PartRotation(xRot = lerp(-1.42f, -0.82f, lift), yRot = 0.32f, zRot = -0.18f),
                    rightArm = PartRotation(xRot = lerp(-1.12f, -0.52f, lift), yRot = -0.18f, zRot = 0.18f),
                    leftLeg = PartRotation(xRot = -0.42f * bendDown),
                    rightLeg = PartRotation(xRot = 0.42f * bendDown)
                )
            }

            ReviveAnimationType.HEAVY_TWO_HAND_LIFT,
            ReviveAnimationType.TWO_HAND_BRACED_LIFT -> {
                val twoPhaseLift = if (p <= 0.55f) smoothStep(p / 0.55f) * 0.48f else 0.48f + smoothStep((p - 0.55f) / 0.45f) * 0.52f
                val bendDown = 1f - twoPhaseLift
                val strainPulse = sin(p * FULL_PI * 2f) * 0.05f * bendDown
                ProceduralPose(
                    bodyRoll = 0.06f * bendDown,
                    yOffset = -0.20f * bendDown,
                    overrideBodyYaw = true,
                    bodyYawDegrees = facingYawDegrees,
                    head = PartRotation(xRot = 0.52f * bendDown),
                    body = PartRotation(xRot = 0.82f * bendDown + strainPulse),
                    leftArm = PartRotation(xRot = lerp(-1.58f, -0.82f, twoPhaseLift), yRot = 0.25f, zRot = -0.12f),
                    rightArm = PartRotation(xRot = lerp(-1.58f, -0.82f, twoPhaseLift), yRot = -0.25f, zRot = 0.12f),
                    leftLeg = PartRotation(xRot = -0.50f * bendDown),
                    rightLeg = PartRotation(xRot = 0.50f * bendDown)
                )
            }

            ReviveAnimationType.DUAL_ASSIST,
            ReviveAnimationType.GENTLE_PICKUP_AND_DUST -> {
                val lift = smoothStep(p)
                val bendDown = 1f - lift
                val mirror = if (slotIndex % 2 == 0) 1f else -1f
                val innerArmPitch = lerp(-1.38f, -0.85f, lift)
                val outerArmPitch = lerp(-0.96f, -0.46f, lift)
                val leftArmRot = if (mirror > 0f) PartRotation(xRot = innerArmPitch, yRot = 0.28f, zRot = -0.18f) else PartRotation(xRot = outerArmPitch, zRot = -0.15f)
                val rightArmRot = if (mirror > 0f) PartRotation(xRot = outerArmPitch, zRot = 0.15f) else PartRotation(xRot = innerArmPitch, yRot = -0.28f, zRot = 0.18f)
                ProceduralPose(
                    bodyRoll = 0.05f * bendDown * mirror,
                    yOffset = -0.16f * bendDown,
                    overrideBodyYaw = true,
                    bodyYawDegrees = facingYawDegrees,
                    head = PartRotation(xRot = 0.40f * bendDown, yRot = -0.16f * mirror * bendDown),
                    body = PartRotation(xRot = 0.66f * bendDown),
                    leftArm = leftArmRot,
                    rightArm = rightArmRot,
                    leftLeg = PartRotation(xRot = -0.42f * bendDown * mirror),
                    rightLeg = PartRotation(xRot = 0.42f * bendDown * mirror)
                )
            }
        }

        val withCrouchReach = if (!crouchReach) {
            rawPose
        } else {
            val extraReach = (1f - smoothStep(p) * 0.75f).coerceIn(0.20f, 1.0f)
            val depthScale = ((helperDeltaY - CROUCH_REACH_DELTA_Y_THRESHOLD) / 0.85f).coerceIn(0f, 1f) * 0.35f + 0.65f
            val crouchFactor = extraReach * depthScale
            rawPose.copy(
                yOffset = rawPose.yOffset - 0.18f * crouchFactor,
                head = rawPose.head.copy(xRot = (rawPose.head.xRot + 0.35f * crouchFactor).coerceAtMost(1.15f)),
                body = rawPose.body.copy(xRot = (rawPose.body.xRot + 0.32f * crouchFactor).coerceAtMost(1.18f)),
                leftArm = rawPose.leftArm.copy(xRot = rawPose.leftArm.xRot + 0.25f * crouchFactor),
                rightArm = rawPose.rightArm.copy(xRot = rawPose.rightArm.xRot + 0.25f * crouchFactor),
                leftLeg = PartRotation(xRot = -0.72f * crouchFactor, zRot = -0.08f),
                rightLeg = PartRotation(xRot = 0.68f * crouchFactor, zRot = 0.08f),
                crouchReachActive = true
            )
        }

        return applyConnectedTorsoKinematics(withCrouchReach)
    }

    /**
     * Welds `head`, `leftArm`, `rightArm`, `body`, `leftLeg`, and `rightLeg` pivots together in model pixels
     * whenever `body.xRot` bends forward so the top of the legs NEVER separates from the base of the torso!
     */
    fun applyConnectedTorsoKinematics(pose: ProceduralPose): ProceduralPose {
        val theta = pose.body.xRot
        if (abs(theta) < 1e-4f) return pose

        // Hip joint shifts slightly back as the player bends; shoulders sit exactly 12px above hips along the rotated spine
        val hipDeltaZ = sin(theta) * TORSO_LENGTH_PX
        val shoulderDeltaY = (1f - cos(theta)) * TORSO_LENGTH_PX

        return pose.copy(
            head = pose.head.copy(pivotOffsetY = shoulderDeltaY, pivotOffsetZ = 0f),
            body = pose.body.copy(pivotOffsetY = shoulderDeltaY, pivotOffsetZ = 0f),
            leftArm = pose.leftArm.copy(pivotOffsetY = shoulderDeltaY, pivotOffsetZ = 0f),
            rightArm = pose.rightArm.copy(pivotOffsetY = shoulderDeltaY, pivotOffsetZ = 0f),
            leftLeg = pose.leftLeg.copy(pivotOffsetY = 0f, pivotOffsetZ = hipDeltaZ),
            rightLeg = pose.rightLeg.copy(pivotOffsetY = 0f, pivotOffsetZ = hipDeltaZ)
        )
    }

    /**
     * Compact huddled sitting pose inside a confined 1x1 pit (`0.6 x 0.85 x 0.6` hitbox).
     */
    private fun buildCrampedPose(
        stage: DownedStage,
        bodyYawDegrees: Float,
        headYawOffsetDeg: Float,
        headPitchDeg: Float
    ): ProceduralPose {
        val clampedHeadYaw = headYawOffsetDeg.coerceIn(-40f, 40f) * DEG_TO_RAD
        val headPitch = if (stage == DownedStage.SEVERE) 0.55f else (0.28f + headPitchDeg.coerceIn(-25f, 25f) * DEG_TO_RAD * 0.4f)
        val raw = ProceduralPose(
            bodyPitch = 0f,
            yOffset = -0.52f,
            overrideBodyYaw = true,
            bodyYawDegrees = Vec3d.normalizeYawDegrees(bodyYawDegrees.toDouble()).toFloat(),
            head = PartRotation(xRot = headPitch, yRot = clampedHeadYaw),
            body = PartRotation(xRot = 0.42f),
            leftArm = PartRotation(xRot = -0.95f, yRot = 0.25f, zRot = -0.15f),
            rightArm = PartRotation(xRot = -0.95f, yRot = -0.25f, zRot = 0.15f),
            leftLeg = PartRotation(xRot = -1.45f, yRot = -0.22f),
            rightLeg = PartRotation(xRot = -1.45f, yRot = 0.22f)
        )
        return applyConnectedTorsoKinematics(raw)
    }

    /**
     * LIGHT 50% checkpoint posture: one knee planted on the ground, other leg bent with foot planted,
     * torso slightly hunched forward showing fatigue, smoothly rising as [checkpointProgress] goes `0.50 -> 1.0`.
     */
    private fun buildHalfKneelingPose(
        bodyYawDegrees: Float,
        checkpointProgress: Float,
        headYawOffsetDeg: Float,
        headPitchDeg: Float
    ): ProceduralPose {
        val standT = smoothStep(((checkpointProgress - 0.50f) / 0.50f).coerceIn(0f, 1f))
        val fatigue = 1f - standT
        val clampedHeadYaw = headYawOffsetDeg.coerceIn(-45f, 45f) * DEG_TO_RAD
        val headX = 0.30f * fatigue + headPitchDeg.coerceIn(-25f, 25f) * DEG_TO_RAD * 0.4f

        val raw = ProceduralPose(
            bodyPitch = 0f,
            yOffset = -0.34f * fatigue,
            overrideBodyYaw = true,
            bodyYawDegrees = Vec3d.normalizeYawDegrees(bodyYawDegrees.toDouble()).toFloat(),
            head = PartRotation(xRot = headX, yRot = clampedHeadYaw),
            body = PartRotation(xRot = 0.34f * fatigue),
            // Right hand braced on raised knee, left arm hanging heavily
            rightArm = PartRotation(xRot = -0.78f * fatigue, zRot = 0.14f * fatigue),
            leftArm = PartRotation(xRot = -0.22f * fatigue, zRot = -0.18f * fatigue),
            // Left knee planted back/down, right leg bent forward with foot on floor
            leftLeg = PartRotation(xRot = 0.92f * fatigue),
            rightLeg = PartRotation(xRot = -1.15f * fatigue)
        )
        return applyConnectedTorsoKinematics(raw)
    }

    private fun buildFallPose(
        targetPosture: DownedPosture,
        settledPose: ProceduralPose,
        fallProgress: Float
    ): ProceduralPose {
        val t = fallEase(fallProgress)
        val midFallArc = sin(t * FULL_PI)
        val pitch = settledPose.bodyPitch * t

        val midArms = if (targetPosture == DownedPosture.SUPINE) {
            PartRotation(xRot = -0.85f, zRot = -0.95f) to PartRotation(xRot = -0.85f, zRot = 0.95f)
        } else {
            PartRotation(xRot = -1.75f, zRot = -0.25f) to PartRotation(xRot = -1.75f, zRot = 0.25f)
        }

        val leftArm = PartRotation.ZERO.lerpTo(settledPose.leftArm, t).lerpTo(midArms.first, midFallArc * 0.75f)
        val rightArm = PartRotation.ZERO.lerpTo(settledPose.rightArm, t).lerpTo(midArms.second, midFallArc * 0.75f)
        val leftLeg = PartRotation.ZERO.lerpTo(settledPose.leftLeg, t).lerpTo(PartRotation(xRot = -0.55f), midFallArc * 0.45f)
        val rightLeg = PartRotation.ZERO.lerpTo(settledPose.rightLeg, t).lerpTo(PartRotation(xRot = 0.45f), midFallArc * 0.45f)

        return ProceduralPose(
            bodyPitch = pitch,
            bodyRoll = 0f,
            bodySpineSpin = 0f,
            yOffset = groundYForPitch(pitch),
            zOffset = centerZForPitch(pitch),
            overrideBodyYaw = true,
            bodyYawDegrees = settledPose.bodyYawDegrees,
            head = PartRotation.ZERO.lerpTo(settledPose.head, t),
            body = PartRotation(xRot = if (targetPosture == DownedPosture.PRONE) 0.22f * midFallArc else -0.16f * midFallArc),
            leftArm = leftArm,
            rightArm = rightArm,
            leftLeg = leftLeg,
            rightLeg = rightLeg,
            preserveRightArm = false,
            preserveLeftArm = false
        )
    }

    private fun buildSupinePose(
        stage: DownedStage,
        bodyYawDegrees: Float,
        walkDistance: Float,
        moveSpeed: Float,
        headYawOffsetDeg: Float,
        headPitchDeg: Float,
        rightArmCombatActive: Boolean,
        leftArmCombatActive: Boolean
    ): ProceduralPose {
        val scootAmp = moveSpeed.coerceIn(0f, 1f) * 0.35f
        val scootWave = sin(walkDistance * 5.0f) * scootAmp
        val severeSlump = if (stage == DownedStage.SEVERE) 0.25f else 0f
        val clampedHeadYaw = headYawOffsetDeg.coerceIn(-45f, 45f) * DEG_TO_RAD
        val headLift = if (stage == DownedStage.SEVERE) 0.05f else (0.35f + headPitchDeg.coerceIn(-25f, 25f) * DEG_TO_RAD * 0.35f)
        val allowCombatPreserve = stage == DownedStage.LIGHT
        val pitch = HALF_PI

        return ProceduralPose(
            bodyPitch = pitch,
            bodyRoll = 0f,
            bodySpineSpin = 0f,
            yOffset = groundYForPitch(pitch),
            zOffset = centerZForPitch(pitch),
            overrideBodyYaw = true,
            bodyYawDegrees = Vec3d.normalizeYawDegrees(bodyYawDegrees + 180.0).toFloat(),
            head = PartRotation(xRot = headLift, yRot = clampedHeadYaw),
            body = PartRotation.ZERO,
            leftArm = PartRotation(xRot = -0.20f + scootWave * 0.6f, zRot = -0.35f - severeSlump),
            rightArm = PartRotation(xRot = -0.20f - scootWave * 0.6f, zRot = 0.35f + severeSlump),
            leftLeg = PartRotation(xRot = -0.24f + scootWave, zRot = -0.10f),
            rightLeg = PartRotation(xRot = -0.24f - scootWave, zRot = 0.10f),
            preserveRightArm = allowCombatPreserve && rightArmCombatActive,
            preserveLeftArm = allowCombatPreserve && leftArmCombatActive
        )
    }

    private fun buildPronePose(
        stage: DownedStage,
        bodyYawDegrees: Float,
        walkDistance: Float,
        moveSpeed: Float,
        headYawOffsetDeg: Float,
        headPitchDeg: Float
    ): ProceduralPose {
        val crawlAmp = if (stage == DownedStage.SEVERE) 0f else moveSpeed.coerceIn(0f, 1f)
        val cycle = sin(walkDistance * 4.5f) * crawlAmp
        val clampedHeadYaw = headYawOffsetDeg.coerceIn(-40f, 40f) * DEG_TO_RAD
        val headUp = if (stage == DownedStage.SEVERE) 0.15f else (-0.55f + headPitchDeg.coerceIn(-25f, 25f) * DEG_TO_RAD * 0.35f)
        val pitch = -HALF_PI

        return ProceduralPose(
            bodyPitch = pitch,
            bodyRoll = cycle * 0.08f,
            bodySpineSpin = 0f,
            yOffset = groundYForPitch(pitch),
            zOffset = centerZForPitch(pitch),
            overrideBodyYaw = true,
            bodyYawDegrees = Vec3d.normalizeYawDegrees(bodyYawDegrees.toDouble()).toFloat(),
            head = PartRotation(xRot = headUp, yRot = clampedHeadYaw),
            body = PartRotation.ZERO,
            leftArm = PartRotation(xRot = -2.35f + cycle * 0.55f, zRot = -0.22f),
            rightArm = PartRotation(xRot = -2.35f - cycle * 0.55f, zRot = 0.22f),
            leftLeg = PartRotation(xRot = 0.18f - cycle * 0.45f, zRot = -0.08f),
            rightLeg = PartRotation(xRot = 0.18f + cycle * 0.45f, zRot = 0.08f)
        )
    }

    /**
     * Smoothly blends into the 1-block climb pose starting after `CLIMB_POSE_ACTIVATION_THRESHOLD` (0.08),
     * preventing sudden head/leg snapping or jitter at 3% progress.
     */
    private fun applyClimbOverlay(base: ProceduralPose, climbProgress: Float): ProceduralPose {
        val blendIn = smoothStep(((climbProgress - CLIMB_POSE_ACTIVATION_THRESHOLD) / 0.18f).coerceIn(0f, 1f))
        val eased = smoothStep(climbProgress)
        val pullCycle = sin(climbProgress * FULL_PI * 2f) * blendIn
        val targetClimbPitch = if (base.bodyPitch <= 0f) -0.58f else 0.58f
        val climbPitch = lerp(base.bodyPitch, targetClimbPitch, eased * 0.60f * blendIn)

        val climbPose = base.copy(
            bodyPitch = climbPitch,
            yOffset = groundYForPitch(climbPitch) + 0.06f * eased * blendIn,
            zOffset = centerZForPitch(climbPitch),
            head = base.head.lerpTo(PartRotation(xRot = -0.52f), blendIn),
            leftArm = base.leftArm.lerpTo(PartRotation(xRot = -2.55f + pullCycle * 0.25f, zRot = -0.18f), blendIn),
            rightArm = base.rightArm.lerpTo(PartRotation(xRot = -2.55f - pullCycle * 0.25f, zRot = 0.18f), blendIn),
            leftLeg = base.leftLeg.lerpTo(PartRotation(xRot = -0.35f - pullCycle * 0.28f), blendIn),
            rightLeg = base.rightLeg.lerpTo(PartRotation(xRot = -0.35f + pullCycle * 0.28f), blendIn),
            preserveRightArm = false,
            preserveLeftArm = false
        )
        return climbPose
    }

    private fun centerZForPitch(bodyPitch: Float): Float = -TORSO_CENTER_OFFSET * sin(bodyPitch)

    private fun groundYForPitch(bodyPitch: Float): Float = GROUND_BODY_Y_OFFSET * abs(sin(bodyPitch))

    private fun fallEase(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return if (c < 0.7f) {
            val u = c / 0.7f
            0.85f * u * u
        } else {
            val u = (c - 0.7f) / 0.3f
            0.85f + 0.15f * (1f - (1f - u) * (1f - u))
        }
    }

    private fun smoothStep(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
