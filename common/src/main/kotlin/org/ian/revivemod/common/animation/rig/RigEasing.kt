package org.ian.revivemod.common.animation.rig

import kotlin.math.exp

/**
 * Reusable easing and critically-damped interpolation functions for articulated character rigs.
 * Designed as a standalone pure-Kotlin utility reusable across multi-player animation mods.
 */
object RigEasing {

    fun clamp01(t: Float): Float = t.coerceIn(0f, 1f)

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun easeInOutCubic(t: Float): Float {
        val c = clamp01(t)
        return if (c < 0.5f) {
            4f * c * c * c
        } else {
            val f = -2f * c + 2f
            1f - (f * f * f) / 2f
        }
    }

    fun easeOutQuad(t: Float): Float {
        val c = clamp01(t)
        val inv = 1f - c
        return 1f - inv * inv
    }

    fun easeInQuad(t: Float): Float {
        val c = clamp01(t)
        return c * c
    }

    /**
     * Frame-rate independent exponential spring damping factor in [0, 1].
     * Higher [stiffness] converges faster (typical values: 10..20).
     */
    fun dampFactor(dtSeconds: Float, stiffness: Float = 14f): Float {
        if (dtSeconds <= 0f) return 0f
        return (1f - exp(-stiffness * dtSeconds)).coerceIn(0f, 1f)
    }

    fun springDamp(current: Float, target: Float, dtSeconds: Float, stiffness: Float = 14f): Float =
        lerp(current, target, dampFactor(dtSeconds, stiffness))

    fun lerpAngleDegrees(a: Float, b: Float, t: Float): Float {
        var diff = (b - a) % 360f
        if (diff >= 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return a + diff * t
    }
}
