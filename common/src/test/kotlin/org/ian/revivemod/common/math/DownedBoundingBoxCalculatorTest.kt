package org.ian.revivemod.common.math

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DownedBoundingBoxCalculatorTest {

    @Test
    fun `north and south yaws produce 0_6 wide by 1_65 long centered box`() {
        val south = DownedBoundingBoxCalculator.calculate(10.0, 64.0, 20.0, bodyYaw = 0.0)
        assertEquals(CardinalAxis.NORTH_SOUTH, south.alignedAxis)
        assertEquals(0.60, south.sizeX, 1e-6)
        assertEquals(0.50, south.sizeY, 1e-6)
        assertEquals(1.65, south.sizeZ, 1e-6)
        assertEquals(10.0, south.centerX, 1e-6)
        assertEquals(20.0, south.centerZ, 1e-6)
        assertEquals(64.0, south.minY, 1e-6)
        assertEquals(64.5, south.maxY, 1e-6)

        val north = DownedBoundingBoxCalculator.calculate(-5.0, 70.0, 3.0, bodyYaw = 180.0)
        assertEquals(CardinalAxis.NORTH_SOUTH, north.alignedAxis)
        assertEquals(0.60, north.sizeX, 1e-6)
        assertEquals(1.65, north.sizeZ, 1e-6)
    }

    @Test
    fun `east and west yaws produce 1_65 wide by 0_6 long centered box`() {
        val west = DownedBoundingBoxCalculator.calculate(0.0, 64.0, 0.0, bodyYaw = 90.0)
        assertEquals(CardinalAxis.EAST_WEST, west.alignedAxis)
        assertEquals(1.65, west.sizeX, 1e-6)
        assertEquals(0.60, west.sizeZ, 1e-6)
        assertEquals(0.50, west.sizeY, 1e-6)

        val east = DownedBoundingBoxCalculator.calculate(4.0, 64.0, -2.0, bodyYaw = -90.0)
        assertEquals(CardinalAxis.EAST_WEST, east.alignedAxis)
        assertEquals(1.65, east.sizeX, 1e-6)
        assertEquals(0.60, east.sizeZ, 1e-6)
        assertEquals(4.0, east.centerX, 1e-6)
        assertEquals(-2.0, east.centerZ, 1e-6)
    }

    @Test
    fun `diagonal yaws snap cleanly to nearest cardinal axis`() {
        val slightEast = DownedBoundingBoxCalculator.calculate(0.0, 0.0, 0.0, bodyYaw = -60.0)
        assertEquals(CardinalAxis.EAST_WEST, slightEast.alignedAxis)

        val slightSouth = DownedBoundingBoxCalculator.calculate(0.0, 0.0, 0.0, bodyYaw = 25.0)
        assertEquals(CardinalAxis.NORTH_SOUTH, slightSouth.alignedAxis)
    }

    @Test
    fun `CRAMPED and HALF_KNEELING postures produce compact non-suffocating hitboxes`() {
        val cramped = DownedBoundingBoxCalculator.calculateForPosture(
            5.0, 64.0, 5.0, bodyYaw = 90.0, posture = org.ian.revivemod.common.model.DownedPosture.CRAMPED
        )
        assertEquals(0.60, cramped.sizeX, 1e-6)
        assertEquals(0.85, cramped.sizeY, 1e-6)
        assertEquals(0.60, cramped.sizeZ, 1e-6)

        val kneeling = DownedBoundingBoxCalculator.calculateForPosture(
            5.0, 64.0, 5.0, bodyYaw = 0.0, posture = org.ian.revivemod.common.model.DownedPosture.HALF_KNEELING
        )
        assertEquals(0.60, kneeling.sizeX, 1e-6)
        assertEquals(1.15, kneeling.sizeY, 1e-6)
        assertEquals(0.60, kneeling.sizeZ, 1e-6)
    }
}
