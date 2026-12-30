package org.ian.revivemod.common.model

/**
 * Tracks a fast gravity-accelerated drop back to the ground when a revive is cancelled
 * outside the HALF_KNEELING checkpoint (or in MEDIUM/SEVERE), avoiding slow-motion rewind.
 */
data class DropBackState(
    val active: Boolean = false,
    val fromProgress: Double = 0.0,
    val startTick: Long = -1L,
    val elapsedTicks: Int = 0,
    val durationTicks: Int = 0
) {
    val progress: Double
        get() = when {
            !active -> 1.0
            durationTicks <= 0 -> 1.0
            else -> (elapsedTicks.toDouble() / durationTicks.toDouble()).coerceIn(0.0, 1.0)
        }

    companion object {
        val NONE = DropBackState()
    }
}
