package org.ian.revivemod.neoforge.trauma

import net.minecraft.core.Holder
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.ai.attributes.Attribute
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.model.TraumaState
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.api.ReviveTraumaApi
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Applies and cleans up transient [AttributeModifier]s for stackable, multi-injury [ActiveTraumas]
 * across all injured [BodyRegion]s, scaled by severity, stacks, and `config.traumaDebuffMultiplier`
 * with safe lower bounds so gameplay remains playable even with multiple simultaneous injuries.
 */
object TraumaAttributeHandler {
    private val MOD_LEGS_SPEED = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "trauma_legs_speed")
    private val MOD_ARMS_ATTACK_SPEED = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "trauma_arms_attack_speed")
    private val MOD_ARMS_BREAK_SPEED = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "trauma_arms_break_speed")
    private val MOD_TORSO_MAX_HEALTH = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "trauma_torso_max_health")
    private val MOD_TORSO_ATTACK_DAMAGE = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "trauma_torso_attack_damage")
    private val MOD_HEAD_ATTACK_SPEED = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "trauma_head_attack_speed")
    private val MOD_HEAD_REACH = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "trauma_head_reach")

    /** Tracks custom attribute modifiers applied via external `TraumaBehavior.collectAttributeModifiers` for clean removal. */
    private val appliedBehaviorModifiers = ConcurrentHashMap<UUID, List<Pair<Holder<Attribute>, ResourceLocation>>>()

    /** Backwards-compatible overload delegating single [TraumaState] to [syncPlayerActiveTraumas]. */
    fun syncPlayerTraumaModifiers(player: ServerPlayer, trauma: TraumaState, config: ReviveConfigData) {
        syncPlayerActiveTraumas(player, ActiveTraumas.fromLegacyTraumaState(trauma), config)
    }

    fun syncPlayerActiveTraumas(player: ServerPlayer, activeTraumas: ActiveTraumas, config: ReviveConfigData) {
        clearAll(player)
        if (activeTraumas.isEmpty || !config.enableTraumaSystem) return

        val mult = config.traumaDebuffMultiplier.coerceIn(0.0, 3.0)
        if (mult <= 0.0) return

        var legsSpeed = 0.0
        var armsAtkSpeed = 0.0
        var armsBreakSpeed = 0.0
        var torsoMaxHealth = 0.0
        var torsoDamage = 0.0
        var headAtkSpeed = 0.0
        var headReach = 0.0

        for (entry in activeTraumas.entries) {
            val sevScale = when (entry.severity) {
                TraumaSeverity.NONE -> continue
                TraumaSeverity.LIGHT -> 0.45
                TraumaSeverity.MEDIUM -> 0.75
                TraumaSeverity.SEVERE -> 1.0
            }
            val stackBonus = 1.0 + (entry.stacks - 1).coerceAtLeast(0) * 0.18
            val scale = sevScale * stackBonus * mult
            val mod = entry.definition.modifiers

            val hasCustomProfile = mod.movementSpeedPenalty != 0.0 ||
                mod.attackSpeedPenalty != 0.0 ||
                mod.blockBreakSpeedPenalty != 0.0 ||
                mod.maxHealthPenalty != 0.0 ||
                mod.attackDamagePenalty != 0.0 ||
                mod.reachPenalty != 0.0

            if (hasCustomProfile) {
                legsSpeed += mod.movementSpeedPenalty * scale
                if (entry.region == BodyRegion.HEAD) {
                    headAtkSpeed += mod.attackSpeedPenalty * scale
                } else {
                    armsAtkSpeed += mod.attackSpeedPenalty * scale
                }
                armsBreakSpeed += mod.blockBreakSpeedPenalty * scale
                torsoMaxHealth += mod.maxHealthPenalty * scale
                torsoDamage += mod.attackDamagePenalty * scale
                headReach += mod.reachPenalty * scale
            } else {
                when (entry.region) {
                    BodyRegion.LEFT_LEG, BodyRegion.RIGHT_LEG -> legsSpeed += -0.28 * scale
                    BodyRegion.LEFT_ARM, BodyRegion.RIGHT_ARM -> {
                        armsAtkSpeed += -0.24 * scale
                        armsBreakSpeed += -0.28 * scale
                    }
                    BodyRegion.TORSO -> {
                        torsoMaxHealth += -0.25 * scale
                        torsoDamage += -0.16 * scale
                    }
                    BodyRegion.HEAD -> {
                        headAtkSpeed += -0.16 * scale
                        headReach += -0.12 * scale
                    }
                }
            }
        }

        if (legsSpeed < -0.001) {
            applyTransient(player, Attributes.MOVEMENT_SPEED, MOD_LEGS_SPEED, legsSpeed.coerceAtLeast(-0.65), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        }
        if (armsAtkSpeed < -0.001) {
            applyTransient(player, Attributes.ATTACK_SPEED, MOD_ARMS_ATTACK_SPEED, armsAtkSpeed.coerceAtLeast(-0.60), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        }
        if (armsBreakSpeed < -0.001) {
            applyTransient(player, Attributes.BLOCK_BREAK_SPEED, MOD_ARMS_BREAK_SPEED, armsBreakSpeed.coerceAtLeast(-0.65), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        }
        if (torsoMaxHealth < -0.001) {
            applyTransient(player, Attributes.MAX_HEALTH, MOD_TORSO_MAX_HEALTH, torsoMaxHealth.coerceAtLeast(-0.55), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
            if (player.health > player.maxHealth) {
                player.health = player.maxHealth
            }
        }
        if (torsoDamage < -0.001) {
            applyTransient(player, Attributes.ATTACK_DAMAGE, MOD_TORSO_ATTACK_DAMAGE, torsoDamage.coerceAtLeast(-0.45), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        }
        if (headAtkSpeed < -0.001) {
            applyTransient(player, Attributes.ATTACK_SPEED, MOD_HEAD_ATTACK_SPEED, headAtkSpeed.coerceAtLeast(-0.45), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        }
        if (headReach < -0.001) {
            applyTransient(player, Attributes.ENTITY_INTERACTION_RANGE, MOD_HEAD_REACH, headReach.coerceAtLeast(-0.35), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        }

        val api = ReviveTraumaApi.get()
        val collected = mutableListOf<Pair<Holder<Attribute>, ResourceLocation>>()
        for (entry in activeTraumas.entries) {
            val behavior = api.getBehavior(entry.definitionId) ?: continue
            behavior.collectAttributeModifiers(player, entry) { attr, modifier ->
                val inst = player.getAttribute(attr) ?: return@collectAttributeModifiers
                inst.addOrReplacePermanentModifier(modifier)
                collected += (attr to modifier.id)
            }
        }
        if (collected.isNotEmpty()) {
            appliedBehaviorModifiers[player.uuid] = collected
            if (player.health > player.maxHealth) {
                player.health = player.maxHealth
            }
        }

        if (activeTraumas.blocksSprint() && player.isSprinting) {
            player.isSprinting = false
        }
    }

    fun clearAll(player: ServerPlayer) {
        removeModifier(player, Attributes.MOVEMENT_SPEED, MOD_LEGS_SPEED)
        removeModifier(player, Attributes.ATTACK_SPEED, MOD_ARMS_ATTACK_SPEED)
        removeModifier(player, Attributes.BLOCK_BREAK_SPEED, MOD_ARMS_BREAK_SPEED)
        removeModifier(player, Attributes.MAX_HEALTH, MOD_TORSO_MAX_HEALTH)
        removeModifier(player, Attributes.ATTACK_DAMAGE, MOD_TORSO_ATTACK_DAMAGE)
        removeModifier(player, Attributes.ATTACK_SPEED, MOD_HEAD_ATTACK_SPEED)
        removeModifier(player, Attributes.ENTITY_INTERACTION_RANGE, MOD_HEAD_REACH)
        val previousBehaviorMods = appliedBehaviorModifiers.remove(player.uuid)
        if (previousBehaviorMods != null) {
            for ((attr, id) in previousBehaviorMods) {
                removeModifier(player, attr, id)
            }
        }
    }

    fun clearPlayerTracking(uuid: UUID) {
        appliedBehaviorModifiers.remove(uuid)
    }

    fun clearAllTracking() {
        appliedBehaviorModifiers.clear()
    }

    private fun applyTransient(
        player: ServerPlayer,
        attribute: Holder<Attribute>,
        id: ResourceLocation,
        amount: Double,
        operation: AttributeModifier.Operation
    ) {
        val instance = player.getAttribute(attribute) ?: return
        instance.addOrReplacePermanentModifier(AttributeModifier(id, amount, operation))
    }

    private fun removeModifier(player: ServerPlayer, attribute: Holder<Attribute>, id: ResourceLocation) {
        player.getAttribute(attribute)?.removeModifier(id)
    }
}
