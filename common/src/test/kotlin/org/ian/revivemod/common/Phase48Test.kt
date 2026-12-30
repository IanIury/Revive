package org.ian.revivemod.common

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.math.AdaptiveCrawlHitbox
import org.ian.revivemod.common.math.CrawlHitboxMode
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.ClimbDirection
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.state.BackCrawlController
import org.ian.revivemod.common.state.BackCrawlState
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.state.ProneCrawlController
import org.ian.revivemod.common.state.ProneCrawlState
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.CommonTraumaApi
import org.ian.revivemod.common.trauma.TraumaDefinition
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.common.trauma.TraumaTreatmentType
import org.ian.revivemod.common.trauma.TraumaTreatmentValidator
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class Phase48Test {

    @AfterEach
    fun cleanupRegistriesAndHooks() {
        CommonTraumaApi.clearValidators()
        TraumaRegistry.resetToDefaults()
    }

    @Test
    fun `AdaptiveCrawlHitbox enters TIGHT_TURN only when actively crawling in PRONE around tight corner and expands back when clear`() {
        // Stationary -> FULL_LYING
        assertEquals(
            CrawlHitboxMode.FULL_LYING,
            AdaptiveCrawlHitbox.resolveMode(
                stage = DownedStage.LIGHT,
                posture = DownedPosture.PRONE,
                isActivelyCrawling = false,
                currentMode = CrawlHitboxMode.FULL_LYING,
                fullBoxBlocked = true,
                tightBoxClear = true,
                tightAheadClear = true
            )
        )

        // SEVERE -> always FULL_LYING
        assertEquals(
            CrawlHitboxMode.FULL_LYING,
            AdaptiveCrawlHitbox.resolveMode(
                stage = DownedStage.SEVERE,
                posture = DownedPosture.PRONE,
                isActivelyCrawling = true,
                currentMode = CrawlHitboxMode.FULL_LYING,
                fullBoxBlocked = true,
                tightBoxClear = true,
                tightAheadClear = true
            )
        )

        // Actively crawling in PRONE into tight corner -> TIGHT_TURN (0.75 x 0.50 x 0.75)
        val entered = AdaptiveCrawlHitbox.resolveMode(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            isActivelyCrawling = true,
            currentMode = CrawlHitboxMode.FULL_LYING,
            fullBoxBlocked = true,
            tightBoxClear = true,
            tightAheadClear = true
        )
        assertEquals(CrawlHitboxMode.TIGHT_TURN, entered)
        val tightBox = AdaptiveCrawlHitbox.calculateTightTurn(0.5, 64.0, 0.5, 0.0)
        assertEquals(0.75, tightBox.sizeX, 1e-6)
        assertEquals(0.50, tightBox.sizeY, 1e-6)
        assertEquals(0.75, tightBox.sizeZ, 1e-6)

        // Exiting corner (full box clear) -> expands immediately back to FULL_LYING
        assertEquals(
            CrawlHitboxMode.FULL_LYING,
            AdaptiveCrawlHitbox.resolveMode(
                stage = DownedStage.LIGHT,
                posture = DownedPosture.PRONE,
                isActivelyCrawling = true,
                currentMode = CrawlHitboxMode.TIGHT_TURN,
                fullBoxBlocked = false,
                tightBoxClear = true,
                tightAheadClear = true
            )
        )
    }

    @Test
    fun `BackCrawl W and S both drive toward head ignoring camera and ProneCrawlController applies military rhythm`() {
        val config = ReviveConfigData.DEFAULT
        val headAxis = Vec3d.fromYawDegrees(90.0) // West (-1, 0, 0)

        // Pressing W (+1) drives toward head
        val resW = BackCrawlController.tickFromForwardBackwardInput(
            current = BackCrawlState.IDLE,
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYaw = 90.0,
            forwardBackwardImpulse = 1.0,
            config = config
        )
        assertTrue(resW.pulseStarted)
        assertTrue(resW.velocity.x * headAxis.x + resW.velocity.z * headAxis.z > 0.05)

        // Pressing S (-1) ALSO drives toward head (same direction!)
        val resS = BackCrawlController.tickFromForwardBackwardInput(
            current = BackCrawlState.IDLE,
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYaw = 90.0,
            forwardBackwardImpulse = -1.0,
            config = config
        )
        assertTrue(resS.pulseStarted)
        assertEquals(resW.velocity.x, resS.velocity.x, 1e-6)
        assertEquals(resW.velocity.z, resS.velocity.z, 1e-6)

        // Military PRONE crawl: brisk pull stroke faster than brief micro-pause and alternates leading arm
        var pState = ProneCrawlState.IDLE
        var pullSpeedSum = 0.0
        var pauseSpeedSum = 0.0
        var pullCount = 0
        var pauseCount = 0
        var sawArmFlip = false
        val initialLead = pState.rightArmLeading
        repeat(ProneCrawlController.CYCLE_TICKS + 2) {
            val r = ProneCrawlController.tick(
                current = pState,
                stage = DownedStage.LIGHT,
                posture = DownedPosture.PRONE,
                bodyYaw = 0.0,
                desiredMoveX = 0.0,
                desiredMoveZ = 1.0,
                config = config
            )
            pState = r.state
            if (pState.isPulling) {
                pullSpeedSum += r.velocity.length()
                pullCount++
            } else {
                pauseSpeedSum += r.velocity.length()
                pauseCount++
            }
            if (pState.rightArmLeading != initialLead) sawArmFlip = true
        }
        assertTrue(pullCount > 0 && pauseCount > 0)
        assertTrue((pullSpeedSum / pullCount) > (pauseSpeedSum / pauseCount) * 2.0, "Pull phase must be decisively faster than micro-pause")
        assertTrue(sawArmFlip, "Military prone crawl must alternate leading arm across cycles")
    }

    @Test
    fun `CRAMPED allows free head look outside SEVERE and 3-stage climb keeps body anchored on block corner`() {
        val crampedLookUp = ArticulatedPoseSynthesizer.buildCrampedPose(
            stage = DownedStage.LIGHT,
            bodyYawDegrees = 0f,
            headYawOffsetDeg = 60f,
            headPitchDeg = -50f
        )
        assertEquals(0f, crampedLookUp.zOffset, 1e-5f)
        assertTrue(crampedLookUp.head.yRot > 0.8f, "CRAMPED in LIGHT should allow looking sideways freely")
        assertTrue(crampedLookUp.head.xRot < 0.2f, "CRAMPED in LIGHT should allow looking upward")

        val baseProne = ArticulatedPoseSynthesizer.buildPronePose(DownedStage.LIGHT, 0f)
        val stage1 = ArticulatedPoseSynthesizer.applyDirectionalLedgeClimbPose(baseProne, ClimbDirection.FORWARD, 0.25f)
        val stage2 = ArticulatedPoseSynthesizer.applyDirectionalLedgeClimbPose(baseProne, ClimbDirection.FORWARD, 0.60f)
        val stage3 = ArticulatedPoseSynthesizer.applyDirectionalLedgeClimbPose(baseProne, ClimbDirection.FORWARD, 0.98f)
        assertTrue(stage1.bodyPitch < -1.35f, "0..30% reach phase must keep body nearly flush on the ground")
        assertTrue(stage2.bodyPitch > -0.95f && stage2.zOffset < baseProne.zOffset * 0.70f, "30..65% corner pull keeps torso anchored")
        assertTrue(stage3.bodyPitch < -1.45f, "65..100% settles back into flat PRONE on top")
    }

    @Test
    fun `TraumaRegistry supports external addon definitions and ActiveTraumas stacks and escalates injuries`() {
        val radiation = TraumaDefinition(
            id = "addon:radiation",
            displayNameKey = "addon.trauma.radiation.name",
            descriptionKey = "addon.trauma.radiation.desc",
            treatmentHintKey = "addon.trauma.radiation.hint",
            defaultRegion = BodyRegion.TORSO,
            associatedEffectIds = setOf("addon:irradiated"),
            baseDurationTicks = 3000,
            maxStacks = 3,
            treatmentTags = setOf(TraumaTreatmentType.MILK, TraumaTreatmentType.BED_FULL_NIGHT),
            requiresSpecialistTreatment = true
        )
        CommonTraumaApi.registerTrauma(radiation)
        assertNotNull(TraumaRegistry.get("addon:radiation"))
        assertTrue(TraumaRegistry.all().any { it.id == "addon:radiation" })

        val config = ReviveConfigData.DEFAULT.copy(maxTraumaDurationTicks = 10000)
        // First hit: LIGHT fracture on LEGS
        var traumas = ActiveTraumas.EMPTY.addOrStack(
            definitionId = TraumaRegistry.ID_FRACTURE,
            severity = TraumaSeverity.LIGHT,
            region = BodyRegion.RIGHT_LEG,
            cause = DamageCategory.FALL,
            durationTicks = 2000,
            config = config
        )
        assertEquals(1, traumas.size)
        assertEquals(TraumaSeverity.LIGHT, traumas.highestSeverityForRegion(BodyRegion.RIGHT_LEG))
        assertEquals(1, traumas.entries.first().stacks)

        // Second hit before healing: stacks to x2, escalates LIGHT -> MEDIUM, extends duration!
        traumas = traumas.addOrStack(
            definitionId = TraumaRegistry.ID_FRACTURE,
            severity = TraumaSeverity.LIGHT,
            region = BodyRegion.RIGHT_LEG,
            cause = DamageCategory.FALL,
            durationTicks = 2000,
            config = config
        )
        assertEquals(1, traumas.size)
        assertEquals(2, traumas.entries.first().stacks)
        assertEquals(TraumaSeverity.MEDIUM, traumas.entries.first().severity)
        assertTrue(traumas.entries.first().remainingRecoveryTicks > 2000)

        // Simultaneous second injury on HEAD (multi-trauma!)
        traumas = traumas.addOrStack(
            definitionId = TraumaRegistry.ID_CONCUSSION,
            severity = TraumaSeverity.SEVERE,
            region = BodyRegion.HEAD,
            cause = DamageCategory.EXPLOSION,
            durationTicks = 4000,
            config = config
        )
        assertEquals(2, traumas.size)
        assertEquals(TraumaSeverity.MEDIUM, traumas.highestSeverityForRegion(BodyRegion.RIGHT_LEG))
        assertEquals(TraumaSeverity.SEVERE, traumas.highestSeverityForRegion(BodyRegion.HEAD))
    }

    @Test
    fun `Active non-lethal POISON effect triggers poisoning trauma and escalation accumulates multiple trauma causes`() {
        val config = ReviveConfigData.DEFAULT
        // Knocked down by physical attack while suffering from active POISON effect!
        val knocked = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 1.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 6.0,
            currentTick = 100L,
            config = config,
            activeNegativeEffects = setOf("poison")
        ).state

        // Escalated to MEDIUM by FIRE damage while downed!
        val escalated = DownedStateMachine.onLethalDamage(
            state = knocked,
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 1.0),
            damageCategory = DamageCategory.FIRE,
            damageAmount = 6.0,
            currentTick = 140L,
            config = config
        ).state

        // Revived from MEDIUM -> accumulates BOTH poisoning (initial knockdown effect) AND burn (escalation cause)!
        val revived = DownedStateMachine.revive(escalated, currentTick = 200L, config = config).state
        val active = revived.resolvedActiveTraumas()
        assertTrue(active.entries.any { it.definitionId == TraumaRegistry.ID_POISONING }, "Active POISON effect must register revivemod:poisoning")
        assertTrue(active.entries.any { it.definitionId == TraumaRegistry.ID_BURN }, "Escalating FIRE hit must also accumulate revivemod:burn")
    }

    @Test
    fun `CommonTraumaApi canTreatTrauma hook enforces specialist medical permissions`() {
        val specialistDef = TraumaDefinition(
            id = "medicmod:collapsed_lung",
            displayNameKey = "medicmod.collapsed_lung",
            descriptionKey = "medicmod.collapsed_lung.desc",
            treatmentHintKey = "medicmod.collapsed_lung.hint",
            defaultRegion = BodyRegion.TORSO,
            baseDurationTicks = 5000,
            treatmentTags = setOf(TraumaTreatmentType.HEALING_POTION),
            requiresSpecialistTreatment = true
        )
        CommonTraumaApi.registerTrauma(specialistDef)

        val traumas = ActiveTraumas.EMPTY.addOrStack(
            definitionId = "medicmod:collapsed_lung",
            severity = TraumaSeverity.SEVERE,
            region = BodyRegion.TORSO,
            cause = DamageCategory.PHYSICAL,
            durationTicks = 5000
        )

        val patientId = UUID.randomUUID()
        val medicId = UUID.randomUUID()
        val civilianId = UUID.randomUUID()

        // Default fail-closed: requiresSpecialistTreatment blocks self-treatment when no medic validator approves
        val blockedRes = traumas.applyTreatment(TraumaTreatmentType.HEALING_POTION, ReviveConfigData.DEFAULT, patientId, patientId)
        assertFalse(blockedRes.effective)
        assertTrue(blockedRes.blockedBySpecialist)

        // Register medical addon hook: ONLY certified medicId can treat specialist traumas
        CommonTraumaApi.registerTreatmentValidator(TraumaTreatmentValidator { _, healer, trauma, _ ->
            !trauma.definition.requiresSpecialistTreatment || healer == medicId
        })

        val civilianAttempt = traumas.applyTreatment(TraumaTreatmentType.HEALING_POTION, ReviveConfigData.DEFAULT, patientId, civilianId)
        assertFalse(civilianAttempt.effective)
        assertTrue(civilianAttempt.blockedBySpecialist)

        val medicAttempt = traumas.applyTreatment(TraumaTreatmentType.HEALING_POTION, ReviveConfigData.DEFAULT, patientId, medicId)
        assertTrue(medicAttempt.effective)
        assertFalse(medicAttempt.blockedBySpecialist)
    }
}
