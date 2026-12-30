package org.ian.revivemod.common.animation.rig

import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import kotlin.math.exp

/**
 * Anatomical camera yaw/pitch bounds (in Minecraft degrees: pitch `-90` = straight up sky, `+90` = straight down floor)
 * relative to [referenceYawDeg].
 */
data class HeadClampBounds(
    val referenceYawDeg: Double,
    val maxYawOffsetDeg: Double,
    val minPitchDeg: Double,
    val maxPitchDeg: Double,
    val strict: Boolean = false,
    val neutralPitchDeg: Double? = null
) {
    val yawUnconstrained: Boolean get() = maxYawOffsetDeg >= 179.9
}

/**
 * Clamped camera orientation result from [HeadRotationClamp].
 */
data class HeadClampResult(
    val yawDeg: Double,
    val pitchDeg: Double,
    val wasClamped: Boolean
)

/**
 * Pure Kotlin anatomical head/camera rotation limiter for first-person downed & carried immersion:
 * - **`SUPINE` (on back):** blocks clipping downward into the floor (`maxPitch = +18°`); allows looking freely up
 *   at the sky (`-89°`), toward feet/horizon (`referenceYaw = bodyYaw + 180°`), and ±80° to either side.
 * - **`PRONE` (on belly):** allows looking ahead, ±75° laterally, and down at the floor (`+82°`); blocks bending the
 *   neck straight backward into the sky (`minPitch = -32°`).
 * - **Being carried (`PRINCESS_CARRY` / `PIGGYBACK`):** constrains head look to anatomically plausible arcs relative
 *   to the carrier's facing yaw (`carrierYawDeg`) without harsh snapping.
 * - **`SEVERE`:** preserves the strict existing camera lock (`±18°` yaw, `-25°..+35°` pitch) when `lockCameraInSevere` is enabled.
 * - **`CRAMPED`:** preserves free 360° look around inside 1x1 pits (outside `SEVERE`).
 */
object HeadRotationClamp {
    const val SUPINE_MAX_YAW_DEG: Double = 80.0
    const val SUPINE_MIN_PITCH_DEG: Double = -89.0
    const val SUPINE_MAX_PITCH_DEG: Double = 18.0

    const val PRONE_MAX_YAW_DEG: Double = 75.0
    const val PRONE_MIN_PITCH_DEG: Double = -32.0
    const val PRONE_MAX_PITCH_DEG: Double = 82.0

    const val PRINCESS_CARRIED_MAX_YAW_DEG: Double = 75.0
    const val PRINCESS_CARRIED_MIN_PITCH_DEG: Double = -89.0
    const val PRINCESS_CARRIED_MAX_PITCH_DEG: Double = 22.0
    const val PRINCESS_CARRIED_NEUTRAL_PITCH_DEG: Double = -58.0

    const val PIGGYBACK_CARRIED_MAX_YAW_DEG: Double = 75.0
    const val PIGGYBACK_CARRIED_MIN_PITCH_DEG: Double = -55.0
    const val PIGGYBACK_CARRIED_MAX_PITCH_DEG: Double = 55.0

    private const val DEG_TO_RAD: Double = kotlin.math.PI / 180.0

    const val SEVERE_MAX_YAW_DEG: Double = 18.0
    const val SEVERE_MIN_PITCH_DEG: Double = -25.0
    const val SEVERE_MAX_PITCH_DEG: Double = 35.0

    private const val SOFT_SPRING_RATE: Double = 18.0
    private const val SOFT_OVERSHOOT_MARGIN_DEG: Double = 5.0

    fun resolveBounds(
        stage: DownedStage,
        posture: DownedPosture,
        bodyYawDeg: Double,
        carryMode: CarryMode? = null,
        carrierYawDeg: Double? = null,
        lockCameraInSevere: Boolean = true
    ): HeadClampBounds? {
        if (!stage.isDowned) return null

        // 1. Strict SEVERE lock (preserved verbatim when lockCameraInSevere == true)
        if (stage == DownedStage.SEVERE && lockCameraInSevere) {
            val refYaw = if (carryMode != null && carrierYawDeg != null) {
                Vec3d.normalizeYawDegrees(carrierYawDeg)
            } else {
                Vec3d.normalizeYawDegrees(bodyYawDeg)
            }
            return HeadClampBounds(
                referenceYawDeg = refYaw,
                maxYawOffsetDeg = SEVERE_MAX_YAW_DEG,
                minPitchDeg = SEVERE_MIN_PITCH_DEG,
                maxPitchDeg = SEVERE_MAX_PITCH_DEG,
                strict = true
            )
        }

        // 2. Carried anatomical head arc (relative to carrier's facing yaw)
        if (carryMode != null) {
            val refYaw = Vec3d.normalizeYawDegrees(carrierYawDeg ?: bodyYawDeg)
            return when (carryMode) {
                CarryMode.PRINCESS_CARRY -> HeadClampBounds(
                    // Carried player lies face-up across carrier's arms: head at carrierYaw + 90°, feet/chest at carrierYaw - 90°.
                    // Neutral gaze points upward toward sky/carrier face (-58°); ±75° lateral turns toward carrier's face on one side
                    // and outward ahead on the other; chin can tilt only to +22° (own chest/legs), blocking clipping through back/carrier.
                    referenceYawDeg = Vec3d.normalizeYawDegrees(refYaw - 90.0),
                    maxYawOffsetDeg = PRINCESS_CARRIED_MAX_YAW_DEG,
                    minPitchDeg = PRINCESS_CARRIED_MIN_PITCH_DEG,
                    maxPitchDeg = PRINCESS_CARRIED_MAX_PITCH_DEG,
                    strict = false,
                    neutralPitchDeg = PRINCESS_CARRIED_NEUTRAL_PITCH_DEG
                )

                CarryMode.PIGGYBACK -> HeadClampBounds(
                    referenceYawDeg = refYaw,
                    maxYawOffsetDeg = PIGGYBACK_CARRIED_MAX_YAW_DEG,
                    minPitchDeg = PIGGYBACK_CARRIED_MIN_PITCH_DEG,
                    maxPitchDeg = PIGGYBACK_CARRIED_MAX_PITCH_DEG,
                    strict = false,
                    neutralPitchDeg = null
                )
            }
        }

        // 3. Downed posture anatomical limits
        return when (posture) {
            DownedPosture.SUPINE -> HeadClampBounds(
                // In SUPINE, head is along +bodyYaw and feet/horizon are along bodyYaw + 180°
                referenceYawDeg = Vec3d.normalizeYawDegrees(bodyYawDeg + 180.0),
                maxYawOffsetDeg = SUPINE_MAX_YAW_DEG,
                minPitchDeg = SUPINE_MIN_PITCH_DEG,
                maxPitchDeg = SUPINE_MAX_PITCH_DEG,
                strict = false
            )

            DownedPosture.PRONE -> HeadClampBounds(
                referenceYawDeg = Vec3d.normalizeYawDegrees(bodyYawDeg),
                maxYawOffsetDeg = PRONE_MAX_YAW_DEG,
                minPitchDeg = PRONE_MIN_PITCH_DEG,
                maxPitchDeg = PRONE_MAX_PITCH_DEG,
                strict = false
            )

            DownedPosture.HALF_KNEELING -> HeadClampBounds(
                referenceYawDeg = Vec3d.normalizeYawDegrees(bodyYawDeg),
                maxYawOffsetDeg = 85.0,
                minPitchDeg = -65.0,
                maxPitchDeg = 65.0,
                strict = false
            )

            DownedPosture.CRAMPED -> HeadClampBounds(
                referenceYawDeg = Vec3d.normalizeYawDegrees(bodyYawDeg),
                maxYawOffsetDeg = 180.0,
                minPitchDeg = -85.0,
                maxPitchDeg = 65.0,
                strict = false
            )
        }
    }

    /**
     * Computes anatomically clamped rig head joint angles (in radians) for a carried player so the 3D
     * head tracks their look direction smoothly in both `PRINCESS_CARRY` and `PIGGYBACK` when conscious
     * (`LIGHT`/`MEDIUM`), while remaining limp/inert when unconscious (`SEVERE`) or dead (`isCorpse`).
     */
    fun computeCarriedRigHeadAngles(
        mode: CarryMode,
        stage: DownedStage,
        isCorpse: Boolean,
        carrierYawDeg: Double,
        carriedHeadYawDeg: Double,
        carriedHeadPitchDeg: Double,
        breath: Float = 0f
    ): JointAngles {
        val limp = isCorpse || stage == DownedStage.SEVERE
        if (limp) {
            return when (mode) {
                CarryMode.PRINCESS_CARRY -> JointAngles(xRot = -0.32f, yRot = 0.14f, zRot = 0.22f)
                CarryMode.PIGGYBACK -> JointAngles(xRot = 0.34f, yRot = 0.0f, zRot = 0.12f)
            }
        }

        val bounds = resolveBounds(
            stage = stage,
            posture = DownedPosture.SUPINE,
            bodyYawDeg = carrierYawDeg,
            carryMode = mode,
            carrierYawDeg = carrierYawDeg,
            lockCameraInSevere = false
        ) ?: return JointAngles(xRot = breath)

        val clamped = clampHard(carriedHeadYawDeg, carriedHeadPitchDeg, bounds)
        val relYawDeg = Vec3d.normalizeYawDegrees(clamped.yawDeg - bounds.referenceYawDeg)

        return when (mode) {
            CarryMode.PIGGYBACK -> JointAngles(
                xRot = (clamped.pitchDeg * 0.85 * DEG_TO_RAD).toFloat().coerceIn(-0.85f, 0.85f) + breath,
                yRot = (relYawDeg * DEG_TO_RAD).toFloat().coerceIn(-1.31f, 1.31f),
                zRot = 0f
            )

            CarryMode.PRINCESS_CARRY -> {
                // Lying face-up (bodyPitch = -90°): head xRot = 0 looks straight up at sky (-90°);
                // tilting chin toward chest/legs (+pitch toward +22°) increases head xRot positively.
                val pitchFromSkyDeg = (clamped.pitchDeg - PRINCESS_CARRIED_MIN_PITCH_DEG).coerceIn(0.0, 111.0)
                val headX = ((pitchFromSkyDeg - 24.0) * 0.85 * DEG_TO_RAD).toFloat().coerceIn(-0.32f, 0.88f)
                val headY = (relYawDeg * 0.85 * DEG_TO_RAD).toFloat().coerceIn(-1.15f, 1.15f)
                val headZ = (relYawDeg * 0.12 * DEG_TO_RAD).toFloat().coerceIn(-0.18f, 0.18f)
                JointAngles(
                    xRot = headX + breath,
                    yRot = headY,
                    zRot = headZ
                )
            }
        }
    }

    /**
     * Immediate exact clamp to [bounds].
     */
    fun clampHard(currentYawDeg: Double, currentPitchDeg: Double, bounds: HeadClampBounds): HeadClampResult {
        val rawDeltaYaw = Vec3d.normalizeYawDegrees(currentYawDeg - bounds.referenceYawDeg)
        val clampedDeltaYaw = if (bounds.yawUnconstrained) {
            rawDeltaYaw
        } else {
            rawDeltaYaw.coerceIn(-bounds.maxYawOffsetDeg, bounds.maxYawOffsetDeg)
        }
        val clampedPitch = currentPitchDeg.coerceIn(bounds.minPitchDeg, bounds.maxPitchDeg)
        val changed = kotlin.math.abs(clampedDeltaYaw - rawDeltaYaw) > 1e-4 ||
            kotlin.math.abs(clampedPitch - currentPitchDeg) > 1e-4
        // Preserve continuous unwrapped yaw around currentYawDeg so Minecraft interpolation never wraps 360°!
        val outYaw = currentYawDeg + (clampedDeltaYaw - rawDeltaYaw)
        return HeadClampResult(outYaw, clampedPitch, changed)
    }

    /**
     * Soft spring clamp that smoothly pulls out-of-bounds angles back to the anatomical boundary
     * over [dtSec] (never teleport-snapping harshly), while enforcing a hard safety ceiling a few
     * degrees past the limit so the camera can never clip into the floor or snap behind the neck.
     */
    fun clampSoft(
        currentYawDeg: Double,
        currentPitchDeg: Double,
        bounds: HeadClampBounds,
        dtSec: Double
    ): HeadClampResult {
        if (bounds.strict) {
            return clampHard(currentYawDeg, currentPitchDeg, bounds)
        }

        val dt = dtSec.coerceIn(0.001, 0.1)
        val springAlpha = 1.0 - exp(-SOFT_SPRING_RATE * dt)

        val rawDeltaYaw = Vec3d.normalizeYawDegrees(currentYawDeg - bounds.referenceYawDeg)
        val outDeltaYaw = if (bounds.yawUnconstrained) {
            rawDeltaYaw
        } else {
            val hardLimit = bounds.maxYawOffsetDeg + SOFT_OVERSHOOT_MARGIN_DEG
            val safeDelta = rawDeltaYaw.coerceIn(-hardLimit, hardLimit)
            val targetDelta = safeDelta.coerceIn(-bounds.maxYawOffsetDeg, bounds.maxYawOffsetDeg)
            safeDelta + (targetDelta - safeDelta) * springAlpha
        }

        val safePitch = currentPitchDeg.coerceIn(
            (bounds.minPitchDeg - SOFT_OVERSHOOT_MARGIN_DEG).coerceAtLeast(-90.0),
            (bounds.maxPitchDeg + SOFT_OVERSHOOT_MARGIN_DEG).coerceAtMost(90.0)
        )
        val targetPitch = safePitch.coerceIn(bounds.minPitchDeg, bounds.maxPitchDeg)
        val outPitch = safePitch + (targetPitch - safePitch) * springAlpha

        val changed = kotlin.math.abs(outDeltaYaw - rawDeltaYaw) > 1e-4 ||
            kotlin.math.abs(outPitch - currentPitchDeg) > 1e-4
        val outYaw = currentYawDeg + (outDeltaYaw - rawDeltaYaw)
        return HeadClampResult(outYaw, outPitch, changed)
    }
}
