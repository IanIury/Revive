package org.ian.revivemod.neoforge.api

import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.projectile.AbstractArrow
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.item.AxeItem
import net.minecraft.world.item.DiggerItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.MaceItem
import net.minecraft.world.item.SwordItem
import net.minecraft.world.item.TridentItem
import org.ian.revivemod.common.corpse.CorpseLifecycleManager
import org.ian.revivemod.common.forensics.ForensicDetailLevel
import org.ian.revivemod.common.forensics.ForensicWeaponClass
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.network.ReviveNetwork
import org.ian.revivemod.neoforge.network.SyncCorpseForensicsPayload
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Custom forensic classifier hook allowing future Investigation / Magic / RP mods to classify
 * modded weapons, spells, curses, or environmental hazards into a [ForensicWeaponClass].
 * Return `null` to defer to the next registered classifier or ReviveMod's built-in rules.
 */
fun interface DamageForensicClassifier {
    fun classify(source: DamageSource, victim: LivingEntity): ForensicWeaponClass?
}

/**
 * Custom evidence provider hook allowing future Investigation mods to append extra forensic lines
 * (e.g. magic residue, curse signature, poison strain) onto a corpse's autopsy report.
 */
fun interface AutopsyEvidenceProvider {
    fun provideEvidence(corpse: PlayerCorpseEntity, detailLevel: ForensicDetailLevel): List<String>
}

/**
 * Context passed to [ContextualAutopsyProvider] when a specific [inspector] examines [corpse]
 * (e.g. holding a magnifying glass, UV lamp, or forensic kit, or having a Detective RP skill).
 */
data class AutopsyInspectionContext(
    val inspector: ServerPlayer,
    val corpse: PlayerCorpseEntity,
    val toolStack: ItemStack,
    val serverDetailLevel: ForensicDetailLevel,
    val decompositionProgress: Double
)

/**
 * Contextual provider evaluated on the server when a player inspects/opens a corpse,
 * allowing Detective/Investigation addons to reveal hidden evidence based on tools, skills, or NBT clues.
 */
fun interface ContextualAutopsyProvider {
    fun provideContextualEvidence(context: AutopsyInspectionContext): List<String>
}

/**
 * Public Forensics & Investigation API for external addons (e.g. Detective / Crime-Scene / Magic mods).
 */
interface ReviveForensicsApi {
    fun registerDamageClassifier(classifier: DamageForensicClassifier)
    fun unregisterDamageClassifier(classifier: DamageForensicClassifier)
    fun registerEvidenceProvider(provider: AutopsyEvidenceProvider)
    fun unregisterEvidenceProvider(provider: AutopsyEvidenceProvider)
    fun registerContextualProvider(provider: ContextualAutopsyProvider)
    fun unregisterContextualProvider(provider: ContextualAutopsyProvider)

    fun classifyDamage(source: DamageSource, victim: LivingEntity): ForensicWeaponClass
    fun collectExtraEvidence(corpse: PlayerCorpseEntity, detailLevel: ForensicDetailLevel): List<String>
    fun collectContextualEvidence(context: AutopsyInspectionContext): List<String>

    /**
     * Evaluates server-side contextual forensic evidence for [inspector] examining [corpse] with [toolStack],
     * sends an on-demand [SyncCorpseForensicsPayload] to [inspector], and returns the revealed lines.
     */
    fun inspectCorpse(
        inspector: ServerPlayer,
        corpse: PlayerCorpseEntity,
        toolStack: ItemStack = inspector.mainHandItem
    ): List<String>

    companion object {
        @JvmStatic
        fun get(): ReviveForensicsApi = ReviveForensicsApiImpl
    }
}

private object ReviveForensicsApiImpl : ReviveForensicsApi {
    private val classifiers = CopyOnWriteArrayList<DamageForensicClassifier>()
    private val evidenceProviders = CopyOnWriteArrayList<AutopsyEvidenceProvider>()
    private val contextualProviders = CopyOnWriteArrayList<ContextualAutopsyProvider>()

    override fun registerDamageClassifier(classifier: DamageForensicClassifier) {
        if (classifier !in classifiers) classifiers.add(classifier)
    }

    override fun unregisterDamageClassifier(classifier: DamageForensicClassifier) {
        classifiers.remove(classifier)
    }

    override fun registerEvidenceProvider(provider: AutopsyEvidenceProvider) {
        if (provider !in evidenceProviders) evidenceProviders.add(provider)
    }

    override fun unregisterEvidenceProvider(provider: AutopsyEvidenceProvider) {
        evidenceProviders.remove(provider)
    }

    override fun registerContextualProvider(provider: ContextualAutopsyProvider) {
        if (provider !in contextualProviders) contextualProviders.add(provider)
    }

    override fun unregisterContextualProvider(provider: ContextualAutopsyProvider) {
        contextualProviders.remove(provider)
    }

    override fun classifyDamage(source: DamageSource, victim: LivingEntity): ForensicWeaponClass {
        for (classifier in classifiers) {
            val custom = classifier.classify(source, victim)
            if (custom != null) return custom
        }
        return classifyBuiltin(source)
    }

    override fun collectExtraEvidence(corpse: PlayerCorpseEntity, detailLevel: ForensicDetailLevel): List<String> {
        if (detailLevel == ForensicDetailLevel.NONE || evidenceProviders.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        for (provider in evidenceProviders) {
            out.addAll(provider.provideEvidence(corpse, detailLevel))
        }
        return out
    }

    override fun collectContextualEvidence(context: AutopsyInspectionContext): List<String> {
        if (context.serverDetailLevel == ForensicDetailLevel.NONE) return emptyList()
        val out = mutableListOf<String>()
        if (evidenceProviders.isNotEmpty()) {
            for (provider in evidenceProviders) {
                out.addAll(provider.provideEvidence(context.corpse, context.serverDetailLevel))
            }
        }
        if (contextualProviders.isNotEmpty()) {
            for (provider in contextualProviders) {
                out.addAll(provider.provideContextualEvidence(context))
            }
        }
        return out.distinct()
    }

    override fun inspectCorpse(
        inspector: ServerPlayer,
        corpse: PlayerCorpseEntity,
        toolStack: ItemStack
    ): List<String> {
        val config = ReviveServerConfig.toConfigData()
        val decomp = CorpseLifecycleManager.resolveDecompositionProgress(corpse.corpseAgeTicks, config)
        val ctx = AutopsyInspectionContext(
            inspector = inspector,
            corpse = corpse,
            toolStack = toolStack,
            serverDetailLevel = config.corpseAutopsyDetailLevel,
            decompositionProgress = decomp
        )
        val lines = collectContextualEvidence(ctx)
        val orig = corpse.getOriginalDeathVec3()
        val payload = SyncCorpseForensicsPayload(
            corpseEntityId = corpse.id,
            originalDeathX = orig?.x ?: corpse.x,
            originalDeathY = orig?.y ?: corpse.y,
            originalDeathZ = orig?.z ?: corpse.z,
            originalDeathDim = corpse.originalDeathDim,
            deathWorldTime = corpse.deathWorldTime,
            customEvidence = corpse.customEvidence.copy(),
            contextualLines = lines
        )
        ReviveNetwork.syncCorpseForensicsToPlayer(inspector, payload)
        return lines
    }

    private fun classifyBuiltin(source: DamageSource): ForensicWeaponClass {
        if (source.`is`(DamageTypeTags.IS_EXPLOSION)) return ForensicWeaponClass.EXPLOSIVE_BLAST
        if (source.`is`(DamageTypeTags.IS_FALL) || source.`is`(DamageTypes.STALAGMITE)) return ForensicWeaponClass.FALL_IMPACT
        if (source.`is`(DamageTypeTags.IS_FIRE) || source.`is`(DamageTypes.LAVA) ||
            source.`is`(DamageTypes.HOT_FLOOR) || source.`is`(DamageTypes.LIGHTNING_BOLT)
        ) {
            return ForensicWeaponClass.THERMAL_BURN
        }
        if (source.`is`(DamageTypes.WITHER) || source.msgId.contains("poison", ignoreCase = true) ||
            source.msgId.contains("toxic", ignoreCase = true) || source.msgId.contains("venom", ignoreCase = true)
        ) {
            return ForensicWeaponClass.TOXIC_POISON
        }
        if (source.`is`(DamageTypes.MAGIC) || source.`is`(DamageTypes.INDIRECT_MAGIC) ||
            source.`is`(DamageTypes.SONIC_BOOM) || source.`is`(DamageTypes.DRAGON_BREATH) ||
            source.`is`(DamageTypeTags.WITCH_RESISTANT_TO)
        ) {
            return ForensicWeaponClass.MAGIC_ARCANE
        }

        val direct = source.directEntity
        if (direct is AbstractArrow || direct is Projectile || source.`is`(DamageTypeTags.IS_PROJECTILE)) {
            return ForensicWeaponClass.PIERCING_PROJECTILE
        }

        if (source.`is`(DamageTypes.FALLING_ANVIL) || source.`is`(DamageTypes.FALLING_BLOCK) ||
            source.`is`(DamageTypes.FALLING_STALACTITE) || source.`is`(DamageTypes.FLY_INTO_WALL) ||
            source.`is`(DamageTypes.CRAMMING)
        ) {
            return ForensicWeaponClass.BLUNT_IMPACT
        }

        val attacker = (source.entity as? LivingEntity) ?: (direct as? LivingEntity)
        if (attacker != null) {
            val weapon = attacker.mainHandItem
            if (weapon.isEmpty) return ForensicWeaponClass.UNARMED
            return when (weapon.item) {
                is SwordItem -> ForensicWeaponClass.BLADED_SWORD
                is AxeItem -> ForensicWeaponClass.BLADED_AXE
                is TridentItem -> ForensicWeaponClass.PIERCING_PROJECTILE
                is MaceItem, is DiggerItem -> ForensicWeaponClass.BLUNT_IMPACT
                else -> ForensicWeaponClass.BLUNT_IMPACT
            }
        }

        return ForensicWeaponClass.UNKNOWN
    }
}
