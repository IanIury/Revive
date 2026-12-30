package org.ian.revivemod.neoforge.api

import com.mojang.authlib.GameProfile
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.common.NeoForge
import org.ian.revivemod.common.corpse.CorpseLifecycleManager
import org.ian.revivemod.common.forensics.EmbeddedProjectile
import org.ian.revivemod.common.forensics.ForensicEventRecord
import org.ian.revivemod.common.forensics.ForensicWeaponClass
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.neoforge.api.event.CorpseSpawnedEvent
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.entity.ReviveEntities
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Specification for spawning a staged RP / mystery / dungeon corpse via [ReviveCorpseSceneApi.spawnStagedCorpse].
 */
data class StagedCorpseSpec(
    val victimName: String = "Unknown",
    val victimUuid: UUID? = null,
    val gameProfile: GameProfile? = null,
    val posture: DownedPosture = DownedPosture.SUPINE,
    val bodyYaw: Double = 0.0,
    val entityScale: Float = 1.0f,
    val decompositionProgress: Double = 0.0,
    val freezeDecomposition: Boolean = true,
    val preventDespawn: Boolean = true,
    val deathCauseSummary: String = "",
    val primaryWeaponClass: ForensicWeaponClass = ForensicWeaponClass.UNKNOWN,
    val forensicEvents: List<ForensicEventRecord> = emptyList(),
    val embeddedProjectiles: List<EmbeddedProjectile> = emptyList(),
    val lootItems: List<ItemStack> = emptyList(),
    val armorBySlot: Map<EquipmentSlot, ItemStack> = emptyMap(),
    val originalDeathPos: Vec3? = null,
    val originalDeathDim: String? = null,
    val deathWorldTime: Long? = null,
    val customEvidence: CompoundTag = CompoundTag()
)

/**
 * Scoped forensic editor passed to [ReviveCorpseSceneApi.editCorpseForensics] so Investigation/RP mods
 * can plant, alter, or tamper with corpse evidence without direct internal field access.
 */
class CorpseForensicsEditor internal constructor(private val corpse: PlayerCorpseEntity) {
    var deathCauseSummary: String
        get() = corpse.deathCauseSummary
        set(value) {
            corpse.deathCauseSummary = value
        }

    var primaryWeaponClass: ForensicWeaponClass
        get() = corpse.primaryWeaponClass
        set(value) {
            corpse.primaryWeaponClass = value
        }

    var forensicEvents: List<ForensicEventRecord>
        get() = corpse.forensicEvents
        set(value) {
            corpse.forensicEvents = value
        }

    var embeddedProjectiles: List<EmbeddedProjectile>
        get() = corpse.embeddedProjectiles
        set(value) {
            corpse.embeddedProjectiles = value
        }

    var originalDeathPos: Vec3?
        get() = corpse.getOriginalDeathVec3()
        set(value) {
            if (value != null) {
                corpse.setOriginalDeathLocation(value, corpse.originalDeathDim)
            }
        }

    var originalDeathDim: String
        get() = corpse.originalDeathDim
        set(value) {
            corpse.originalDeathDim = value
        }

    var deathWorldTime: Long
        get() = corpse.deathWorldTime
        set(value) {
            corpse.deathWorldTime = value
        }

    var freezeDecomposition: Boolean
        get() = corpse.freezeDecomposition
        set(value) {
            corpse.freezeDecomposition = value
        }

    var preventDespawn: Boolean
        get() = corpse.preventDespawn
        set(value) {
            corpse.preventDespawn = value
        }

    val customEvidence: CompoundTag
        get() = corpse.customEvidence
}

/**
 * Public RP Scene & Investigation API for spawning staged corpses (murder mysteries, dungeons,
 * quest clues) and editing corpse forensic records cleanly with zero Mixins.
 */
object ReviveCorpseSceneApi {

    @JvmStatic
    fun spawnStagedCorpse(
        level: ServerLevel,
        pos: Vec3,
        spec: StagedCorpseSpec
    ): PlayerCorpseEntity {
        val config = ReviveServerConfig.toConfigData()
        val corpse = PlayerCorpseEntity(ReviveEntities.PLAYER_CORPSE.get(), level)
        corpse.setPos(pos.x, pos.y, pos.z)

        val resolvedProfile = spec.gameProfile
            ?: level.server.profileCache?.get(spec.victimName)?.orElse(null)
            ?: GameProfile(
                spec.victimUuid ?: UUID.nameUUIDFromBytes("StagedCorpse:${spec.victimName}".toByteArray(StandardCharsets.UTF_8)),
                spec.victimName.ifBlank { "Unknown" }
            )

        corpse.setOwnerGameProfile(resolvedProfile)
        corpse.deathPosture = if (spec.posture == DownedPosture.HALF_KNEELING) DownedPosture.SUPINE else spec.posture
        corpse.bodyYaw = spec.bodyYaw
        corpse.entityScale = spec.entityScale

        val clampedDecomp = spec.decompositionProgress.coerceIn(0.0, 1.0)
        val fullTicks = CorpseLifecycleManager.fullDecompositionTicks(config)
        val initialAge = (fullTicks * clampedDecomp).toLong().coerceAtLeast(0L)
        corpse.corpseAgeTicks = initialAge
        corpse.decompositionStage = CorpseLifecycleManager.resolveDecompositionStage(initialAge, config)
        corpse.freezeDecomposition = spec.freezeDecomposition
        corpse.preventDespawn = spec.preventDespawn

        corpse.deathCauseSummary = spec.deathCauseSummary
        corpse.primaryWeaponClass = spec.primaryWeaponClass
        corpse.forensicEvents = spec.forensicEvents
        corpse.embeddedProjectiles = spec.embeddedProjectiles
        corpse.setOriginalDeathLocation(
            spec.originalDeathPos ?: pos,
            spec.originalDeathDim ?: level.dimension().location().toString()
        )
        corpse.deathWorldTime = spec.deathWorldTime ?: level.dayTime
        corpse.customEvidence = spec.customEvidence.copy()

        if (spec.lootItems.isNotEmpty() || spec.armorBySlot.isNotEmpty()) {
            val allDrops = buildList {
                addAll(spec.armorBySlot.values.filter { !it.isEmpty })
                addAll(spec.lootItems.filter { !it.isEmpty })
            }
            corpse.populateStructured(
                drops = allDrops,
                equippedArmorBySlot = spec.armorBySlot
            )
        }

        level.addFreshEntity(corpse)
        NeoForge.EVENT_BUS.post(CorpseSpawnedEvent(corpse, null, isStagedScene = true))
        return corpse
    }

    @JvmStatic
    fun editCorpseForensics(corpse: PlayerCorpseEntity, mutator: (CorpseForensicsEditor) -> Unit) {
        mutator(CorpseForensicsEditor(corpse))
    }
}
