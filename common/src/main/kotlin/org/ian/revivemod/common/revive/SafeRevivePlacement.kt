package org.ian.revivemod.common.revive

import org.ian.revivemod.common.math.Vec3d
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Placement strategy selected by [SafeRevivePlacement] so revives never push helpers or
 * downed players into holes, cliffs, or off 1x1 pillars.
 */
enum class RevivePlacementMode {
    /** Safe unoccupied slot around the downed player with confirmed firm floor and drop-free approach path. */
    STANDARD_SLOT,

    /**
     * Fallback for 1x1 pillars, narrow bridges, cliff ledges, or enclosed corners:
     * keeps BOTH helper and downed target locked at their current safe `(X, Z)` coordinates,
     * only rotating helper yaw to face the target and using the adaptive crouched in-place lift pose.
     */
    IN_PLACE_SAFE
}

/**
 * Result of evaluating safe helper and target coordinates for a revive session.
 */
data class SafeRevivePlacementResult(
    val mode: RevivePlacementMode,
    val targetMicroShiftX: Double = 0.0,
    val targetMicroShiftZ: Double = 0.0,
    val helperSlotX: Double,
    val helperSlotZ: Double,
    val helperSlotYaw: Double,
    val chosenSide: HelperSlotSide,
    val shouldMoveHelper: Boolean,
    val useInPlaceCrouchPose: Boolean,
    val isCramped: Boolean
)

/**
 * Pure Kotlin spatial safety validator for revives on ledges, 1x1 pillars, narrow bridges, and tight rooms.
 *
 * Guarantees:
 * 1. **Never drags the downed player across blocks:** at most a tiny `<= 0.25` block micro-shift away
 *    from an interpenetrating solid wall, and ONLY onto confirmed firm floor.
 * 2. **Mandatory firm-floor check (`hasFirmFloor`):** rejects any candidate helper slot that sits over
 *    a drop of `2+` blocks (empty space at both `baseY - 1` and `baseY - 2`).
 * 3. **Safe approach path check:** samples intermediate coordinates between `(helperX, helperZ)` and the
 *    candidate slot to ensure the `APPROACHING` walk never crosses a `2+` block pit or solid wall.
 * 4. **Safe `IN_PLACE_SAFE` fallback:** if no candidate slot has safe floor + clear path (e.g. 1x1 pillar
 *    or narrow bridge), keeps both entities at their current safe coordinates without moving X/Z.
 */
object SafeRevivePlacement {
    const val MAX_TARGET_MICRO_SHIFT: Double = 0.25
    private const val PATH_SAMPLE_STEP: Double = 0.35

    fun resolve(
        targetX: Double,
        targetY: Double,
        targetZ: Double,
        targetYaw: Double,
        helperX: Double,
        helperY: Double,
        helperZ: Double,
        animationType: ReviveAnimationType,
        helperIndex: Int,
        occupiedSides: Set<HelperSlotSide> = emptySet(),
        isSolidBlock: (bx: Int, by: Int, bz: Int) -> Boolean,
        isHelperCollidingAt: (x: Double, y: Double, z: Double) -> Boolean = { x, y, z ->
            defaultHelperCollisionCheck(x, y, z, isSolidBlock)
        },
        helperScale: Double = 1.0,
        downedScale: Double = 1.0
    ): SafeRevivePlacementResult {
        val targetBlockY = floor(targetY + 0.05).toInt()
        val helperBlockY = floor(helperY + 0.05).toInt()
        val targetBlockX = floor(targetX).toInt()
        val targetBlockZ = floor(targetZ).toInt()

        val isCramped = !ReviveSpaceAnalyzer.isBox3x3x2Clear(targetBlockX, targetBlockY, targetBlockZ, isSolidBlock)

        // 1. Optional tiny micro-shift (<= 0.25 blocks) ONLY if target is actually clipping a wall AND destination has firm floor
        val (microX, microZ) = computeSafeTargetMicroShift(
            targetX = targetX,
            targetBlockY = targetBlockY,
            targetZ = targetZ,
            isSolidBlock = isSolidBlock
        )
        val anchorX = targetX + microX
        val anchorZ = targetZ + microZ

        // 2. Build ordered candidate slots (prioritizing closest side / front for HAND_PULL)
        val candidates = buildOrderedCandidates(
            anchorX = anchorX,
            anchorZ = anchorZ,
            anchorYaw = targetYaw,
            animationType = animationType,
            helperIndex = helperIndex,
            helperX = helperX,
            helperZ = helperZ,
            helperScale = helperScale,
            downedScale = downedScale
        )

        // 3. Pick first unoccupied slot that has:
        //    - no block collision for standing helper
        //    - confirmed firm floor (max 1-block step down, never 2+ drop!)
        //    - safe drop-free approach path from helper's current position
        for (slot in candidates) {
            if (slot.side in occupiedSides) continue
            if (isHelperCollidingAt(slot.x, helperY, slot.z)) continue
            if (!hasFirmFloor(slot.x, helperBlockY, slot.z, isSolidBlock)) continue
            if (!isApproachPathSafe(helperX, helperZ, slot.x, slot.z, helperY, helperBlockY, isSolidBlock, isHelperCollidingAt)) continue

            val facingYaw = ReviveSlotCalculator.calculateFacingYawTowardTarget(
                fromX = slot.x,
                fromZ = slot.z,
                targetX = anchorX,
                targetZ = anchorZ,
                fallbackYaw = slot.yawDegrees
            )
            return SafeRevivePlacementResult(
                mode = RevivePlacementMode.STANDARD_SLOT,
                targetMicroShiftX = microX,
                targetMicroShiftZ = microZ,
                helperSlotX = slot.x,
                helperSlotZ = slot.z,
                helperSlotYaw = facingYaw,
                chosenSide = slot.side,
                shouldMoveHelper = true,
                useInPlaceCrouchPose = false,
                isCramped = isCramped
            )
        }

        // 4. IN_PLACE_SAFE fallback: never drag helper or target into a hole or off a 1x1 pillar!
        val inPlaceYaw = ReviveSlotCalculator.calculateFacingYawTowardTarget(
            fromX = helperX,
            fromZ = helperZ,
            targetX = anchorX,
            targetZ = anchorZ,
            fallbackYaw = targetYaw
        )
        val fallbackSide = candidates.firstOrNull { it.side !in occupiedSides }?.side
            ?: candidates.firstOrNull()?.side
            ?: HelperSlotSide.FRONT

        return SafeRevivePlacementResult(
            mode = RevivePlacementMode.IN_PLACE_SAFE,
            targetMicroShiftX = 0.0,
            targetMicroShiftZ = 0.0,
            helperSlotX = helperX,
            helperSlotZ = helperZ,
            helperSlotYaw = inPlaceYaw,
            chosenSide = fallbackSide,
            shouldMoveHelper = false,
            useInPlaceCrouchPose = true,
            isCramped = isCramped
        )
    }

    /**
     * Checks that a standing helper footprint centered at `(x, z)` has solid floor support
     * at `baseY - 1` or at most 1 block down (`baseY - 2`). Rejects any 2+ block pit/void drop.
     */
    fun hasFirmFloor(
        x: Double,
        baseY: Int,
        z: Double,
        isSolidBlock: (bx: Int, by: Int, bz: Int) -> Boolean
    ): Boolean {
        val bx = floor(x).toInt()
        val bz = floor(z).toInt()
        // Center column must have floor at baseY - 1 or baseY - 2 (tolerating at most 1-block step down)
        return isSolidBlock(bx, baseY - 1, bz) || isSolidBlock(bx, baseY - 2, bz)
    }

    /**
     * Samples the straight horizontal segment from `(startX, startZ)` to `(endX, endZ)` ensuring
     * the helper never steps over a 2+ block drop or through a solid wall during `APPROACHING`.
     */
    fun isApproachPathSafe(
        startX: Double,
        startZ: Double,
        endX: Double,
        endZ: Double,
        helperY: Double,
        baseY: Int,
        isSolidBlock: (bx: Int, by: Int, bz: Int) -> Boolean,
        isHelperCollidingAt: (x: Double, y: Double, z: Double) -> Boolean = { x, y, z ->
            defaultHelperCollisionCheck(x, y, z, isSolidBlock)
        }
    ): Boolean {
        val dx = endX - startX
        val dz = endZ - startZ
        val dist = sqrt(dx * dx + dz * dz)
        if (dist <= 0.15) return hasFirmFloor(endX, baseY, endZ, isSolidBlock)

        val steps = ceil(dist / PATH_SAMPLE_STEP).toInt().coerceAtLeast(1)
        for (i in 1..steps) {
            val t = i.toDouble() / steps.toDouble()
            val sx = startX + dx * t
            val sz = startZ + dz * t
            if (!hasFirmFloor(sx, baseY, sz, isSolidBlock)) return false
            if (isHelperCollidingAt(sx, helperY, sz)) return false
        }
        return true
    }

    /**
     * Computes a tiny (`<= 0.25` block) horizontal separation ONLY if the target's core footprint
     * is interpenetrating an adjacent solid wall, and ONLY if the nudged point still has firm floor.
     */
    private fun computeSafeTargetMicroShift(
        targetX: Double,
        targetBlockY: Int,
        targetZ: Double,
        isSolidBlock: (bx: Int, by: Int, bz: Int) -> Boolean
    ): Pair<Double, Double> {
        val bx = floor(targetX).toInt()
        val bz = floor(targetZ).toInt()
        val fracX = targetX - bx
        val fracZ = targetZ - bz

        var shiftX = 0.0
        var shiftZ = 0.0
        val margin = 0.30

        if (fracX < margin && isSolidBlock(bx - 1, targetBlockY, bz)) {
            shiftX += (margin - fracX)
        } else if (fracX > 1.0 - margin && isSolidBlock(bx + 1, targetBlockY, bz)) {
            shiftX -= (fracX - (1.0 - margin))
        }
        if (fracZ < margin && isSolidBlock(bx, targetBlockY, bz - 1)) {
            shiftZ += (margin - fracZ)
        } else if (fracZ > 1.0 - margin && isSolidBlock(bx, targetBlockY, bz + 1)) {
            shiftZ -= (fracZ - (1.0 - margin))
        }

        if (shiftX == 0.0 && shiftZ == 0.0) return 0.0 to 0.0

        val len = sqrt(shiftX * shiftX + shiftZ * shiftZ)
        if (len > MAX_TARGET_MICRO_SHIFT) {
            val scale = MAX_TARGET_MICRO_SHIFT / len
            shiftX *= scale
            shiftZ *= scale
        }

        val candX = targetX + shiftX
        val candZ = targetZ + shiftZ
        val candBx = floor(candX).toInt()
        val candBz = floor(candZ).toInt()
        val clear = !isSolidBlock(candBx, targetBlockY, candBz)
        val supported = hasFirmFloor(candX, targetBlockY, candZ, isSolidBlock)
        return if (clear && supported) shiftX to shiftZ else 0.0 to 0.0
    }

    private fun buildOrderedCandidates(
        anchorX: Double,
        anchorZ: Double,
        anchorYaw: Double,
        animationType: ReviveAnimationType,
        helperIndex: Int,
        helperX: Double,
        helperZ: Double,
        helperScale: Double = 1.0,
        downedScale: Double = 1.0
    ): List<HelperSlot> {
        val primary = ReviveSlotCalculator.calculateSmartSlot(
            anchorX = anchorX,
            anchorZ = anchorZ,
            anchorYaw = anchorYaw,
            animationType = animationType,
            helperIndex = helperIndex,
            helperX = helperX,
            helperZ = helperZ,
            helperScale = helperScale,
            downedScale = downedScale
        )
        val sides = listOf(
            HelperSlotSide.FRONT,
            HelperSlotSide.RIGHT,
            HelperSlotSide.LEFT,
            HelperSlotSide.REAR_SUPPORT
        )
        val all = sides.map { side ->
            ReviveSlotCalculator.calculateSlot(
                anchorX, anchorZ, anchorYaw, animationType, helperIndex,
                preferredSide = side, helperScale = helperScale, downedScale = downedScale
            )
        }
        val ordered = mutableListOf(primary)
        all.filter { it.side != primary.side }
            .sortedBy { s ->
                val dx = s.x - helperX
                val dz = s.z - helperZ
                dx * dx + dz * dz
            }
            .forEach { ordered.add(it) }
        return ordered
    }

    private fun defaultHelperCollisionCheck(
        x: Double,
        y: Double,
        z: Double,
        isSolidBlock: (bx: Int, by: Int, bz: Int) -> Boolean
    ): Boolean {
        val half = 0.28
        val minBx = floor(x - half).toInt()
        val maxBx = floor(x + half).toInt()
        val minBz = floor(z - half).toInt()
        val maxBz = floor(z + half).toInt()
        val by0 = floor(y + 0.05).toInt()
        val by1 = by0 + 1
        for (bx in minBx..maxBx) {
            for (bz in minBz..maxBz) {
                if (isSolidBlock(bx, by0, bz) || isSolidBlock(bx, by1, bz)) return true
            }
        }
        return false
    }
}
