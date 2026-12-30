package org.ian.revivemod.common.model

import org.ian.revivemod.common.math.Vec3d

/**
 * Relative direction from which lethal damage originated relative to player's facing direction.
 */
enum class HitSide(val serializedName: String) {
    FRONT("front"),
    BACK("back"),
    LEFT("left"),
    RIGHT("right"),
    ENVIRONMENTAL("environmental")
}

/**
 * Computed directional fall outcome: final posture, normalized horizontal fall direction,
 * aligned body/head yaw in degrees, and classified hit side.
 */
data class FallResult(
    val posture: DownedPosture,
    val fallDirection: Vec3d,
    val hitSide: HitSide,
    val bodyYaw: Double = fallDirection.toYawDegrees()
)
