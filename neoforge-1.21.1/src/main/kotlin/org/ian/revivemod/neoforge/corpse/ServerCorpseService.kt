package org.ian.revivemod.neoforge.corpse

import com.mojang.authlib.GameProfile
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameRules
import net.minecraft.world.phys.Vec3
import net.neoforged.fml.ModList
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent
import org.ian.revivemod.common.corpse.CorpseCleanupPlan
import org.ian.revivemod.common.corpse.CorpseDecompositionCalculator
import org.ian.revivemod.common.corpse.CorpseLifecycleManager
import org.ian.revivemod.common.corpse.CorpseMetadataRecord
import org.ian.revivemod.common.forensics.EmbeddedProjectile
import org.ian.revivemod.common.forensics.ForensicEventRecord
import org.ian.revivemod.common.forensics.ForensicWeaponClass
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.api.event.CorpseSpawnedEvent
import org.ian.revivemod.neoforge.attribute.getBodyWeight
import org.ian.revivemod.neoforge.compat.CuriosCorpseCompat
import org.ian.revivemod.neoforge.compat.CuriosSnapshotEntry
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.entity.ReviveEntities
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class PendingDeathSnapshot(
    val profile: GameProfile,
    val posture: DownedPosture,
    val bodyYaw: Double,
    val bodyWeight: Double,
    val entityScale: Float,
    val incidentLog: DownedIncidentLog,
    val deathCauseSummary: String,
    val primaryWeaponClass: ForensicWeaponClass,
    val forensicEvents: List<ForensicEventRecord>,
    val embeddedProjectiles: List<EmbeddedProjectile>,
    val equippedArmor: Map<EquipmentSlot, ItemStack>,
    val offhandItem: ItemStack,
    val hotbarItems: List<ItemStack>,
    val selectedHotbarSlot: Int,
    val mainInvItems: List<ItemStack>,
    val curiosItems: List<CuriosSnapshotEntry>,
    val hasDogTag: Boolean,
    val gameTime: Long
)

/**
 * Server-authoritative manager for native [PlayerCorpseEntity] spawning (including empty-inventory deaths!),
 * structured slot capture (Armor + Offhand + Hotbar + Main + optional Curios), forensics & embedded arrows,
 * O(1) loaded-corpse indexing, and intelligent [CorpseRegistrySavedData] dust dissolution anti-spam.
 */
object ServerCorpseService {
    private const val EXTERNAL_CORPSE_MOD_ID = "corpse"
    private val pendingSnapshots = ConcurrentHashMap<UUID, PendingDeathSnapshot>()
    private val loadedCorpses = ConcurrentHashMap<UUID, PlayerCorpseEntity>()

    fun isNativeCorpseEnabled(): Boolean {
        val config = ReviveServerConfig.toConfigData()
        return CorpseDecompositionCalculator.isNativeCorpseActive(
            config = config,
            externalCorpseModLoaded = ModList.get().isLoaded(EXTERNAL_CORPSE_MOD_ID)
        )
    }

    fun onEntityJoinLevel(event: EntityJoinLevelEvent) {
        if (event.level.isClientSide) return
        val corpse = event.entity as? PlayerCorpseEntity ?: return
        val server = event.level.server ?: return
        loadedCorpses[corpse.uuid] = corpse

        val saved = CorpseRegistrySavedData.get(server)
        val record = saved.manager.getRecord(corpse.uuid)
        if (record != null && record.markedForRemoval) {
            val dropItems = record.dropItemsOnRemoval
            saved.manager.removeRecord(corpse.uuid)
            saved.setDirty()
            corpse.startDissolveAndDiscard(dropItemsFirst = dropItems, reason = "marked_for_removal")
        }
    }

    fun onEntityLeaveLevel(event: EntityLeaveLevelEvent) {
        if (event.level.isClientSide) return
        val corpse = event.entity as? PlayerCorpseEntity ?: return
        loadedCorpses.remove(corpse.uuid, corpse)
    }

    fun findLoadedCorpse(corpseUuid: UUID): PlayerCorpseEntity? {
        val c = loadedCorpses[corpseUuid] ?: return null
        if (!c.isAlive || c.isRemoved) {
            loadedCorpses.remove(corpseUuid, c)
            return null
        }
        return c
    }

    /** Finds the most recently spawned (youngest) live loaded corpse owned by [ownerUuid]. */
    fun findMostRecentLoadedCorpseFor(ownerUuid: UUID): PlayerCorpseEntity? =
        loadedCorpses.values
            .filter { it.isAlive && !it.isRemoved && !it.isDissolving && !it.isDiscarding && it.ownerUuid == ownerUuid }
            .minByOrNull { it.corpseAgeTicks }

    fun captureDeathSnapshot(
        player: ServerPlayer,
        posture: DownedPosture,
        bodyYaw: Double,
        incidentLog: DownedIncidentLog,
        deathCauseSummary: String,
        primaryWeaponClass: ForensicWeaponClass = ForensicWeaponClass.UNKNOWN,
        forensicEvents: List<ForensicEventRecord> = emptyList(),
        embeddedProjectiles: List<EmbeddedProjectile> = emptyList()
    ) {
        if (!isNativeCorpseEnabled()) return
        val armorMap = HashMap<EquipmentSlot, ItemStack>(4)
        for (slot in listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            val stack = player.getItemBySlot(slot)
            if (!stack.isEmpty) armorMap[slot] = stack.copy()
        }
        val offhand = player.offhandItem.copy()
        val hotbar = List(9) { i -> player.inventory.getItem(i).copy() }
        val mainInv = List(27) { i -> player.inventory.getItem(i + 9).copy() }
        val curios = CuriosCorpseCompat.captureCuriosSnapshot(player)

        pendingSnapshots[player.uuid] = PendingDeathSnapshot(
            profile = player.gameProfile,
            posture = posture,
            bodyYaw = bodyYaw,
            bodyWeight = player.getBodyWeight(),
            entityScale = player.scale,
            incidentLog = incidentLog,
            deathCauseSummary = deathCauseSummary,
            primaryWeaponClass = primaryWeaponClass,
            forensicEvents = forensicEvents,
            embeddedProjectiles = embeddedProjectiles,
            equippedArmor = armorMap,
            offhandItem = offhand,
            hotbarItems = hotbar,
            selectedHotbarSlot = player.inventory.selected.coerceIn(0, 8),
            mainInvItems = mainInv,
            curiosItems = curios,
            hasDogTag = org.ian.revivemod.neoforge.item.RpEquipmentHelper.hasDogTag(player),
            gameTime = player.serverLevel().gameTime
        )
    }

    fun onLivingDropsLowest(event: LivingDropsEvent) {
        val player = event.entity as? ServerPlayer ?: return
        val level = player.serverLevel()
        val snapshot = pendingSnapshots.remove(player.uuid)

        if (!isNativeCorpseEnabled()) return

        val config = ReviveServerConfig.toConfigData()
        val keepInv = level.gameRules.getBoolean(GameRules.RULE_KEEPINVENTORY)
        val dropStacks = if (keepInv) {
            emptyList()
        } else {
            event.drops.mapNotNull { entity ->
                val st = entity.item
                if (st.isEmpty) null else st.copy()
            }
        }
        // Phase 5.95: Allow spawning empty-inventory corpses governed cleanly by maxEmptyCorpsesPerPlayer!
        if (dropStacks.isEmpty() && !CorpseLifecycleManager.shouldAllowEmptyCorpseSpawn(config)) {
            return
        }

        val corpse = PlayerCorpseEntity(ReviveEntities.PLAYER_CORPSE.get(), level)
        corpse.setPos(player.x, player.y, player.z)
        corpse.setOwnerGameProfile(snapshot?.profile ?: player.gameProfile)
        corpse.deathPosture = snapshot?.posture ?: DownedPosture.SUPINE
        corpse.bodyYaw = snapshot?.bodyYaw ?: player.yRot.toDouble()
        corpse.bodyWeight = snapshot?.bodyWeight ?: player.getBodyWeight()
        corpse.entityScale = snapshot?.entityScale ?: player.scale
        corpse.incidentLog = snapshot?.incidentLog ?: DownedIncidentLog.EMPTY
        corpse.deathCauseSummary = snapshot?.deathCauseSummary?.ifBlank { event.source.getLocalizedDeathMessage(player).string }
            ?: event.source.getLocalizedDeathMessage(player).string
        corpse.primaryWeaponClass = snapshot?.primaryWeaponClass ?: ForensicWeaponClass.UNKNOWN
        corpse.forensicEvents = snapshot?.forensicEvents ?: emptyList()
        corpse.embeddedProjectiles = snapshot?.embeddedProjectiles ?: emptyList()
        corpse.hasDogTag = snapshot?.hasDogTag == true || org.ian.revivemod.neoforge.item.RpEquipmentHelper.hasDogTag(player)
        corpse.selectedHotbarSlot = (snapshot?.selectedHotbarSlot ?: player.inventory.selected).coerceIn(0, 8)
        corpse.setOriginalDeathLocation(Vec3(player.x, player.y, player.z), level.dimension().location().toString())
        corpse.deathWorldTime = level.dayTime

        val overflow = corpse.populateStructured(
            drops = dropStacks,
            equippedArmorBySlot = snapshot?.equippedArmor ?: emptyMap(),
            offhandSnapshot = snapshot?.offhandItem ?: ItemStack.EMPTY,
            hotbarSnapshot = snapshot?.hotbarItems ?: emptyList(),
            mainInvSnapshot = snapshot?.mainInvItems ?: emptyList(),
            curiosSnapshot = snapshot?.curiosItems ?: emptyList()
        )

        if (level.addFreshEntity(corpse)) {
            loadedCorpses[corpse.uuid] = corpse
            if (!keepInv) {
                event.drops.clear()
                for (extra in overflow) {
                    event.drops.add(ItemEntity(level, player.x, player.y + 0.25, player.z, extra))
                }
            }
            registerCorpseAndEnforceAntiSpam(level.server, corpse)
            NeoForge.EVENT_BUS.post(CorpseSpawnedEvent(corpse, player, isStagedScene = false))
            ReviveMod.LOGGER.info(
                "Spawned PlayerCorpseEntity for {} with {} stacks (overflow={}) at ({}, {}, {})",
                player.gameProfile.name, dropStacks.size - overflow.size, overflow.size, player.x, player.y, player.z
            )
        } else {
            ReviveMod.LOGGER.warn("Failed to spawn PlayerCorpseEntity for {}; preserving vanilla drops.", player.gameProfile.name)
        }
    }

    fun trySpawnCorpseForOfflineDeath(
        level: ServerLevel,
        profile: GameProfile,
        x: Double,
        y: Double,
        z: Double,
        posture: DownedPosture,
        bodyYaw: Double,
        incidentLog: DownedIncidentLog,
        deathCauseSummary: String,
        drops: List<ItemStack>,
        entityScale: Float = 1.0f
    ): Boolean {
        if (!isNativeCorpseEnabled()) return false
        val config = ReviveServerConfig.toConfigData()
        if (drops.isEmpty() && !CorpseLifecycleManager.shouldAllowEmptyCorpseSpawn(config)) return false

        val corpse = PlayerCorpseEntity(ReviveEntities.PLAYER_CORPSE.get(), level)
        corpse.setPos(x, y, z)
        corpse.setOwnerGameProfile(profile)
        corpse.deathPosture = posture
        corpse.bodyYaw = bodyYaw
        corpse.entityScale = entityScale
        corpse.incidentLog = incidentLog
        corpse.deathCauseSummary = deathCauseSummary
        corpse.setOriginalDeathLocation(Vec3(x, y, z), level.dimension().location().toString())
        corpse.deathWorldTime = level.dayTime

        val overflow = corpse.populateFromDrops(drops)
        if (!level.addFreshEntity(corpse)) return false
        loadedCorpses[corpse.uuid] = corpse

        for (extra in overflow) {
            level.addFreshEntity(ItemEntity(level, x, y + 0.25, z, extra))
        }
        registerCorpseAndEnforceAntiSpam(level.server, corpse)
        NeoForge.EVENT_BUS.post(CorpseSpawnedEvent(corpse, null, isStagedScene = false))
        return true
    }

    fun onCorpseEmptied(corpse: PlayerCorpseEntity) {
        val server = corpse.level().server ?: return
        val saved = CorpseRegistrySavedData.get(server)
        val plan = saved.manager.onCorpseEmptied(corpse.uuid, ReviveServerConfig.toConfigData())
        saved.setDirty()
        executeCleanupPlan(server, saved, plan)
    }

    fun onCorpseMoved(corpse: PlayerCorpseEntity) {
        val server = corpse.level().server ?: return
        val saved = CorpseRegistrySavedData.get(server)
        saved.manager.updatePosition(
            corpse.uuid,
            corpse.level().dimension().location().toString(),
            corpse.x,
            corpse.y,
            corpse.z
        )
        saved.setDirty()
    }

    fun onCorpseDiscarded(server: MinecraftServer, corpseUuid: UUID) {
        loadedCorpses.remove(corpseUuid)
        val saved = CorpseRegistrySavedData.get(server)
        if (saved.manager.removeRecord(corpseUuid) != null) {
            saved.setDirty()
        }
    }

    private fun registerCorpseAndEnforceAntiSpam(server: MinecraftServer, corpse: PlayerCorpseEntity) {
        val owner = corpse.ownerUuid ?: return
        val saved = CorpseRegistrySavedData.get(server)
        val hasItems = !corpse.isContainerEmpty()
        val entry = CorpseMetadataRecord(
            corpseUuid = corpse.uuid,
            ownerUuid = owner,
            createdAtTick = server.overworld().gameTime,
            dimensionId = corpse.level().dimension().location().toString(),
            x = corpse.x,
            y = corpse.y,
            z = corpse.z,
            hasItems = hasItems,
            dominantItemSignature = if (hasItems) corpse.computeDominantItemSignature() else ""
        )
        val plan = saved.manager.registerCorpseAndEvaluateCleanup(
            record = entry,
            config = ReviveServerConfig.toConfigData(),
            loadedCorpseUuids = loadedCorpses.keys
        )
        saved.setDirty()
        executeCleanupPlan(server, saved, plan)
    }

    private fun executeCleanupPlan(server: MinecraftServer, saved: CorpseRegistrySavedData, plan: CorpseCleanupPlan) {
        if (!plan.hasAny) return
        for (id in plan.removeWithoutDrop) {
            val loaded = findLoadedCorpse(id)
            if (loaded != null) {
                saved.manager.removeRecord(id)
                loaded.startDissolveAndDiscard(dropItemsFirst = false, reason = "empty_cap")
            }
        }
        for (id in plan.removeAndDropItems) {
            val loaded = findLoadedCorpse(id)
            if (loaded != null) {
                saved.manager.removeRecord(id)
                loaded.startDissolveAndDiscard(dropItemsFirst = true, reason = "duplicate_spam")
            }
        }
        saved.setDirty()
    }

    fun clear() {
        pendingSnapshots.clear()
        loadedCorpses.clear()
    }
}
