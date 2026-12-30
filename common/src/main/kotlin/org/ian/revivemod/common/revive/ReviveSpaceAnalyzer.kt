package org.ian.revivemod.common.revive

import org.ian.revivemod.common.math.Vec3d
import kotlin.math.abs

/**
 * Outcome of validating a 3x3x2 revive clearance box around a downed player.
 */
data class ReviveSpaceResult(
    val isCramped: Boolean,
    val shiftX: Int = 0,
    val shiftZ: Int = 0,
    val recommendedYaw: Double = 0.0
)

/**
 * Pure Kotlin 3x3x2 spatial validator for revive animations:
 * - Checks a 3 (width) x 3 (length) x 2 (height) block volume starting at the downed player's ground Y.
 * - If obstructed by solid blocks, tries shifting the 3x3x2 box horizontally by at most 1 block
 *   (never up or down) away from adjacent solid walls.
 * - If a clear 3x3x2 area is found, returns the horizontal shift (and optional aligned yaw) with `isCramped = false`.
 * - If every candidate still has solid obstruction, returns `isCramped = true` so the revive uses the
 *   compact variant and applies `crampedRevivePenalty`.
 */
object ReviveSpaceAnalyzer {

    fun analyze(
        originX: Int,
        originY: Int,
        originZ: Int,
        bodyYaw: Double,
        isSolid: (x: Int, y: Int, z: Int) -> Boolean
    ): ReviveSpaceResult {
        if (isBox3x3x2Clear(originX, originY, originZ, isSolid)) {
            return ReviveSpaceResult(isCramped = false, shiftX = 0, shiftZ = 0, recommendedYaw = bodyYaw)
        }

        // Compute horizontal wall repulsion vector pointing AWAY from solid blocks in the initial 3x3x2
        var repelX = 0.0
        var repelZ = 0.0
        for (dx in -1..1) {
            for (dz in -1..1) {
                if (dx == 0 && dz == 0) continue
                if (isSolid(originX + dx, originY, originZ + dz) || isSolid(originX + dx, originY + 1, originZ + dz)) {
                    repelX -= dx.toDouble()
                    repelZ -= dz.toDouble()
                }
            }
        }

        val candidates = listOf(
            1 to 0, -1 to 0, 0 to 1, 0 to -1,
            1 to 1, 1 to -1, -1 to 1, -1 to -1
        ).sortedWith(
            compareByDescending<Pair<Int, Int>> { (sx, sz) ->
                val len = if (sx != 0 && sz != 0) 1.41421356 else 1.0
                (sx * repelX + sz * repelZ) / len
            }.thenBy { (sx, sz) -> abs(sx) + abs(sz) } // prefer cardinal 1-block shifts on ties
        )

        for ((sx, sz) in candidates) {
            val cx = originX + sx
            val cz = originZ + sz
            if (isBox3x3x2Clear(cx, originY, cz, isSolid)) {
                val alignedYaw = chooseAlignedYaw(bodyYaw, sx, sz)
                return ReviveSpaceResult(
                    isCramped = false,
                    shiftX = sx,
                    shiftZ = sz,
                    recommendedYaw = alignedYaw
                )
            }
        }

        return ReviveSpaceResult(
            isCramped = true,
            shiftX = 0,
            shiftZ = 0,
            recommendedYaw = bodyYaw
        )
    }

    fun isBox3x3x2Clear(
        centerX: Int,
        baseY: Int,
        centerZ: Int,
        isSolid: (x: Int, y: Int, z: Int) -> Boolean
    ): Boolean {
        for (dx in -1..1) {
            for (dz in -1..1) {
                if (isSolid(centerX + dx, baseY, centerZ + dz) || isSolid(centerX + dx, baseY + 1, centerZ + dz)) {
                    return false
                }
            }
        }
        return true
    }

    private fun chooseAlignedYaw(currentYaw: Double, shiftX: Int, shiftZ: Int): Double {
        if (shiftX == 0 && shiftZ == 0) return currentYaw
        // Keep current yaw unless shifting perpendicularly in a tight hallway suggests aligning along shift axis
        val forward = Vec3d.fromYawDegrees(currentYaw)
        val shiftDir = Vec3d(shiftX.toDouble(), 0.0, shiftZ.toDouble()).horizontalNormalized()
        return if (abs(forward.dot(shiftDir)) < 0.25) {
            shiftDir.toYawDegrees()
        } else {
            currentYaw
        }
    }
}
