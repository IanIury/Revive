package org.ian.revivemod.common.trauma

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.model.TraumaState
import org.ian.revivemod.common.revive.HelperSlotSide
import org.ian.revivemod.common.revive.ReviveAnimationType
import org.ian.revivemod.common.revive.ReviveSlotCalculator
import org.ian.revivemod.common.state.BackCrawlController
import org.ian.revivemod.common.state.BackCrawlState
import org.ian.revivemod.common.state.DownedStateMachine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI

class Phase4Test {

    @Test
    fun `HAND_PULL helper and target right hands align closely along lateral right-hand axis`() {
        val slot = ReviveSlotCalculator.calculateSlot(
            anchorX = 0.0,
            anchorZ = 0.0,
            anchorYaw = 0.0,
            animationType = ReviveAnimationType.HAND_PULL,
            helperIndex = 0,
            preferredSide = HelperSlotSide.FRONT
        )

        // Verify right-hand contact across active pull phase (25% -> 75%)
        for (p in listOf(0.25f, 0.40f, 0.55f, 0.75f)) {
            val targetPose = ArticulatedPoseSynthesizer.calculateReviveTargetPose(
                stage = DownedStage.LIGHT,
                animationType = ReviveAnimationType.HAND_PULL,
                initialPosture = DownedPosture.SUPINE,
                bodyYawDegrees = 0f,
                progress = p
            )
            val helperPose = ArticulatedPoseSynthesizer.calculateReviveHelperPose(
                animationType = ReviveAnimationType.HAND_PULL,
                slotIndex = 0,
                facingYawDegrees = slot.yawDegrees.toFloat(),
                progress = p
            )
            val targetHand = ArticulatedPoseSynthesizer.computeRightHandWorldPos(0.0, 64.0, 0.0, targetPose)
            val helperHand = ArticulatedPoseSynthesizer.computeRightHandWorldPos(slot.x, 64.0, slot.z, helperPose)
            val dist = (targetHand - helperHand).length()
            assertTrue(
                dist < 0.42,
                "Expected HAND_PULL right hands to meet closely at p=$p, but dist=$dist (target=$targetHand, helper=$helperHand)"
            )
        }
    }

    @Test
    fun `PRONE crawl animation alternates contralateral limbs (right arm + left knee vs left arm + right knee)`() {
        val phaseA = ArticulatedPoseSynthesizer.buildPronePose(
            stage = DownedStage.LIGHT,
            bodyYawDegrees = 0f,
            walkDistance = (PI / (2.0 * 4.2)).toFloat(), // sin(phase) = +1
            moveSpeed = 1f
        )
        val phaseB = ArticulatedPoseSynthesizer.buildPronePose(
            stage = DownedStage.LIGHT,
            bodyYawDegrees = 0f,
            walkDistance = (3.0 * PI / (2.0 * 4.2)).toFloat(), // sin(phase) = -1
            moveSpeed = 1f
        )

        // Phase A: right arm reaches further forward (more negative xRot) while left knee bends sharply
        assertTrue(phaseA.rightArm.upper.xRot < phaseA.leftArm.upper.xRot)
        assertTrue(phaseA.leftLeg.lowerBend > phaseA.rightLeg.lowerBend + 0.5f)
        // Phase B: exact contralateral mirror (left arm forward + right knee bent)
        assertTrue(phaseB.leftArm.upper.xRot < phaseB.rightArm.upper.xRot)
        assertTrue(phaseB.rightLeg.lowerBend > phaseB.leftLeg.lowerBend + 0.5f)
    }

    @Test
    fun `BackCrawlController produces easeOut push impulse, recovery pause, and alternates legs`() {
        val config = ReviveConfigData(
            backCrawlPulseDistance = 0.65,
            backCrawlPushTicks = 9,
            backCrawlPauseTicks = 7
        )
        var state = BackCrawlState.IDLE
        var totalHeadDisplacement = 0.0
        var pushVelocities = mutableListOf<Double>()
        var pauseVelocities = mutableListOf<Double>()

        // Hold movement toward head (+Z for bodyYaw = 0°) across one full 16-tick cycle
        for (tick in 0 until 16) {
            val res = BackCrawlController.tick(
                current = state,
                stage = DownedStage.LIGHT,
                posture = DownedPosture.SUPINE,
                bodyYaw = 0.0,
                desiredMoveX = 0.0,
                desiredMoveZ = 1.0,
                config = config
            )
            state = res.state
            if (tick == 0) assertTrue(res.pulseStarted)
            if (tick < 9) {
                assertTrue(state.isPushing)
                pushVelocities += res.velocity.z
            } else {
                assertFalse(state.isPushing)
                pauseVelocities += res.velocity.z
            }
            totalHeadDisplacement += res.velocity.z
        }

        // Total push displacement matches configured pulse distance (~0.65 blocks)
        assertEquals(0.65, totalHeadDisplacement, 1e-4)
        // easeOut curve: initial impulse is faster than final push tick
        assertTrue(pushVelocities.first() > pushVelocities.last())
        // Pause phase has zero forward velocity
        assertTrue(pauseVelocities.all { it == 0.0 })

        // Next tick starts second cycle on the OPPOSITE leg!
        val firstLeg = state.activeLegRight
        val nextCycle = BackCrawlController.tick(
            current = state,
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 1.0,
            config = config
        )
        assertTrue(nextCycle.pulseStarted)
        assertNotEquals(firstLeg, nextCycle.state.activeLegRight)
    }

    @Test
    fun `BodyRegionCalculator infers HEAD, LEGS, ARMS, TORSO from hit height, lateral side, and category fallback`() {
        assertEquals(BodyRegion.HEAD, BodyRegionCalculator.inferRegion(hitRelativeY = 0.85, isLateralHit = false, category = DamageCategory.PHYSICAL))
        assertTrue(BodyRegionCalculator.inferRegion(hitRelativeY = 0.20, isLateralHit = false, category = DamageCategory.PHYSICAL).isLeg)
        assertTrue(BodyRegionCalculator.inferRegion(hitRelativeY = 0.55, isLateralHit = true, category = DamageCategory.PHYSICAL).isArm)
        assertEquals(BodyRegion.TORSO, BodyRegionCalculator.inferRegion(hitRelativeY = 0.55, isLateralHit = false, category = DamageCategory.PHYSICAL))

        // Category fallbacks
        assertTrue(BodyRegionCalculator.inferRegion(hitRelativeY = 0.90, category = DamageCategory.FALL).isLeg)
        assertEquals(BodyRegion.HEAD, BodyRegionCalculator.inferRegion(hitRelativeY = null, category = DamageCategory.EXPLOSION))
        assertEquals(BodyRegion.HEAD, BodyRegionCalculator.inferRegion(hitRelativeY = null, category = DamageCategory.MAGIC))
        assertEquals(BodyRegion.TORSO, BodyRegionCalculator.inferRegion(hitRelativeY = null, category = DamageCategory.POISON))
        assertEquals(BodyRegion.TORSO, BodyRegionCalculator.inferRegion(hitRelativeY = null, category = DamageCategory.FIRE))
    }

    @Test
    fun `TraumaRecoveryCalculator accelerates recovery in bed, full night sleep, and cause-matched treatments`() {
        val config = ReviveConfigData(
            traumaBedRestMultiplier = 5.0,
            severeRequiresRestOrTreatment = true,
            severeNightSleepReduction = 0.55,
            treatmentReductionPercent = 0.45
        )
        val poisonSevere = TraumaState.create(
            dominantCause = DamageCategory.POISON,
            severity = TraumaSeverity.SEVERE,
            region = BodyRegion.TORSO,
            durationTicks = 1000
        )

        // Slow active rate in SEVERE when severeRequiresRestOrTreatment = true
        assertEquals(0.25, TraumaRecoveryCalculator.computeRecoveryRatePerTick(poisonSevere, isSleepingInBed = false, config), 1e-6)
        // 5x accelerated rate when resting in bed
        assertEquals(5.0, TraumaRecoveryCalculator.computeRecoveryRatePerTick(poisonSevere, isSleepingInBed = true, config), 1e-6)

        // Milk is effective for POISON (-45%), Water Bottle is NOT
        val milkRes = TraumaRecoveryCalculator.applyTreatment(poisonSevere, TraumaTreatmentType.MILK, config)
        assertTrue(milkRes.effective)
        assertEquals(550, milkRes.updated.remainingRecoveryTicks)
        assertEquals(1, milkRes.updated.treatmentAppliedCount)

        val waterRes = TraumaRecoveryCalculator.applyTreatment(poisonSevere, TraumaTreatmentType.WATER_BOTTLE, config)
        assertFalse(waterRes.effective)
        assertEquals(1000, waterRes.updated.remainingRecoveryTicks)

        // Full night sleep cures LIGHT/MEDIUM 100%, reduces SEVERE by 55%
        val medFall = TraumaState.create(DamageCategory.FALL, TraumaSeverity.MEDIUM, BodyRegion.RIGHT_LEG, 1000)
        val medSleep = TraumaRecoveryCalculator.applyFullNightSleep(medFall, config)
        assertTrue(medSleep.cured)
        assertFalse(medSleep.updated.active)

        val sevSleep = TraumaRecoveryCalculator.applyFullNightSleep(poisonSevere, config)
        assertTrue(sevSleep.effective)
        assertFalse(sevSleep.cured)
        assertEquals(450, sevSleep.updated.remainingRecoveryTicks)
    }

    @Test
    fun `DownedStateMachine applies configurable LIGHT trauma only after repeated downs and MEDIUM always when enabled`() {
        val config = ReviveConfigData(
            enableTraumaSystem = true,
            lightTraumaEnabled = true,
            lightTraumaMinRepeatedDowns = 2,
            lightTraumaDurationTicks = 600,
            mediumTraumaEnabled = true,
            mediumTraumaDurationTicks = 1200
        )

        // 1st LIGHT down -> no trauma yet (minRepeatedDowns = 2)
        val firstDown = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 2.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 8.0,
            currentTick = 10L,
            config = config,
            hitRelativeY = 0.85
        ).state
        val firstRevive = DownedStateMachine.revive(firstDown, currentTick = 40L, config = config).state
        assertFalse(firstRevive.trauma.active)

        // 2nd LIGHT down within relapse window -> applies LIGHT trauma on HEAD!
        val secondDown = DownedStateMachine.onLethalDamage(
            state = firstRevive,
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 2.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 8.0,
            currentTick = 100L,
            config = config,
            relapseRandomRoll = 0.99, // stay LIGHT
            hitRelativeY = 0.85
        ).state
        assertEquals(DownedStage.LIGHT, secondDown.stage)
        val secondRevive = DownedStateMachine.revive(secondDown, currentTick = 140L, config = config).state
        assertTrue(secondRevive.trauma.active)
        assertEquals(TraumaSeverity.LIGHT, secondRevive.trauma.severity)
        assertEquals(BodyRegion.HEAD, secondRevive.trauma.region)
    }
}
