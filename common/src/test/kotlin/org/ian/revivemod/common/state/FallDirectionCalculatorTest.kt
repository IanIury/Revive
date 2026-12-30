package org.ian.revivemod.common.state

import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.HitSide
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.math.sqrt

class FallDirectionCalculatorTest {

    private fun assertVecEquals(expected: Vec3d, actual: Vec3d, delta: Double = 1e-5) {
        assertEquals(expected.x, actual.x, delta, "X mismatch: expected $expected, got $actual")
        assertEquals(expected.y, actual.y, delta, "Y mismatch: expected $expected, got $actual")
        assertEquals(expected.z, actual.z, delta, "Z mismatch: expected $expected, got $actual")
    }

    @Test
    fun `frontal damage drops player in SUPINE opposite to damage origin`() {
        val look = Vec3d(0.0, 0.0, 1.0) // looking South (+Z)
        val velocity = Vec3d(0.0, 0.0, 0.2)
        val damageOriginDir = Vec3d(0.0, 0.0, 5.0) // enemy directly in front (+Z)

        val result = FallDirectionCalculator.calculate(look, velocity, damageOriginDir)

        assertEquals(DownedPosture.SUPINE, result.posture)
        assertEquals(HitSide.FRONT, result.hitSide)
        assertVecEquals(Vec3d(0.0, 0.0, -1.0), result.fallDirection)
    }

    @Test
    fun `rear damage drops player in PRONE opposite to damage origin`() {
        val look = Vec3d(0.0, 0.0, 1.0) // looking South (+Z)
        val velocity = Vec3d(0.0, 0.0, -0.2)
        val damageOriginDir = Vec3d(0.0, 0.0, -3.0) // enemy directly behind (-Z)

        val result = FallDirectionCalculator.calculate(look, velocity, damageOriginDir)

        assertEquals(DownedPosture.PRONE, result.posture)
        assertEquals(HitSide.BACK, result.hitSide)
        assertVecEquals(Vec3d(0.0, 0.0, 1.0), result.fallDirection)
    }

    @Test
    fun `lateral right damage while moving forward drops player in PRONE opposite to damage origin`() {
        val look = Vec3d(0.0, 0.0, 1.0) // looking South (+Z), right is West (-X)
        val velocity = Vec3d(0.0, 0.0, 0.25) // moving forward
        val damageOriginDir = Vec3d(-4.0, 0.0, 0.0) // hit from right (-X)

        val result = FallDirectionCalculator.calculate(look, velocity, damageOriginDir)

        assertEquals(DownedPosture.PRONE, result.posture)
        assertEquals(HitSide.RIGHT, result.hitSide)
        assertVecEquals(Vec3d(1.0, 0.0, 0.0), result.fallDirection)
    }

    @Test
    fun `lateral left damage while moving forward drops player in PRONE opposite to damage origin`() {
        val look = Vec3d(0.0, 0.0, 1.0) // looking South (+Z), left is East (+X)
        val velocity = Vec3d(0.0, 0.0, 0.3) // moving forward
        val damageOriginDir = Vec3d(2.0, 0.0, 0.0) // hit from left (+X)

        val result = FallDirectionCalculator.calculate(look, velocity, damageOriginDir)

        assertEquals(DownedPosture.PRONE, result.posture)
        assertEquals(HitSide.LEFT, result.hitSide)
        assertVecEquals(Vec3d(-1.0, 0.0, 0.0), result.fallDirection)
    }

    @Test
    fun `lateral right damage while moving backward drops player in SUPINE opposite to damage origin`() {
        val look = Vec3d(0.0, 0.0, 1.0)
        val velocity = Vec3d(0.0, 0.0, -0.2) // moving backward
        val damageOriginDir = Vec3d(-2.0, 0.0, 0.0) // hit from right

        val result = FallDirectionCalculator.calculate(look, velocity, damageOriginDir)

        assertEquals(DownedPosture.SUPINE, result.posture)
        assertEquals(HitSide.RIGHT, result.hitSide)
        assertVecEquals(Vec3d(1.0, 0.0, 0.0), result.fallDirection)
    }

    @Test
    fun `lateral left damage while moving backward drops player in SUPINE opposite to damage origin`() {
        val look = Vec3d(1.0, 0.0, 0.0) // looking East (+X), right is South (+Z), left is North (-Z)
        val velocity = Vec3d(-0.15, 0.0, 0.0) // moving backward (-X)
        val damageOriginDir = Vec3d(0.0, 0.0, -4.0) // hit from left (-Z)

        val result = FallDirectionCalculator.calculate(look, velocity, damageOriginDir)

        assertEquals(DownedPosture.SUPINE, result.posture)
        assertEquals(HitSide.LEFT, result.hitSide)
        assertVecEquals(Vec3d(0.0, 0.0, 1.0), result.fallDirection)
    }

    @Test
    fun `diagonal damage normalizes horizontal fall direction and ignores vertical pitch`() {
        val look = Vec3d(0.0, 0.8, 0.6) // looking slightly upward toward +Z
        val velocity = Vec3d.ZERO
        val damageOriginDir = Vec3d(1.0, 5.0, 4.0) // mostly front-left, high Y

        val result = FallDirectionCalculator.calculate(look, velocity, damageOriginDir)

        val expectedLen = sqrt(1.0 + 16.0)
        assertEquals(DownedPosture.SUPINE, result.posture)
        assertEquals(HitSide.FRONT, result.hitSide)
        assertVecEquals(Vec3d(-1.0 / expectedLen, 0.0, -4.0 / expectedLen), result.fallDirection)
    }

    @Test
    fun `environmental zero-direction damage falls backward SUPINE when walking backward`() {
        val look = Vec3d(0.0, 0.0, 1.0)
        val velocity = Vec3d(0.0, 0.0, -0.2)

        val result = FallDirectionCalculator.calculate(look, velocity, Vec3d.ZERO)

        assertEquals(DownedPosture.SUPINE, result.posture)
        assertEquals(HitSide.ENVIRONMENTAL, result.hitSide)
        assertVecEquals(Vec3d(0.0, 0.0, -1.0), result.fallDirection)
    }

    @Test
    fun `environmental zero-direction damage falls forward PRONE when walking forward or standing`() {
        val look = Vec3d(0.0, 0.0, 1.0)

        val stationary = FallDirectionCalculator.calculate(look, Vec3d.ZERO, Vec3d(0.0, 3.0, 0.0))
        assertEquals(DownedPosture.PRONE, stationary.posture)
        assertEquals(HitSide.ENVIRONMENTAL, stationary.hitSide)
        assertVecEquals(Vec3d(0.0, 0.0, 1.0), stationary.fallDirection)
    }
}
