package org.ian.revivemod.common

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.animation.rig.DownedCameraCalculator
import org.ian.revivemod.common.animation.rig.HeadRotationClamp
import org.ian.revivemod.common.carry.CarryManager
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.config.ui.ConfigCatalog
import org.ian.revivemod.common.config.ui.ConfigScreenLayoutCalculator
import org.ian.revivemod.common.corpse.CorpseDecompositionCalculator
import org.ian.revivemod.common.flare.FlareLodLevel
import org.ian.revivemod.common.flare.FlareMode
import org.ian.revivemod.common.flare.FlareShotBehavior
import org.ian.revivemod.common.flare.FlareVisualQuality
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.state.DownedWaterController
import org.ian.revivemod.common.state.TransitionOutcome
import org.ian.revivemod.common.ui.MedicalManualLayoutCalculator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Phase79Test {

    @Test
    fun `flare shot behavior classifies SKY_BEACON, DIRECTIONAL_STICKY, and GROUND_DROP accurately`() {
        // Shift + RMB always drops a ground flare regardless of pitch/sky
        assertEquals(
            FlareMode.GROUND_DROP,
            FlareShotBehavior.classifyShot(pitchDeg = -80.0, isSneaking = true, hasOpenSky = true, isSubmerged = false)
        )
        // Aiming up (pitch < -35) in open sky above water -> SKY_BEACON
        assertEquals(
            FlareMode.SKY_BEACON,
            FlareShotBehavior.classifyShot(pitchDeg = -55.0, isSneaking = false, hasOpenSky = true, isSubmerged = false)
        )
        // Aiming up inside a cave (hasOpenSky = false) -> DIRECTIONAL_STICKY
        assertEquals(
            FlareMode.DIRECTIONAL_STICKY,
            FlareShotBehavior.classifyShot(pitchDeg = -60.0, isSneaking = false, hasOpenSky = false, isSubmerged = false)
        )
        // Aiming horizontally in open sky -> DIRECTIONAL_STICKY
        assertEquals(
            FlareMode.DIRECTIONAL_STICKY,
            FlareShotBehavior.classifyShot(pitchDeg = -10.0, isSneaking = false, hasOpenSky = true, isSubmerged = false)
        )
        // Underwater -> DIRECTIONAL_STICKY even if looking up
        assertEquals(
            FlareMode.DIRECTIONAL_STICKY,
            FlareShotBehavior.classifyShot(pitchDeg = -70.0, isSneaking = false, hasOpenSky = true, isSubmerged = true)
        )

        assertTrue(FlareShotBehavior.shouldDropCompanionGroundFlare(FlareMode.SKY_BEACON))
        assertTrue(FlareShotBehavior.shouldDropCompanionGroundFlare(FlareMode.DIRECTIONAL_STICKY))
        assertFalse(FlareShotBehavior.shouldDropCompanionGroundFlare(FlareMode.GROUND_DROP))
    }

    @Test
    fun `flare 3-tier LOD and quality multiplier produce zero particles at LOD2 and adapt to AUTO vanilla settings`() {
        assertEquals(FlareLodLevel.LOD0_NEAR, FlareShotBehavior.resolveLodLevel(10.0))
        assertEquals(FlareLodLevel.LOD0_NEAR, FlareShotBehavior.resolveLodLevel(64.0))
        assertEquals(FlareLodLevel.LOD1_MID, FlareShotBehavior.resolveLodLevel(120.0))
        assertEquals(FlareLodLevel.LOD1_MID, FlareShotBehavior.resolveLodLevel(200.0))
        assertEquals(FlareLodLevel.LOD2_FAR, FlareShotBehavior.resolveLodLevel(201.0))
        assertEquals(FlareLodLevel.LOD2_FAR, FlareShotBehavior.resolveLodLevel(950.0))

        // LOD2 strictly 0 particles even on HIGH quality
        assertEquals(0.0, FlareShotBehavior.particleDensityMultiplier(FlareLodLevel.LOD2_FAR, FlareVisualQuality.HIGH))

        // LOD1 significantly reduced vs LOD0 (~60% lower -> 0.40x)
        val nearHigh = FlareShotBehavior.particleDensityMultiplier(FlareLodLevel.LOD0_NEAR, FlareVisualQuality.HIGH)
        val midHigh = FlareShotBehavior.particleDensityMultiplier(FlareLodLevel.LOD1_MID, FlareVisualQuality.HIGH)
        assertTrue(nearHigh == 1.0 && midHigh in 0.35..0.45, "Expected LOD1 ~0.40x of LOD0, got near=$nearHigh mid=$midHigh")

        // AUTO adapts downward when vanilla particles are Minimal or Fast graphics are set
        val autoFancy = FlareShotBehavior.particleDensityMultiplier(FlareLodLevel.LOD0_NEAR, FlareVisualQuality.AUTO, 0, 1)
        val autoFastMin = FlareShotBehavior.particleDensityMultiplier(FlareLodLevel.LOD0_NEAR, FlareVisualQuality.AUTO, 2, 0)
        assertTrue(autoFancy > autoFastMin && autoFastMin > 0.0, "Expected AUTO to adapt down cleanly")
    }

    @Test
    fun `LIGHT + PRONE swimming moves briskly horizontally, rises on Space, and dives on Shift`() {
        val cfg = ReviveConfigData.DEFAULT
        val swimUp = DownedWaterController.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 1.0,
            holdingUp = true,
            holdingDown = false,
            isSubmerged = true,
            isAtWaterSurface = false,
            armorPoints = 0.0,
            hasLifeVestEquipped = false,
            lifeVestInflated = false,
            config = cfg
        )
        assertTrue(swimUp.vz > 0.08, "Expected brisk LIGHT+PRONE horizontal swim speed, got vz=${swimUp.vz}")
        assertTrue(swimUp.vy > 0.07, "Expected strong upward rise when holding Space in LIGHT+PRONE, got vy=${swimUp.vy}")

        val swimDown = DownedWaterController.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 0.0,
            holdingUp = false,
            holdingDown = true,
            isSubmerged = true,
            isAtWaterSurface = false,
            armorPoints = 0.0,
            hasLifeVestEquipped = false,
            lifeVestInflated = false,
            config = cfg
        )
        assertTrue(swimDown.vy < -0.05, "Expected downward dive when holding Shift in LIGHT+PRONE, got vy=${swimDown.vy}")
    }

    @Test
    fun `carried head world position places PIGGYBACK head above carrier head and PRINCESS_CARRY at cradled chest height`() {
        val piggyHead = CarryManager.computeCarriedHeadWorldPosition(
            carrierX = 0.0,
            carrierY = 64.0,
            carrierZ = 0.0,
            carrierYawDegrees = 0.0,
            mode = CarryMode.PIGGYBACK,
            previousMode = CarryMode.PIGGYBACK,
            pickupProgress = 1.0,
            swapProgress = 1.0,
            carrierScale = 1.0,
            carriedScale = 1.0
        )
        assertTrue(piggyHead.y - 64.0 >= 1.85, "PIGGYBACK camera head Y should sit above carrier eyes (~1.94), got ${piggyHead.y - 64.0}")
        // Longitudinal forward alignment over neck/head pivot (carrierYaw=0 -> +Z forward; local.forward = -0.38, headForward = +0.24 -> -0.14!)
        val piggyAnchor = CarryManager.computeCarriedAnchor(0.0, 64.0, 0.0, 0.0, CarryMode.PIGGYBACK)
        assertTrue(
            piggyHead.z > piggyAnchor.z + 0.18,
            "PIGGYBACK camera must be shifted forward over neck/head pivot (headZ=${piggyHead.z}, anchorZ=${piggyAnchor.z})"
        )

        val princessHead = CarryManager.computeCarriedHeadWorldPosition(
            carrierX = 0.0,
            carrierY = 64.0,
            carrierZ = 0.0,
            carrierYawDegrees = 0.0,
            mode = CarryMode.PRINCESS_CARRY,
            previousMode = CarryMode.PRINCESS_CARRY,
            pickupProgress = 1.0,
            swapProgress = 1.0,
            carrierScale = 1.0,
            carriedScale = 1.0
        )
        assertTrue((princessHead.y - 64.0) in 1.30..1.52, "PRINCESS_CARRY head Y should sit at ~1.40, got ${princessHead.y - 64.0}")
    }

    @Test
    fun `CRAMPED and HALF_KNEELING camera eyes sit at rendered head eye level and scale cleanly`() {
        val cramped1x = DownedCameraCalculator.calculateHeadOffset(DownedPosture.CRAMPED, bodyYawDegrees = 0.0, scale = 1.0)
        assertTrue(cramped1x.y >= 0.92, "CRAMPED camera must sit at rendered eye height above chest (~0.96), got ${cramped1x.y}")
        assertTrue(cramped1x.z > 0.15, "CRAMPED camera should align forward over hunched neck pivot, got z=${cramped1x.z}")

        val halfKneel1x = DownedCameraCalculator.calculateHeadOffset(DownedPosture.HALF_KNEELING, bodyYawDegrees = 0.0, scale = 1.0)
        assertTrue(halfKneel1x.y >= 1.20, "HALF_KNEELING camera must sit at rendered eye height above chestplate (~1.24), got ${halfKneel1x.y}")

        val halfKneel2x = DownedCameraCalculator.calculateHeadOffset(DownedPosture.HALF_KNEELING, bodyYawDegrees = 0.0, scale = 2.0)
        assertEquals(halfKneel1x.y * 2.0, halfKneel2x.y, 1e-4)
        val crampedHalf = DownedCameraCalculator.calculateHeadOffset(DownedPosture.CRAMPED, bodyYawDegrees = 0.0, scale = 0.5)
        assertEquals(cramped1x.y * 0.5, crampedHalf.y, 1e-4)
    }

    @Test
    fun `carried rig head tracks conscious player gaze in PRINCESS_CARRY and PIGGYBACK but stays limp in SEVERE or corpse`() {
        // Conscious PRINCESS_CARRY: turning head left vs right produces distinct head.yRot & looking chest vs sky changes head.xRot
        val lookLeft = ArticulatedPoseSynthesizer.calculateCarriedPose(
            mode = CarryMode.PRINCESS_CARRY,
            stage = DownedStage.LIGHT,
            isCorpse = false,
            carrierYawDegrees = 90f,
            carriedHeadYawDeg = 55f,
            carriedHeadPitchDeg = -60f
        )
        val lookRight = ArticulatedPoseSynthesizer.calculateCarriedPose(
            mode = CarryMode.PRINCESS_CARRY,
            stage = DownedStage.LIGHT,
            isCorpse = false,
            carrierYawDegrees = 90f,
            carriedHeadYawDeg = -55f,
            carriedHeadPitchDeg = 15f
        )
        assertTrue(lookLeft.head.yRot > 0.4f && lookRight.head.yRot < -0.4f, "Conscious PRINCESS_CARRY head must track lateral look")
        assertTrue(lookRight.head.xRot > lookLeft.head.xRot + 0.5f, "Tilting chin down toward chest must increase head xRot")

        // Conscious PIGGYBACK tracks yaw & pitch smoothly
        val piggyLeft = ArticulatedPoseSynthesizer.calculateCarriedPose(
            mode = CarryMode.PIGGYBACK,
            stage = DownedStage.MEDIUM,
            isCorpse = false,
            carrierYawDegrees = 0f,
            carriedHeadYawDeg = 45f,
            carriedHeadPitchDeg = -25f
        )
        assertTrue(piggyLeft.head.yRot > 0.6f && piggyLeft.head.xRot < -0.25f)

        // SEVERE & Corpse stay limp/inert regardless of gaze input
        val severeA = HeadRotationClamp.computeCarriedRigHeadAngles(CarryMode.PRINCESS_CARRY, DownedStage.SEVERE, false, 0.0, 50.0, -70.0)
        val severeB = HeadRotationClamp.computeCarriedRigHeadAngles(CarryMode.PRINCESS_CARRY, DownedStage.SEVERE, false, 0.0, -50.0, 20.0)
        assertEquals(severeA, severeB, "SEVERE carried head must remain inert")
        val corpseHead = HeadRotationClamp.computeCarriedRigHeadAngles(CarryMode.PRINCESS_CARRY, DownedStage.LIGHT, true, 0.0, 50.0, -70.0)
        assertEquals(severeA, corpseHead, "Corpse carried head must remain inert")
    }

    @Test
    fun `Turn Over can be triggered repeatedly without locking after cooldown expires`() {
        val cfg = ReviveConfigData.DEFAULT
        var state = DownedStateMachine.forceStage(
            state = PlayerReviveState.initial(),
            targetStage = DownedStage.LIGHT,
            currentTick = 0L,
            config = cfg,
            bodyYaw = 0.0
        ).state
        // Wait for initial fall transition to complete
        var tick = 0L
        repeat(cfg.fallDurationTicks) {
            tick++
            state = DownedStateMachine.tick(state, tick, cfg).state
        }
        assertFalse(state.isFalling)
        assertTrue(DownedStateMachine.canRoll(state, cfg))

        val expectedPostures = listOf(DownedPosture.PRONE, DownedPosture.SUPINE, DownedPosture.PRONE, DownedPosture.SUPINE)
        for (expected in expectedPostures) {
            assertTrue(DownedStateMachine.canRoll(state, cfg), "Should be able to start Turn Over at tick $tick")
            val started = DownedStateMachine.requestRoll(state, cfg, tick)
            assertEquals(TransitionOutcome.ROLL_STARTED, started.outcome)
            state = started.state
            assertFalse(DownedStateMachine.canRoll(state, cfg), "Cannot roll while actively turning")

            // Tick through roll duration
            repeat(cfg.rollDurationTicks) {
                tick++
                state = DownedStateMachine.tick(state, tick, cfg).state
            }
            assertEquals(expected, state.posture)
            assertFalse(state.isRolling)
            assertEquals(cfg.rollCooldownTicks, state.roll.cooldownTicks)

            // Tick through cooldown until 0
            repeat(cfg.rollCooldownTicks) {
                tick++
                state = DownedStateMachine.tick(state, tick, cfg).state
            }
            assertEquals(0, state.roll.cooldownTicks)
            assertTrue(DownedStateMachine.canRoll(state, cfg), "Turn Over must unlock immediately once cooldown reaches 0")
        }
    }

    @Test
    fun `continuous normalized-UV corpse decay progresses smoothly from 0pct to 100pct independent of skin resolution`() {
        val seed = 1234567L
        val samples = 64
        fun fractionEroded(progress: Double): Double {
            var eroded = 0
            for (iy in 0 until samples) {
                val v = (iy + 0.5) / samples
                for (ix in 0 until samples) {
                    val u = (ix + 0.5) / samples
                    if (CorpseDecompositionCalculator.shouldErodeNormalizedUv(u, v, progress, seed)) {
                        eroded++
                    }
                }
            }
            return eroded.toDouble() / (samples * samples).toDouble()
        }

        val f0 = fractionEroded(0.0)
        val f10 = fractionEroded(0.10)
        val f25 = fractionEroded(0.25)
        val f50 = fractionEroded(0.50)
        val f75 = fractionEroded(0.75)
        val f100 = fractionEroded(1.0)

        assertEquals(0.0, f0, 1e-9, "0% decay must keep 100% of skin intact")
        assertEquals(1.0, f100, 1e-9, "100% decay must erode 100% of skin")
        assertTrue(f10 > 0.01 && f10 < f25 && f25 < f50 && f50 < f75 && f75 < f100,
            "Continuous decay must progress monotonically without discrete jumps: f10=$f10 f25=$f25 f50=$f50 f75=$f75")
    }

    @Test
    fun `guiScale 4 compact layouts fit cleanly inside 480x270 viewport and flareVisualQuality descriptor exists`() {
        val cfgLayout = ConfigScreenLayoutCalculator.compute(480, 270)
        assertTrue(cfgLayout.compactMode, "480x270 should activate compact mode")
        assertTrue(cfgLayout.panelX >= 2 && cfgLayout.panelX + cfgLayout.panelW <= 478)
        assertTrue(cfgLayout.panelY >= 2 && cfgLayout.panelY + cfgLayout.panelH <= 268)
        assertTrue(cfgLayout.sidebarH >= 140)

        val manualLayout = MedicalManualLayoutCalculator.compute(480, 270)
        assertTrue(manualLayout.panelX >= 2 && manualLayout.panelX + manualLayout.panelW <= 478)
        assertTrue(manualLayout.panelY >= 2 && manualLayout.panelY + manualLayout.panelH <= 268)
        assertTrue(manualLayout.contentH >= 130)

        assertNotNull(ConfigCatalog.byKey["flareVisualQuality"], "flareVisualQuality must be registered in ConfigCatalog")
    }
}
