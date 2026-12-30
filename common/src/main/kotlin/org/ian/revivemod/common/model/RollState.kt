package org.ian.revivemod.common.model

/**
 * Tracks an in-progress posture roll transition (`fromPosture` -> `targetPosture`)
 * with server-authoritative `startTick` so clients interpolate continuously without flicker.
 */
data class RollState(
    val active: Boolean = false,
    val fromPosture: DownedPosture = DownedPosture.SUPINE,
    val targetPosture: DownedPosture = DownedPosture.SUPINE,
    val startTick: Long = -1L,
    val elapsedTicks: Int = 0,
    val durationTicks: Int = 0,
    val cooldownTicks: Int = 0
) {
    /** Normalized roll progress in [0.0, 1.0]. */
    val progress: Double
        get() = when {
            !active -> 0.0
            durationTicks <= 0 -> 1.0
            else -> (elapsedTicks.toDouble() / durationTicks.toDouble()).coerceIn(0.0, 1.0)
        }

    val canStartRoll: Boolean
        get() = !active && cooldownTicks <= 0

    companion object {
        val IDLE = RollState()
    }
}
