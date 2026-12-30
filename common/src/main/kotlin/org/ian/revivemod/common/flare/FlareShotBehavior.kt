package org.ian.revivemod.common.flare

/**
 * Operating mode resolved when a player fires or drops the Emergency Distress Flare gun.
 */
enum class FlareMode(val serializedName: String) {
    /** Fired skyward (`pitch < -35°`) in open sky: high-altitude beacon up to +500 blocks visible to 1000m + ground drop. */
    SKY_BEACON("sky_beacon"),

    /** Fired directionally (caves, tunnels, or underwater): sticky ballistic projectile that adheres to walls/ceilings/floors. */
    DIRECTIONAL_STICKY("directional_sticky"),

    /** Shift + Right-Click: drops a lit ground/water flare directly beside the player without firing a projectile. */
    GROUND_DROP("ground_drop");

    companion object {
        fun fromName(name: String): FlareMode? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Client-side visual quality preset for Distress Flares (particles & smoke trail density).
 */
enum class FlareVisualQuality(val serializedName: String) {
    AUTO("auto"),
    HIGH("high"),
    MEDIUM("medium"),
    LOW("low");

    companion object {
        fun fromName(name: String): FlareVisualQuality? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * 3-tier distance Level-of-Detail for Distress Flare rendering & particle spawning:
 * - [LOD0_NEAR]: `0..64` blocks — rich volumetric smoke, sparks/bubbles, emissive core & halo
 * - [LOD1_MID]: `64..200` blocks — ~60% reduced particles, simplified trail ribbon, scaled core/halo
 * - [LOD2_FAR]: `200..1000+` blocks — ZERO individual particles; lightweight vertical smoke column + scaled billboard
 */
enum class FlareLodLevel {
    LOD0_NEAR,
    LOD1_MID,
    LOD2_FAR
}

/**
 * Pure Kotlin decision & LOD controller for the 3-mode Emergency Distress Flare Gun (Phase 7.9).
 */
object FlareShotBehavior {
    /** Pitch threshold (degrees; negative = looking upward) to launch a high-altitude sky beacon. */
    const val SKY_SHOT_PITCH_THRESHOLD_DEG: Double = -35.0
    const val LOD0_MAX_DISTANCE: Double = 64.0
    const val LOD1_MAX_DISTANCE: Double = 200.0
    const val FLARE_LIGHT_LEVEL: Int = 13

    /**
     * Classifies a Distress Flare gun activation into one of the 3 functions:
     * - Sneaking (`Shift + RMB`) -> [FlareMode.GROUND_DROP] (lit ground flare only, no shot).
     * - Aiming upward (`pitchDeg < -35°`) with open sky -> [FlareMode.SKY_BEACON] (+ companion ground flare).
     * - Otherwise (caves, walls, horizontal/downward, or underwater) -> [FlareMode.DIRECTIONAL_STICKY] (+ companion ground flare).
     */
    fun classifyShot(
        pitchDeg: Double,
        isSneaking: Boolean,
        hasOpenSky: Boolean,
        isSubmerged: Boolean = false
    ): FlareMode = when {
        isSneaking -> FlareMode.GROUND_DROP
        !isSubmerged && hasOpenSky && pitchDeg < SKY_SHOT_PITCH_THRESHOLD_DEG -> FlareMode.SKY_BEACON
        else -> FlareMode.DIRECTIONAL_STICKY
    }

    /**
     * Returns `true` when firing should ALSO drop a companion lit ground flare beside the player.
     */
    fun shouldDropCompanionGroundFlare(mode: FlareMode): Boolean =
        mode == FlareMode.SKY_BEACON || mode == FlareMode.DIRECTIONAL_STICKY

    /**
     * Resolves distance-based LOD tier (`LOD0_NEAR`: 0..64m, `LOD1_MID`: 64..200m, `LOD2_FAR`: 200m+).
     */
    fun resolveLodLevel(distanceBlocks: Double): FlareLodLevel = when {
        distanceBlocks <= LOD0_MAX_DISTANCE -> FlareLodLevel.LOD0_NEAR
        distanceBlocks <= LOD1_MAX_DISTANCE -> FlareLodLevel.LOD1_MID
        else -> FlareLodLevel.LOD2_FAR
    }

    /**
     * Resolves effective particle spawn density multiplier in `[0.0, 1.0]` respecting LOD, user quality
     * preset, and vanilla `particles` (`0 = ALL, 1 = DECREASED, 2 = MINIMAL`) / `graphics` (`0 = FAST, 1 = FANCY, 2 = FABULOUS`).
     * Strictly returns `0.0` at [FlareLodLevel.LOD2_FAR] so long-range beacons spawn zero individual particles.
     */
    fun particleDensityMultiplier(
        lod: FlareLodLevel,
        quality: FlareVisualQuality,
        vanillaParticleLevel: Int = 0,
        vanillaGraphicsLevel: Int = 1
    ): Double {
        if (lod == FlareLodLevel.LOD2_FAR) return 0.0

        val lodBase = when (lod) {
            FlareLodLevel.LOD0_NEAR -> 1.0
            FlareLodLevel.LOD1_MID -> 0.40
            FlareLodLevel.LOD2_FAR -> 0.0
        }

        val qualityFactor = when (quality) {
            FlareVisualQuality.HIGH -> 1.0
            FlareVisualQuality.MEDIUM -> 0.55
            FlareVisualQuality.LOW -> 0.22
            FlareVisualQuality.AUTO -> {
                val pFactor = when (vanillaParticleLevel.coerceIn(0, 2)) {
                    0 -> 1.0   // ALL
                    1 -> 0.45  // DECREASED
                    else -> 0.15 // MINIMAL
                }
                val gFactor = when (vanillaGraphicsLevel.coerceIn(0, 2)) {
                    0 -> 0.65  // FAST
                    1 -> 1.0   // FANCY
                    else -> 1.0 // FABULOUS
                }
                pFactor * gFactor
            }
        }
        return (lodBase * qualityFactor).coerceIn(0.0, 1.0)
    }
}
