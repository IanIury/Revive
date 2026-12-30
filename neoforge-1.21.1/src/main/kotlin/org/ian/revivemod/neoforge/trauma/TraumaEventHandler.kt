package org.ian.revivemod.neoforge.trauma

import net.minecraft.ChatFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.alchemy.Potions
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent
import net.neoforged.neoforge.event.entity.player.CanContinueSleepingEvent
import net.neoforged.neoforge.event.entity.player.CanPlayerSleepEvent
import net.neoforged.neoforge.event.level.SleepFinishedTimeEvent
import org.ian.revivemod.common.trauma.LuckTraumaCalculator
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.common.trauma.TraumaTreatmentType
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.api.MedicalTreatmentContext
import org.ian.revivemod.neoforge.api.ReviveTraumaApi
import org.ian.revivemod.neoforge.api.TreatmentResult
import org.ian.revivemod.neoforge.api.event.TraumaTreatedPreEvent
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.attribute.getPlayerLuckValue
import org.ian.revivemod.neoforge.attribute.getTreatmentEfficacyMultiplier
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.network.ReviveNetwork
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Handles bed rest (including optional daytime resting for injured players without skipping day),
 * full-night sleep recovery (`SleepFinishedTimeEvent`), cause-matched consumable treatments
 * (`LivingEntityUseItemEvent.Finish`) respecting `CommonTraumaApi` specialist hooks,
 * and water-cooling ticks for burn/fire traumas across stackable `ActiveTraumas`.
 */
object TraumaEventHandler {
    private val lastWaterTreatTick = ConcurrentHashMap<UUID, Long>()
    private const val WATER_TREAT_COOLDOWN_TICKS = 60L

    fun onCanPlayerSleep(event: CanPlayerSleepEvent) {
        if (event.problem != Player.BedSleepingProblem.NOT_POSSIBLE_NOW) return
        val player = event.entity
        val config = ReviveServerConfig.toConfigData()
        if (!config.enableTraumaSystem || !config.allowDaytimeBedRestForTrauma) return
        if (player.getReviveState().hasAnyTrauma) {
            event.problem = null
        }
    }

    fun onCanContinueSleeping(event: CanContinueSleepingEvent) {
        if (event.problem != Player.BedSleepingProblem.NOT_POSSIBLE_NOW) return
        val player = event.entity as? Player ?: return
        val config = ReviveServerConfig.toConfigData()
        if (!config.enableTraumaSystem || !config.allowDaytimeBedRestForTrauma) return
        if (player.getReviveState().hasAnyTrauma) {
            event.setContinueSleeping(true)
        }
    }

    fun onSleepFinished(event: SleepFinishedTimeEvent) {
        val level = event.level as? ServerLevel ?: return
        val config = ReviveServerConfig.toConfigData()
        if (!config.enableTraumaSystem) return

        val sleepTreatmentId = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "bed_full_night")
        val traumaApi = ReviveTraumaApi.get()
        for (player in level.players()) {
            if (!player.isSleeping) continue
            val state = player.getReviveState()
            val currentTraumas = state.resolvedActiveTraumas()
            if (currentTraumas.isEmpty) continue

            val res = currentTraumas.applyTargetedReduction(countAsTreatment = true) { entry ->
                val behavior = traumaApi.getBehavior(entry.definitionId)
                if (!entry.definition.curableByBedSleep || (behavior != null && !behavior.allowBedSleepCure(player, entry))) {
                    return@applyTargetedReduction null
                }
                val baseFraction = when (entry.severity) {
                    TraumaSeverity.NONE -> 0.0
                    TraumaSeverity.LIGHT, TraumaSeverity.MEDIUM -> 1.0
                    TraumaSeverity.SEVERE -> config.severeNightSleepReduction.coerceIn(0.0, 1.0)
                }
                if (baseFraction <= 0.0) return@applyTargetedReduction null
                val preEvent = TraumaTreatedPreEvent(
                    patient = player,
                    healer = player,
                    trauma = entry,
                    treatmentId = sleepTreatmentId,
                    toolStack = ItemStack.EMPTY,
                    reductionFraction = baseFraction
                )
                NeoForge.EVENT_BUS.post(preEvent)
                if (preEvent.isCanceled || preEvent.reductionFraction <= 0.0) null
                else preEvent.reductionFraction.coerceIn(0.0, 1.0)
            }
            if (res.effective) {
                val updated = state.copy(
                    activeTraumas = res.updated,
                    trauma = res.updated.toPrimaryTraumaState()
                )
                player.setReviveState(updated)
                TraumaAttributeHandler.syncPlayerActiveTraumas(player, res.updated, config)
                ReviveNetwork.syncToTrackingAndSelf(player, updated)

                val msg = if (res.allCured) {
                    Component.translatable("revivemod.trauma.sleep_cured").withStyle(ChatFormatting.GREEN)
                } else {
                    val remSec = (res.updated.toPrimaryTraumaState().remainingRecoveryTicks / 20).coerceAtLeast(1)
                    Component.translatable("revivemod.trauma.sleep_recovered", remSec.toString()).withStyle(ChatFormatting.AQUA)
                }
                player.sendSystemMessage(msg)
            }
        }
    }

    fun onItemUseFinish(event: LivingEntityUseItemEvent.Finish) {
        val player = event.entity as? ServerPlayer ?: return
        val state = player.getReviveState()
        val currentTraumas = state.resolvedActiveTraumas()
        if (currentTraumas.isEmpty || state.isDowned) return

        val config = ReviveServerConfig.toConfigData()
        if (!config.enableTraumaSystem) return

        val treatment = classifyItemTreatment(event.item) ?: return
        val luck = player.getPlayerLuckValue()
        val efficacy = player.getTreatmentEfficacyMultiplier()
        val luckMult = LuckTraumaCalculator.treatmentEffectivenessMultiplier(luck, config)
        val base = (config.treatmentReductionPercent.coerceIn(0.05, 1.0) * luckMult * efficacy.coerceIn(0.2, 3.0)).coerceIn(0.02, 1.0)
        val fraction = when (treatment) {
            TraumaTreatmentType.WATER_BOTTLE -> (base * 0.55).coerceIn(0.02, 1.0)
            TraumaTreatmentType.HIGH_SATURATION_FOOD -> (base * 0.40).coerceIn(0.02, 1.0)
            TraumaTreatmentType.WATER_CONTACT -> (base * 0.20).coerceIn(0.02, 0.50)
            else -> base
        }

        val res = ReviveTraumaApi.get().applyTreatment(
            MedicalTreatmentContext(
                patient = player,
                healer = player,
                treatmentId = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, treatment.name.lowercase()),
                toolStack = event.item,
                baseReductionFraction = fraction,
                legacyType = treatment,
                respectSpecialistValidators = true
            )
        )
        if (res.status == TreatmentResult.Status.BLOCKED_BY_VALIDATOR) {
            player.sendSystemMessage(
                Component.translatable("revivemod.trauma.requires_specialist").withStyle(ChatFormatting.GOLD)
            )
            return
        }
        if (!res.isSuccess) return

        val msg = if (res.allCured) {
            Component.translatable("revivemod.trauma.treatment_cured").withStyle(ChatFormatting.GREEN)
        } else {
            val effMult = luckMult * efficacy
            val pct = (config.treatmentReductionPercent * effMult * 100.0).toInt().coerceIn(2, 100)
            val remSec = (res.updatedTraumas.toPrimaryTraumaState().remainingRecoveryTicks / 20).coerceAtLeast(1)
            Component.translatable("revivemod.trauma.treatment_applied", pct.toString(), remSec.toString()).withStyle(ChatFormatting.AQUA)
        }
        player.sendSystemMessage(msg)
    }

    fun tickWaterCoolingIfApplicable(player: ServerPlayer, gameTime: Long) {
        val state = player.getReviveState()
        val currentTraumas = state.resolvedActiveTraumas()
        if (currentTraumas.isEmpty || !currentTraumas.hasTreatmentTag(TraumaTreatmentType.WATER_CONTACT)) return
        if (!player.isInWaterRainOrBubble) return

        val prev = lastWaterTreatTick[player.uuid] ?: -WATER_TREAT_COOLDOWN_TICKS
        if (gameTime - prev < WATER_TREAT_COOLDOWN_TICKS) return
        lastWaterTreatTick[player.uuid] = gameTime

        val config = ReviveServerConfig.toConfigData()
        val luckMult = LuckTraumaCalculator.treatmentEffectivenessMultiplier(player.getPlayerLuckValue(), config)
        val efficacy = player.getTreatmentEfficacyMultiplier().coerceIn(0.2, 3.0)
        val waterFraction = (config.treatmentReductionPercent.coerceIn(0.05, 1.0) * luckMult * efficacy * 0.20).coerceIn(0.02, 0.50)

        val res = ReviveTraumaApi.get().applyTreatment(
            MedicalTreatmentContext(
                patient = player,
                healer = player,
                treatmentId = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "water_contact"),
                toolStack = ItemStack.EMPTY,
                baseReductionFraction = waterFraction,
                legacyType = TraumaTreatmentType.WATER_CONTACT,
                respectSpecialistValidators = true
            )
        )
        if (res.isSuccess && res.allCured) {
            player.sendSystemMessage(
                Component.translatable("revivemod.trauma.treatment_cured").withStyle(ChatFormatting.GREEN)
            )
        }
    }

    fun clearPlayerCache(uuid: UUID) {
        lastWaterTreatTick.remove(uuid)
    }

    fun clearAllCaches() {
        lastWaterTreatTick.clear()
    }

    private fun classifyItemTreatment(stack: ItemStack): TraumaTreatmentType? {
        if (stack.isEmpty) return null
        if (stack.`is`(Items.MILK_BUCKET)) return TraumaTreatmentType.MILK
        if (stack.`is`(Items.HONEY_BOTTLE)) return TraumaTreatmentType.HONEY
        if (stack.`is`(Items.GOLDEN_APPLE) || stack.`is`(Items.ENCHANTED_GOLDEN_APPLE)) {
            return TraumaTreatmentType.GOLDEN_APPLE
        }

        val potionContents = stack.get(DataComponents.POTION_CONTENTS)
        if (potionContents != null) {
            if (potionContents.`is`(Potions.WATER)) return TraumaTreatmentType.WATER_BOTTLE
            for (eff in potionContents.allEffects) {
                when (eff.effect) {
                    MobEffects.FIRE_RESISTANCE -> return TraumaTreatmentType.FIRE_RESISTANCE_POTION
                    MobEffects.HEAL -> return TraumaTreatmentType.HEALING_POTION
                    MobEffects.REGENERATION -> return TraumaTreatmentType.REGENERATION_POTION
                }
            }
        }

        val food = stack.get(DataComponents.FOOD)
        if (food != null && (food.nutrition >= 6 || food.saturation >= 7.0f)) {
            return TraumaTreatmentType.HIGH_SATURATION_FOOD
        }
        return null
    }
}
