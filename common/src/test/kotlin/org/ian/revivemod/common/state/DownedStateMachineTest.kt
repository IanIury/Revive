package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DownedStateMachineTest {

    private val shortConfig = ReviveConfigData(
        enabled = true,
        lightEnabled = true,
        mediumEnabled = true,
        severeEnabled = true,
        initialStage = DownedStage.LIGHT,
        lightDurationTicks = 5,
        mediumDurationTicks = 4,
        severeDurationTicks = 3,
        canDefendInLight = true,
        severePunishmentsEnabled = true,
        severeTraumaDurationTicks = 10,
        damageLedgerWindowTicks = 600L,
        lethalGraceTicks = 2
    )

    @Test
    fun `lethal hit transitions ALIVE to LIGHT with calculated posture and fall direction`() {
        val result = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 2.0), // frontal
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 10.0,
            currentTick = 100L,
            config = shortConfig
        )

        assertEquals(TransitionOutcome.ENTERED_DOWNED, result.outcome)
        assertTrue(result.shouldCancelDeath)
        assertEquals(DownedStage.LIGHT, result.state.stage)
        assertEquals(DownedPosture.SUPINE, result.state.posture)
        assertEquals(5, result.state.remainingStageTicks)
        assertEquals(5, result.state.maxStageTicks)
        assertEquals(Vec3d(0.0, 0.0, -1.0), result.state.fallDirection)
    }

    @Test
    fun `timer expiration progresses LIGHT to MEDIUM to SEVERE to DIED`() {
        var state = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, -1.0),
            damageCategory = DamageCategory.FIRE,
            damageAmount = 8.0,
            currentTick = 0L,
            config = shortConfig
        ).state

        assertEquals(DownedStage.LIGHT, state.stage)

        // 4 ticks remain in LIGHT; 5th tick escalates to MEDIUM
        for (t in 1L..4L) {
            val res = DownedStateMachine.tick(state, t, shortConfig)
            assertEquals(TransitionOutcome.NONE, res.outcome)
            assertEquals(DownedStage.LIGHT, res.state.stage)
            state = res.state
        }
        val toMedium = DownedStateMachine.tick(state, 5L, shortConfig)
        assertEquals(TransitionOutcome.ESCALATED_STAGE, toMedium.outcome)
        assertEquals(DownedStage.MEDIUM, toMedium.state.stage)
        assertEquals(4, toMedium.state.remainingStageTicks)
        state = toMedium.state

        // 3 ticks remain in MEDIUM; 4th tick escalates to SEVERE
        for (t in 6L..8L) {
            state = DownedStateMachine.tick(state, t, shortConfig).state
            assertEquals(DownedStage.MEDIUM, state.stage)
        }
        val toSevere = DownedStateMachine.tick(state, 9L, shortConfig)
        assertEquals(TransitionOutcome.ESCALATED_STAGE, toSevere.outcome)
        assertEquals(DownedStage.SEVERE, toSevere.state.stage)
        assertEquals(3, toSevere.state.remainingStageTicks)
        state = toSevere.state

        // 2 ticks remain in SEVERE; 3rd tick dies
        for (t in 10L..11L) {
            state = DownedStateMachine.tick(state, t, shortConfig).state
            assertEquals(DownedStage.SEVERE, state.stage)
        }
        val toDead = DownedStateMachine.tick(state, 12L, shortConfig)
        assertEquals(TransitionOutcome.DIED, toDead.outcome)
        assertFalse(toDead.shouldCancelDeath)
        assertEquals(DownedStage.ALIVE, toDead.state.stage)
    }

    @Test
    fun `repeated lethal hits escalate stages respecting lethal grace window`() {
        val entered = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 1.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 6.0,
            currentTick = 10L,
            config = shortConfig
        )
        assertEquals(DownedStage.LIGHT, entered.state.stage)

        // Hit within grace window (tick 11, grace = 2) should NOT escalate
        val ignored = DownedStateMachine.onLethalDamage(
            state = entered.state,
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 1.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 6.0,
            currentTick = 11L,
            config = shortConfig
        )
        assertEquals(TransitionOutcome.NONE, ignored.outcome)
        assertTrue(ignored.shouldCancelDeath)
        assertEquals(DownedStage.LIGHT, ignored.state.stage)

        // Hit after grace window escalates LIGHT -> MEDIUM
        val toMedium = DownedStateMachine.onLethalDamage(
            state = ignored.state,
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 1.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 6.0,
            currentTick = 15L,
            config = shortConfig
        )
        assertEquals(TransitionOutcome.ESCALATED_STAGE, toMedium.outcome)
        assertEquals(DownedStage.MEDIUM, toMedium.state.stage)

        // Hit after grace window escalates MEDIUM -> SEVERE
        val toSevere = DownedStateMachine.onLethalDamage(
            state = toMedium.state,
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 1.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 6.0,
            currentTick = 20L,
            config = shortConfig
        )
        assertEquals(TransitionOutcome.ESCALATED_STAGE, toSevere.outcome)
        assertEquals(DownedStage.SEVERE, toSevere.state.stage)

        // Final lethal hit in SEVERE causes death
        val toDead = DownedStateMachine.onLethalDamage(
            state = toSevere.state,
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 1.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 6.0,
            currentTick = 25L,
            config = shortConfig
        )
        assertEquals(TransitionOutcome.DIED, toDead.outcome)
        assertFalse(toDead.shouldCancelDeath)
    }

    @Test
    fun `disabled stages are skipped cleanly`() {
        val skipMediumConfig = shortConfig.copy(mediumEnabled = false)

        val entered = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 1.0),
            damageCategory = DamageCategory.EXPLOSION,
            damageAmount = 12.0,
            currentTick = 0L,
            config = skipMediumConfig
        )
        assertEquals(DownedStage.LIGHT, entered.state.stage)

        // Escalate via lethal damage -> skips MEDIUM straight to SEVERE
        val escalated = DownedStateMachine.onLethalDamage(
            state = entered.state,
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 1.0),
            damageCategory = DamageCategory.EXPLOSION,
            damageAmount = 12.0,
            currentTick = 10L,
            config = skipMediumConfig
        )
        assertEquals(TransitionOutcome.ESCALATED_STAGE, escalated.outcome)
        assertEquals(DownedStage.SEVERE, escalated.state.stage)
    }

    @Test
    fun `disabled system or unblockable bypass causes immediate death`() {
        val disabledConfig = shortConfig.copy(enabled = false)

        val disabledResult = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 1.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 10.0,
            currentTick = 0L,
            config = disabledConfig
        )
        assertEquals(TransitionOutcome.DIED, disabledResult.outcome)

        val bypassResult = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d.ZERO,
            damageCategory = DamageCategory.OTHER,
            damageAmount = 1000.0,
            currentTick = 0L,
            config = shortConfig,
            bypassesDowned = true
        )
        assertEquals(TransitionOutcome.DIED, bypassResult.outcome)
    }

    @Test
    fun `reviving from SEVERE applies TraumaState with dominant damage cause and recovers via rest`() {
        var state = PlayerReviveState.initial()
        state = DownedStateMachine.recordDamage(state, DamageCategory.PHYSICAL, 4.0, 10L, shortConfig)
        state = DownedStateMachine.recordDamage(state, DamageCategory.POISON, 12.0, 20L, shortConfig)
        state = DownedStateMachine.forceStage(state, DownedStage.SEVERE, 25L, shortConfig).state

        val revived = DownedStateMachine.revive(state, currentTick = 30L, config = shortConfig)
        assertEquals(TransitionOutcome.REVIVED, revived.outcome)
        assertEquals(DownedStage.ALIVE, revived.state.stage)
        assertTrue(revived.state.trauma.active)
        assertEquals(DamageCategory.POISON, revived.state.trauma.dominantCause)
        assertEquals(3, revived.state.trauma.severityLevel)
        assertEquals(10, revived.state.trauma.restTargetTicks)

        // Resting for 9 ticks keeps trauma active; 10th tick clears it
        var current = revived.state
        for (i in 1..9) {
            val tickRes = DownedStateMachine.tick(current, 30L + i, shortConfig, isResting = true)
            assertEquals(TransitionOutcome.NONE, tickRes.outcome)
            assertTrue(tickRes.state.trauma.active)
            current = tickRes.state
        }
        val recovered = DownedStateMachine.tick(current, 40L, shortConfig, isResting = true)
        assertEquals(TransitionOutcome.TRAUMA_RECOVERED, recovered.outcome)
        assertFalse(recovered.state.trauma.active)
    }

    @Test
    fun `reviving from SEVERE with punishments disabled does not apply TraumaState`() {
        val noPunishmentConfig = shortConfig.copy(severePunishmentsEnabled = false)
        val severeState = DownedStateMachine.forceStage(
            PlayerReviveState.initial(),
            DownedStage.SEVERE,
            currentTick = 10L,
            config = noPunishmentConfig
        ).state

        val revived = DownedStateMachine.revive(severeState, currentTick = 15L, config = noPunishmentConfig)
        assertEquals(TransitionOutcome.REVIVED, revived.outcome)
        assertFalse(revived.state.trauma.active)
    }

    @Test
    fun `canDefend respects stage and config`() {
        val lightState = PlayerReviveState(stage = DownedStage.LIGHT)
        val mediumState = PlayerReviveState(stage = DownedStage.MEDIUM)
        val severeState = PlayerReviveState(stage = DownedStage.SEVERE)

        assertTrue(DownedStateMachine.canDefend(lightState, shortConfig.copy(canDefendInLight = true)))
        assertFalse(DownedStateMachine.canDefend(lightState, shortConfig.copy(canDefendInLight = false)))
        assertFalse(DownedStateMachine.canDefend(mediumState, shortConfig))
        assertFalse(DownedStateMachine.canDefend(severeState, shortConfig))
    }

    @Test
    fun `setPosture and reset behave as expected`() {
        val downed = DownedStateMachine.forceStage(
            PlayerReviveState.initial(),
            DownedStage.MEDIUM,
            currentTick = 5L,
            config = shortConfig
        ).state

        val postureRes = DownedStateMachine.setPosture(downed, DownedPosture.PRONE)
        assertEquals(TransitionOutcome.POSTURE_CHANGED, postureRes.outcome)
        assertEquals(DownedPosture.PRONE, postureRes.state.posture)

        val resetRes = DownedStateMachine.reset()
        assertEquals(TransitionOutcome.RESET, resetRes.outcome)
        assertEquals(PlayerReviveState.initial(), resetRes.state)
    }

    @Test
    fun `lethal hit stores bodyYaw derived from FallDirectionCalculator`() {
        // Looking South (+Z), hit from Right/West (-X) while walking forward -> falls East (+X) => yaw = -90°
        val result = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d(0.0, 0.0, 0.2),
            damageSourceDir = Vec3d(-3.0, 0.0, 0.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 8.0,
            currentTick = 10L,
            config = shortConfig
        )

        assertEquals(DownedPosture.PRONE, result.state.posture)
        assertEquals(-90.0, result.state.bodyYaw, 1e-5)
    }

    @Test
    fun `rolling transitions SUPINE to PRONE over rollDurationTicks and enforces anti-spam cooldown`() {
        val rollConfig = shortConfig.copy(
            lightDurationTicks = 100,
            fallDurationTicks = 0,
            rollDurationTicks = 4,
            rollCooldownTicks = 3
        )
        var state = DownedStateMachine.forceStage(
            PlayerReviveState.initial(),
            DownedStage.LIGHT,
            currentTick = 0L,
            config = rollConfig
        ).state
        assertEquals(DownedPosture.SUPINE, state.posture)

        val started = DownedStateMachine.requestRoll(state, rollConfig, currentTick = 10L)
        assertEquals(TransitionOutcome.ROLL_STARTED, started.outcome)
        assertTrue(started.state.isRolling)
        assertEquals(DownedPosture.SUPINE, started.state.posture) // posture stays at fromPosture until rollProgress >= 1.0
        assertEquals(DownedPosture.SUPINE, started.state.roll.fromPosture)
        assertEquals(DownedPosture.PRONE, started.state.roll.targetPosture)
        assertEquals(10L, started.state.roll.startTick)
        state = started.state

        // Spamming roll while already rolling must be rejected
        val spamDuringRoll = DownedStateMachine.requestRoll(state, rollConfig)
        assertEquals(TransitionOutcome.NONE, spamDuringRoll.outcome)

        // Advance 3 ticks (still rolling)
        for (t in 1L..3L) {
            val res = DownedStateMachine.tick(state, t, rollConfig)
            assertEquals(TransitionOutcome.NONE, res.outcome)
            assertTrue(res.state.isRolling)
            state = res.state
        }

        // 4th tick finishes roll and enters cooldown
        val completed = DownedStateMachine.tick(state, 4L, rollConfig)
        assertEquals(TransitionOutcome.ROLL_COMPLETED, completed.outcome)
        assertFalse(completed.state.isRolling)
        assertEquals(DownedPosture.PRONE, completed.state.posture)
        assertEquals(3, completed.state.rollCooldownTicks)
        state = completed.state

        // Spamming during cooldown must be rejected
        assertFalse(DownedStateMachine.canRoll(state, rollConfig))
        assertEquals(TransitionOutcome.NONE, DownedStateMachine.requestRoll(state, rollConfig).outcome)

        // Tick down 3 ticks of cooldown
        for (t in 5L..7L) {
            state = DownedStateMachine.tick(state, t, rollConfig).state
        }
        assertEquals(0, state.rollCooldownTicks)
        assertTrue(DownedStateMachine.canRoll(state, rollConfig))

        val secondRoll = DownedStateMachine.requestRoll(state, rollConfig)
        assertEquals(TransitionOutcome.ROLL_STARTED, secondRoll.outcome)
        assertEquals(DownedPosture.SUPINE, secondRoll.state.roll.targetPosture)
    }

    @Test
    fun `rolling is blocked in SEVERE and respects allowRollInMedium`() {
        val severe = PlayerReviveState(stage = DownedStage.SEVERE)
        val medium = PlayerReviveState(stage = DownedStage.MEDIUM)

        assertFalse(DownedStateMachine.canRoll(severe, shortConfig))
        assertTrue(DownedStateMachine.canRoll(medium, shortConfig.copy(allowRollInMedium = true)))
        assertFalse(DownedStateMachine.canRoll(medium, shortConfig.copy(allowRollInMedium = false)))
    }

    @Test
    fun `lethal hit starts fall transition that progresses from 0 to 1 over fallDurationTicks`() {
        val fallConfig = shortConfig.copy(lightDurationTicks = 50, fallDurationTicks = 4)
        var state = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, 2.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 10.0,
            currentTick = 100L,
            config = fallConfig
        ).state

        assertTrue(state.isFalling)
        assertEquals(0.0, state.fallProgress, 1e-6)
        assertFalse(DownedStateMachine.canRoll(state, fallConfig), "Cannot roll while still falling")

        for (i in 1..3) {
            state = DownedStateMachine.tick(state, 100L + i, fallConfig).state
            assertTrue(state.isFalling)
            assertEquals(i / 4.0, state.fallProgress, 1e-6)
        }

        state = DownedStateMachine.tick(state, 104L, fallConfig).state
        assertFalse(state.isFalling)
        assertEquals(1.0, state.fallProgress, 1e-6)
        assertTrue(DownedStateMachine.canRoll(state, fallConfig))
    }

    @Test
    fun `granular combat and interaction flags behave properly across stages`() {
        val light = PlayerReviveState(stage = DownedStage.LIGHT)
        val medium = PlayerReviveState(stage = DownedStage.MEDIUM)
        val severe = PlayerReviveState(stage = DownedStage.SEVERE)

        val shieldOnlyConfig = shortConfig.copy(allowAttackInLight = false, allowShieldInLight = true)
        assertFalse(DownedStateMachine.canAttack(light, shieldOnlyConfig))
        assertTrue(DownedStateMachine.canUseShield(light, shieldOnlyConfig))
        assertFalse(DownedStateMachine.canMountOrGlide(light))

        assertFalse(DownedStateMachine.canAttack(medium, shortConfig))
        assertFalse(DownedStateMachine.canUseShield(medium, shortConfig))
        assertFalse(DownedStateMachine.canUseItemsOrInteract(medium))
        assertFalse(DownedStateMachine.canModifyBlocks(medium))

        assertFalse(DownedStateMachine.canAttack(severe, shortConfig))
        assertFalse(DownedStateMachine.canUseItemsOrInteract(severe))
        assertFalse(DownedStateMachine.canModifyBlocks(severe))
    }
}
