package org.ian.revivemod.neoforge.attribute

import net.minecraft.core.registries.Registries
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.ai.attributes.Attribute
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.ai.attributes.RangedAttribute
import net.minecraft.world.entity.player.Player
import net.neoforged.neoforge.event.entity.EntityAttributeModificationEvent
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredRegister
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Complete NeoForge RP entity attribute suite for ReviveMod registered on [EntityType.PLAYER],
 * ready for `/attribute`, enchantments, artifacts, Curios, and external mods.
 */
object ReviveAttributes {
    val REGISTRY: DeferredRegister<Attribute> =
        DeferredRegister.create(Registries.ATTRIBUTE, ReviveMod.ID)

    /** Multiplier applied to base downed stage durations (base 1.0, min 0.1, max 5.0). */
    val DOWNED_DURATION_MULTIPLIER: DeferredHolder<Attribute, Attribute> =
        registerRanged("downed_duration_multiplier", 1.0, 0.1, 5.0)

    /**
     * Adjusts bleedout timer speed safely: `speed = clamp(1.0 - clamp(val, -2.0, 0.85), 0.15, 3.0)`.
     * Positive slows bleedout (capped at 0.15x, NEVER freezes infinitely); negative accelerates bleedout up to 3.0x.
     */
    val DOWNED_TIMER_RESISTANCE: DeferredHolder<Attribute, Attribute> =
        registerRanged("downed_timer_resistance", 0.0, -2.0, 0.85)

    /** Multiplier to how fast this player revives downed allies (base 1.0, min 0.1, max 5.0). */
    val REVIVE_SPEED_MULTIPLIER: DeferredHolder<Attribute, Attribute> =
        registerRanged("revive_speed_multiplier", 1.0, 0.1, 5.0)

    /** Multiplier to how fast this player is revived by allies (base 1.0, min 0.1, max 5.0). */
    val REVIVED_SPEED_MULTIPLIER: DeferredHolder<Attribute, Attribute> =
        registerRanged("revived_speed_multiplier", 1.0, 0.1, 5.0)

    /** Multiplier applied to newly inflicted trauma recovery duration (base 1.0, min 0.1, max 5.0). */
    val TRAUMA_DURATION_MULTIPLIER: DeferredHolder<Attribute, Attribute> =
        registerRanged("trauma_duration_multiplier", 1.0, 0.1, 5.0)

    /** Multiplies PRONE crawl speed and SUPINE Back Crawl distance/speed (base 1.0, min 0.1, max 3.0). */
    val DOWNED_CRAWL_SPEED_MULTIPLIER: DeferredHolder<Attribute, Attribute> =
        registerRanged("downed_crawl_speed_multiplier", 1.0, 0.1, 3.0)

    /** Multiplies 1-block ledge climb speed while downed (base 1.0, min 0.25, max 3.0). */
    val DOWNED_CLIMB_SPEED_MULTIPLIER: DeferredHolder<Attribute, Attribute> =
        registerRanged("downed_climb_speed_multiplier", 1.0, 0.25, 3.0)

    /** Bonus/penalty health added when entering each downed stage (min floor 1.0f = half heart; base 0.0, -4.0..20.0). */
    val DOWNED_HEALTH_BONUS: DeferredHolder<Attribute, Attribute> =
        registerRanged("downed_health_bonus", 0.0, -4.0, 20.0)

    /** Direct trauma infliction resistance combining with Luck (base 0.0, min -1.0, max 1.0). */
    val TRAUMA_RESISTANCE: DeferredHolder<Attribute, Attribute> =
        registerRanged("trauma_resistance", 0.0, -1.0, 1.0)

    /** Multiplies consumable treatment efficacy and bed-rest trauma recovery speed (base 1.0, min 0.2, max 3.0). */
    val TREATMENT_EFFICACY_MULTIPLIER: DeferredHolder<Attribute, Attribute> =
        registerRanged("treatment_efficacy_multiplier", 1.0, 0.2, 3.0)

    /** Scales target zone width in the Self-Revive QTE (base 0.0, min -0.5, max 1.0). */
    val SELF_REVIVE_WINDOW_BONUS: DeferredHolder<Attribute, Attribute> =
        registerRanged("self_revive_window_bonus", 0.0, -0.5, 1.0)

    /** Physical body weight affecting carrier speed and throw distance (base 1.0, min 0.3, max 3.0). */
    val BODY_WEIGHT: DeferredHolder<Attribute, Attribute> =
        registerRanged("body_weight", 1.0, 0.3, 3.0)

    private fun registerRanged(
        name: String,
        defaultValue: Double,
        min: Double,
        max: Double
    ): DeferredHolder<Attribute, Attribute> =
        REGISTRY.register(name) { ->
            RangedAttribute("attribute.name.${ReviveMod.ID}.$name", defaultValue, min, max).setSyncable(true)
        }

    fun onEntityAttributeModification(event: EntityAttributeModificationEvent) {
        addIfMissing(event, DOWNED_DURATION_MULTIPLIER, 1.0)
        addIfMissing(event, DOWNED_TIMER_RESISTANCE, 0.0)
        addIfMissing(event, REVIVE_SPEED_MULTIPLIER, 1.0)
        addIfMissing(event, REVIVED_SPEED_MULTIPLIER, 1.0)
        addIfMissing(event, TRAUMA_DURATION_MULTIPLIER, 1.0)
        addIfMissing(event, DOWNED_CRAWL_SPEED_MULTIPLIER, 1.0)
        addIfMissing(event, DOWNED_CLIMB_SPEED_MULTIPLIER, 1.0)
        addIfMissing(event, DOWNED_HEALTH_BONUS, 0.0)
        addIfMissing(event, TRAUMA_RESISTANCE, 0.0)
        addIfMissing(event, TREATMENT_EFFICACY_MULTIPLIER, 1.0)
        addIfMissing(event, SELF_REVIVE_WINDOW_BONUS, 0.0)
        addIfMissing(event, BODY_WEIGHT, 1.0)
    }

    private fun addIfMissing(
        event: EntityAttributeModificationEvent,
        holder: DeferredHolder<Attribute, Attribute>,
        defaultVal: Double
    ) {
        if (!event.has(EntityType.PLAYER, holder)) {
            event.add(EntityType.PLAYER, holder, defaultVal)
        }
    }
}

fun Player.getDownedDurationMultiplier(): Double =
    readRangedAttr(ReviveAttributes.DOWNED_DURATION_MULTIPLIER, 1.0, 0.1, 5.0)

fun Player.getDownedTimerResistance(): Double =
    readRangedAttr(ReviveAttributes.DOWNED_TIMER_RESISTANCE, 0.0, -2.0, 0.85)

fun Player.getReviveSpeedMultiplier(): Double =
    readRangedAttr(ReviveAttributes.REVIVE_SPEED_MULTIPLIER, 1.0, 0.1, 5.0)

fun Player.getRevivedSpeedMultiplier(): Double =
    readRangedAttr(ReviveAttributes.REVIVED_SPEED_MULTIPLIER, 1.0, 0.1, 5.0)

fun Player.getTraumaDurationMultiplier(): Double =
    readRangedAttr(ReviveAttributes.TRAUMA_DURATION_MULTIPLIER, 1.0, 0.1, 5.0)

fun Player.getDownedCrawlSpeedMultiplier(): Double =
    readRangedAttr(ReviveAttributes.DOWNED_CRAWL_SPEED_MULTIPLIER, 1.0, 0.1, 3.0)

fun Player.getDownedClimbSpeedMultiplier(): Double =
    readRangedAttr(ReviveAttributes.DOWNED_CLIMB_SPEED_MULTIPLIER, 1.0, 0.25, 3.0)

fun Player.getDownedHealthBonus(): Double =
    readRangedAttr(ReviveAttributes.DOWNED_HEALTH_BONUS, 0.0, -4.0, 20.0)

fun Player.getTraumaResistance(): Double =
    readRangedAttr(ReviveAttributes.TRAUMA_RESISTANCE, 0.0, -1.0, 1.0)

fun Player.getTreatmentEfficacyMultiplier(): Double =
    readRangedAttr(ReviveAttributes.TREATMENT_EFFICACY_MULTIPLIER, 1.0, 0.2, 3.0)

fun Player.getSelfReviveWindowBonus(): Double =
    readRangedAttr(ReviveAttributes.SELF_REVIVE_WINDOW_BONUS, 0.0, -0.5, 1.0)

fun Player.getBodyWeight(): Double =
    readRangedAttr(ReviveAttributes.BODY_WEIGHT, 1.0, 0.3, 3.0)

fun Player.getPlayerLuckValue(): Double =
    this.getAttribute(Attributes.LUCK)?.value ?: 0.0

private fun Player.readRangedAttr(
    holder: DeferredHolder<Attribute, Attribute>,
    defaultValue: Double,
    min: Double,
    max: Double
): Double {
    if (!holder.isBound) return defaultValue
    val instance = this.getAttribute(holder) ?: return defaultValue
    return instance.value.coerceIn(min, max)
}
