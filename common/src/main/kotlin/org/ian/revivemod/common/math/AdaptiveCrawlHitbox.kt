package org.ian.revivemod.common.math

import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage

/**
 * Hitbox geometry mode while crawling in `PRONE`:
 * - [FULL_LYING]: full horizontal `1.65 x 0.60 x 0.50` box (always used when stationary or in `SEVERE`).
 * - [TIGHT_TURN]: compact `0.75 x 0.50 x 0.75` box activated transiently when actively crawling in `PRONE`
 *   around a tight 1-block L-corner where a real prone body can bend through.
 */
enum class CrawlHitboxMode {
    FULL_LYING,
    TIGHT_TURN
}

/**
 * Pure Kotlin adaptive hitbox resolver for tight L-corners while crawling in `PRONE` (`LIGHT`/`MEDIUM`)
 * without losing anti-clipping protection when stationary or in `SEVERE`.
 */
object AdaptiveCrawlHitbox {
    const val TIGHT_TURN_WIDTH: Double = 0.75
    const val TIGHT_TURN_HEIGHT: Double = 0.50

    fun resolveMode(
        stage: DownedStage,
        posture: DownedPosture,
        isActivelyCrawling: Boolean,
        currentMode: CrawlHitboxMode,
        fullBoxBlocked: Boolean,
        tightBoxClear: Boolean,
        tightAheadClear: Boolean
    ): CrawlHitboxMode {
        // SEVERE or non-PRONE never shrinks into tight-turn mode
        if (stage == DownedStage.SEVERE || stage == DownedStage.ALIVE || posture != DownedPosture.PRONE) {
            return CrawlHitboxMode.FULL_LYING
        }

        // If full lying box fits cleanly right now, always expand back immediately!
        if (!fullBoxBlocked) {
            return CrawlHitboxMode.FULL_LYING
        }

        // Actively crawling around a corner where full box clips wall, but compact box has clearance ahead
        if (isActivelyCrawling && tightBoxClear && tightAheadClear) {
            return CrawlHitboxMode.TIGHT_TURN
        }

        // If already in TIGHT_TURN and full box is still blocked (player stopped mid-corner),
        // stay in TIGHT_TURN only if compact box is clear so we NEVER expand into a solid wall!
        if (currentMode == CrawlHitboxMode.TIGHT_TURN && tightBoxClear) {
            return CrawlHitboxMode.TIGHT_TURN
        }

        return CrawlHitboxMode.FULL_LYING
    }

    fun calculateTightTurn(
        centerX: Double,
        centerY: Double,
        centerZ: Double,
        bodyYaw: Double,
        scale: Double = 1.0
    ): BoundingBox3d {
        val s = ScaleAwareMetrics.clampScale(scale)
        val half = TIGHT_TURN_WIDTH * s * 0.5
        return BoundingBox3d(
            minX = centerX - half,
            minY = centerY,
            minZ = centerZ - half,
            maxX = centerX + half,
            maxY = centerY + TIGHT_TURN_HEIGHT * s,
            maxZ = centerZ + half,
            alignedAxis = DownedBoundingBoxCalculator.axisForYaw(bodyYaw)
        )
    }

    fun calculateForMode(
        centerX: Double,
        centerY: Double,
        centerZ: Double,
        bodyYaw: Double,
        posture: DownedPosture,
        mode: CrawlHitboxMode,
        scale: Double = 1.0
    ): BoundingBox3d = if (posture == DownedPosture.PRONE && mode == CrawlHitboxMode.TIGHT_TURN) {
        calculateTightTurn(centerX, centerY, centerZ, bodyYaw, scale)
    } else {
        DownedBoundingBoxCalculator.calculateForPosture(centerX, centerY, centerZ, bodyYaw, posture, scale)
    }
}
