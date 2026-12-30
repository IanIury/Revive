package org.ian.revivemod.common.flare

import java.util.UUID
import kotlin.math.hypot
import kotlin.math.pow

/**
 * Pure Kotlin representation of an active emergency Distress Flare burning in the sky.
 * Designed to rise up to +500 blocks and remain visible up to 1000+ blocks independently of entity render distance.
 */
data class ActiveFlare(
    val id: UUID,
    val dimensionId: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val colorArgb: Int = DEFAULT_CRIMSON_COLOR,
    val startTick: Long,
    val durationTicks: Int,
    val maxHeightBlocks: Int,
    val launcherName: String = ""
) {
    fun elapsedTicks(currentTick: Long): Double = (currentTick - startTick).toDouble().coerceAtLeast(0.0)

    fun isExpired(currentTick: Long): Boolean = (currentTick - startTick) >= durationTicks.coerceAtLeast(1)

    /**
     * Smooth easeOut vertical ascent reaching `maxHeightBlocks` over ~320 ticks (~16s) for 500 blocks
     * (proportional to `maxHeightBlocks` so shorter heights still feel brisk and natural).
     */
    fun computeCurrentHeadHeight(elapsedTicks: Double): Double {
        if (maxHeightBlocks <= 0) return 0.0
        val riseTicks = (maxHeightBlocks * 0.65).coerceIn(30.0, (durationTicks * 0.55).coerceAtLeast(30.0))
        val t = (elapsedTicks / riseTicks).coerceIn(0.0, 1.0)
        // Cubic easeOut: launches rapidly, decelerates cleanly into a high hover beacon
        val eased = 1.0 - (1.0 - t).pow(3.0)
        return maxHeightBlocks.toDouble() * eased
    }

    /** Full brightness throughout burn with smooth fade-out over the final 3 seconds (60 ticks). */
    fun computeAlpha(elapsedTicks: Double): Float {
        val total = durationTicks.coerceAtLeast(1).toDouble()
        if (elapsedTicks >= total) return 0f
        val fadeWindow = minOf(60.0, total * 0.25)
        val remaining = total - elapsedTicks
        return if (remaining < fadeWindow) {
            (remaining / fadeWindow).toFloat().coerceIn(0f, 1f)
        } else {
            1.0f
        }
    }

    fun isWithinVisibilityRange(viewerX: Double, viewerZ: Double, visibilityRangeBlocks: Double): Boolean {
        val maxDist = visibilityRangeBlocks.coerceAtLeast(16.0)
        return hypot(viewerX - x, viewerZ - z) <= maxDist
    }

    companion object {
        const val DEFAULT_CRIMSON_COLOR: Int = 0xFFFF2A3C.toInt()
    }
}

/**
 * Pure Kotlin lifecycle tracker for active Distress Flares across dimensions.
 */
class ActiveFlareManager {
    private val flares = LinkedHashMap<UUID, ActiveFlare>()

    fun addFlare(flare: ActiveFlare) {
        flares[flare.id] = flare
    }

    fun removeFlare(id: UUID): ActiveFlare? = flares.remove(id)

    fun activeCount(): Int = flares.size

    fun allActive(): List<ActiveFlare> = flares.values.toList()

    /** Prunes expired flares and returns the list of expired [ActiveFlare]s so servers can notify clients if needed. */
    fun pruneExpired(currentTick: Long): List<ActiveFlare> {
        val expired = flares.values.filter { it.isExpired(currentTick) }
        for (f in expired) {
            flares.remove(f.id)
        }
        return expired
    }

    fun visibleToViewer(
        dimensionId: String,
        viewerX: Double,
        viewerZ: Double,
        visibilityRangeBlocks: Double,
        currentTick: Long
    ): List<ActiveFlare> = flares.values.filter { f ->
        !f.isExpired(currentTick) &&
            f.dimensionId == dimensionId &&
            f.isWithinVisibilityRange(viewerX, viewerZ, visibilityRangeBlocks)
    }

    fun clear() {
        flares.clear()
    }
}
