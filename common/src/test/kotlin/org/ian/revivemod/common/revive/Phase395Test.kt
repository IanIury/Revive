package org.ian.revivemod.common.revive

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.animation.rig.DownedCameraCalculator
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.offline.OfflineDownedManager
import org.ian.revivemod.common.offline.OfflineDownedRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

class Phase395Test {

    @Test
    fun `helper facing yaw always points directly toward downed target from any approach angle`() {
        val anchorX = 12.5
        val anchorZ = -8.25

        // Test 12 approach directions around the downed target (including far head side in LIGHT)
        for (deg in listOf(0, 30, 45, 90, 120, 150, 180, -150, -120, -90, -45, -15)) {
            val rad = Math.toRadians(deg.toDouble())
            val helperX = anchorX + cos(rad) * 1.6
            val helperZ = anchorZ + sin(rad) * 1.6

            // 1. Direct atan2 yaw from helper's actual position to downed center
            val directYaw = ReviveSlotCalculator.calculateFacingYawTowardTarget(helperX, helperZ, anchorX, anchorZ)
            val directForward = Vec3d.fromYawDegrees(directYaw)
            val toCenter = Vec3d(anchorX - helperX, 0.0, anchorZ - helperZ).horizontalNormalized()
            assertTrue(
                directForward.dot(toCenter) > 0.999,
                "Direct helper yaw ($directYaw) at angle $deg must face target center (dot=${directForward.dot(toCenter)})"
            )

            // 2. Smart slot yaw in LIGHT HAND_PULL must ALSO always face target center
            val slot = ReviveSlotCalculator.calculateSmartSlot(
                anchorX = anchorX,
                anchorZ = anchorZ,
                anchorYaw = 0.0,
                animationType = ReviveAnimationType.HAND_PULL,
                helperIndex = 0,
                helperX = helperX,
                helperZ = helperZ
            )
            val slotForward = Vec3d.fromYawDegrees(slot.yawDegrees)
            val slotToCenter = Vec3d(anchorX - slot.x, 0.0, anchorZ - slot.z).horizontalNormalized()
            assertTrue(
                slotForward.dot(slotToCenter) > 0.999,
                "Slot yaw (${slot.yawDegrees}) for side ${slot.side} at angle $deg must face target center"
            )
        }
    }

    @Test
    fun `LIGHT HAND_PULL approaching from far head side chooses nearby lateral side instead of far feet side`() {
        // anchorYaw = 0° -> head is at +Z (+0.85), feet/FRONT is at -Z (-0.92).
        // Helper approaches from head side at (0.3, +1.55)
        val slot = ReviveSlotCalculator.calculateSmartSlot(
            anchorX = 0.0,
            anchorZ = 0.0,
            anchorYaw = 0.0,
            animationType = ReviveAnimationType.HAND_PULL,
            helperIndex = 0,
            helperX = 0.3,
            helperZ = 1.55
        )
        assertTrue(slot.side == HelperSlotSide.LEFT || slot.side == HelperSlotSide.RIGHT)
        val forward = Vec3d.fromYawDegrees(slot.yawDegrees)
        val toCenter = Vec3d(-slot.x, 0.0, -slot.z).horizontalNormalized()
        assertTrue(forward.dot(toCenter) > 0.999)
    }

    @Test
    fun `resolveStandingFacingYaw matches final revive pose facing across all postures`() {
        val yaws = listOf(-135.0, -90.0, 0.0, 37.5, 90.0, 170.0)
        for (posture in DownedPosture.entries) {
            val anim = ReviveAnimationType.resolve(DownedStage.LIGHT, posture, 1)
            for (yaw in yaws) {
                val endPose = ArticulatedPoseSynthesizer.calculateReviveTargetPose(
                    stage = DownedStage.LIGHT,
                    animationType = anim,
                    initialPosture = posture,
                    bodyYawDegrees = yaw.toFloat(),
                    progress = 1.0f
                )
                val resolved = ArticulatedPoseSynthesizer.resolveStandingFacingYaw(posture, yaw)
                assertEquals(
                    endPose.effectiveFacingYawDegrees(),
                    resolved,
                    0.01f,
                    "Standing yaw mismatch for posture=$posture yaw=$yaw"
                )
            }
        }
    }

    @Test
    fun `DownedCameraCalculator offsets first-person camera to real head position along bodyYaw`() {
        // bodyYaw = 0° -> forward = (0, 0, +1)
        val supine = DownedCameraCalculator.calculateHeadOffset(DownedPosture.SUPINE, 0.0)
        assertEquals(0.0, supine.x, 1e-6)
        assertEquals(DownedCameraCalculator.SUPINE_EYE_HEIGHT, supine.y, 1e-6)
        assertEquals(DownedCameraCalculator.SUPINE_HEAD_FORWARD, supine.z, 1e-6)

        // bodyYaw = 90° -> forward = (-1, 0, 0)
        val prone = DownedCameraCalculator.calculateHeadOffset(DownedPosture.PRONE, 90.0)
        assertEquals(-DownedCameraCalculator.PRONE_HEAD_FORWARD, prone.x, 1e-6)
        assertEquals(DownedCameraCalculator.PRONE_EYE_HEIGHT, prone.y, 1e-6)
        assertEquals(0.0, prone.z, 1e-6)

        // Revive progress = 1.0 returns cleanly to standing eye height at center
        val stoodUp = DownedCameraCalculator.calculateHeadOffset(DownedPosture.SUPINE, 45.0, fallProgress = 1f, reviveProgress = 1f)
        assertEquals(0.0, stoodUp.x, 1e-5)
        assertEquals(DownedCameraCalculator.STANDING_EYE_HEIGHT, stoodUp.y, 1e-5)
        assertEquals(0.0, stoodUp.z, 1e-5)
    }

    @Test
    fun `OfflineDownedManager tracks inventoryDroppedOffline and position updates`() {
        val manager = OfflineDownedManager()
        val uuid = UUID.randomUUID()
        manager.putRecord(
            OfflineDownedRecord(
                playerUuid = uuid,
                playerName = "Steve",
                stage = DownedStage.LIGHT,
                posture = DownedPosture.SUPINE,
                bodyYaw = 0.0,
                remainingTicks = 200,
                maxTicks = 600,
                health = 6f,
                x = 1.0, y = 64.0, z = 2.0
            )
        )
        assertFalse(manager.getRecord(uuid)!!.inventoryDroppedOffline)

        manager.updatePosition(uuid, 3.5, 64.0, 4.5)
        manager.markInventoryDroppedOffline(uuid)
        val updated = manager.getRecord(uuid)!!
        assertEquals(3.5, updated.x, 1e-6)
        assertEquals(4.5, updated.z, 1e-6)
        assertTrue(updated.inventoryDroppedOffline)
    }
}
