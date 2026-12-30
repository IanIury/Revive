package org.ian.revivemod.neoforge.api

import net.minecraft.core.BlockPos
import net.minecraft.core.Holder
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.ai.attributes.Attribute
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.neoforged.neoforge.common.NeoForge
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.model.TraumaState
import org.ian.revivemod.common.trauma.ActiveTraumaEntry
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.CommonTraumaApi
import org.ian.revivemod.common.trauma.TraumaDefinition
import org.ian.revivemod.common.trauma.TraumaRecoveryCalculator
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.common.trauma.TraumaTreatmentType
import org.ian.revivemod.common.trauma.TraumaTreatmentValidator
import org.ian.revivemod.neoforge.api.event.TraumaAppliedPreEvent
import org.ian.revivemod.neoforge.api.event.TraumaTreatedPreEvent
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.network.ReviveNetwork
import org.ian.revivemod.neoforge.trauma.TraumaAttributeHandler
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Runtime behavior extension attached to a `TraumaDefinition` ID so Medical RP addons
 * can implement ticking symptoms (e.g. bleeding, fever, delirium), chronic decay control,
 * bed-sleep restrictions, and custom NeoForge attribute modifiers with ZERO Mixins.
 */
interface TraumaBehavior {
    /** Called once per second (every 20 server ticks) while [player] is alive and has [entry]. */
    fun onServerTick(player: ServerPlayer, entry: ActiveTraumaEntry, gameTime: Long) {}

    /** Dynamic passive recovery multiplier (`0.0` = paused/chronic, `1.0` = normal, `> 1.0` = accelerated). */
    fun passiveDecayMultiplier(player: ServerPlayer, entry: ActiveTraumaEntry): Double = 1.0

    /** Whether a full-night sleep in a vanilla bed may cure/reduce [entry]. */
    fun allowBedSleepCure(player: ServerPlayer, entry: ActiveTraumaEntry): Boolean = true

    /** Collects additional transient attribute modifiers for [entry] during attribute sync. */
    fun collectAttributeModifiers(
        player: ServerPlayer,
        entry: ActiveTraumaEntry,
        collector: (Holder<Attribute>, AttributeModifier) -> Unit
    ) {}
}

/**
 * Provider allowing Medical RP mods to supply boosted recovery multipliers for custom hospital beds,
 * ICU cots, or infusion chairs. Returning `null` falls through to other providers / server config.
 */
fun interface HospitalBedMultiplierProvider {
    fun getBedRecoveryMultiplier(player: ServerPlayer, bedPos: BlockPos): Double?
}

/**
 * Open medical procedure context supporting arbitrary `ResourceLocation` treatments
 * (e.g. `medicalmod:suture_kit`, `medicalmod:antivenom_iv`, `revivemod:milk`) with optional
 * healer, tool stack, medical station block position, and target trauma filters.
 */
data class MedicalTreatmentContext(
    val patient: ServerPlayer,
    val healer: ServerPlayer? = null,
    val treatmentId: ResourceLocation,
    val toolStack: ItemStack = ItemStack.EMPTY,
    val stationPos: BlockPos? = null,
    val targetDefinitionId: String? = null,
    val targetRegion: BodyRegion? = null,
    val baseReductionFraction: Double = 0.5,
    val legacyType: TraumaTreatmentType? = null,
    val respectSpecialistValidators: Boolean = true
)

data class TreatmentResult(
    val status: Status,
    val updatedTraumas: ActiveTraumas,
    val affectedCount: Int = 0,
    val anyCured: Boolean = false,
    val allCured: Boolean = false
) {
    enum class Status {
        APPLIED,
        NO_MATCHING_TRAUMA,
        BLOCKED_BY_VALIDATOR,
        CANCELED_BY_EVENT
    }

    val isSuccess: Boolean get() = status == Status.APPLIED
}

/**
 * Public NeoForge API for external medical / RP / dungeon addons:
 * - Register custom [TraumaDefinition]s (including chronic `passiveRecoveryMultiplier = 0.0` and
 *   `curableByBedSleep = false`) and attach live [TraumaBehavior] callbacks.
 * - Register [HospitalBedMultiplierProvider]s for hospital beds / recovery stations.
 * - Apply open `ResourceLocation` treatments via [applyTreatment] firing [TraumaTreatedPreEvent].
 * - Query, add/stack (firing [TraumaAppliedPreEvent]), remove, or clear a player's [ActiveTraumas].
 */
interface ReviveTraumaApi {
    fun registerTrauma(definition: TraumaDefinition): TraumaDefinition
    fun getDefinition(id: String): TraumaDefinition?
    fun allDefinitions(): List<TraumaDefinition>

    fun registerBehavior(definitionId: String, behavior: TraumaBehavior)
    fun unregisterBehavior(definitionId: String)
    fun getBehavior(definitionId: String): TraumaBehavior?

    fun registerHospitalBedProvider(provider: HospitalBedMultiplierProvider)
    fun unregisterHospitalBedProvider(provider: HospitalBedMultiplierProvider)
    fun resolveBedRecoveryMultiplier(player: ServerPlayer, bedPos: BlockPos): Double?

    fun getActiveTraumas(player: Player): ActiveTraumas

    fun addOrStackTrauma(
        player: ServerPlayer,
        definitionId: String,
        severity: TraumaSeverity,
        region: BodyRegion? = null,
        cause: DamageCategory? = null,
        durationTicks: Int? = null
    ): ActiveTraumas

    fun applyTreatment(context: MedicalTreatmentContext): TreatmentResult

    fun removeTrauma(player: ServerPlayer, definitionId: String, region: BodyRegion? = null): ActiveTraumas

    fun clearTraumas(player: ServerPlayer)

    fun registerTreatmentValidator(validator: TraumaTreatmentValidator)
    fun unregisterTreatmentValidator(validator: TraumaTreatmentValidator)

    fun canTreatTrauma(
        patient: ServerPlayer,
        healer: ServerPlayer?,
        trauma: ActiveTraumaEntry,
        treatment: TraumaTreatmentType
    ): Boolean

    companion object {
        @JvmStatic
        fun get(): ReviveTraumaApi = ReviveTraumaApiImpl
    }
}

private object ReviveTraumaApiImpl : ReviveTraumaApi {
    private val behaviors = ConcurrentHashMap<String, TraumaBehavior>()
    private val hospitalBedProviders = CopyOnWriteArrayList<HospitalBedMultiplierProvider>()

    override fun registerTrauma(definition: TraumaDefinition): TraumaDefinition =
        CommonTraumaApi.registerTrauma(definition)

    override fun getDefinition(id: String): TraumaDefinition? =
        CommonTraumaApi.getDefinition(id)

    override fun allDefinitions(): List<TraumaDefinition> =
        CommonTraumaApi.allDefinitions()

    override fun registerBehavior(definitionId: String, behavior: TraumaBehavior) {
        behaviors[definitionId.trim().lowercase()] = behavior
    }

    override fun unregisterBehavior(definitionId: String) {
        behaviors.remove(definitionId.trim().lowercase())
    }

    override fun getBehavior(definitionId: String): TraumaBehavior? =
        behaviors[definitionId.trim().lowercase()]

    override fun registerHospitalBedProvider(provider: HospitalBedMultiplierProvider) {
        hospitalBedProviders.add(provider)
    }

    override fun unregisterHospitalBedProvider(provider: HospitalBedMultiplierProvider) {
        hospitalBedProviders.remove(provider)
    }

    override fun resolveBedRecoveryMultiplier(player: ServerPlayer, bedPos: BlockPos): Double? {
        var best: Double? = null
        for (provider in hospitalBedProviders) {
            val value = provider.getBedRecoveryMultiplier(player, bedPos) ?: continue
            if (value > 0.0 && (best == null || value > best)) {
                best = value
            }
        }
        return best
    }

    override fun getActiveTraumas(player: Player): ActiveTraumas =
        player.getReviveState().resolvedActiveTraumas()

    override fun addOrStackTrauma(
        player: ServerPlayer,
        definitionId: String,
        severity: TraumaSeverity,
        region: BodyRegion?,
        cause: DamageCategory?,
        durationTicks: Int?
    ): ActiveTraumas {
        val config = ReviveServerConfig.toConfigData()
        val initialDef = TraumaRegistry.getOrDefault(definitionId)
        val initialRegion = region ?: initialDef.defaultRegion
        val initialCause = cause ?: initialDef.associatedCauses.firstOrNull() ?: DamageCategory.OTHER
        val initialDuration = durationTicks ?: when (severity) {
            TraumaSeverity.LIGHT -> config.lightTraumaDurationTicks
            TraumaSeverity.MEDIUM -> config.mediumTraumaDurationTicks
            TraumaSeverity.SEVERE -> config.severeTraumaDurationTicks
            TraumaSeverity.NONE -> 0
        }

        val state = player.getReviveState()
        val preEvent = TraumaAppliedPreEvent(
            player = player,
            definitionId = initialDef.id,
            severity = severity,
            region = initialRegion,
            durationTicks = initialDuration
        )
        NeoForge.EVENT_BUS.post(preEvent)
        if (preEvent.isCanceled || !preEvent.severity.isActive || preEvent.durationTicks <= 0) {
            return state.resolvedActiveTraumas()
        }

        val finalDef = TraumaRegistry.getOrDefault(preEvent.definitionId)
        val next = state.resolvedActiveTraumas().addOrStack(
            definitionId = finalDef.id,
            severity = preEvent.severity,
            region = preEvent.region,
            cause = initialCause,
            durationTicks = preEvent.durationTicks,
            config = config
        )
        val updated = state.copy(activeTraumas = next, trauma = next.toPrimaryTraumaState())
        player.setReviveState(updated)
        TraumaAttributeHandler.syncPlayerActiveTraumas(player, next, config)
        ReviveNetwork.syncToTrackingAndSelf(player, updated)
        return next
    }

    override fun applyTreatment(context: MedicalTreatmentContext): TreatmentResult {
        val patient = context.patient
        val config = ReviveServerConfig.toConfigData()
        val state = patient.getReviveState()
        val currentTraumas = state.resolvedActiveTraumas()
        if (currentTraumas.isEmpty) {
            return TreatmentResult(TreatmentResult.Status.NO_MATCHING_TRAUMA, currentTraumas)
        }

        val targetDefNorm = context.targetDefinitionId?.trim()?.lowercase()
        var matchedAny = false
        var blockedByValidator = false
        var canceledByEvent = false

        val targeted = currentTraumas.applyTargetedReduction(countAsTreatment = true) { entry ->
            if (targetDefNorm != null && entry.definitionId != targetDefNorm) return@applyTargetedReduction null
            if (context.targetRegion != null && entry.region != context.targetRegion) return@applyTargetedReduction null

            val legacy = context.legacyType
            if (legacy != null) {
                val def = entry.definition
                val matchesLegacy = legacy in def.treatmentTags ||
                    TraumaRecoveryCalculator.isTreatmentEffective(entry.dominantCause, legacy)
                if (!matchesLegacy) return@applyTargetedReduction null
            }

            matchedAny = true

            if (context.respectSpecialistValidators && legacy != null) {
                if (!CommonTraumaApi.canTreatTrauma(patient.uuid, context.healer?.uuid, entry, legacy)) {
                    blockedByValidator = true
                    return@applyTargetedReduction null
                }
            }

            val preEvent = TraumaTreatedPreEvent(
                patient = patient,
                healer = context.healer,
                trauma = entry,
                treatmentId = context.treatmentId,
                toolStack = context.toolStack,
                reductionFraction = context.baseReductionFraction
            )
            NeoForge.EVENT_BUS.post(preEvent)
            if (preEvent.isCanceled || preEvent.reductionFraction <= 0.0) {
                canceledByEvent = true
                return@applyTargetedReduction null
            }
            preEvent.reductionFraction.coerceIn(0.0, 1.0)
        }

        if (!targeted.effective) {
            val status = when {
                !matchedAny -> TreatmentResult.Status.NO_MATCHING_TRAUMA
                blockedByValidator -> TreatmentResult.Status.BLOCKED_BY_VALIDATOR
                canceledByEvent -> TreatmentResult.Status.CANCELED_BY_EVENT
                else -> TreatmentResult.Status.NO_MATCHING_TRAUMA
            }
            return TreatmentResult(status, currentTraumas)
        }

        val updated = state.copy(
            activeTraumas = targeted.updated,
            trauma = targeted.updated.toPrimaryTraumaState()
        )
        patient.setReviveState(updated)
        TraumaAttributeHandler.syncPlayerActiveTraumas(patient, targeted.updated, config)
        ReviveNetwork.syncToTrackingAndSelf(patient, updated)

        return TreatmentResult(
            status = TreatmentResult.Status.APPLIED,
            updatedTraumas = targeted.updated,
            affectedCount = targeted.affectedCount,
            anyCured = targeted.anyCured,
            allCured = targeted.allCured
        )
    }

    override fun removeTrauma(player: ServerPlayer, definitionId: String, region: BodyRegion?): ActiveTraumas {
        val config = ReviveServerConfig.toConfigData()
        val state = player.getReviveState()
        val next = state.resolvedActiveTraumas().removeById(definitionId, region)
        val updated = state.copy(activeTraumas = next, trauma = next.toPrimaryTraumaState())
        player.setReviveState(updated)
        TraumaAttributeHandler.syncPlayerActiveTraumas(player, next, config)
        ReviveNetwork.syncToTrackingAndSelf(player, updated)
        return next
    }

    override fun clearTraumas(player: ServerPlayer) {
        val state = player.getReviveState()
        val updated = state.copy(activeTraumas = ActiveTraumas.EMPTY, trauma = TraumaState.NONE)
        player.setReviveState(updated)
        TraumaAttributeHandler.clearAll(player)
        ReviveNetwork.syncToTrackingAndSelf(player, updated)
    }

    override fun registerTreatmentValidator(validator: TraumaTreatmentValidator) {
        CommonTraumaApi.registerTreatmentValidator(validator)
    }

    override fun unregisterTreatmentValidator(validator: TraumaTreatmentValidator) {
        CommonTraumaApi.unregisterTreatmentValidator(validator)
    }

    override fun canTreatTrauma(
        patient: ServerPlayer,
        healer: ServerPlayer?,
        trauma: ActiveTraumaEntry,
        treatment: TraumaTreatmentType
    ): Boolean = CommonTraumaApi.canTreatTrauma(patient.uuid, healer?.uuid, trauma, treatment)
}
