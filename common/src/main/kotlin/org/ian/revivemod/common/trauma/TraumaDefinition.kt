package org.ian.revivemod.common.trauma

import org.ian.revivemod.common.damage.DamageCategory
import java.util.concurrent.ConcurrentHashMap

/**
 * Attribute modifier weights at full `SEVERE` (`1.0x`) intensity for a [TraumaDefinition].
 * Scaled automatically by severity (`LIGHT=0.45`, `MEDIUM=0.75`, `SEVERE=1.0`), stacks, and server config multiplier.
 */
data class TraumaModifierProfile(
    val movementSpeedPenalty: Double = 0.0,
    val attackSpeedPenalty: Double = 0.0,
    val blockBreakSpeedPenalty: Double = 0.0,
    val maxHealthPenalty: Double = 0.0,
    val attackDamagePenalty: Double = 0.0,
    val reachPenalty: Double = 0.0,
    val blocksSprintInSevere: Boolean = false
)

/**
 * Extensible trauma type descriptor registered in [TraumaRegistry] by string ID (ResourceLocation format,
 * e.g. `"revivemod:laceration"` or `"radiationmod:radiation_sickness"`).
 *
 * Ready for external medical/RP addons via [requiresSpecialistTreatment] and [CommonTraumaApi].
 */
data class TraumaDefinition(
    val id: String,
    val displayNameKey: String,
    val descriptionKey: String,
    val treatmentHintKey: String,
    val defaultRegion: BodyRegion,
    val associatedCauses: Set<DamageCategory> = emptySet(),
    val associatedEffectIds: Set<String> = emptySet(),
    val baseDurationTicks: Int = 3600,
    val maxStacks: Int = 3,
    val treatmentTags: Set<TraumaTreatmentType> = setOf(TraumaTreatmentType.BED_FULL_NIGHT),
    val requiresSpecialistTreatment: Boolean = false,
    val modifiers: TraumaModifierProfile = TraumaModifierProfile(),
    /** Passive tick recovery multiplier (`1.0` = normal, `0.0` = chronic/requires explicit medical treatment). */
    val passiveRecoveryMultiplier: Double = 1.0,
    /** Whether sleeping through a full night in a vanilla bed can heal/reduce this trauma. */
    val curableByBedSleep: Boolean = true,
    /** Default arbitrary key-value metadata attached to instances of this trauma for external medical/RP addons. */
    val metadataDefaults: Map<String, String> = emptyMap()
)

/**
 * Thread-safe pure Kotlin registry of all [TraumaDefinition]s (built-in + external mod addons).
 * The in-game First Aid Manual dynamically reads [all] so addon traumas appear automatically!
 */
object TraumaRegistry {
    const val ID_LACERATION = "revivemod:laceration"
    const val ID_FRACTURE = "revivemod:fracture"
    const val ID_BURN = "revivemod:burn"
    const val ID_POISONING = "revivemod:poisoning"
    const val ID_CONCUSSION = "revivemod:concussion"
    const val ID_ELECTROSHOCK = "revivemod:electroshock"
    const val ID_INTERNAL_BLEED = "revivemod:internal_bleed"

    private val definitions = ConcurrentHashMap<String, TraumaDefinition>()
    private val insertionOrder = mutableListOf<String>()

    init {
        registerDefaults()
    }

    @Synchronized
    fun register(definition: TraumaDefinition): TraumaDefinition {
        val normalizedId = definition.id.trim().lowercase()
        val stored = definition.copy(id = normalizedId)
        if (!definitions.containsKey(normalizedId)) {
            insertionOrder.add(normalizedId)
        }
        definitions[normalizedId] = stored
        return stored
    }

    fun get(id: String): TraumaDefinition? = definitions[id.trim().lowercase()]

    fun getOrDefault(id: String): TraumaDefinition =
        get(id) ?: definitions[ID_LACERATION] ?: builtInDefaults().first()

    @Synchronized
    fun all(): List<TraumaDefinition> = insertionOrder.mapNotNull { definitions[it] }

    @Synchronized
    fun resetToDefaults() {
        definitions.clear()
        insertionOrder.clear()
        registerDefaults()
    }

    /**
     * Resolves the most appropriate [TraumaDefinition] given a [DamageCategory], injured [BodyRegion],
     * and any active non-lethal negative effects on the player (e.g. `"poison"`, `"wither"`, `"burning"`).
     *
     * Priority:
     * 1. Active negative effects matching a registered definition's `associatedEffectIds` (e.g. Poison -> `revivemod:poisoning`).
     * 2. Explicit category + region match (e.g. `FALL` -> `fracture`, `FIRE` -> `burn`, `EXPLOSION` or `HEAD` -> `concussion`).
     * 3. Any custom addon definition matching `associatedCauses`.
     * 4. Fallback `revivemod:laceration`.
     */
    fun resolveForCause(
        category: DamageCategory,
        region: BodyRegion,
        activeNegativeEffects: Set<String> = emptySet(),
        isEscalatedSevere: Boolean = false
    ): TraumaDefinition {
        val normalizedEffects = activeNegativeEffects.map { it.trim().lowercase() }.toSet()
        if (normalizedEffects.isNotEmpty()) {
            val effectMatch = all().firstOrNull { def ->
                def.associatedEffectIds.any { it in normalizedEffects }
            }
            if (effectMatch != null) return effectMatch
        }

        val preferredId = when {
            category == DamageCategory.POISON -> ID_POISONING
            category == DamageCategory.FIRE -> ID_BURN
            category == DamageCategory.FALL -> ID_FRACTURE
            category == DamageCategory.EXPLOSION -> ID_CONCUSSION
            category == DamageCategory.MAGIC -> ID_ELECTROSHOCK
            region == BodyRegion.HEAD -> ID_CONCUSSION
            region.isLeg && isEscalatedSevere -> ID_FRACTURE
            isEscalatedSevere && category == DamageCategory.OTHER -> ID_INTERNAL_BLEED
            category == DamageCategory.PHYSICAL -> ID_LACERATION
            else -> ID_INTERNAL_BLEED
        }
        get(preferredId)?.let { return it }

        val byCause = all().firstOrNull { category in it.associatedCauses }
        return byCause ?: getOrDefault(ID_LACERATION)
    }

    private fun registerDefaults() {
        for (def in builtInDefaults()) {
            register(def)
        }
    }

    private fun builtInDefaults(): List<TraumaDefinition> = listOf(
        TraumaDefinition(
            id = ID_LACERATION,
            displayNameKey = "revivemod.trauma.def.laceration.name",
            descriptionKey = "revivemod.trauma.def.laceration.desc",
            treatmentHintKey = "revivemod.trauma.def.laceration.hint",
            defaultRegion = BodyRegion.RIGHT_ARM,
            associatedCauses = setOf(DamageCategory.PHYSICAL),
            baseDurationTicks = 3600,
            maxStacks = 3,
            treatmentTags = setOf(
                TraumaTreatmentType.HEALING_POTION,
                TraumaTreatmentType.REGENERATION_POTION,
                TraumaTreatmentType.GOLDEN_APPLE,
                TraumaTreatmentType.HIGH_SATURATION_FOOD,
                TraumaTreatmentType.BED_FULL_NIGHT
            ),
            modifiers = TraumaModifierProfile(
                attackSpeedPenalty = -0.22,
                blockBreakSpeedPenalty = -0.24,
                attackDamagePenalty = -0.10
            )
        ),
        TraumaDefinition(
            id = ID_FRACTURE,
            displayNameKey = "revivemod.trauma.def.fracture.name",
            descriptionKey = "revivemod.trauma.def.fracture.desc",
            treatmentHintKey = "revivemod.trauma.def.fracture.hint",
            defaultRegion = BodyRegion.RIGHT_LEG,
            associatedCauses = setOf(DamageCategory.FALL),
            baseDurationTicks = 4800,
            maxStacks = 3,
            treatmentTags = setOf(
                TraumaTreatmentType.HEALING_POTION,
                TraumaTreatmentType.REGENERATION_POTION,
                TraumaTreatmentType.GOLDEN_APPLE,
                TraumaTreatmentType.HIGH_SATURATION_FOOD,
                TraumaTreatmentType.BED_FULL_NIGHT
            ),
            modifiers = TraumaModifierProfile(
                movementSpeedPenalty = -0.28,
                blocksSprintInSevere = true
            )
        ),
        TraumaDefinition(
            id = ID_BURN,
            displayNameKey = "revivemod.trauma.def.burn.name",
            descriptionKey = "revivemod.trauma.def.burn.desc",
            treatmentHintKey = "revivemod.trauma.def.burn.hint",
            defaultRegion = BodyRegion.TORSO,
            associatedCauses = setOf(DamageCategory.FIRE),
            associatedEffectIds = setOf("burning", "on_fire"),
            baseDurationTicks = 4200,
            maxStacks = 3,
            treatmentTags = setOf(
                TraumaTreatmentType.WATER_CONTACT,
                TraumaTreatmentType.WATER_BOTTLE,
                TraumaTreatmentType.FIRE_RESISTANCE_POTION,
                TraumaTreatmentType.BED_FULL_NIGHT
            ),
            modifiers = TraumaModifierProfile(
                maxHealthPenalty = -0.20,
                attackDamagePenalty = -0.14
            )
        ),
        TraumaDefinition(
            id = ID_POISONING,
            displayNameKey = "revivemod.trauma.def.poisoning.name",
            descriptionKey = "revivemod.trauma.def.poisoning.desc",
            treatmentHintKey = "revivemod.trauma.def.poisoning.hint",
            defaultRegion = BodyRegion.TORSO,
            associatedCauses = setOf(DamageCategory.POISON),
            associatedEffectIds = setOf("poison", "wither", "minecraft:poison", "minecraft:wither"),
            baseDurationTicks = 4200,
            maxStacks = 3,
            treatmentTags = setOf(
                TraumaTreatmentType.MILK,
                TraumaTreatmentType.HONEY,
                TraumaTreatmentType.BED_FULL_NIGHT
            ),
            modifiers = TraumaModifierProfile(
                maxHealthPenalty = -0.22,
                attackDamagePenalty = -0.15
            )
        ),
        TraumaDefinition(
            id = ID_CONCUSSION,
            displayNameKey = "revivemod.trauma.def.concussion.name",
            descriptionKey = "revivemod.trauma.def.concussion.desc",
            treatmentHintKey = "revivemod.trauma.def.concussion.hint",
            defaultRegion = BodyRegion.HEAD,
            associatedCauses = setOf(DamageCategory.EXPLOSION),
            baseDurationTicks = 4800,
            maxStacks = 3,
            treatmentTags = setOf(
                TraumaTreatmentType.MILK,
                TraumaTreatmentType.REGENERATION_POTION,
                TraumaTreatmentType.GOLDEN_APPLE,
                TraumaTreatmentType.BED_FULL_NIGHT
            ),
            modifiers = TraumaModifierProfile(
                attackSpeedPenalty = -0.16,
                reachPenalty = -0.12
            )
        ),
        TraumaDefinition(
            id = ID_ELECTROSHOCK,
            displayNameKey = "revivemod.trauma.def.electroshock.name",
            descriptionKey = "revivemod.trauma.def.electroshock.desc",
            treatmentHintKey = "revivemod.trauma.def.electroshock.hint",
            defaultRegion = BodyRegion.RIGHT_ARM,
            associatedCauses = setOf(DamageCategory.MAGIC),
            baseDurationTicks = 3600,
            maxStacks = 3,
            treatmentTags = setOf(
                TraumaTreatmentType.MILK,
                TraumaTreatmentType.REGENERATION_POTION,
                TraumaTreatmentType.GOLDEN_APPLE,
                TraumaTreatmentType.BED_FULL_NIGHT
            ),
            modifiers = TraumaModifierProfile(
                attackSpeedPenalty = -0.24,
                blockBreakSpeedPenalty = -0.20
            )
        ),
        TraumaDefinition(
            id = ID_INTERNAL_BLEED,
            displayNameKey = "revivemod.trauma.def.internal_bleed.name",
            descriptionKey = "revivemod.trauma.def.internal_bleed.desc",
            treatmentHintKey = "revivemod.trauma.def.internal_bleed.hint",
            defaultRegion = BodyRegion.TORSO,
            associatedCauses = setOf(DamageCategory.OTHER),
            baseDurationTicks = 6000,
            maxStacks = 3,
            treatmentTags = setOf(
                TraumaTreatmentType.HEALING_POTION,
                TraumaTreatmentType.REGENERATION_POTION,
                TraumaTreatmentType.GOLDEN_APPLE,
                TraumaTreatmentType.BED_FULL_NIGHT
            ),
            modifiers = TraumaModifierProfile(
                maxHealthPenalty = -0.25,
                attackDamagePenalty = -0.16
            )
        )
    )
}
