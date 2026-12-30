package org.ian.revivemod.common.trauma

import org.ian.revivemod.common.model.DownedStage

/**
 * 6 distinct anatomical regions tracked for multi-injury trauma, HUD miniature display,
 * attribute debuffs, and pre-existing trauma downed-duration reduction.
 */
enum class BodyRegion(val serializedName: String) {
    HEAD("head"),
    TORSO("torso"),
    LEFT_ARM("left_arm"),
    RIGHT_ARM("right_arm"),
    LEFT_LEG("left_leg"),
    RIGHT_LEG("right_leg");

    val isArm: Boolean get() = this == LEFT_ARM || this == RIGHT_ARM
    val isLeg: Boolean get() = this == LEFT_LEG || this == RIGHT_LEG

    companion object {
        fun fromName(name: String): BodyRegion? {
            val trimmed = name.trim().lowercase()
            return when (trimmed) {
                "arms" -> RIGHT_ARM
                "legs" -> RIGHT_LEG
                else -> entries.firstOrNull {
                    it.serializedName.equals(trimmed, ignoreCase = true) || it.name.equals(trimmed, ignoreCase = true)
                }
            }
        }
    }
}

/**
 * Severity tier of post-revive trauma, mapped from the downed stage the player was revived from.
 */
enum class TraumaSeverity(val serializedName: String, val level: Int) {
    NONE("none", 0),
    LIGHT("light", 1),
    MEDIUM("medium", 2),
    SEVERE("severe", 3);

    val isActive: Boolean
        get() = this != NONE

    companion object {
        fun fromName(name: String): TraumaSeverity? =
            entries.firstOrNull {
                it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true)
            }

        fun fromLevel(level: Int): TraumaSeverity = when {
            level <= 0 -> NONE
            level == 1 -> LIGHT
            level == 2 -> MEDIUM
            else -> SEVERE
        }

        fun fromStage(stage: DownedStage): TraumaSeverity = when (stage) {
            DownedStage.ALIVE -> NONE
            DownedStage.LIGHT -> LIGHT
            DownedStage.MEDIUM -> MEDIUM
            DownedStage.SEVERE -> SEVERE
        }
    }
}

/**
 * Treatments and recovery events that can accelerate trauma recovery depending on [org.ian.revivemod.common.damage.DamageCategory].
 */
enum class TraumaTreatmentType(val serializedName: String) {
    MILK("milk"),
    HONEY("honey"),
    WATER_CONTACT("water_contact"),
    WATER_BOTTLE("water_bottle"),
    FIRE_RESISTANCE_POTION("fire_resistance_potion"),
    HEALING_POTION("healing_potion"),
    REGENERATION_POTION("regeneration_potion"),
    GOLDEN_APPLE("golden_apple"),
    HIGH_SATURATION_FOOD("high_saturation_food"),
    BED_FULL_NIGHT("bed_full_night")
}
