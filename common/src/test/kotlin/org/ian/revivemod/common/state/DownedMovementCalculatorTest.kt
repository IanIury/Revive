package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DownedMovementCalculatorTest {

    private val config = ReviveConfigData(
        lightSupineSpeed = 0.04,
        lightSupineStrafeFactor = 0.15,
        lightSupineFeetFactor = 0.0,
        lightProneSpeed = 0.07,
        mediumCrawlSpeed = 0.025
    )

    @Test
    fun `SEVERE stage is completely immobile`() {
        val supineMove = DownedMovementCalculator.calculate(
            stage = DownedStage.SEVERE,
            posture = DownedPosture.SUPINE,
            bodyYaw = 0.0,
            desiredMoveX = 1.0,
            desiredMoveZ = 1.0,
            config = config
        )
        val proneMove = DownedMovementCalculator.calculate(
            stage = DownedStage.SEVERE,
            posture = DownedPosture.PRONE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 1.0,
            config = config
        )

        assertEquals(MovementVector.ZERO, supineMove)
        assertEquals(MovementVector.ZERO, proneMove)
    }

    @Test
    fun `LIGHT SUPINE allows dragging toward head, severely reduces strafing, and blocks feet direction`() {
        // bodyYaw = 0° -> head points South (0, +1), right is West (-1, 0), feet point North (0, -1)
        val towardHead = DownedMovementCalculator.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 1.0,
            config = config
        )
        assertEquals(0.0, towardHead.x, 1e-6)
        assertEquals(0.04, towardHead.z, 1e-6)

        val towardFeet = DownedMovementCalculator.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = -1.0,
            config = config
        )
        assertEquals(0.0, towardFeet.x, 1e-6)
        assertEquals(0.0, towardFeet.z, 1e-6)

        val lateral = DownedMovementCalculator.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYaw = 0.0,
            desiredMoveX = -1.0,
            desiredMoveZ = 0.0,
            config = config
        )
        assertEquals(-0.04 * 0.15, lateral.x, 1e-6)
        assertEquals(0.0, lateral.z, 1e-6)
        assertTrue(lateral.length() < towardHead.length() * 0.2)
    }

    @Test
    fun `LIGHT SUPINE projection works with rotated bodyYaw`() {
        // bodyYaw = 90° -> head points West (-1, 0), feet point East (+1, 0), right points North (0, -1)
        val towardHead = DownedMovementCalculator.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYaw = 90.0,
            desiredMoveX = -1.0,
            desiredMoveZ = 0.0,
            config = config
        )
        assertEquals(-0.04, towardHead.x, 1e-6)
        assertEquals(0.0, towardHead.z, 1e-6)

        val towardFeet = DownedMovementCalculator.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYaw = 90.0,
            desiredMoveX = 1.0,
            desiredMoveZ = 0.0,
            config = config
        )
        assertEquals(0.0, towardFeet.x, 1e-6)
        assertEquals(0.0, towardFeet.z, 1e-6)
    }

    @Test
    fun `LIGHT PRONE moves 100pct forward along bodyYaw and 50pct sideways or backward`() {
        // bodyYaw = 0° -> forward is South (0, +1), backward is North (0, -1), right is West (-1, 0)
        val forward = DownedMovementCalculator.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 1.0,
            config = config
        )
        assertEquals(0.0, forward.x, 1e-6)
        assertEquals(0.07, forward.z, 1e-6)
        assertTrue(forward.length() > config.lightSupineSpeed)

        val backward = DownedMovementCalculator.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = -1.0,
            config = config
        )
        assertEquals(0.0, backward.x, 1e-6)
        assertEquals(-0.07 * 0.5, backward.z, 1e-6)

        val sideways = DownedMovementCalculator.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            bodyYaw = 0.0,
            desiredMoveX = -1.0,
            desiredMoveZ = 0.0,
            config = config
        )
        assertEquals(-0.07 * 0.5, sideways.x, 1e-6)
        assertEquals(0.0, sideways.z, 1e-6)
    }

    @Test
    fun `MEDIUM stage enforces reduced crawl speed and CRAMPED or HALF_KNEELING are immobile`() {
        val proneForward = DownedMovementCalculator.calculate(
            stage = DownedStage.MEDIUM,
            posture = DownedPosture.PRONE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 1.0,
            config = config
        )
        assertEquals(0.025, proneForward.length(), 1e-6)
        assertTrue(proneForward.length() < config.lightSupineSpeed)

        assertEquals(
            MovementVector.ZERO,
            DownedMovementCalculator.calculate(DownedStage.LIGHT, DownedPosture.CRAMPED, 0.0, 0.0, 1.0, config)
        )
        assertEquals(
            MovementVector.ZERO,
            DownedMovementCalculator.calculate(DownedStage.LIGHT, DownedPosture.HALF_KNEELING, 0.0, 0.0, 1.0, config)
        )
    }

    @Test
    fun `rolling temporarily halts horizontal crawling`() {
        val whileRolling = DownedMovementCalculator.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 1.0,
            config = config,
            isRolling = true
        )
        assertEquals(MovementVector.ZERO, whileRolling)
    }
}
