package org.ian.revivemod.common.animation.rig

import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.math.ScaleRatioTier
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.ClimbDirection
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.FallTransitionType
import org.ian.revivemod.common.model.PreFallState
import org.ian.revivemod.common.revive.ReviveAnimationType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure Kotlin articulated pose synthesizer for:
 * - Ground-flush `SUPINE` & `PRONE` poses (relaxed bent knees, arm asymmetry, subtle breathing)
 * - Realistic `HALF_KNEELING` pose (one knee + shin flat on ground at 90°, opposite thigh 90° forward + vertical shin planted, hand on knee)
 * - Compact `CRAMPED` pose (1x1 pit)
 * - **Unified continuous `LIGHT` curve `0.00 -> 0.50 -> 1.00`**:
 *   - `0.00 -> 0.50`: smoothly rises from ground (`SUPINE`/`PRONE`) directly into the EXACT `HALF_KNEELING` pose at `0.50`
 *   - `0.50 -> 1.00`: smoothly rises from that EXACT `HALF_KNEELING` pose to `STANDING` at `1.00`
 * - Synchronized helper poses (`HAND_PULL`, `SIDE_ARM_LIFT`, `HEAVY_TWO_HAND_LIFT`, `DUAL_ASSIST`, + `CROUCH_REACH` for `deltaY >= 0.45`)
 */
object ArticulatedPoseSynthesizer {
    const val HALF_PI: Float = (PI / 2.0).toFloat()
    const val FULL_PI: Float = PI.toFloat()
    const val TORSO_CENTER_OFFSET: Float = 0.85f
    const val GROUND_BODY_Y_OFFSET: Float = 0.125f
    const val HALF_KNEELING_GROUND_Y: Float = -0.375f // exactly 6px = thigh/shin length so knee & foot touch floor!
    const val CROUCH_REACH_DELTA_Y_THRESHOLD: Float = 0.45f
    const val CLIMB_POSE_ACTIVATION_THRESHOLD: Float = 0.08f
    private const val DEG_TO_RAD: Float = (PI / 180.0).toFloat()

    fun isCrouchReach(helperDeltaY: Float): Boolean = helperDeltaY >= CROUCH_REACH_DELTA_Y_THRESHOLD

    /**
     * Phase 7.5B: Tight defensive shield guard arm pose for `LIGHT + SUPINE` (lying on back),
     * pulling the elbow bent close to the ribs and angling the forearm across chest/face so the
     * shield sits flush in front of the torso instead of floating far out in the air.
     */
    fun buildSupineShieldBlockingArm(isRightArm: Boolean): ArticulatedLimb {
        val sideSign = if (isRightArm) 1f else -1f
        return ArticulatedLimb(
            upper = JointAngles(
                xRot = -0.76f,
                yRot = -0.68f * sideSign,
                zRot = 0.22f * sideSign
            ),
            lowerBend = 1.18f
        )
    }

    /**
     * Resolves the exact world-space standing yaw (in degrees) matching the end of the revive
     * stand-up pose (`progress = 1.0`) so returning to `ALIVE` never snaps 180° backward.
     */
    fun resolveStandingFacingYaw(posture: DownedPosture, bodyYaw: Double): Float = when (posture) {
        DownedPosture.SUPINE -> Vec3d.normalizeYawDegrees(bodyYaw + 180.0).toFloat()
        DownedPosture.PRONE,
        DownedPosture.HALF_KNEELING,
        DownedPosture.CRAMPED -> Vec3d.normalizeYawDegrees(bodyYaw).toFloat()
    }

    /**
     * Exact `HALF_KNEELING` keyframe pose (at progress = 0.50).
     * - Left leg: thigh vertical (`xRot = 0`), knee bent 90° backward (`lowerBend = +HALF_PI`) -> knee & instep on ground.
     * - Right leg: thigh 90° forward (`xRot = -1.52`), knee bent 90° backward (`lowerBend = +1.52`) -> shin vertical, foot planted flat.
     * - Torso slightly hunched forward (`pitch = 0.24`, `spineBend = 0.14`) showing exhaustion.
     * - Right arm resting hand on raised right knee with bent elbow; left arm hanging relaxed.
     */
    fun buildHalfKneelingKeyframe(
        bodyYawDegrees: Float,
        ageSeconds: Float = 0f,
        headYawOffsetDeg: Float = 0f,
        headPitchDeg: Float = 0f
    ): ArticulatedPose {
        val breath = sin(ageSeconds * 2.6f)
        val clampedHeadYaw = headYawOffsetDeg.coerceIn(-45f, 45f) * DEG_TO_RAD
        val headPitch = 0.26f + breath * 0.025f + headPitchDeg.coerceIn(-25f, 25f) * DEG_TO_RAD * 0.35f

        return ArticulatedPose(
            bodyPitch = 0f,
            bodyRoll = 0f,
            bodySpineSpin = 0f,
            groundOffsetY = HALF_KNEELING_GROUND_Y,
            zOffset = 0f,
            overrideBodyYaw = true,
            bodyYawDegrees = Vec3d.normalizeYawDegrees(bodyYawDegrees.toDouble()).toFloat(),
            head = JointAngles(xRot = headPitch, yRot = clampedHeadYaw),
            torso = ArticulatedTorso(
                pitch = 0.22f,
                yaw = 0.04f,
                roll = 0f,
                spineBend = 0.16f + breath * 0.03f
            ),
            // Right hand braced on raised right knee
            rightArm = ArticulatedLimb(
                upper = JointAngles(xRot = -0.68f, yRot = -0.10f, zRot = 0.08f),
                lowerBend = 0.52f
            ),
            // Left arm hanging heavily at side with slightly bent elbow
            leftArm = ArticulatedLimb(
                upper = JointAngles(xRot = 0.10f, zRot = -0.16f),
                lowerBend = 0.32f
            ),
            // Left leg kneeling: thigh vertical, shin bent 90° back onto ground
            leftLeg = ArticulatedLimb(
                upper = JointAngles(xRot = 0.05f),
                lowerBend = 1.52f
            ),
            // Right leg planted: thigh 90° forward, shin 90° back (= straight vertical down to ground!)
            rightLeg = ArticulatedLimb(
                upper = JointAngles(xRot = -1.52f, yRot = 0.06f),
                lowerBend = 1.52f
            )
        )
    }

    /**
     * Evaluates the continuous `0.50 -> 1.00` stand-up half of the LIGHT curve from `HALF_KNEELING` to `STANDING`.
     */
    fun evaluateHalfKneelingToStanding(
        bodyYawDegrees: Float,
        progress: Float,
        ageSeconds: Float = 0f,
        headYawOffsetDeg: Float = 0f,
        headPitchDeg: Float = 0f
    ): ArticulatedPose {
        val localT = RigEasing.easeInOutCubic(((progress - 0.50f) / 0.50f).coerceIn(0f, 1f))
        val kneeling = buildHalfKneelingKeyframe(bodyYawDegrees, ageSeconds, headYawOffsetDeg, headPitchDeg)
        val standing = ArticulatedPose(
            overrideBodyYaw = true,
            bodyYawDegrees = kneeling.bodyYawDegrees
        )
        return kneeling.lerpTo(standing, localT)
    }

    /**
     * Ground-flush `SUPINE` (back on ground, face/chest up) with relaxed bent knees, arm asymmetry,
     * subtle breathing, and synchronized pulsed **Back Crawl** leg drive (active leg plants foot with
     * bent knee and extends forcefully during push while arms stay free for combat/shield!).
     */
    fun buildSupinePose(
        stage: DownedStage,
        bodyYawDegrees: Float,
        walkDistance: Float = 0f,
        moveSpeed: Float = 0f,
        ageSeconds: Float = 0f,
        headYawOffsetDeg: Float = 0f,
        headPitchDeg: Float = 0f,
        rightArmCombatActive: Boolean = false,
        leftArmCombatActive: Boolean = false,
        backCrawlActive: Boolean = false,
        backCrawlPushing: Boolean = false,
        backCrawlRightLeg: Boolean = true,
        backCrawlProgress: Float = 0f
    ): ArticulatedPose {
        val scootAmp = moveSpeed.coerceIn(0f, 1f) * 0.30f
        val scootWave = sin(walkDistance * 5.0f) * scootAmp
        val breath = sin(ageSeconds * 2.1f)
        val severeSlump = if (stage == DownedStage.SEVERE) 0.22f else 0f
        val clampedHeadYaw = if (stage == DownedStage.SEVERE) 0f else headYawOffsetDeg.coerceIn(-45f, 45f) * DEG_TO_RAD
        val headLift = if (stage == DownedStage.SEVERE) {
            0.04f + breath * 0.015f
        } else {
            0.22f + breath * 0.025f + headPitchDeg.coerceIn(-25f, 25f) * DEG_TO_RAD * 0.30f
        }
        val pitch = -HALF_PI

        // Tactical pulsed Back Crawl leg kinematics:
        // During push (0 -> 1): active leg starts sharply bent (foot planted flat on ground) and
        // extends forcefully backward to propel the body toward the head; during pause it bends
        // back up ready for the alternate leg's next impulse!
        val leftLeg: ArticulatedLimb
        val rightLeg: ArticulatedLimb
        val hipRoll: Float
        if (backCrawlActive && stage != DownedStage.SEVERE) {
            val p = RigEasing.clamp01(backCrawlProgress)
            val activeLegPose = if (backCrawlPushing) {
                val pushT = RigEasing.easeOutQuad(p)
                ArticulatedLimb(
                    upper = JointAngles(xRot = RigEasing.lerp(-1.18f, -0.18f, pushT), zRot = 0.06f),
                    lowerBend = RigEasing.lerp(1.52f, 0.22f, pushT)
                )
            } else {
                // Recovery pause: relax extending leg while preparing alternate leg
                val recT = RigEasing.easeInOutCubic(p)
                ArticulatedLimb(
                    upper = JointAngles(xRot = RigEasing.lerp(-0.18f, -0.30f, recT), zRot = 0.08f),
                    lowerBend = RigEasing.lerp(0.22f, 0.45f, recT)
                )
            }
            val passiveLegPose = if (backCrawlPushing) {
                val prepT = RigEasing.easeInOutCubic(p)
                ArticulatedLimb(
                    upper = JointAngles(xRot = RigEasing.lerp(-0.22f, -0.55f, prepT), zRot = -0.10f),
                    lowerBend = RigEasing.lerp(0.32f, 0.78f, prepT)
                )
            } else {
                val plantT = RigEasing.easeInOutCubic(p)
                ArticulatedLimb(
                    upper = JointAngles(xRot = RigEasing.lerp(-0.55f, -1.18f, plantT), zRot = -0.06f),
                    lowerBend = RigEasing.lerp(0.78f, 1.52f, plantT)
                )
            }
            if (backCrawlRightLeg) {
                rightLeg = activeLegPose
                leftLeg = passiveLegPose
                hipRoll = if (backCrawlPushing) -0.08f * sin(p * FULL_PI) else 0.03f * sin(p * FULL_PI)
            } else {
                leftLeg = activeLegPose.copy(upper = activeLegPose.upper.copy(zRot = -activeLegPose.upper.zRot))
                rightLeg = passiveLegPose.copy(upper = passiveLegPose.upper.copy(zRot = -passiveLegPose.upper.zRot))
                hipRoll = if (backCrawlPushing) 0.08f * sin(p * FULL_PI) else -0.03f * sin(p * FULL_PI)
            }
        } else {
            leftLeg = ArticulatedLimb(
                upper = JointAngles(xRot = -0.26f + scootWave * 0.6f, zRot = -0.09f),
                lowerBend = 0.46f - scootWave * 0.3f
            )
            rightLeg = ArticulatedLimb(
                upper = JointAngles(xRot = -0.16f - scootWave * 0.6f, zRot = 0.12f),
                lowerBend = 0.30f + scootWave * 0.3f
            )
            hipRoll = 0f
        }

        return ArticulatedPose(
            bodyPitch = pitch,
            bodyRoll = hipRoll,
            bodySpineSpin = FULL_PI,
            groundOffsetY = groundYForPitch(pitch),
            zOffset = centerZForPitch(pitch),
            overrideBodyYaw = true,
            bodyYawDegrees = Vec3d.normalizeYawDegrees(bodyYawDegrees.toDouble()).toFloat(),
            head = JointAngles(xRot = headLift, yRot = clampedHeadYaw, zRot = if (stage == DownedStage.SEVERE) 0.14f else 0.03f),
            torso = ArticulatedTorso(spineBend = breath * 0.025f),
            // Arms stay relaxed and free for sword/shield combat!
            leftArm = ArticulatedLimb(
                upper = JointAngles(xRot = -0.10f + scootWave * 0.35f, zRot = -0.34f - severeSlump),
                lowerBend = 0.28f + severeSlump * 0.4f
            ),
            rightArm = ArticulatedLimb(
                upper = JointAngles(xRot = -0.18f - scootWave * 0.35f, zRot = 0.46f + severeSlump),
                lowerBend = 0.42f + severeSlump * 0.3f
            ),
            leftLeg = leftLeg,
            rightLeg = rightLeg,
            preserveRightArm = stage == DownedStage.LIGHT && rightArmCombatActive,
            preserveLeftArm = stage == DownedStage.LIGHT && leftArmCombatActive
        )
    }

    /**
     * Ground-flush `PRONE` (belly/chest on ground, back up) with realistic contralateral alternating
     * crawl cycle: right arm reaches forward together with left knee drawing up, then left arm
     * with right knee, accompanied by hip/shoulder roll, torso counter-twist, and dynamic elbow/knee flexion.
     */
    fun buildPronePose(
        stage: DownedStage,
        bodyYawDegrees: Float,
        walkDistance: Float = 0f,
        moveSpeed: Float = 0f,
        ageSeconds: Float = 0f,
        headYawOffsetDeg: Float = 0f,
        headPitchDeg: Float = 0f,
        tightTurnActive: Boolean = false,
        proneCrawlActive: Boolean = false,
        proneCrawlPulling: Boolean = false,
        proneCrawlRightLead: Boolean = true,
        proneCrawlProgress: Float = 0f
    ): ArticulatedPose {
        val crawlAmp = if (stage == DownedStage.SEVERE) 0f else moveSpeed.coerceIn(0f, 1f)
        // Synchronize contralateral cycle to military ProneCrawlController rhythm when active, else smooth walkDistance
        val s: Float
        val c: Float
        if (proneCrawlActive && stage != DownedStage.SEVERE) {
            val leadSign = if (proneCrawlRightLead) 1f else -1f
            val p = RigEasing.clamp01(proneCrawlProgress)
            if (proneCrawlPulling) {
                // Brisk military pull: sweep forward-to-back decisively across pull stroke
                val pullEased = RigEasing.easeOutQuad(p)
                s = leadSign * (0.25f + 0.75f * sin(pullEased * FULL_PI))
                c = leadSign * cos(pullEased * FULL_PI)
            } else {
                // Very brief micro-pause transitioning to opposite arm/knee
                s = leadSign * (0.25f * (1f - p))
                c = -leadSign * 0.35f
            }
        } else {
            val phase = walkDistance * 4.2f
            s = sin(phase) * crawlAmp
            c = cos(phase) * crawlAmp
        }
        val rightAdvance = s.coerceAtLeast(0f)
        val leftAdvance = (-s).coerceAtLeast(0f)
        val breath = sin(ageSeconds * 2.1f)
        val clampedHeadYaw = if (stage == DownedStage.SEVERE) {
            0f
        } else {
            headYawOffsetDeg.coerceIn(-40f, 40f) * DEG_TO_RAD
        }
        val headUp = if (stage == DownedStage.SEVERE) {
            0.08f
        } else {
            -0.52f + breath * 0.02f + headPitchDeg.coerceIn(-25f, 25f) * DEG_TO_RAD * 0.30f
        }
        val pitch = -HALF_PI
        // When squeezing through a 1-block tight L-corner (TIGHT_TURN), tuck elbows & knees inward cleanly
        val tuckBoost = if (tightTurnActive) 0.52f else 0f
        val zCenter = if (tightTurnActive) centerZForPitch(pitch) * 0.42f else centerZForPitch(pitch)

        return ArticulatedPose(
            bodyPitch = pitch,
            bodyRoll = s * 0.14f,
            bodySpineSpin = 0f,
            groundOffsetY = groundYForPitch(pitch),
            zOffset = zCenter,
            overrideBodyYaw = true,
            bodyYawDegrees = Vec3d.normalizeYawDegrees(bodyYawDegrees.toDouble()).toFloat(),
            head = JointAngles(
                xRot = headUp,
                yRot = clampedHeadYaw - s * 0.08f,
                zRot = if (stage == DownedStage.SEVERE) -0.18f else -s * 0.06f
            ),
            torso = ArticulatedTorso(
                yaw = s * 0.14f,
                roll = -s * 0.08f,
                spineBend = -0.06f + breath * 0.025f
            ),
            // Right arm reaches far forward when s > 0, pulls back firmly when s < 0
            rightArm = ArticulatedLimb(
                upper = JointAngles(
                    xRot = -2.05f - s * 0.68f + tuckBoost * 0.45f,
                    yRot = -0.10f * rightAdvance,
                    zRot = 0.28f + rightAdvance * 0.26f
                ),
                lowerBend = (0.62f + (1f - rightAdvance) * 0.42f + c.coerceAtLeast(0f) * 0.18f + tuckBoost).coerceAtMost(1.75f)
            ),
            // Left arm alternates strictly out-of-phase with right arm
            leftArm = ArticulatedLimb(
                upper = JointAngles(
                    xRot = -2.05f + s * 0.68f + tuckBoost * 0.45f,
                    yRot = 0.10f * leftAdvance,
                    zRot = -0.28f - leftAdvance * 0.26f
                ),
                lowerBend = (0.62f + (1f - leftAdvance) * 0.42f + (-c).coerceAtLeast(0f) * 0.18f + tuckBoost).coerceAtMost(1.75f)
            ),
            // Left knee draws forward/outward IN PHASE with right arm (contralateral crawl!)
            leftLeg = ArticulatedLimb(
                upper = JointAngles(
                    xRot = 0.04f - rightAdvance * 0.62f - tuckBoost * 0.65f,
                    yRot = -rightAdvance * 0.22f,
                    zRot = -0.08f - rightAdvance * 0.34f
                ),
                lowerBend = (0.16f + rightAdvance * 1.05f + tuckBoost * 1.10f).coerceAtMost(1.95f)
            ),
            // Right knee draws forward/outward IN PHASE with left arm (contralateral crawl!)
            rightLeg = ArticulatedLimb(
                upper = JointAngles(
                    xRot = 0.04f - leftAdvance * 0.62f - tuckBoost * 0.65f,
                    yRot = leftAdvance * 0.22f,
                    zRot = 0.08f + leftAdvance * 0.34f
                ),
                lowerBend = (0.16f + leftAdvance * 1.05f + tuckBoost * 1.10f).coerceAtMost(1.95f)
            )
        )
    }

    /**
     * Compact centered fetal/hunched sitting pose inside a 1x1 pit (`CRAMPED`):
     * - Strictly zero longitudinal `zOffset` and balanced forward/back center of mass so the entire
     *   fetal body stays centered at `(0, 0)` inside the `0.6 x 0.85 x 0.6` hitbox without clipping walls.
     * - Allows free head look around (sides and up) outside `SEVERE`.
     */
    fun buildCrampedPose(
        stage: DownedStage,
        bodyYawDegrees: Float,
        ageSeconds: Float = 0f,
        headYawOffsetDeg: Float = 0f,
        headPitchDeg: Float = 0f
    ): ArticulatedPose {
        val breath = sin(ageSeconds * 2.3f)
        val clampedHeadYaw = if (stage == DownedStage.SEVERE) {
            0f
        } else {
            headYawOffsetDeg.coerceIn(-75f, 75f) * DEG_TO_RAD
        }
        val headPitch = if (stage == DownedStage.SEVERE) {
            0.68f
        } else {
            // Allow looking up and around freely while staying comfortably seated
            (0.46f + headPitchDeg.coerceIn(-65f, 35f) * DEG_TO_RAD * 0.72f).coerceIn(-0.45f, 0.75f)
        }

        return ArticulatedPose(
            bodyPitch = 0f,
            bodyRoll = 0f,
            bodySpineSpin = 0f,
            groundOffsetY = -0.60f,
            zOffset = 0f,
            overrideBodyYaw = true,
            bodyYawDegrees = Vec3d.normalizeYawDegrees(bodyYawDegrees.toDouble()).toFloat(),
            head = JointAngles(xRot = headPitch + breath * 0.02f, yRot = clampedHeadYaw),
            // Balanced compact fetal curl keeping head+chest+knees strictly centered within 0.6x0.6 footprint
            torso = ArticulatedTorso(pitch = 0.28f, spineBend = 0.32f + breath * 0.02f),
            leftArm = ArticulatedLimb(JointAngles(xRot = -0.88f, yRot = 0.42f, zRot = -0.16f), lowerBend = 1.35f),
            rightArm = ArticulatedLimb(JointAngles(xRot = -0.88f, yRot = -0.42f, zRot = 0.16f), lowerBend = 1.35f),
            leftLeg = ArticulatedLimb(JointAngles(xRot = -1.48f, yRot = -0.10f, zRot = -0.04f), lowerBend = 2.18f),
            rightLeg = ArticulatedLimb(JointAngles(xRot = -1.48f, yRot = 0.10f, zRot = 0.04f), lowerBend = 2.18f)
        )
    }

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
        ageSeconds: Float = 0f,
        headYawOffsetDeg: Float = 0f,
        headPitchDeg: Float = 0f,
        rightArmCombatActive: Boolean = false,
        leftArmCombatActive: Boolean = false,
        backCrawlActive: Boolean = false,
        backCrawlPushing: Boolean = false,
        backCrawlRightLeg: Boolean = true,
        backCrawlProgress: Float = 0f,
        climbDirection: ClimbDirection = ClimbDirection.FORWARD,
        climbCancelDropping: Boolean = false,
        climbCancelDropProgress: Float = 0f,
        climbCancelledFromProgress: Float = 0f,
        climbCommitThreshold: Float = 0.55f,
        tightTurnActive: Boolean = false,
        proneCrawlActive: Boolean = false,
        proneCrawlPulling: Boolean = false,
        proneCrawlRightLead: Boolean = true,
        proneCrawlProgress: Float = 0f,
        climbFromCramped: Boolean = false,
        fallTransitionType: FallTransitionType = if (posture == DownedPosture.SUPINE) FallTransitionType.BACKWARD_DROP else FallTransitionType.FORWARD_COLLAPSE,
        preFallState: PreFallState = PreFallState.STANDING,
        fallInitialYawDegrees: Float? = null
    ): ArticulatedPose {
        if (posture == DownedPosture.CRAMPED) {
            val crampedBase = buildCrampedPose(stage, bodyYawDegrees, ageSeconds, headYawOffsetDeg, headPitchDeg)
            if (climbCancelDropping && climbCancelledFromProgress > CLIMB_POSE_ACTIVATION_THRESHOLD) {
                val proneEnd = buildPronePose(stage, bodyYawDegrees, ageSeconds = ageSeconds)
                val peak = applyCrampedToProneClimbPose(crampedBase, proneEnd, climbCancelledFromProgress.coerceIn(0f, 1f))
                return peak.lerpTo(crampedBase, fallEase(climbCancelDropProgress.coerceIn(0f, 1f)))
            }
            if (climbProgress > CLIMB_POSE_ACTIVATION_THRESHOLD) {
                val proneEnd = buildPronePose(stage, bodyYawDegrees, ageSeconds = ageSeconds)
                return applyCrampedToProneClimbPose(crampedBase, proneEnd, climbProgress.coerceIn(0f, 1f))
            }
            return crampedBase
        }
        if (posture == DownedPosture.HALF_KNEELING) {
            return evaluateHalfKneelingToStanding(
                bodyYawDegrees = bodyYawDegrees,
                progress = checkpointProgress.toFloat().coerceIn(0.50f, 1.0f),
                ageSeconds = ageSeconds,
                headYawOffsetDeg = headYawOffsetDeg,
                headPitchDeg = headPitchDeg
            )
        }

        val supinePose = buildSupinePose(
            stage, bodyYawDegrees, walkDistance, moveSpeed, ageSeconds,
            headYawOffsetDeg, headPitchDeg, rightArmCombatActive, leftArmCombatActive,
            backCrawlActive, backCrawlPushing, backCrawlRightLeg, backCrawlProgress
        )
        val pronePose = buildPronePose(
            stage, bodyYawDegrees, walkDistance, moveSpeed, ageSeconds, headYawOffsetDeg, headPitchDeg,
            tightTurnActive, proneCrawlActive, proneCrawlPulling, proneCrawlRightLead, proneCrawlProgress
        )
        val settledPose = if (posture == DownedPosture.SUPINE) supinePose else pronePose

        // 1. Contextual standing/moving-to-downed fall animation (Phase 7.5B)
        if (fallProgress < 0.999f) {
            return buildFallPose(
                targetPosture = posture,
                settledPose = settledPose,
                fallProgress = fallProgress.coerceIn(0f, 1f),
                transitionType = fallTransitionType,
                preFallState = preFallState,
                initialYawDegrees = fallInitialYawDegrees
            )
        }

        // 2. Fast gravity drop-back when revive cancelled early
        if (dropBackProgress < 0.999f && dropBackFromProgress > 0.05f) {
            val anim = ReviveAnimationType.resolve(stage, posture, 1)
            val elevatedStart = calculateReviveTargetPose(stage, anim, posture, bodyYawDegrees, dropBackFromProgress, ageSeconds)
            val gravityT = fallEase(dropBackProgress.coerceIn(0f, 1f))
            return elevatedStart.lerpTo(settledPose, gravityT).copy(
                preserveRightArm = false,
                preserveLeftArm = false
            )
        }

        // 3. Smooth 0° <-> 180° longitudinal spine turn-over (bodyPitch stays strictly -HALF_PI for 100% of the turn!)
        val basePose = if (rollProgress > 0f && rollFromPosture != rollTargetPosture &&
            rollFromPosture.isLyingFlat && rollTargetPosture.isLyingFlat
        ) {
            val t = RigEasing.easeInOutCubic(rollProgress)
            val fromPose = if (rollFromPosture == DownedPosture.SUPINE) supinePose else pronePose
            val toPose = if (rollTargetPosture == DownedPosture.SUPINE) supinePose else pronePose
            val spinAngle = RigEasing.lerp(fromPose.bodySpineSpin, toPose.bodySpineSpin, t)
            val midLift = sin(t * FULL_PI) * 0.09f
            val arcWeight = sin(t * FULL_PI) * 0.55f
            val tucked = ArticulatedLimb(JointAngles(xRot = -0.85f), lowerBend = 1.15f)
            ArticulatedPose(
                bodyPitch = -HALF_PI,
                bodyRoll = 0f,
                bodySpineSpin = spinAngle,
                groundOffsetY = GROUND_BODY_Y_OFFSET + midLift,
                zOffset = TORSO_CENTER_OFFSET,
                overrideBodyYaw = true,
                bodyYawDegrees = fromPose.bodyYawDegrees,
                head = fromPose.head.lerpTo(toPose.head, t),
                torso = fromPose.torso.lerpTo(toPose.torso, t),
                leftArm = fromPose.leftArm.lerpTo(toPose.leftArm, t).lerpTo(tucked, arcWeight),
                rightArm = fromPose.rightArm.lerpTo(toPose.rightArm, t).lerpTo(tucked, arcWeight),
                leftLeg = fromPose.leftLeg.lerpTo(toPose.leftLeg, t),
                rightLeg = fromPose.rightLeg.lerpTo(toPose.rightLeg, t)
            )
        } else {
            settledPose
        }

        // 4. Wall-hugging 3-phase directional 1-block ledge climb (PRONE or CRAMPED-origin) + fast cancel drop-back
        if (climbCancelDropping && climbCancelledFromProgress > CLIMB_POSE_ACTIVATION_THRESHOLD) {
            val peakClimbPose = if (climbFromCramped) {
                applyCrampedToProneClimbPose(buildCrampedPose(stage, bodyYawDegrees, ageSeconds), pronePose, climbCancelledFromProgress.coerceIn(0f, 1f))
            } else {
                applyDirectionalLedgeClimbPose(basePose, climbDirection, climbCancelledFromProgress.coerceIn(0f, 1f), climbCommitThreshold)
            }
            val gravityT = fallEase(climbCancelDropProgress.coerceIn(0f, 1f))
            return peakClimbPose.lerpTo(basePose, gravityT)
        }
        if (climbProgress > CLIMB_POSE_ACTIVATION_THRESHOLD) {
            if (climbFromCramped) {
                return applyCrampedToProneClimbPose(buildCrampedPose(stage, bodyYawDegrees, ageSeconds), pronePose, climbProgress.coerceIn(0f, 1f))
            }
            return applyDirectionalLedgeClimbPose(
                base = basePose,
                direction = climbDirection,
                climbProgress = climbProgress.coerceIn(0f, 1f),
                commitThreshold = climbCommitThreshold
            )
        }

        return basePose
    }

    /**
     * Computes synchronized target revive pose across `0.00 -> 1.00`.
     *
     * **LIGHT stage unified continuous curve:**
     * - `0.00 -> 0.50`: smoothly rises from ground (`SUPINE` or `PRONE`) directly into exact `HALF_KNEELING` at `0.50`.
     * - `0.50 -> 1.00`: smoothly rises from exact `HALF_KNEELING` at `0.50` to `STANDING` at `1.00`.
     */
    fun calculateReviveTargetPose(
        stage: DownedStage,
        animationType: ReviveAnimationType,
        initialPosture: DownedPosture,
        bodyYawDegrees: Float,
        progress: Float,
        ageSeconds: Float = 0f
    ): ArticulatedPose {
        val p = RigEasing.clamp01(progress)

        // Phase 5.9: LARGE_HELPING_SMALL (GENTLE_PICKUP_AND_DUST) — lifted effortlessly onto feet
        // across 0.00 -> 0.55, then stands upright while big helper gently dusts off their shoulders (0.55 -> 1.00)!
        if (animationType == ReviveAnimationType.GENTLE_PICKUP_AND_DUST) {
            val startPose = when (initialPosture) {
                DownedPosture.CRAMPED -> buildCrampedPose(stage, bodyYawDegrees, ageSeconds)
                DownedPosture.HALF_KNEELING -> buildHalfKneelingKeyframe(bodyYawDegrees, ageSeconds)
                DownedPosture.SUPINE -> buildSupinePose(stage, bodyYawDegrees, ageSeconds = ageSeconds)
                DownedPosture.PRONE -> buildPronePose(stage, bodyYawDegrees, ageSeconds = ageSeconds)
            }
            val standingYaw = resolveStandingFacingYaw(initialPosture, bodyYawDegrees.toDouble())
            val standingAligned = ArticulatedPose(
                overrideBodyYaw = true,
                bodyYawDegrees = startPose.bodyYawDegrees,
                bodySpineSpin = startPose.bodySpineSpin,
                head = JointAngles(xRot = -0.34f), // looking up at the giant helper
                torso = ArticulatedTorso(spineBend = 0.03f),
                leftArm = ArticulatedLimb(JointAngles(xRot = 0.04f, zRot = -0.14f), lowerBend = 0.18f),
                rightArm = ArticulatedLimb(JointAngles(xRot = 0.04f, zRot = 0.14f), lowerBend = 0.18f)
            )
            if (p <= 0.55f) {
                val liftT = RigEasing.easeInOutCubic((p / 0.55f).coerceIn(0f, 1f))
                val midLiftPitch = startPose.bodyPitch * 0.35f
                val midLift = ArticulatedPose(
                    bodyPitch = midLiftPitch,
                    bodySpineSpin = startPose.bodySpineSpin,
                    groundOffsetY = groundYForPitch(midLiftPitch) + 0.12f,
                    zOffset = centerZForPitch(midLiftPitch),
                    overrideBodyYaw = true,
                    bodyYawDegrees = startPose.bodyYawDegrees,
                    head = JointAngles(xRot = -0.20f),
                    torso = ArticulatedTorso(pitch = 0.10f, spineBend = 0.08f),
                    leftArm = ArticulatedLimb(JointAngles(xRot = -0.45f, zRot = -0.35f), lowerBend = 0.35f),
                    rightArm = ArticulatedLimb(JointAngles(xRot = -0.45f, zRot = 0.35f), lowerBend = 0.35f),
                    leftLeg = ArticulatedLimb(JointAngles(xRot = -0.25f), lowerBend = 0.48f),
                    rightLeg = ArticulatedLimb(JointAngles(xRot = -0.18f), lowerBend = 0.42f)
                )
                return if (liftT <= 0.50f) {
                    startPose.lerpTo(midLift, liftT * 2f)
                } else {
                    midLift.lerpTo(standingAligned, (liftT - 0.50f) * 2f)
                }
            } else {
                // 0.55 -> 1.00: standing steadily while being dusted off, settling cleanly into standingYaw!
                val dustT = ((p - 0.55f) / 0.45f).coerceIn(0f, 1f)
                val sway = sin(dustT * FULL_PI * 4f) * 0.05f * (1f - dustT * 0.6f)
                return ArticulatedPose(
                    overrideBodyYaw = true,
                    bodyYawDegrees = standingYaw,
                    head = JointAngles(xRot = RigEasing.lerp(-0.34f, -0.10f, dustT), yRot = sway * 1.5f),
                    torso = ArticulatedTorso(yaw = sway, roll = sway * 0.6f, spineBend = 0.02f * (1f - dustT)),
                    leftArm = ArticulatedLimb(JointAngles(zRot = -0.14f * (1f - dustT) - abs(sway)), lowerBend = 0.16f * (1f - dustT)),
                    rightArm = ArticulatedLimb(JointAngles(zRot = 0.14f * (1f - dustT) + abs(sway)), lowerBend = 0.16f * (1f - dustT))
                )
            }
        }

        // Unified continuous 0% -> 50% (HALF_KNEELING) -> 100% (STANDING) curve for LIGHT stage!
        if (stage == DownedStage.LIGHT) {
            val kneelingYaw = if (initialPosture == DownedPosture.SUPINE) {
                Vec3d.normalizeYawDegrees(bodyYawDegrees + 180.0).toFloat()
            } else {
                Vec3d.normalizeYawDegrees(bodyYawDegrees.toDouble()).toFloat()
            }
            val halfKneeling = buildHalfKneelingKeyframe(kneelingYaw, ageSeconds)

            if (p >= 0.50f) {
                if (animationType == ReviveAnimationType.HAND_PULL && initialPosture != DownedPosture.HALF_KNEELING) {
                    // Maintain right-hand grip continuously from 50% -> 82% while being pulled upright, then release smoothly!
                    val base = evaluateHalfKneelingToStanding(kneelingYaw, p, ageSeconds)
                    val liftT = RigEasing.easeInOutCubic(((p - 0.50f) / 0.50f).coerceIn(0f, 1f))
                    val releaseT = if (p <= 0.80f) 0f else RigEasing.easeInOutCubic(((p - 0.80f) / 0.20f).coerceIn(0f, 1f))
                    val gripStrength = 1f - releaseT
                    val gripArm = ArticulatedLimb(
                        upper = JointAngles(
                            xRot = RigEasing.lerp(-1.62f, -1.28f, liftT),
                            yRot = -0.38f,
                            zRot = -0.22f
                        ),
                        lowerBend = RigEasing.lerp(0.80f, 0.35f, liftT)
                    )
                    return base.copy(rightArm = base.rightArm.lerpTo(gripArm, gripStrength))
                }
                return evaluateHalfKneelingToStanding(kneelingYaw, p, ageSeconds)
            }

            // 0.00 -> 0.50: lift from lying posture directly into exact `halfKneeling`!
            val startPose = when (initialPosture) {
                DownedPosture.CRAMPED -> buildCrampedPose(stage, kneelingYaw, ageSeconds)
                DownedPosture.HALF_KNEELING -> halfKneeling
                DownedPosture.SUPINE -> buildSupinePose(stage, bodyYawDegrees, ageSeconds = ageSeconds)
                DownedPosture.PRONE -> buildPronePose(stage, bodyYawDegrees, ageSeconds = ageSeconds)
            }
            // Express the target HALF_KNEELING in startPose's (bodyYawDegrees, bodySpineSpin) frame so
            // SUPINE (bodyYaw, spineSpin=PI) lifts cleanly into the exact world orientation of HALF_KNEELING(bodyYaw+180, 0)!
            val halfKneelingAligned = if (animationType == ReviveAnimationType.HAND_PULL && initialPosture != DownedPosture.HALF_KNEELING) {
                halfKneeling.copy(
                    bodyYawDegrees = startPose.bodyYawDegrees,
                    bodySpineSpin = startPose.bodySpineSpin,
                    rightArm = ArticulatedLimb(JointAngles(xRot = -1.62f, yRot = -0.38f, zRot = -0.22f), lowerBend = 0.80f)
                )
            } else {
                halfKneeling.copy(
                    bodyYawDegrees = startPose.bodyYawDegrees,
                    bodySpineSpin = startPose.bodySpineSpin
                )
            }

            val localT = p / 0.50f // 0..1 across first half
            // Intermediate reach pose at p = 0.22 (hand reaching out for HAND_PULL or bracing for SIDE_ARM_LIFT)
            val reachPose = when (animationType) {
                ReviveAnimationType.HAND_PULL -> {
                    val reachPitch = RigEasing.lerp(startPose.bodyPitch, -0.76f, 0.55f)
                    startPose.copy(
                        bodyPitch = reachPitch,
                        groundOffsetY = groundYForPitch(reachPitch),
                        zOffset = centerZForPitch(reachPitch),
                        head = JointAngles(xRot = 0.45f, yRot = 0.06f),
                        torso = ArticulatedTorso(pitch = 0.16f, yaw = 0.14f, spineBend = 0.18f),
                        // Right arm reaches forward & slightly inward to meet helper's right hand!
                        rightArm = ArticulatedLimb(JointAngles(xRot = -1.12f, yRot = -0.22f, zRot = -0.10f), lowerBend = 0.14f),
                        leftArm = ArticulatedLimb(JointAngles(xRot = 0.38f, zRot = -0.32f), lowerBend = 0.55f),
                        leftLeg = ArticulatedLimb(JointAngles(xRot = -0.45f), lowerBend = 0.95f),
                        rightLeg = ArticulatedLimb(JointAngles(xRot = -0.85f), lowerBend = 1.15f)
                    )
                }

                ReviveAnimationType.SIDE_ARM_LIFT -> {
                    val bracePitch = startPose.bodyPitch * 0.58f
                    startPose.copy(
                        bodyPitch = bracePitch,
                        bodyRoll = 0.14f,
                        bodySpineSpin = startPose.bodySpineSpin - 0.32f,
                        groundOffsetY = groundYForPitch(bracePitch),
                        zOffset = centerZForPitch(bracePitch),
                        head = JointAngles(xRot = -0.35f, yRot = -0.22f),
                        torso = ArticulatedTorso(pitch = 0.18f, spineBend = 0.14f),
                        leftArm = ArticulatedLimb(JointAngles(xRot = -1.25f, zRot = -0.30f), lowerBend = 0.55f),
                        rightArm = ArticulatedLimb(JointAngles(xRot = -1.85f, zRot = 0.48f), lowerBend = 0.45f),
                        leftLeg = ArticulatedLimb(JointAngles(xRot = -0.25f), lowerBend = 0.95f),
                        rightLeg = ArticulatedLimb(JointAngles(xRot = -0.95f), lowerBend = 1.10f)
                    )
                }

                else -> startPose.lerpTo(halfKneelingAligned, 0.45f).copy(
                    rightArm = ArticulatedLimb(JointAngles(xRot = -1.35f, zRot = 0.65f), lowerBend = 0.45f),
                    leftArm = ArticulatedLimb(JointAngles(xRot = -1.35f, zRot = -0.65f), lowerBend = 0.45f)
                )
            }

            return if (localT <= 0.45f) {
                startPose.lerpTo(reachPose, RigEasing.easeInOutCubic(localT / 0.45f))
            } else {
                reachPose.lerpTo(halfKneelingAligned, RigEasing.easeInOutCubic((localT - 0.45f) / 0.55f))
            }
        }

        // MEDIUM / SEVERE: heavy lift from lying posture to standing across 0.0 -> 1.0
        val startPose = when (initialPosture) {
            DownedPosture.CRAMPED -> buildCrampedPose(stage, bodyYawDegrees, ageSeconds)
            DownedPosture.HALF_KNEELING -> buildHalfKneelingKeyframe(bodyYawDegrees, ageSeconds)
            DownedPosture.SUPINE -> buildSupinePose(stage, bodyYawDegrees, ageSeconds = ageSeconds)
            DownedPosture.PRONE -> buildPronePose(stage, bodyYawDegrees, ageSeconds = ageSeconds)
        }
        val standing = ArticulatedPose(
            overrideBodyYaw = true,
            bodyYawDegrees = startPose.bodyYawDegrees,
            bodySpineSpin = startPose.bodySpineSpin
        )

        val heave1Pitch = startPose.bodyPitch * 0.52f
        val heave1 = ArticulatedPose(
            bodyPitch = heave1Pitch,
            bodyRoll = if (animationType == ReviveAnimationType.DUAL_ASSIST) 0f else -0.14f,
            bodySpineSpin = startPose.bodySpineSpin,
            groundOffsetY = groundYForPitch(heave1Pitch),
            zOffset = centerZForPitch(heave1Pitch),
            overrideBodyYaw = true,
            bodyYawDegrees = startPose.bodyYawDegrees,
            head = JointAngles(xRot = 0.36f, yRot = if (animationType == ReviveAnimationType.DUAL_ASSIST) 0f else -0.18f),
            torso = ArticulatedTorso(pitch = 0.25f, spineBend = 0.20f),
            rightArm = ArticulatedLimb(JointAngles(xRot = -1.30f, zRot = 0.72f), lowerBend = 0.55f),
            leftArm = if (animationType == ReviveAnimationType.DUAL_ASSIST) {
                ArticulatedLimb(JointAngles(xRot = -1.30f, zRot = -0.72f), lowerBend = 0.55f)
            } else {
                ArticulatedLimb(JointAngles(xRot = 0.20f, zRot = -0.28f), lowerBend = 0.45f)
            },
            leftLeg = ArticulatedLimb(JointAngles(xRot = -0.45f), lowerBend = 0.85f),
            rightLeg = ArticulatedLimb(JointAngles(xRot = -0.35f), lowerBend = 0.75f)
        )
        val heave2Pitch = startPose.bodyPitch * 0.16f
        val heave2 = ArticulatedPose(
            bodyPitch = heave2Pitch,
            bodyRoll = if (animationType == ReviveAnimationType.DUAL_ASSIST) 0f else -0.06f,
            bodySpineSpin = startPose.bodySpineSpin,
            groundOffsetY = groundYForPitch(heave2Pitch) - 0.10f,
            zOffset = centerZForPitch(heave2Pitch),
            overrideBodyYaw = true,
            bodyYawDegrees = startPose.bodyYawDegrees,
            head = JointAngles(xRot = 0.18f),
            torso = ArticulatedTorso(pitch = 0.16f, spineBend = 0.10f),
            rightArm = ArticulatedLimb(JointAngles(xRot = -0.90f, zRot = 0.52f), lowerBend = 0.40f),
            leftArm = if (animationType == ReviveAnimationType.DUAL_ASSIST) {
                ArticulatedLimb(JointAngles(xRot = -0.90f, zRot = -0.52f), lowerBend = 0.40f)
            } else {
                ArticulatedLimb(JointAngles(xRot = 0.08f, zRot = -0.14f), lowerBend = 0.25f)
            },
            leftLeg = ArticulatedLimb(JointAngles(xRot = -0.22f), lowerBend = 0.40f),
            rightLeg = ArticulatedLimb(JointAngles(xRot = 0.12f), lowerBend = 0.25f)
        )

        return when {
            p <= 0.55f -> startPose.lerpTo(heave1, RigEasing.easeInOutCubic(p / 0.55f))
            p <= 0.82f -> heave1.lerpTo(heave2, RigEasing.easeInOutCubic((p - 0.55f) / 0.27f))
            else -> heave2.lerpTo(standing, RigEasing.easeOutQuad((p - 0.82f) / 0.18f))
        }
    }

    /**
     * Computes synchronized articulated helper pose (`HAND_PULL`, `SIDE_ARM_LIFT`, `HEAVY_TWO_HAND_LIFT`,
     * `DUAL_ASSIST`, `TWO_HAND_BRACED_LIFT` for `SMALL_HELPING_LARGE`, `GENTLE_PICKUP_AND_DUST` for
     * `LARGE_HELPING_SMALL`, plus dynamic `SIMILAR` arm pitch aiming at `targetHandHeight` and
     * `CROUCH_REACH` / `IN_PLACE_LIFT`).
     */
    fun calculateReviveHelperPose(
        animationType: ReviveAnimationType,
        slotIndex: Int,
        facingYawDegrees: Float,
        progress: Float,
        helperDeltaY: Float = 0f,
        inPlaceSafe: Boolean = false,
        helperScale: Float = 1.0f,
        targetScale: Float = 1.0f
    ): ArticulatedPose {
        val p = RigEasing.clamp01(progress)
        val crouchReach = inPlaceSafe || isCrouchReach(helperDeltaY)
        val scaleTier = ScaleAwareMetrics.classifyRatio(helperScale.toDouble(), targetScale.toDouble())
        val similarArmPitchDelta = if (scaleTier == ScaleRatioTier.SIMILAR) {
            ScaleAwareMetrics.computeSimilarArmPitchAdjustment(helperScale.toDouble(), targetScale.toDouble(), p)
        } else {
            0f
        }

        val basePose = when (animationType) {
            ReviveAnimationType.HAND_PULL -> {
                val reachT = if (p <= 0.25f) RigEasing.easeInOutCubic(p / 0.25f) else 1f
                val pullT = if (p <= 0.25f) 0f else RigEasing.easeInOutCubic((p - 0.25f) / 0.75f)
                val bendDown = RigEasing.lerp(0.60f, 0.05f, pullT) * reachT + (1f - reachT) * 0.35f
                val armPitch = if (p <= 0.25f) RigEasing.lerp(-0.65f, -1.42f, reachT) else RigEasing.lerp(-1.42f, -0.95f, pullT)
                val elbowFlex = if (p <= 0.25f) RigEasing.lerp(0.15f, 0.14f, reachT) else RigEasing.lerp(0.14f, 0.42f, pullT)
                ArticulatedPose(
                    groundOffsetY = -0.10f * bendDown,
                    overrideBodyYaw = true,
                    bodyYawDegrees = facingYawDegrees,
                    head = JointAngles(xRot = 0.38f * bendDown, yRot = -0.10f * bendDown),
                    torso = ArticulatedTorso(
                        pitch = RigEasing.lerp(0.42f * bendDown, -0.04f * sin(pullT * FULL_PI), pullT),
                        yaw = -0.22f * bendDown,
                        spineBend = 0.20f * bendDown
                    ),
                    // Right arm angled cleanly to lock directly onto target's right wrist/palm!
                    rightArm = ArticulatedLimb(
                        upper = JointAngles(xRot = armPitch, yRot = RigEasing.lerp(-0.20f, -0.14f, pullT), zRot = 0.22f),
                        lowerBend = elbowFlex
                    ),
                    leftArm = ArticulatedLimb(
                        upper = JointAngles(xRot = RigEasing.lerp(-0.22f, 0.20f, pullT), zRot = -0.22f),
                        lowerBend = 0.32f * bendDown
                    ),
                    leftLeg = ArticulatedLimb(JointAngles(xRot = -0.40f * bendDown), lowerBend = 0.58f * bendDown),
                    rightLeg = ArticulatedLimb(JointAngles(xRot = 0.28f * bendDown), lowerBend = 0.48f * bendDown)
                )
            }

            ReviveAnimationType.SIDE_ARM_LIFT -> {
                val lift = RigEasing.easeInOutCubic(p)
                val bendDown = 1f - lift
                ArticulatedPose(
                    bodyRoll = 0.06f * bendDown,
                    groundOffsetY = -0.16f * bendDown,
                    overrideBodyYaw = true,
                    bodyYawDegrees = facingYawDegrees,
                    head = JointAngles(xRot = 0.42f * bendDown, yRot = -0.12f * bendDown),
                    torso = ArticulatedTorso(pitch = 0.52f * bendDown, spineBend = 0.20f * bendDown),
                    leftArm = ArticulatedLimb(
                        upper = JointAngles(xRot = RigEasing.lerp(-1.38f, -0.78f, lift), yRot = 0.30f, zRot = -0.16f),
                        lowerBend = RigEasing.lerp(0.35f, 0.80f, lift)
                    ),
                    rightArm = ArticulatedLimb(
                        upper = JointAngles(xRot = RigEasing.lerp(-1.08f, -0.50f, lift), yRot = -0.18f, zRot = 0.16f),
                        lowerBend = RigEasing.lerp(0.45f, 0.65f, lift)
                    ),
                    leftLeg = ArticulatedLimb(JointAngles(xRot = -0.50f * bendDown), lowerBend = 0.72f * bendDown),
                    rightLeg = ArticulatedLimb(JointAngles(xRot = 0.36f * bendDown), lowerBend = 0.60f * bendDown)
                )
            }

            ReviveAnimationType.HEAVY_TWO_HAND_LIFT -> {
                val twoPhaseLift = if (p <= 0.55f) {
                    RigEasing.easeInOutCubic(p / 0.55f) * 0.48f
                } else {
                    0.48f + RigEasing.easeInOutCubic((p - 0.55f) / 0.45f) * 0.52f
                }
                val bendDown = 1f - twoPhaseLift
                val strain = sin(p * FULL_PI * 2f) * 0.04f * bendDown
                ArticulatedPose(
                    bodyRoll = 0.05f * bendDown,
                    groundOffsetY = -0.22f * bendDown,
                    overrideBodyYaw = true,
                    bodyYawDegrees = facingYawDegrees,
                    head = JointAngles(xRot = 0.52f * bendDown),
                    torso = ArticulatedTorso(pitch = 0.64f * bendDown + strain, spineBend = 0.26f * bendDown),
                    leftArm = ArticulatedLimb(
                        upper = JointAngles(xRot = RigEasing.lerp(-1.55f, -0.78f, twoPhaseLift), yRot = 0.24f, zRot = -0.12f),
                        lowerBend = RigEasing.lerp(0.32f, 0.85f, twoPhaseLift)
                    ),
                    rightArm = ArticulatedLimb(
                        upper = JointAngles(xRot = RigEasing.lerp(-1.55f, -0.78f, twoPhaseLift), yRot = -0.24f, zRot = 0.12f),
                        lowerBend = RigEasing.lerp(0.32f, 0.85f, twoPhaseLift)
                    ),
                    leftLeg = ArticulatedLimb(JointAngles(xRot = -0.58f * bendDown), lowerBend = 0.88f * bendDown),
                    rightLeg = ArticulatedLimb(JointAngles(xRot = 0.42f * bendDown), lowerBend = 0.72f * bendDown)
                )
            }

            ReviveAnimationType.DUAL_ASSIST -> {
                val lift = RigEasing.easeInOutCubic(p)
                val bendDown = 1f - lift
                val mirror = if (slotIndex % 2 == 0) 1f else -1f
                val innerUpper = JointAngles(xRot = RigEasing.lerp(-1.35f, -0.82f, lift), yRot = 0.28f * mirror, zRot = -0.16f * mirror)
                val outerUpper = JointAngles(xRot = RigEasing.lerp(-0.92f, -0.45f, lift), zRot = 0.14f * mirror)
                val innerLimb = ArticulatedLimb(innerUpper, lowerBend = RigEasing.lerp(0.38f, 0.78f, lift))
                val outerLimb = ArticulatedLimb(outerUpper, lowerBend = RigEasing.lerp(0.32f, 0.55f, lift))
                ArticulatedPose(
                    bodyRoll = 0.05f * bendDown * mirror,
                    groundOffsetY = -0.18f * bendDown,
                    overrideBodyYaw = true,
                    bodyYawDegrees = facingYawDegrees,
                    head = JointAngles(xRot = 0.40f * bendDown, yRot = -0.16f * mirror * bendDown),
                    torso = ArticulatedTorso(pitch = 0.52f * bendDown, spineBend = 0.18f * bendDown),
                    leftArm = if (mirror > 0f) innerLimb else outerLimb,
                    rightArm = if (mirror > 0f) outerLimb else innerLimb,
                    leftLeg = ArticulatedLimb(JointAngles(xRot = -0.48f * bendDown), lowerBend = 0.72f * bendDown),
                    rightLeg = ArticulatedLimb(JointAngles(xRot = 0.38f * bendDown), lowerBend = 0.62f * bendDown)
                )
            }

            ReviveAnimationType.TWO_HAND_BRACED_LIFT -> {
                // Phase 5.9 (SMALL_HELPING_LARGE, ratio < 0.75):
                // Small helper plants feet wide & low, braces BOTH hands under the giant's back/chest
                // and leans back with full body weight and visible rhythmic exertion!
                val lift = RigEasing.easeInOutCubic(p)
                val strain = sin(p * FULL_PI * 4f) * 0.06f * (1f - lift * 0.5f)
                val leanBack = RigEasing.lerp(0.32f, -0.22f, lift)
                val squat = RigEasing.lerp(1.0f, 0.25f, lift)
                ArticulatedPose(
                    groundOffsetY = -0.20f * squat,
                    overrideBodyYaw = true,
                    bodyYawDegrees = facingYawDegrees,
                    head = JointAngles(xRot = RigEasing.lerp(-0.28f, -0.48f, lift) + strain * 0.5f),
                    torso = ArticulatedTorso(
                        pitch = leanBack + strain,
                        spineBend = RigEasing.lerp(0.16f, -0.14f, lift) + strain * 0.6f
                    ),
                    // Both hands reach forward/upward bracing tightly under giant's torso/shoulders
                    leftArm = ArticulatedLimb(
                        upper = JointAngles(xRot = RigEasing.lerp(-1.55f, -2.05f, lift) + strain, yRot = 0.20f, zRot = -0.18f),
                        lowerBend = RigEasing.lerp(0.45f, 0.88f, lift)
                    ),
                    rightArm = ArticulatedLimb(
                        upper = JointAngles(xRot = RigEasing.lerp(-1.55f, -2.05f, lift) + strain, yRot = -0.20f, zRot = 0.18f),
                        lowerBend = RigEasing.lerp(0.45f, 0.88f, lift)
                    ),
                    // Wide braced stance digging heels in
                    leftLeg = ArticulatedLimb(
                        upper = JointAngles(xRot = -0.58f * squat, zRot = -0.24f * squat),
                        lowerBend = 0.92f * squat
                    ),
                    rightLeg = ArticulatedLimb(
                        upper = JointAngles(xRot = 0.44f * squat, zRot = 0.24f * squat),
                        lowerBend = 0.78f * squat
                    )
                )
            }

            ReviveAnimationType.GENTLE_PICKUP_AND_DUST -> {
                // Phase 5.9 (LARGE_HELPING_SMALL, ratio > 1.35):
                // 0.00 -> 0.55: Big helper bends/squats slightly and lifts tiny ally easily onto their feet.
                // 0.55 -> 1.00: Big helper leans down gently and brushes dust off the small ally's shoulders!
                if (p <= 0.55f) {
                    val liftT = RigEasing.easeInOutCubic((p / 0.55f).coerceIn(0f, 1f))
                    val bend = RigEasing.lerp(0.95f, 0.42f, liftT)
                    ArticulatedPose(
                        groundOffsetY = -0.26f * bend,
                        overrideBodyYaw = true,
                        bodyYawDegrees = facingYawDegrees,
                        head = JointAngles(xRot = 0.62f * bend),
                        torso = ArticulatedTorso(pitch = 0.68f * bend, spineBend = 0.22f * bend),
                        leftArm = ArticulatedLimb(
                            upper = JointAngles(xRot = RigEasing.lerp(-1.28f, -0.82f, liftT), yRot = 0.28f, zRot = -0.14f),
                            lowerBend = RigEasing.lerp(0.42f, 0.92f, liftT)
                        ),
                        rightArm = ArticulatedLimb(
                            upper = JointAngles(xRot = RigEasing.lerp(-1.28f, -0.82f, liftT), yRot = -0.28f, zRot = 0.14f),
                            lowerBend = RigEasing.lerp(0.42f, 0.92f, liftT)
                        ),
                        leftLeg = ArticulatedLimb(JointAngles(xRot = -0.62f * bend), lowerBend = 1.05f * bend),
                        rightLeg = ArticulatedLimb(JointAngles(xRot = 0.36f * bend), lowerBend = 0.88f * bend)
                    )
                } else {
                    val dustT = ((p - 0.55f) / 0.45f).coerceIn(0f, 1f)
                    val easeOut = 1f - RigEasing.easeInOutCubic(((dustT - 0.78f) / 0.22f).coerceIn(0f, 1f))
                    val patWave = sin(dustT * FULL_PI * 4f)
                    val bend = 0.42f * easeOut
                    ArticulatedPose(
                        groundOffsetY = -0.20f * bend,
                        overrideBodyYaw = true,
                        bodyYawDegrees = facingYawDegrees,
                        head = JointAngles(xRot = 0.54f * easeOut, zRot = patWave * 0.04f * easeOut),
                        torso = ArticulatedTorso(pitch = 0.48f * easeOut, spineBend = 0.16f * easeOut),
                        // Gentle alternating shoulder-dusting patting motion!
                        leftArm = ArticulatedLimb(
                            upper = JointAngles(
                                xRot = (-0.82f + patWave * 0.18f) * easeOut,
                                yRot = (0.30f + patWave * 0.12f) * easeOut,
                                zRot = -0.12f * easeOut
                            ),
                            lowerBend = (0.85f - patWave * 0.24f) * easeOut
                        ),
                        rightArm = ArticulatedLimb(
                            upper = JointAngles(
                                xRot = (-0.82f - patWave * 0.18f) * easeOut,
                                yRot = (-0.30f + patWave * 0.12f) * easeOut,
                                zRot = 0.12f * easeOut
                            ),
                            lowerBend = (0.85f + patWave * 0.24f) * easeOut
                        ),
                        leftLeg = ArticulatedLimb(JointAngles(xRot = -0.44f * bend), lowerBend = 0.75f * bend),
                        rightLeg = ArticulatedLimb(JointAngles(xRot = 0.28f * bend), lowerBend = 0.62f * bend)
                    )
                }
            }
        }

        // Apply dynamic arm-pitch aiming toward target's real hand height when helper & target are SIMILAR scale
        val scaleAimed = if (abs(similarArmPitchDelta) > 1e-4f) {
            basePose.copy(
                rightArm = basePose.rightArm.copy(
                    upper = basePose.rightArm.upper.copy(xRot = basePose.rightArm.upper.xRot + similarArmPitchDelta)
                ),
                leftArm = basePose.leftArm.copy(
                    upper = basePose.leftArm.upper.copy(xRot = basePose.leftArm.upper.xRot + similarArmPitchDelta * 0.75f)
                )
            )
        } else {
            basePose
        }

        if (!crouchReach) return scaleAimed

        val extraReach = (1f - RigEasing.easeInOutCubic(p) * 0.75f).coerceIn(0.20f, 1.0f)
        val depthScale = if (inPlaceSafe && !isCrouchReach(helperDeltaY)) {
            0.78f
        } else {
            ((helperDeltaY - CROUCH_REACH_DELTA_Y_THRESHOLD) / 0.85f).coerceIn(0f, 1f) * 0.35f + 0.65f
        }
        val crouch = extraReach * depthScale
        return scaleAimed.copy(
            groundOffsetY = scaleAimed.groundOffsetY - 0.18f * crouch,
            head = scaleAimed.head.copy(xRot = (scaleAimed.head.xRot + 0.35f * crouch).coerceAtMost(1.15f)),
            torso = scaleAimed.torso.copy(
                pitch = (scaleAimed.torso.pitch + 0.25f * crouch).coerceAtMost(1.05f),
                spineBend = (scaleAimed.torso.spineBend + 0.18f * crouch).coerceAtMost(0.65f)
            ),
            leftArm = scaleAimed.leftArm.copy(upper = scaleAimed.leftArm.upper.copy(xRot = scaleAimed.leftArm.upper.xRot + 0.24f * crouch)),
            rightArm = scaleAimed.rightArm.copy(upper = scaleAimed.rightArm.upper.copy(xRot = scaleAimed.rightArm.upper.xRot + 0.24f * crouch)),
            leftLeg = ArticulatedLimb(JointAngles(xRot = -0.85f * crouch), lowerBend = 1.25f * crouch),
            rightLeg = ArticulatedLimb(JointAngles(xRot = 0.35f * crouch), lowerBend = 1.15f * crouch),
            crouchReachActive = true
        )
    }

    /**
     * Phase 7.5B: Contextual knockdown fall pose machine supporting directional hits (front, back,
     * lateral left/right roll) and previous movement states (`STANDING`, `SPRINTING`, `CROUCHING`,
     * `SWIMMING`, `CRAWLING`, `ELYTRA_GLIDING`) without abrupt yaw snaps or popping upright.
     */
    fun buildFallPose(
        targetPosture: DownedPosture,
        settledPose: ArticulatedPose,
        fallProgress: Float,
        transitionType: FallTransitionType = if (targetPosture == DownedPosture.SUPINE) FallTransitionType.BACKWARD_DROP else FallTransitionType.FORWARD_COLLAPSE,
        preFallState: PreFallState = PreFallState.STANDING,
        initialYawDegrees: Float? = null
    ): ArticulatedPose {
        val rawP = RigEasing.clamp01(fallProgress)
        val t = fallEase(rawP)
        val midArc = sin(t * FULL_PI)
        val startYaw = initialYawDegrees?.let { Vec3d.normalizeYawDegrees(it.toDouble()).toFloat() }
            ?: settledPose.bodyYawDegrees
        val yawDiff = Vec3d.normalizeYawDegrees((settledPose.bodyYawDegrees - startYaw).toDouble()).toFloat()

        return when (transitionType) {
            FallTransitionType.LATERAL_LEFT_ROLL,
            FallTransitionType.LATERAL_RIGHT_ROLL -> {
                // Organic sideways topple: keeps initialYawDegrees at t=0 (no harsh first-frame snap!),
                // tilts sideways via bodyRoll away from the hit, then rolls hip/spine smoothly into settledPose!
                val fallSideSign = if (transitionType == FallTransitionType.LATERAL_RIGHT_ROLL) 1f else -1f
                val yawBlend = RigEasing.easeInOutCubic(((rawP - 0.12f) / 0.88f).coerceIn(0f, 1f))
                val curYaw = Vec3d.normalizeYawDegrees((startYaw + yawDiff * yawBlend).toDouble()).toFloat()
                val pitch = settledPose.bodyPitch * RigEasing.easeInOutCubic(rawP)
                val sideRoll = fallSideSign * 1.12f * sin(rawP * FULL_PI)
                val spineStart = if (targetPosture == DownedPosture.SUPINE) FULL_PI * 0.55f else -0.45f * fallSideSign
                val spineSpin = RigEasing.lerp(spineStart, settledPose.bodySpineSpin, RigEasing.easeInOutCubic(rawP))

                val braceArm = ArticulatedLimb(JointAngles(xRot = -1.15f, zRot = 0.85f * fallSideSign), lowerBend = 0.65f)
                val trailArm = ArticulatedLimb(JointAngles(xRot = -0.60f, zRot = -0.75f * fallSideSign), lowerBend = 0.45f)
                val leftMidArm = if (fallSideSign < 0f) braceArm else trailArm
                val rightMidArm = if (fallSideSign > 0f) braceArm else trailArm

                ArticulatedPose(
                    bodyPitch = pitch,
                    bodyRoll = sideRoll,
                    bodySpineSpin = spineSpin,
                    groundOffsetY = groundYForPitch(pitch),
                    zOffset = centerZForPitch(pitch),
                    overrideBodyYaw = true,
                    bodyYawDegrees = curYaw,
                    head = JointAngles(xRot = 0.15f * midArc, zRot = -0.35f * fallSideSign * midArc).lerpTo(settledPose.head, t),
                    torso = ArticulatedTorso(
                        roll = 0.28f * fallSideSign * midArc,
                        spineBend = 0.14f * midArc
                    ).lerpTo(settledPose.torso, t),
                    leftArm = ArticulatedLimb.STRAIGHT.lerpTo(settledPose.leftArm, t).lerpTo(leftMidArm, midArc * 0.78f),
                    rightArm = ArticulatedLimb.STRAIGHT.lerpTo(settledPose.rightArm, t).lerpTo(rightMidArm, midArc * 0.78f),
                    leftLeg = ArticulatedLimb.STRAIGHT.lerpTo(settledPose.leftLeg, t)
                        .lerpTo(ArticulatedLimb(JointAngles(xRot = -0.55f, zRot = -0.25f), lowerBend = 0.85f), midArc * 0.55f),
                    rightLeg = ArticulatedLimb.STRAIGHT.lerpTo(settledPose.rightLeg, t)
                        .lerpTo(ArticulatedLimb(JointAngles(xRot = 0.30f, zRot = 0.25f), lowerBend = 0.70f), midArc * 0.55f)
                )
            }

            FallTransitionType.SPRINT_SLIDE -> {
                // Forward momentum tumble/slide: pitches rapidly forward with arms reaching to break fall and trailing legs
                val slideT = RigEasing.easeOutQuad(rawP)
                val pitch = settledPose.bodyPitch * slideT
                val slideSurgeZ = sin(rawP * FULL_PI) * 0.26f
                ArticulatedPose(
                    bodyPitch = pitch,
                    bodyRoll = sin(rawP * FULL_PI * 1.5f) * 0.18f * (1f - rawP),
                    bodySpineSpin = settledPose.bodySpineSpin,
                    groundOffsetY = groundYForPitch(pitch),
                    zOffset = centerZForPitch(pitch) + slideSurgeZ,
                    overrideBodyYaw = true,
                    bodyYawDegrees = settledPose.bodyYawDegrees,
                    head = JointAngles(xRot = -0.35f * midArc).lerpTo(settledPose.head, t),
                    torso = ArticulatedTorso(pitch = 0.25f * (1f - t), spineBend = 0.24f * midArc).lerpTo(settledPose.torso, t),
                    leftArm = ArticulatedLimb(JointAngles(xRot = -2.15f, zRot = -0.30f), lowerBend = 0.42f).lerpTo(settledPose.leftArm, t),
                    rightArm = ArticulatedLimb(JointAngles(xRot = -1.95f, zRot = 0.34f), lowerBend = 0.50f).lerpTo(settledPose.rightArm, t),
                    leftLeg = ArticulatedLimb(JointAngles(xRot = 0.65f), lowerBend = 0.95f).lerpTo(settledPose.leftLeg, t),
                    rightLeg = ArticulatedLimb(JointAngles(xRot = -0.55f), lowerBend = 0.80f).lerpTo(settledPose.rightLeg, t)
                )
            }

            FallTransitionType.CROUCH_SLUMP -> {
                // Short, low-to-ground collapse directly from a crouched stance (NEVER pops up to full standing height!)
                val crouchStart = ArticulatedPose(
                    bodyPitch = -0.22f,
                    bodySpineSpin = settledPose.bodySpineSpin,
                    groundOffsetY = -0.34f,
                    zOffset = 0.12f,
                    overrideBodyYaw = true,
                    bodyYawDegrees = settledPose.bodyYawDegrees,
                    head = JointAngles(xRot = 0.25f),
                    torso = ArticulatedTorso(pitch = 0.42f, spineBend = 0.22f),
                    leftArm = ArticulatedLimb(JointAngles(xRot = -0.55f, zRot = -0.24f), lowerBend = 0.72f),
                    rightArm = ArticulatedLimb(JointAngles(xRot = -0.55f, zRot = 0.24f), lowerBend = 0.72f),
                    leftLeg = ArticulatedLimb(JointAngles(xRot = -0.68f), lowerBend = 1.25f),
                    rightLeg = ArticulatedLimb(JointAngles(xRot = -0.52f), lowerBend = 1.15f)
                )
                crouchStart.lerpTo(settledPose, t)
            }

            FallTransitionType.LOW_SETTLE -> {
                // Already horizontal (SWIMMING / CRAWLING): stays horizontal (abs(bodyPitch) >= 1.32) throughout 0 -> 1!
                val startPitch = -1.38f
                val lowStart = ArticulatedPose(
                    bodyPitch = startPitch,
                    bodyRoll = 0.12f,
                    bodySpineSpin = if (preFallState == PreFallState.CRAWLING) 0f else settledPose.bodySpineSpin * 0.35f,
                    groundOffsetY = GROUND_BODY_Y_OFFSET + 0.08f,
                    zOffset = centerZForPitch(startPitch),
                    overrideBodyYaw = true,
                    bodyYawDegrees = settledPose.bodyYawDegrees,
                    head = JointAngles(xRot = -0.32f),
                    torso = ArticulatedTorso(spineBend = -0.04f),
                    leftArm = ArticulatedLimb(JointAngles(xRot = -1.95f, zRot = -0.25f), lowerBend = 0.45f),
                    rightArm = ArticulatedLimb(JointAngles(xRot = -1.75f, zRot = 0.25f), lowerBend = 0.45f),
                    leftLeg = ArticulatedLimb(JointAngles(xRot = 0.12f), lowerBend = 0.35f),
                    rightLeg = ArticulatedLimb(JointAngles(xRot = -0.10f), lowerBend = 0.28f)
                )
                lowStart.lerpTo(settledPose, RigEasing.easeInOutCubic(rawP))
            }

            FallTransitionType.ELYTRA_CRASH -> {
                // Awkward aerodynamic crash tumble from forward gliding pitch onto ground
                val glideStart = ArticulatedPose(
                    bodyPitch = -1.32f,
                    bodyRoll = 0.48f,
                    bodySpineSpin = 0f,
                    groundOffsetY = 0.42f,
                    zOffset = centerZForPitch(-1.32f),
                    overrideBodyYaw = true,
                    bodyYawDegrees = startYaw,
                    head = JointAngles(xRot = -0.65f, zRot = 0.18f),
                    torso = ArticulatedTorso(pitch = -0.08f, spineBend = -0.10f),
                    leftArm = ArticulatedLimb(JointAngles(xRot = 0.35f, zRot = -1.18f), lowerBend = 0.28f),
                    rightArm = ArticulatedLimb(JointAngles(xRot = 0.35f, zRot = 1.18f), lowerBend = 0.28f),
                    leftLeg = ArticulatedLimb(JointAngles(xRot = 0.22f, zRot = -0.12f), lowerBend = 0.22f),
                    rightLeg = ArticulatedLimb(JointAngles(xRot = 0.14f, zRot = 0.12f), lowerBend = 0.18f)
                )
                val tumbleRoll = sin(rawP * FULL_PI * 2f) * 0.52f * (1f - rawP * 0.65f)
                val blended = glideStart.lerpTo(settledPose, t)
                blended.copy(
                    bodyRoll = blended.bodyRoll + tumbleRoll,
                    bodyYawDegrees = Vec3d.normalizeYawDegrees((startYaw + yawDiff * t).toDouble()).toFloat()
                )
            }

            FallTransitionType.BACKWARD_DROP,
            FallTransitionType.FORWARD_COLLAPSE -> {
                val pitch = settledPose.bodyPitch * t
                val midArms = if (targetPosture == DownedPosture.SUPINE) {
                    ArticulatedLimb(JointAngles(xRot = -0.80f, zRot = -0.90f), lowerBend = 0.45f) to
                        ArticulatedLimb(JointAngles(xRot = -0.80f, zRot = 0.90f), lowerBend = 0.45f)
                } else {
                    ArticulatedLimb(JointAngles(xRot = -1.70f, zRot = -0.22f), lowerBend = 0.55f) to
                        ArticulatedLimb(JointAngles(xRot = -1.70f, zRot = 0.22f), lowerBend = 0.55f)
                }
                ArticulatedPose(
                    bodyPitch = pitch,
                    bodySpineSpin = settledPose.bodySpineSpin,
                    groundOffsetY = groundYForPitch(pitch),
                    zOffset = centerZForPitch(pitch),
                    overrideBodyYaw = true,
                    bodyYawDegrees = settledPose.bodyYawDegrees,
                    head = JointAngles.ZERO.lerpTo(settledPose.head, t),
                    torso = ArticulatedTorso(spineBend = if (targetPosture == DownedPosture.PRONE) 0.20f * midArc else -0.15f * midArc),
                    leftArm = ArticulatedLimb.STRAIGHT.lerpTo(settledPose.leftArm, t).lerpTo(midArms.first, midArc * 0.72f),
                    rightArm = ArticulatedLimb.STRAIGHT.lerpTo(settledPose.rightArm, t).lerpTo(midArms.second, midArc * 0.72f),
                    leftLeg = ArticulatedLimb.STRAIGHT.lerpTo(settledPose.leftLeg, t)
                        .lerpTo(ArticulatedLimb(JointAngles(xRot = -0.45f), lowerBend = 0.75f), midArc * 0.45f),
                    rightLeg = ArticulatedLimb.STRAIGHT.lerpTo(settledPose.rightLeg, t)
                        .lerpTo(ArticulatedLimb(JointAngles(xRot = 0.25f), lowerBend = 0.65f), midArc * 0.45f)
                )
            }
        }
    }

    /**
     * Dedicated 1-block pit-exit animation transitioning smoothly from hunched fetal `CRAMPED`
     * directly onto the upper ledge surface in `PRONE`:
     * - **0% -> 20%:** uncurls torso slightly and reaches both hands up to grip the upper rim of the pit.
     * - **20% -> 65% (commit at 55%):** pulls chest and shoulders up to the block corner while legs push off the pit floor.
     * - **65% -> 100%:** pitches smoothly forward over the rim and settles flat into `PRONE` on top.
     */
    fun applyCrampedToProneClimbPose(
        crampedBase: ArticulatedPose,
        proneEnd: ArticulatedPose,
        climbProgress: Float
    ): ArticulatedPose {
        val p = RigEasing.clamp01(climbProgress)

        val gripRim = crampedBase.copy(
            bodyPitch = -0.18f,
            groundOffsetY = -0.34f,
            zOffset = 0.04f,
            head = JointAngles(xRot = -0.58f),
            torso = ArticulatedTorso(pitch = 0.14f, spineBend = -0.06f),
            leftArm = ArticulatedLimb(JointAngles(xRot = -2.68f, zRot = -0.16f), lowerBend = 0.62f),
            rightArm = ArticulatedLimb(JointAngles(xRot = -2.68f, zRot = 0.16f), lowerBend = 0.62f),
            leftLeg = ArticulatedLimb(JointAngles(xRot = -1.15f), lowerBend = 1.65f),
            rightLeg = ArticulatedLimb(JointAngles(xRot = -0.95f), lowerBend = 1.50f),
            preserveRightArm = false,
            preserveLeftArm = false
        )

        val chestOnCorner = proneEnd.copy(
            bodyPitch = -0.68f,
            groundOffsetY = -0.06f,
            zOffset = 0.18f,
            head = JointAngles(xRot = -0.42f),
            torso = ArticulatedTorso(pitch = 0.12f, spineBend = 0.10f),
            leftArm = ArticulatedLimb(JointAngles(xRot = -1.92f, zRot = -0.22f), lowerBend = 1.24f),
            rightArm = ArticulatedLimb(JointAngles(xRot = -1.92f, zRot = 0.22f), lowerBend = 1.24f),
            leftLeg = ArticulatedLimb(JointAngles(xRot = -0.68f), lowerBend = 1.38f),
            rightLeg = ArticulatedLimb(JointAngles(xRot = -0.42f), lowerBend = 1.15f),
            preserveRightArm = false,
            preserveLeftArm = false
        )

        return when {
            p <= 0.20f -> crampedBase.lerpTo(gripRim, RigEasing.easeInOutCubic((p / 0.20f).coerceIn(0f, 1f)))
            p <= 0.65f -> gripRim.lerpTo(chestOnCorner, RigEasing.easeInOutCubic(((p - 0.20f) / 0.45f).coerceIn(0f, 1f)))
            else -> chestOnCorner.lerpTo(proneEnd, RigEasing.easeOutQuad(((p - 0.65f) / 0.35f).coerceIn(0f, 1f)))
        }.copy(preserveRightArm = false, preserveLeftArm = false)
    }

    /**
     * Wall-hugging 3-phase directional (`FORWARD`, `LEFT`, `RIGHT`) PRONE 1-block ledge climb (Phase 4.9):
     * Synchronized 1:1 with the 3-phase dynamic hitbox (`0..15%` -> `15..65%` vertical compact -> `65..100%` PRONE):
     * - **0% -> 15% (Prepare):** stays flush on the ground approaching the vertical face, planting hands on upper edge.
     * - **15% -> 65% (Wall-Hug Climb, commit at 55%):** inside compact vertical `0.6x1.25x0.6` box hugging the wall,
     *   chest rises against the corner with zero floating while bent knees drive against the vertical face.
     * - **65% -> 100% (Top Settle):** brings hips and legs onto the upper surface settling smoothly into flat `PRONE`.
     */
    fun applyDirectionalLedgeClimbPose(
        base: ArticulatedPose,
        direction: ClimbDirection,
        climbProgress: Float,
        commitThreshold: Float = 0.55f
    ): ArticulatedPose {
        val p = RigEasing.clamp01(climbProgress)
        val blendIn = RigEasing.easeInOutCubic(((p - CLIMB_POSE_ACTIVATION_THRESHOLD) / 0.10f).coerceIn(0f, 1f))
        val sideSign = when (direction) {
            ClimbDirection.FORWARD -> 0f
            ClimbDirection.LEFT -> -1f
            ClimbDirection.RIGHT -> 1f
        }
        val pitchSign = if (base.bodyPitch <= 0f) -1f else 1f

        // Phase 1 end (15%): ground-flush approach, arms reaching up to hook hands/forearms onto top block edge
        val reachPitch = pitchSign * 1.44f
        val stage1Reach = base.copy(
            bodyPitch = reachPitch,
            bodyRoll = sideSign * 0.20f,
            groundOffsetY = groundYForPitch(reachPitch),
            zOffset = centerZForPitch(reachPitch) * 0.72f,
            head = JointAngles(xRot = -0.62f, yRot = sideSign * 0.36f, zRot = -sideSign * 0.08f),
            torso = ArticulatedTorso(pitch = -0.06f, yaw = sideSign * 0.24f, roll = -sideSign * 0.10f, spineBend = -0.14f),
            rightArm = when (direction) {
                ClimbDirection.RIGHT -> ArticulatedLimb(JointAngles(xRot = -2.66f, yRot = -0.32f, zRot = 0.40f), lowerBend = 0.68f)
                ClimbDirection.LEFT -> ArticulatedLimb(JointAngles(xRot = -2.28f, yRot = 0.18f, zRot = -0.18f), lowerBend = 0.85f)
                ClimbDirection.FORWARD -> ArticulatedLimb(JointAngles(xRot = -2.68f, yRot = -0.10f, zRot = 0.18f), lowerBend = 0.68f)
            },
            leftArm = when (direction) {
                ClimbDirection.LEFT -> ArticulatedLimb(JointAngles(xRot = -2.66f, yRot = 0.32f, zRot = -0.40f), lowerBend = 0.68f)
                ClimbDirection.RIGHT -> ArticulatedLimb(JointAngles(xRot = -2.28f, yRot = -0.18f, zRot = 0.18f), lowerBend = 0.85f)
                ClimbDirection.FORWARD -> ArticulatedLimb(JointAngles(xRot = -2.68f, yRot = 0.10f, zRot = -0.18f), lowerBend = 0.68f)
            },
            leftLeg = ArticulatedLimb(JointAngles(xRot = -0.22f, zRot = -0.12f), lowerBend = 0.75f),
            rightLeg = ArticulatedLimb(JointAngles(xRot = -0.38f, zRot = 0.12f), lowerBend = 0.88f),
            preserveRightArm = false,
            preserveLeftArm = false
        )

        // Phase 2 end (65%): compact vertical wall-hug pose — chest pressed tightly to the upper block corner
        val cornerPitch = pitchSign * 0.62f
        val stage2Corner = base.copy(
            bodyPitch = cornerPitch,
            bodyRoll = sideSign * 0.32f,
            groundOffsetY = -0.06f,
            zOffset = centerZForPitch(cornerPitch) * 0.32f,
            head = JointAngles(xRot = -0.45f, yRot = sideSign * 0.30f, zRot = -sideSign * 0.10f),
            torso = ArticulatedTorso(pitch = 0.10f, yaw = sideSign * 0.26f, roll = -sideSign * 0.14f, spineBend = 0.12f),
            rightArm = when (direction) {
                ClimbDirection.RIGHT -> ArticulatedLimb(JointAngles(xRot = -1.98f, yRot = -0.28f, zRot = 0.38f), lowerBend = 1.28f)
                ClimbDirection.LEFT -> ArticulatedLimb(JointAngles(xRot = -1.72f, yRot = 0.16f, zRot = -0.20f), lowerBend = 1.12f)
                ClimbDirection.FORWARD -> ArticulatedLimb(JointAngles(xRot = -1.96f, yRot = -0.12f, zRot = 0.24f), lowerBend = 1.26f)
            },
            leftArm = when (direction) {
                ClimbDirection.LEFT -> ArticulatedLimb(JointAngles(xRot = -1.98f, yRot = 0.28f, zRot = -0.38f), lowerBend = 1.28f)
                ClimbDirection.RIGHT -> ArticulatedLimb(JointAngles(xRot = -1.72f, yRot = -0.16f, zRot = 0.20f), lowerBend = 1.12f)
                ClimbDirection.FORWARD -> ArticulatedLimb(JointAngles(xRot = -1.96f, yRot = 0.12f, zRot = -0.24f), lowerBend = 1.26f)
            },
            leftLeg = ArticulatedLimb(JointAngles(xRot = -0.82f, zRot = -0.18f), lowerBend = 1.54f),
            rightLeg = ArticulatedLimb(JointAngles(xRot = -0.58f, zRot = 0.18f), lowerBend = 1.32f),
            preserveRightArm = false,
            preserveLeftArm = false
        )

        // Phase 3 mid (84%): hips & legs sliding cleanly onto top surface before settling flat into PRONE
        val topPitch = pitchSign * 1.40f
        val stage3Top = base.copy(
            bodyPitch = topPitch,
            bodyRoll = sideSign * 0.12f,
            groundOffsetY = groundYForPitch(topPitch),
            zOffset = centerZForPitch(topPitch) * 0.80f,
            head = JointAngles(xRot = -0.38f, yRot = sideSign * 0.10f),
            torso = ArticulatedTorso(pitch = 0.06f, yaw = sideSign * 0.08f, spineBend = 0.08f),
            rightArm = ArticulatedLimb(JointAngles(xRot = -1.48f, zRot = 0.28f), lowerBend = 1.05f),
            leftArm = ArticulatedLimb(JointAngles(xRot = -1.48f, zRot = -0.28f), lowerBend = 1.05f),
            leftLeg = ArticulatedLimb(JointAngles(xRot = -0.45f, zRot = -0.16f), lowerBend = 1.05f),
            rightLeg = ArticulatedLimb(JointAngles(xRot = -0.28f, zRot = 0.16f), lowerBend = 0.78f),
            preserveRightArm = false,
            preserveLeftArm = false
        )

        val targetPose = when {
            p <= 0.15f -> base.lerpTo(stage1Reach, RigEasing.easeInOutCubic((p / 0.15f).coerceIn(0f, 1f)))
            p <= 0.65f -> stage1Reach.lerpTo(stage2Corner, RigEasing.easeInOutCubic(((p - 0.15f) / 0.50f).coerceIn(0f, 1f)))
            p <= 0.84f -> stage2Corner.lerpTo(stage3Top, RigEasing.easeInOutCubic(((p - 0.65f) / 0.19f).coerceIn(0f, 1f)))
            else -> stage3Top.lerpTo(base, RigEasing.easeOutQuad(((p - 0.84f) / 0.16f).coerceIn(0f, 1f)))
        }

        return base.lerpTo(targetPose, blendIn).copy(
            preserveRightArm = false,
            preserveLeftArm = false
        )
    }

    private fun centerZForPitch(bodyPitch: Float): Float = -TORSO_CENTER_OFFSET * sin(bodyPitch)

    private fun groundYForPitch(bodyPitch: Float): Float = GROUND_BODY_Y_OFFSET * abs(sin(bodyPitch))

    private fun fallEase(t: Float): Float {
        val c = RigEasing.clamp01(t)
        return if (c < 0.7f) {
            val u = c / 0.7f
            0.85f * u * u
        } else {
            val u = (c - 0.7f) / 0.3f
            0.85f + 0.15f * (1f - (1f - u) * (1f - u))
        }
    }

    /**
     * Pure forward kinematics matching `ArticulatedPlayerRigRenderer` transforms exactly,
     * returning the world-space position of the right wrist/palm `(x, y, z)` for verifying
     * real hand-to-hand contact in `HAND_PULL` unit tests!
     */
    fun computeRightHandWorldPos(
        entityX: Double,
        entityY: Double,
        entityZ: Double,
        pose: ArticulatedPose,
        entityScale: Double = 1.0
    ): Vec3d {
        val s = ScaleAwareMetrics.clampScale(entityScale)
        // Start at right wrist in forearm local space (y = +5px below elbow = 5/16)
        var x = -1.0 / 16.0
        var y = 5.0 / 16.0
        var z = 0.0

        // 1. Elbow bend (-abs(lowerBend) around X), then translate to shoulder (y = +4px)
        val elbow = -abs(pose.rightArm.lowerBend).toDouble()
        run {
            val ny = y * cos(elbow) - z * sin(elbow)
            val nz = y * sin(elbow) + z * cos(elbow)
            y = ny + 4.0 / 16.0
            z = nz
        }

        // 2. Shoulder rotation (exact vanilla Z -> Y -> X order: apply X, then Y, then Z to point!)
        run {
            val p = rotateZYX(x, y, z, pose.rightArm.upper.xRot, pose.rightArm.upper.yRot, pose.rightArm.upper.zRot)
            x = p.x - 5.0 / 16.0
            y = p.y - 4.0 / 16.0
            z = p.z
        }

        // 3. Upper torso spineBend around X, then mid-spine translate (0, -6px, 0)
        run {
            val sb = pose.torso.spineBend.toDouble()
            val ny = y * cos(sb) - z * sin(sb)
            val nz = y * sin(sb) + z * cos(sb)
            y = ny - 6.0 / 16.0
            z = nz
        }

        // 4. Lower torso (pitch, yaw, roll), then hips translate (0, +12px, 0)
        run {
            val p = rotateZYX(x, y, z, pose.torso.pitch, pose.torso.yaw, pose.torso.roll)
            x = p.x
            y = p.y + 12.0 / 16.0
            z = p.z
        }

        // 5. Vanilla PlayerRenderer model-space inversion scaled by entityScale: translate(0, -1.501, 0), scale(-0.9375*s, -0.9375*s, +0.9375*s)
        y -= 1.501
        x *= -0.9375 * s
        y *= -0.9375 * s
        z *= 0.9375 * s

        // 6. Body roll (Z), body spine spin (Y), body pitch (X)
        if (pose.bodyRoll != 0f) {
            val a = pose.bodyRoll.toDouble()
            val nx = x * cos(a) - y * sin(a)
            val ny = x * sin(a) + y * cos(a)
            x = nx; y = ny
        }
        if (pose.bodySpineSpin != 0f) {
            val a = pose.bodySpineSpin.toDouble()
            val nx = x * cos(a) + z * sin(a)
            val nz = -x * sin(a) + z * cos(a)
            x = nx; z = nz
        }
        if (pose.bodyPitch != 0f) {
            val a = pose.bodyPitch.toDouble()
            val ny = y * cos(a) - z * sin(a)
            val nz = y * sin(a) + z * cos(a)
            y = ny; z = nz
        }

        // 7. Ground & centering translation (scaled by entityScale)
        y += pose.groundOffsetY.toDouble() * s
        z += pose.zOffset.toDouble() * s

        // 8. World Y rotation: Axis.YP.rotationDegrees(180 - resolvedYaw)
        val worldY = Math.toRadians(180.0 - pose.bodyYawDegrees.toDouble())
        val wx = x * cos(worldY) + z * sin(worldY)
        val wz = -x * sin(worldY) + z * cos(worldY)

        return Vec3d(entityX + wx, entityY + y, entityZ + wz)
    }

    private fun rotateZYX(px: Double, py: Double, pz: Double, xRot: Float, yRot: Float, zRot: Float): Vec3d {
        var x = px; var y = py; var z = pz
        if (xRot != 0f) {
            val a = xRot.toDouble()
            val ny = y * cos(a) - z * sin(a)
            val nz = y * sin(a) + z * cos(a)
            y = ny; z = nz
        }
        if (yRot != 0f) {
            val a = yRot.toDouble()
            val nx = x * cos(a) + z * sin(a)
            val nz = -x * sin(a) + z * cos(a)
            x = nx; z = nz
        }
        if (zRot != 0f) {
            val a = zRot.toDouble()
            val nx = x * cos(a) - y * sin(a)
            val ny = x * sin(a) + y * cos(a)
            x = nx; y = ny
        }
        return Vec3d(x, y, z)
    }

    /**
     * Phase 5/5.5: Carrier articulated pose for `PRINCESS_CARRY` (right arm supporting shoulders/back,
     * left arm supporting thighs/knees centered across chest) and `PIGGYBACK` (torso leaned forward,
     * hands reaching back under thighs), with smooth `pickupProgress` crouch-and-lift animation,
     * `stabilizing` protective stoop, and fluid shoulder-arc `swapProgress` transition.
     */
    fun calculateCarrierPose(
        mode: CarryMode,
        previousMode: CarryMode = mode,
        pickupProgress: Double = 1.0,
        swapProgress: Double = 1.0,
        stabilizing: Boolean = false,
        walkDistance: Float = 0f,
        moveSpeed: Float = 0f,
        ageSeconds: Float = 0f,
        carrierYawDegrees: Float = 0f
    ): ArticulatedPose {
        val walkSwing = sin(walkDistance * 0.6662f) * 0.95f * moveSpeed.coerceIn(0f, 1.2f)
        val breath = sin(ageSeconds * 2.2f) * 0.02f
        val yaw = Vec3d.normalizeYawDegrees(carrierYawDegrees.toDouble()).toFloat()

        fun poseFor(m: CarryMode): ArticulatedPose = when (m) {
            CarryMode.PRINCESS_CARRY -> {
                val stabCrouch = if (stabilizing) 1f else 0f
                ArticulatedPose(
                    groundOffsetY = -0.04f - 0.14f * stabCrouch,
                    overrideBodyYaw = false,
                    bodyYawDegrees = yaw,
                    head = JointAngles(xRot = 0.12f + 0.24f * stabCrouch + breath),
                    torso = ArticulatedTorso(
                        pitch = -0.02f + 0.24f * stabCrouch,
                        spineBend = -0.02f + 0.16f * stabCrouch + breath
                    ),
                    // Phase 5.9 FK-exact: upper arms lowered down at waist/lower-chest with ~82° bent elbows
                    // projecting forearms horizontally UNDERNEATH the carried body's back (right) and thighs/knees (left)!
                    // Forearm center sits at ~0.985*scale (strictly below carried body back at 1.06*scale & belly at 1.30*scale!)
                    rightArm = ArticulatedLimb(
                        upper = JointAngles(xRot = -0.05f + 0.10f * stabCrouch, yRot = -0.18f, zRot = 0.12f),
                        lowerBend = 1.42f + 0.06f * stabCrouch
                    ),
                    leftArm = ArticulatedLimb(
                        upper = JointAngles(xRot = -0.05f + 0.10f * stabCrouch, yRot = 0.18f, zRot = -0.12f),
                        lowerBend = 1.42f + 0.06f * stabCrouch
                    ),
                    leftLeg = ArticulatedLimb(
                        upper = JointAngles(xRot = walkSwing - 0.34f * stabCrouch),
                        lowerBend = (walkSwing.coerceAtLeast(0f) * 0.55f + 0.12f + 0.50f * stabCrouch)
                    ),
                    rightLeg = ArticulatedLimb(
                        upper = JointAngles(xRot = -walkSwing - 0.18f * stabCrouch),
                        lowerBend = ((-walkSwing).coerceAtLeast(0f) * 0.55f + 0.12f + 0.42f * stabCrouch)
                    )
                )
            }

            CarryMode.PIGGYBACK -> ArticulatedPose(
                groundOffsetY = -0.04f,
                overrideBodyYaw = false,
                bodyYawDegrees = yaw,
                head = JointAngles(xRot = -0.14f + breath),
                torso = ArticulatedTorso(pitch = 0.22f, spineBend = 0.12f + breath),
                // Arms angled backward & bent at elbows supporting the carried player's thighs
                rightArm = ArticulatedLimb(
                    upper = JointAngles(xRot = 0.58f, yRot = -0.12f, zRot = 0.24f),
                    lowerBend = 1.05f
                ),
                leftArm = ArticulatedLimb(
                    upper = JointAngles(xRot = 0.58f, yRot = 0.12f, zRot = -0.24f),
                    lowerBend = 1.05f
                ),
                leftLeg = ArticulatedLimb(
                    upper = JointAngles(xRot = walkSwing * 0.85f),
                    lowerBend = (walkSwing.coerceAtLeast(0f) * 0.50f + 0.14f)
                ),
                rightLeg = ArticulatedLimb(
                    upper = JointAngles(xRot = -walkSwing * 0.85f),
                    lowerBend = ((-walkSwing).coerceAtLeast(0f) * 0.50f + 0.14f)
                ),
                preserveRightArm = true
            )
        }

        val target = poseFor(mode)

        // 1. Short crouch-and-scoop pickup animation (0.0 -> 1.0 over ~14 ticks)
        val pickT = pickupProgress.toFloat().coerceIn(0f, 1f)
        if (pickT < 0.999f) {
            val scoopPose = ArticulatedPose(
                groundOffsetY = -0.34f,
                overrideBodyYaw = false,
                bodyYawDegrees = yaw,
                head = JointAngles(xRot = 0.54f),
                torso = ArticulatedTorso(pitch = 0.62f, spineBend = 0.26f),
                rightArm = ArticulatedLimb(JointAngles(xRot = -1.35f, yRot = -0.18f, zRot = 0.12f), lowerBend = 0.65f),
                leftArm = ArticulatedLimb(JointAngles(xRot = -1.35f, yRot = 0.18f, zRot = -0.12f), lowerBend = 0.65f),
                leftLeg = ArticulatedLimb(JointAngles(xRot = -0.78f), lowerBend = 1.32f),
                rightLeg = ArticulatedLimb(JointAngles(xRot = 0.28f), lowerBend = 1.12f)
            )
            val standing = ArticulatedPose(overrideBodyYaw = false, bodyYawDegrees = yaw)
            return if (pickT <= 0.35f) {
                standing.lerpTo(scoopPose, RigEasing.easeInOutCubic(pickT / 0.35f))
            } else {
                scoopPose.lerpTo(target, RigEasing.easeInOutCubic((pickT - 0.35f) / 0.65f))
            }
        }

        // 2. Smooth shoulder-arc transition between PRINCESS_CARRY and PIGGYBACK
        if (previousMode == mode || swapProgress >= 0.999) {
            return target
        }
        val t = RigEasing.easeInOutCubic(swapProgress.toFloat().coerceIn(0f, 1f))
        val liftHeave = sin(t * FULL_PI) * 0.28f
        val shoulderTwist = sin(t * FULL_PI) * 0.32f
        val blended = poseFor(previousMode).lerpTo(target, t)
        return blended.copy(
            torso = blended.torso.copy(
                pitch = blended.torso.pitch - liftHeave * 0.35f,
                yaw = blended.torso.yaw + shoulderTwist
            ),
            rightArm = blended.rightArm.copy(upper = blended.rightArm.upper.copy(xRot = blended.rightArm.upper.xRot - liftHeave)),
            leftArm = blended.leftArm.copy(upper = blended.leftArm.upper.copy(xRot = blended.leftArm.upper.xRot - liftHeave)),
            preserveRightArm = false
        )
    }

    /**
     * Phase 7.5B (`CORPSE_CARRY_LIMP`): Unmistakably inert dead-weight pose when carrying a
     * `PlayerCorpseEntity` in `PRINCESS_CARRY`:
     * - Head deeply lolled backward and to the side with zero muscle tension
     * - Both arms hanging straight downward under gravity (`upper.xRot = +1.34f/+1.42f` -> `-sin(xRot) ≈ -0.98` in world Y!)
     * - Relaxed thighs across carrier's left forearm with lower legs dangling downward (`lowerBend = 1.72f`)
     * - Zero breathing motion.
     */
    fun buildCorpseCarryLimpPose(carrierYawDegrees: Float): ArticulatedPose {
        val sidewaysYaw = Vec3d.normalizeYawDegrees(carrierYawDegrees + 90.0).toFloat()
        return ArticulatedPose(
            bodyPitch = -HALF_PI,
            bodyRoll = 0.22f,
            bodySpineSpin = FULL_PI,
            groundOffsetY = -0.02f,
            zOffset = TORSO_CENTER_OFFSET,
            overrideBodyYaw = true,
            bodyYawDegrees = sidewaysYaw,
            // Head completely limp, fallen far backward & tilted outward
            head = JointAngles(xRot = -0.68f, yRot = 0.24f, zRot = 0.42f),
            torso = ArticulatedTorso(pitch = 0.14f, spineBend = 0.26f),
            // Both arms dangle straight DOWN toward the ground under gravity (distinct from live players!)
            rightArm = ArticulatedLimb(JointAngles(xRot = 1.34f, yRot = 0.10f, zRot = 0.18f), lowerBend = 0.22f),
            leftArm = ArticulatedLimb(JointAngles(xRot = 1.44f, yRot = -0.08f, zRot = -0.14f), lowerBend = 0.18f),
            // Lower legs hang straight down limply over carrier's left forearm
            leftLeg = ArticulatedLimb(JointAngles(xRot = -0.26f, zRot = -0.10f), lowerBend = 1.72f),
            rightLeg = ArticulatedLimb(JointAngles(xRot = -0.18f, zRot = 0.12f), lowerBend = 1.66f)
        )
    }

    /**
     * Phase 5/5.5/7.5B: Carried body articulated pose for coupled zero-lag rendering inside the carrier's `PoseStack`:
     * - **`CORPSE_CARRY_LIMP`:** dedicated dead-weight corpse pose whenever `isCorpse == true` in `PRINCESS_CARRY`.
     * - **`PRINCESS_CARRY`:** `zOffset = TORSO_CENTER_OFFSET` (`0.85f`) centers the **torso/waist** directly
     *   in front of the carrier's chest so the carrier's right arm cradles upper back/shoulders and left arm
     *   cradles under thighs/knees (never holding by the feet!).
     * - **`PIGGYBACK`:** upright behind carrier's back with arms wrapped around shoulders and knees straddling hips.
     * - Smoothly blends `pickupProgress` (`0 -> 1`) from lying flat on ground into cradle, and `swapProgress` (`0 -> 1`).
     */
    fun calculateCarriedPose(
        mode: CarryMode,
        previousMode: CarryMode = mode,
        pickupProgress: Double = 1.0,
        swapProgress: Double = 1.0,
        stage: DownedStage = DownedStage.LIGHT,
        isCorpse: Boolean = false,
        carrierYawDegrees: Float = 0f,
        ageSeconds: Float = 0f,
        carriedHeadYawDeg: Float? = null,
        carriedHeadPitchDeg: Float? = null
    ): ArticulatedPose {
        val limp = isCorpse || stage == DownedStage.SEVERE
        val breath = if (isCorpse) 0f else sin(ageSeconds * 2.2f) * 0.025f

        fun poseFor(m: CarryMode): ArticulatedPose = when (m) {
            CarryMode.PRINCESS_CARRY -> {
                if (isCorpse) {
                    buildCorpseCarryLimpPose(carrierYawDegrees)
                } else {
                    val sidewaysYaw = Vec3d.normalizeYawDegrees(carrierYawDegrees + 90.0).toFloat()
                    val headAngles = if (carriedHeadYawDeg != null && carriedHeadPitchDeg != null) {
                        HeadRotationClamp.computeCarriedRigHeadAngles(
                            mode = CarryMode.PRINCESS_CARRY,
                            stage = stage,
                            isCorpse = false,
                            carrierYawDeg = carrierYawDegrees.toDouble(),
                            carriedHeadYawDeg = carriedHeadYawDeg.toDouble(),
                            carriedHeadPitchDeg = carriedHeadPitchDeg.toDouble(),
                            breath = breath
                        )
                    } else if (limp) {
                        JointAngles(xRot = -0.32f, yRot = 0.14f, zRot = 0.22f)
                    } else {
                        JointAngles(xRot = 0.20f + breath, yRot = -0.22f, zRot = 0.06f)
                    }
                    ArticulatedPose(
                        bodyPitch = -HALF_PI,
                        bodyRoll = 0.10f,
                        bodySpineSpin = FULL_PI,
                        groundOffsetY = 0.0f,
                        // TORSO_CENTER_OFFSET (0.85f) centers the waist/chest right in front of the carrier's chest!
                        zOffset = TORSO_CENTER_OFFSET,
                        overrideBodyYaw = true,
                        bodyYawDegrees = sidewaysYaw,
                        head = headAngles,
                        torso = ArticulatedTorso(pitch = 0.06f, spineBend = if (limp) 0.14f else 0.08f + breath),
                        // Conscious player gently wraps right arm toward carrier's neck; SEVERE arms rest limply
                        rightArm = if (limp) {
                            ArticulatedLimb(JointAngles(xRot = -0.38f, zRot = 0.58f), lowerBend = 0.52f)
                        } else {
                            ArticulatedLimb(JointAngles(xRot = -1.18f, yRot = -0.34f, zRot = -0.18f), lowerBend = 1.28f)
                        },
                        leftArm = if (limp) {
                            ArticulatedLimb(JointAngles(xRot = -0.10f, zRot = -0.48f), lowerBend = 0.42f)
                        } else {
                            ArticulatedLimb(JointAngles(xRot = -0.52f, yRot = 0.22f, zRot = -0.24f), lowerBend = 0.90f)
                        },
                        // Thighs & bent knees resting squarely across carrier's left forearm
                        leftLeg = ArticulatedLimb(JointAngles(xRot = -0.68f, zRot = -0.05f), lowerBend = 1.38f),
                        rightLeg = ArticulatedLimb(JointAngles(xRot = -0.60f, zRot = 0.06f), lowerBend = 1.30f)
                    )
                }
            }

            CarryMode.PIGGYBACK -> {
                val alignedYaw = Vec3d.normalizeYawDegrees(carrierYawDegrees.toDouble()).toFloat()
                val headAngles = if (carriedHeadYawDeg != null && carriedHeadPitchDeg != null) {
                    HeadRotationClamp.computeCarriedRigHeadAngles(
                        mode = CarryMode.PIGGYBACK,
                        stage = stage,
                        isCorpse = isCorpse,
                        carrierYawDeg = carrierYawDegrees.toDouble(),
                        carriedHeadYawDeg = carriedHeadYawDeg.toDouble(),
                        carriedHeadPitchDeg = carriedHeadPitchDeg.toDouble(),
                        breath = breath
                    )
                } else {
                    JointAngles(xRot = 0.10f + breath, yRot = 0.14f)
                }
                ArticulatedPose(
                    bodyPitch = 0f,
                    bodyRoll = 0f,
                    bodySpineSpin = 0f,
                    groundOffsetY = -0.26f,
                    zOffset = 0f,
                    overrideBodyYaw = true,
                    bodyYawDegrees = alignedYaw,
                    head = headAngles,
                    torso = ArticulatedTorso(pitch = 0.24f, spineBend = 0.12f + breath),
                    // Arms draped forward over carrier's shoulders hugging their chest/neck
                    rightArm = ArticulatedLimb(
                        upper = JointAngles(xRot = -1.34f, yRot = -0.24f, zRot = 0.16f),
                        lowerBend = 1.18f
                    ),
                    leftArm = ArticulatedLimb(
                        upper = JointAngles(xRot = -1.34f, yRot = 0.24f, zRot = -0.16f),
                        lowerBend = 1.18f
                    ),
                    // Legs splayed outward straddling carrier's hips with bent knees
                    leftLeg = ArticulatedLimb(
                        upper = JointAngles(xRot = -0.98f, yRot = -0.22f, zRot = -0.36f),
                        lowerBend = 1.32f
                    ),
                    rightLeg = ArticulatedLimb(
                        upper = JointAngles(xRot = -0.98f, yRot = 0.22f, zRot = 0.36f),
                        lowerBend = 1.32f
                    )
                )
            }
        }

        val target = poseFor(mode)

        // Blend from relaxed ground-lying pose into cradled carry pose during pickup (0 -> 1)
        val pickT = pickupProgress.toFloat().coerceIn(0f, 1f)
        if (pickT < 0.999f) {
            val groundLying = buildSupinePose(stage, target.bodyYawDegrees, ageSeconds = if (isCorpse) 0f else ageSeconds)
            val liftPhase = ((pickT - 0.25f) / 0.75f).coerceIn(0f, 1f)
            return groundLying.lerpTo(target, RigEasing.easeInOutCubic(liftPhase))
        }

        if (previousMode == mode || swapProgress >= 0.999) {
            return target
        }
        val t = RigEasing.easeInOutCubic(swapProgress.toFloat().coerceIn(0f, 1f))
        return poseFor(previousMode).lerpTo(target, t)
    }

    /**
     * Phase 5.8 (`CORPSE_LIMP`): Completely limp, ground-flush static death pose derived from the exact
     * posture at death (`SUPINE`, `PRONE`, `CRAMPED`). All limbs rest flat on the floor with zero
     * floating arms, zero raised knees, head softly rolled to one side, and zero breathing motion.
     */
    fun calculateCorpsePose(
        posture: DownedPosture,
        bodyYawDegrees: Float
    ): ArticulatedPose {
        val yaw = Vec3d.normalizeYawDegrees(bodyYawDegrees.toDouble()).toFloat()
        val effectivePosture = if (posture == DownedPosture.HALF_KNEELING) DownedPosture.PRONE else posture
        val pitch = -HALF_PI
        return when (effectivePosture) {
            DownedPosture.SUPINE -> ArticulatedPose(
                bodyPitch = pitch,
                bodyRoll = 0f,
                bodySpineSpin = FULL_PI,
                groundOffsetY = groundYForPitch(pitch),
                zOffset = centerZForPitch(pitch),
                overrideBodyYaw = true,
                bodyYawDegrees = yaw,
                // Head resting back on ground tilted gently to the right
                head = JointAngles(xRot = 0.02f, yRot = 0.18f, zRot = 0.22f),
                torso = ArticulatedTorso(),
                // Both arms resting flat beside torso on the ground (zero floating!)
                leftArm = ArticulatedLimb(JointAngles(xRot = -0.02f, zRot = -0.28f), lowerBend = 0.10f),
                rightArm = ArticulatedLimb(JointAngles(xRot = -0.04f, zRot = 0.34f), lowerBend = 0.12f),
                // Both legs stretched relaxed flat on the ground (zero knees sticking up!)
                leftLeg = ArticulatedLimb(JointAngles(xRot = -0.02f, zRot = -0.08f), lowerBend = 0.06f),
                rightLeg = ArticulatedLimb(JointAngles(xRot = -0.03f, zRot = 0.10f), lowerBend = 0.08f)
            )

            DownedPosture.PRONE, DownedPosture.HALF_KNEELING -> ArticulatedPose(
                bodyPitch = pitch,
                bodyRoll = 0f,
                bodySpineSpin = 0f,
                groundOffsetY = groundYForPitch(pitch),
                zOffset = centerZForPitch(pitch),
                overrideBodyYaw = true,
                bodyYawDegrees = yaw,
                // Head cheek resting flat against the ground turned to one side
                head = JointAngles(xRot = 0.04f, yRot = -0.45f, zRot = -0.18f),
                torso = ArticulatedTorso(spineBend = -0.02f),
                // Arms splayed relaxed beside head/torso flat on the ground
                leftArm = ArticulatedLimb(JointAngles(xRot = -0.18f, zRot = -0.42f), lowerBend = 0.16f),
                rightArm = ArticulatedLimb(JointAngles(xRot = -0.35f, zRot = 0.52f), lowerBend = 0.22f),
                // Legs straight and flat on the floor
                leftLeg = ArticulatedLimb(JointAngles(xRot = 0.02f, zRot = -0.06f), lowerBend = 0.04f),
                rightLeg = ArticulatedLimb(JointAngles(xRot = 0.03f, zRot = 0.09f), lowerBend = 0.06f)
            )

            DownedPosture.CRAMPED -> ArticulatedPose(
                bodyPitch = 0f,
                bodyRoll = 0f,
                bodySpineSpin = 0f,
                groundOffsetY = -0.62f,
                zOffset = 0f,
                overrideBodyYaw = true,
                bodyYawDegrees = yaw,
                head = JointAngles(xRot = 0.72f, yRot = 0.12f, zRot = 0.16f),
                torso = ArticulatedTorso(pitch = 0.34f, spineBend = 0.32f),
                leftArm = ArticulatedLimb(JointAngles(xRot = -0.70f, yRot = 0.30f, zRot = -0.14f), lowerBend = 1.15f),
                rightArm = ArticulatedLimb(JointAngles(xRot = -0.70f, yRot = -0.30f, zRot = 0.14f), lowerBend = 1.15f),
                leftLeg = ArticulatedLimb(JointAngles(xRot = -1.48f, yRot = -0.10f), lowerBend = 2.15f),
                rightLeg = ArticulatedLimb(JointAngles(xRot = -1.48f, yRot = 0.10f), lowerBend = 2.15f)
            )
        }
    }
}
