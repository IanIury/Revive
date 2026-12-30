package org.ian.revivemod.common.revive

import org.ian.revivemod.common.math.Vec3d
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReviveSlotCalculatorTest {

    @Test
    fun `HAND_PULL places primary helper in FRONT of supine player facing anchor`() {
        // anchorYaw = 0° -> head points South (0, +1), sitting-up front faces North (0, -1)
        val slot = ReviveSlotCalculator.calculateSlot(
            anchorX = 10.0,
            anchorZ = 20.0,
            anchorYaw = 0.0,
            animationType = ReviveAnimationType.HAND_PULL,
            helperIndex = 0
        )

        assertEquals(HelperSlotSide.FRONT, slot.side)
        assertTrue(slot.z < 20.0, "Helper should stand in front of sitting-up supine player (-forward = -Z)")

        val facing = Vec3d.fromYawDegrees(slot.yawDegrees)
        val toAnchor = Vec3d(10.0 - slot.x, 0.0, 20.0 - slot.z).horizontalNormalized()
        assertTrue(facing.dot(toAnchor) > 0.999)
    }

    @Test
    fun `calculateSmartSlot picks closest unobstructed side and avoids blocked side`() {
        // anchorYaw = 0° -> right is -X, left is +X. Helper standing at (+2, 0) is closer to LEFT!
        val closerLeft = ReviveSlotCalculator.calculateSmartSlot(
            anchorX = 0.0, anchorZ = 0.0, anchorYaw = 0.0,
            animationType = ReviveAnimationType.HEAVY_TWO_HAND_LIFT,
            helperIndex = 0,
            helperX = 2.0, helperZ = 0.0
        )
        assertEquals(HelperSlotSide.LEFT, closerLeft.side)

        // If LEFT is blocked by a solid block, smart slot automatically switches to RIGHT
        val fallbackRight = ReviveSlotCalculator.calculateSmartSlot(
            anchorX = 0.0, anchorZ = 0.0, anchorYaw = 0.0,
            animationType = ReviveAnimationType.HEAVY_TWO_HAND_LIFT,
            helperIndex = 0,
            helperX = 2.0, helperZ = 0.0,
            isBlocked = { x, _ -> x > 0.0 }
        )
        assertEquals(HelperSlotSide.RIGHT, fallbackRight.side)
    }

    @Test
    fun `DUAL_ASSIST places helpers symmetrically on right and left facing anchor`() {
        val rightSlot = ReviveSlotCalculator.calculateSlot(0.0, 0.0, 90.0, ReviveAnimationType.DUAL_ASSIST, 0)
        val leftSlot = ReviveSlotCalculator.calculateSlot(0.0, 0.0, 90.0, ReviveAnimationType.DUAL_ASSIST, 1)

        assertEquals(HelperSlotSide.RIGHT, rightSlot.side)
        assertEquals(HelperSlotSide.LEFT, leftSlot.side)

        // AnchorYaw = 90° -> forward = (-1, 0), right = (0, -1), left = (0, +1)
        assertEquals(rightSlot.x, leftSlot.x, 1e-6)
        assertEquals(-rightSlot.z, leftSlot.z, 1e-6)

        val rightFacing = Vec3d.fromYawDegrees(rightSlot.yawDegrees)
        val leftFacing = Vec3d.fromYawDegrees(leftSlot.yawDegrees)
        assertTrue(rightFacing.dot(Vec3d(-rightSlot.x, 0.0, -rightSlot.z).horizontalNormalized()) > 0.999)
        assertTrue(leftFacing.dot(Vec3d(-leftSlot.x, 0.0, -leftSlot.z).horizontalNormalized()) > 0.999)
    }

    @Test
    fun `HEAVY_TWO_HAND_LIFT and SIDE_ARM_LIFT place primary helper on right side and extra helpers at rear support`() {
        val primary = ReviveSlotCalculator.calculateSlot(0.0, 0.0, 0.0, ReviveAnimationType.HEAVY_TWO_HAND_LIFT, 0)
        val sidePrimary = ReviveSlotCalculator.calculateSlot(0.0, 0.0, 0.0, ReviveAnimationType.SIDE_ARM_LIFT, 0)
        val extra = ReviveSlotCalculator.calculateSlot(0.0, 0.0, 0.0, ReviveAnimationType.HEAVY_TWO_HAND_LIFT, 2)

        assertEquals(HelperSlotSide.RIGHT, primary.side)
        assertEquals(HelperSlotSide.RIGHT, sidePrimary.side)
        assertEquals(HelperSlotSide.REAR_SUPPORT, extra.side)
        assertTrue(extra.z > 0.0, "Rear support should be on head side (+Z)")
    }
}
