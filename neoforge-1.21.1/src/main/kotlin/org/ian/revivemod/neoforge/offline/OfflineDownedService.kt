package org.ian.revivemod.neoforge.offline

import com.mojang.authlib.GameProfile
import net.minecraft.ChatFormatting
import net.minecraft.nbt.ListTag
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.damagesource.DamageSource
import org.ian.revivemod.neoforge.sound.ReviveSounds
import org.ian.revivemod.neoforge.trauma.TraumaAttributeHandler
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.memory.MemoryModuleType
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameRules
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.offline.OfflineDownedRecord
import org.ian.revivemod.common.offline.OfflineResolutionStatus
import org.ian.revivemod.common.offline.OfflineTransitionOutcome
import org.ian.revivemod.common.state.MobAggroPolicy
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.carry.ServerCarryService
import org.ian.revivemod.neoforge.chat.ReviveChatBroadcaster
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.corpse.ServerCorpseService
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import org.ian.revivemod.neoforge.entity.ReviveEntities
import org.ian.revivemod.neoforge.event.DamageSourceMapper
import org.ian.revivemod.neoforge.event.MobAggroHandler
import org.ian.revivemod.neoforge.network.ReviveNetwork
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.ian.revivemod.neoforge.revive.ServerReviveService
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Server orchestrator for anti-combat-log / anti-crash persistent offline downed bodies.
 *
 * P0 Optimized:
 * - Strictly O(1) loaded entity index maintained via [EntityJoinLevelEvent] / [EntityLeaveLevelEvent]
 *   (zero global `allEntities` scanning).
 * - Batched `SavedData.setDirty()` on meaningful transitions, every 100 ticks (5s), and on server stop.
 * - Full inventory snapshot & real world drops on offline death (respecting `keepInventory`, zero duplication).
 * - Deferred reconnect death with suppressed generic `"Player was killed"` and private death notice,
 *   never touching `gameMode` or interfering with vanilla LAN/server `playerdata` saving.
 */
object OfflineDownedService {
    private const val PERIODIC_DIRTY_INTERVAL_TICKS = 100L

    /** Strictly O(1) map of currently loaded OfflineDownedEntity instances keyed by owner UUID. */
    private val loadedEntities = ConcurrentHashMap<UUID, OfflineDownedEntity>()

    /** Players whose pending `DIED_OFFLINE` resolution should bypass downed re-entry inside `LivingDeathEvent`. */
    private val pendingOfflineDeaths = ConcurrentHashMap.newKeySet<UUID>()

    /** Players whose vanilla `ServerPlayer#die` broadcast (`"Player was killed"`) should be suppressed. */
    private val suppressedDeathMessages = ConcurrentHashMap.newKeySet<UUID>()

    private var tickCounter = 0L

    fun consumePendingOfflineDeath(playerUuid: UUID): Boolean = pendingOfflineDeaths.remove(playerUuid)

    @JvmStatic
    fun isSuppressingDeathMessage(playerUuid: UUID): Boolean = suppressedDeathMessages.contains(playerUuid)

    fun onEntityJoinLevel(event: EntityJoinLevelEvent) {
        if (event.level.isClientSide) return
        val entity = event.entity as? OfflineDownedEntity ?: return
        val owner = entity.ownerUuid ?: return
        loadedEntities[owner] = entity
    }

    fun onEntityLeaveLevel(event: EntityLeaveLevelEvent) {
        if (event.level.isClientSide) return
        val entity = event.entity as? OfflineDownedEntity ?: return
        val owner = entity.ownerUuid ?: return
        loadedEntities.remove(owner, entity)
    }

    fun isRecordActive(server: MinecraftServer, playerUuid: UUID): Boolean {
        val record = OfflineDownedSavedData.get(server).manager.getRecord(playerUuid)
        return record != null && record.status == OfflineResolutionStatus.ACTIVE
    }

    fun getRecord(server: MinecraftServer, playerUuid: UUID): OfflineDownedRecord? =
        OfflineDownedSavedData.get(server).manager.getRecord(playerUuid)

    /**
     * Phase 7.8: Forcefully removes any SavedData record and index reference for [entity]
     * (used by `OfflineDownedEntity#kill()`, `/kill`, and `/revivemod cleanup offline`).
     * Works safely even for `/summon`ed orphan bodies with `ownerUuid == null` or no SavedData entry.
     */
    fun forceRemoveRecordAndEntity(server: MinecraftServer, entity: OfflineDownedEntity) {
        val owner = entity.ownerUuid
        if (owner != null) {
            loadedEntities.remove(owner, entity)
            val savedData = OfflineDownedSavedData.get(server)
            if (savedData.manager.getRecord(owner) != null) {
                savedData.manager.removeRecord(owner)
                savedData.consumeInventorySnapshot(owner)
                savedData.setDirty()
            }
        }
        loadedEntities.entries.removeIf { it.value === entity }
    }

    /** Strictly O(1) lookup of a loaded offline body (never scans `level.allEntities`). */
    fun findLoadedEntity(server: MinecraftServer, ownerUuid: UUID): OfflineDownedEntity? {
        val entity = loadedEntities[ownerUuid] ?: return null
        if (!entity.isAlive || entity.isRemoved) {
            loadedEntities.remove(ownerUuid, entity)
            return null
        }
        return entity
    }

    fun syncEntityPosition(server: MinecraftServer, ownerUuid: UUID, x: Double, y: Double, z: Double) {
        val savedData = OfflineDownedSavedData.get(server)
        savedData.manager.updatePosition(ownerUuid, x, y, z)
        savedData.setDirty()
    }

    fun syncEntityLocation(
        server: MinecraftServer,
        ownerUuid: UUID,
        dimensionId: String,
        x: Double,
        y: Double,
        z: Double
    ) {
        val savedData = OfflineDownedSavedData.get(server)
        savedData.manager.updateLocation(ownerUuid, dimensionId, x, y, z)
        savedData.setDirty()
    }

    /**
     * Spawns a persistent [OfflineDownedEntity], captures full `GameProfile` skin properties +
     * inventory snapshot (when `keepInventory == false`), and saves an [OfflineDownedRecord].
     * Never modifies player `gameMode` or interferes with vanilla `playerdata` saving.
     */
    fun onPlayerLoggedOut(player: ServerPlayer) {
        val config = ReviveServerConfig.toConfigData()
        if (!config.enabled || !config.persistOfflineDownedPlayer) return

        val state = player.getReviveState()
        if (!state.isDowned) return

        val level = player.serverLevel()
        val dimId = level.dimension().location().toString()
        val record = OfflineDownedRecord.fromPlayerState(
            playerUuid = player.uuid,
            playerName = player.gameProfile.name,
            state = state,
            health = player.health,
            dimensionId = dimId,
            x = player.x,
            y = player.y,
            z = player.z,
            entityScale = player.scale
        )

        val savedData = OfflineDownedSavedData.get(player.server)
        savedData.manager.putRecord(record)

        // Capture read-only inventory snapshot (player's own inventory stays intact unless they actually die offline!)
        if (!level.gameRules.getBoolean(GameRules.RULE_KEEPINVENTORY)) {
            val invList = ListTag()
            player.inventory.save(invList)
            savedData.putInventorySnapshot(player.uuid, invList)
        }
        savedData.setDirty()

        discardEntityForOwner(player.server, player.uuid)

        val body = OfflineDownedEntity(ReviveEntities.OFFLINE_DOWNED.get(), level)
        body.setPos(player.x, player.y, player.z)
        body.setOwnerGameProfile(player.gameProfile)
        body.downedStage = state.stage
        body.downedPosture = state.posture
        body.bodyYaw = state.bodyYaw
        body.entityScale = player.scale
        body.health = player.health.coerceIn(1f, body.maxHealth)

        // Copy visual armor and hand items onto proxy entity (real drops come from SavedData snapshot on death)
        for (slot in EquipmentSlot.entries) {
            val stack = player.getItemBySlot(slot)
            if (!stack.isEmpty) {
                body.setItemSlot(slot, stack.copy())
            }
        }

        if (level.addFreshEntity(body)) {
            loadedEntities[player.uuid] = body
            // Phase 5.5: If the disconnecting player was being carried, seamlessly transfer CarrySession
            // onto the newly spawned OfflineDownedEntity so the carrier keeps holding them without dropping!
            if (ServerCarryService.isEntityCarried(player.uuid)) {
                ServerCarryService.transferCarriedToOfflineBody(player.server, player.uuid, body)
            }
            if (!MobAggroPolicy.shouldMobsIgnore(state.stage, config)) {
                transferNearbyMobAggro(level, player, body)
            }
            ReviveMod.LOGGER.info(
                "Spawned OfflineDownedEntity for {} at ({}, {}, {}) in stage={}",
                player.gameProfile.name, player.x, player.y, player.z, state.stage
            )
        }
    }

    /**
     * Ticks all ACTIVE offline records every server tick (even if their chunks are unloaded),
     * batching `setDirty()` to transitions or every 100 ticks (5s).
     */
    fun onServerTick(server: MinecraftServer) {
        tickCounter++
        val savedData = OfflineDownedSavedData.get(server)
        val active = savedData.manager.activeRecords()
        if (active.isEmpty()) return

        val config = ReviveServerConfig.toConfigData()
        var importantChange = false

        for (record in active) {
            val beingRevived = ServerReviveService.isTargetActivelyBeingRevived(record.playerUuid)
            val result = savedData.manager.tickRecord(record.playerUuid, config, isBeingRevived = beingRevived)
                ?: continue

            when (result.outcome) {
                OfflineTransitionOutcome.ESCALATED_STAGE -> {
                    importantChange = true
                    if (result.record.stage == org.ian.revivemod.common.model.DownedStage.SEVERE) {
                        ServerCarryService.onCarriedEscalatedToSevere(server, result.record.playerUuid)
                    }
                    val body = findLoadedEntity(server, record.playerUuid)
                    if (body != null) {
                        body.downedStage = result.record.stage
                        body.downedPosture = result.record.posture
                        body.health = result.record.health.coerceIn(1f, body.maxHealth)
                        MobAggroHandler.clearNearbyMobAggroAroundEntityIfIgnored(body, result.record.stage)
                    }
                    ReviveChatBroadcaster.broadcastOfflineWorsened(
                        server = server,
                        victimName = result.record.playerName,
                        dimensionId = result.record.dimensionId,
                        x = result.record.x,
                        y = result.record.y,
                        z = result.record.z,
                        newStage = result.record.stage,
                        attackerName = null,
                        byTimeout = result.byTimeout,
                        culpritPlayer = null,
                        config = config
                    )
                }

                OfflineTransitionOutcome.DIED_OFFLINE -> {
                    importantChange = true
                    handleOfflineDeath(server, savedData, result.record, culpritPlayer = null, config = config)
                }

                else -> {}
            }
        }

        if (importantChange || tickCounter % PERIODIC_DIRTY_INTERVAL_TICKS == 0L) {
            savedData.setDirty()
        }
    }

    /**
     * Handles post-armor/post-magic damage dealt to a loaded [OfflineDownedEntity].
     */
    fun onOfflineBodyDamaged(entity: OfflineDownedEntity, source: DamageSource, damageAmount: Float) {
        val server = entity.level().server ?: return
        val ownerUuid = entity.ownerUuid ?: return
        val config = ReviveServerConfig.toConfigData()
        val savedData = OfflineDownedSavedData.get(server)
        savedData.manager.updatePosition(ownerUuid, entity.x, entity.y, entity.z)

        val category = DamageSourceMapper.categorize(source, entity)
        val attackerName = ReviveChatBroadcaster.extractCauseName(source)
        val culpritPlayer = (source.entity as? ServerPlayer) ?: (source.directEntity as? ServerPlayer)

        val result = savedData.manager.applyDamage(
            playerUuid = ownerUuid,
            damageAmount = damageAmount,
            category = category,
            attackerName = attackerName,
            currentTick = entity.level().gameTime,
            config = config
        ) ?: return

        savedData.setDirty()

        when (result.outcome) {
            OfflineTransitionOutcome.NONE -> {
                entity.health = result.record.health.coerceIn(1f, entity.maxHealth)
            }

            OfflineTransitionOutcome.ESCALATED_STAGE -> {
                if (result.record.stage == org.ian.revivemod.common.model.DownedStage.SEVERE) {
                    ServerCarryService.onCarriedEscalatedToSevere(server, result.record.playerUuid)
                }
                entity.downedStage = result.record.stage
                entity.downedPosture = result.record.posture
                entity.health = result.record.health.coerceIn(1f, entity.maxHealth)
                MobAggroHandler.clearNearbyMobAggroAroundEntityIfIgnored(entity, result.record.stage)
                ReviveChatBroadcaster.broadcastOfflineWorsened(
                    server = server,
                    victimName = result.record.playerName,
                    dimensionId = result.record.dimensionId,
                    x = entity.x,
                    y = entity.y,
                    z = entity.z,
                    newStage = result.record.stage,
                    attackerName = attackerName,
                    byTimeout = false,
                    culpritPlayer = culpritPlayer,
                    config = config
                )
            }

            OfflineTransitionOutcome.DIED_OFFLINE -> {
                handleOfflineDeath(server, savedData, result.record, culpritPlayer = culpritPlayer, config = config)
            }

            else -> {}
        }
    }

    /**
     * Completes a teammate revive targeting an [OfflineDownedEntity].
     */
    fun completeOfflineRevive(server: MinecraftServer, ownerUuid: UUID): Boolean {
        val config = ReviveServerConfig.toConfigData()
        val savedData = OfflineDownedSavedData.get(server)
        val result = savedData.manager.completeOfflineRevive(
            playerUuid = ownerUuid,
            currentTick = server.overworld().gameTime,
            config = config
        ) ?: return false

        if (result.outcome != OfflineTransitionOutcome.REVIVED_OFFLINE) return false

        val loadedBody = findLoadedEntity(server, ownerUuid)
        if (loadedBody != null) {
            (loadedBody.level() as? ServerLevel)?.playSound(
                null, loadedBody.x, loadedBody.y, loadedBody.z,
                ReviveSounds.REVIVE_COMPLETE.get(), SoundSource.PLAYERS, 0.7f, 1.05f
            )
        }
        // Player survived -> discard unused inventory snapshot without dropping anything!
        savedData.consumeInventorySnapshot(ownerUuid)
        savedData.setDirty()
        discardEntityForOwner(server, ownerUuid)
        ReviveMod.LOGGER.info(
            "Offline player {} was revived while disconnected (traumaActive={})",
            result.record.playerName,
            result.record.traumaOnRevive.active
        )
        return true
    }

    /**
     * Reconciles a reconnecting player against any persisted [OfflineDownedRecord]:
     * - `ACTIVE`: removes proxy body and restores updated stage, posture, health, and remaining timer.
     * - `REVIVED_OFFLINE`: sets `ALIVE`, restores post-revive health (and `TraumaState` if SEVERE).
     * - `DIED_OFFLINE`: defers clean death to next server tick (`server.execute`) so vanilla login
     *   & `gameMode`/`playerdata` finish untouched, clears inventory if already dropped offline,
     *   suppresses vanilla `"Player was killed"`, and notifies the player privately with the real cause.
     */
    fun onPlayerLoggedIn(player: ServerPlayer) {
        val server = player.server
        val savedData = OfflineDownedSavedData.get(server)
        val record = savedData.manager.removeRecord(player.uuid) ?: return
        savedData.consumeInventorySnapshot(player.uuid)
        savedData.setDirty()

        ServerReviveService.cancelSessionByTargetUuid(server, player.uuid)

        // Capture the live OfflineDownedEntity's CURRENT position/dimension BEFORE discarding!
        val liveBody = findLoadedEntity(server, player.uuid)
        val targetLevel = (liveBody?.level() as? ServerLevel)
            ?: findLevelById(server, record.dimensionId)
            ?: player.serverLevel()
        val targetX = liveBody?.x ?: record.x
        val targetY = liveBody?.y ?: record.y
        val targetZ = liveBody?.z ?: record.z

        // Phase 5.5: If the offline body was actively being carried at login time, transfer CarrySession
        // back to the reconnecting ServerPlayer BEFORE discarding the offline proxy entity!
        val transferredCarry = if (record.status == OfflineResolutionStatus.ACTIVE &&
            ServerCarryService.isEntityCarried(player.uuid)
        ) {
            ServerCarryService.transferCarriedBackToOnlinePlayer(server, player)
        } else {
            ServerCarryService.onEntityRemovedOrInvalid(server, player.uuid)
            false
        }

        discardEntityForOwner(server, player.uuid)

        // Always teleport player to the offline body's CURRENT moved coordinates/dimension (never stale logout spot!)
        if (record.status == OfflineResolutionStatus.ACTIVE || record.status == OfflineResolutionStatus.REVIVED_OFFLINE) {
            if (player.serverLevel() != targetLevel) {
                player.teleportTo(targetLevel, targetX, targetY, targetZ, player.yRot, player.xRot)
            } else {
                player.teleportTo(targetX, targetY, targetZ)
            }
        }

        when (record.status) {
            OfflineResolutionStatus.ACTIVE -> {
                val restored = player.getReviveState().copy(
                    stage = record.stage,
                    posture = liveBody?.downedPosture ?: record.posture,
                    bodyYaw = liveBody?.bodyYaw ?: record.bodyYaw,
                    remainingStageTicks = record.remainingTicks.coerceAtLeast(1),
                    maxStageTicks = record.maxTicks.coerceAtLeast(1),
                    incidentLog = record.incidentLog,
                    damageLedger = record.damageLedger
                )
                player.setReviveState(restored)
                player.health = record.health.coerceIn(1f, player.maxHealth)
                DownedPhysicsHelper.syncPoseAndDimensions(player, true)
                ReviveNetwork.syncToTrackingAndSelf(player, restored)
                if (transferredCarry) {
                    ReviveMod.LOGGER.info("Transferred active CarrySession seamlessly back to reconnecting player {}.", player.gameProfile.name)
                }
            }

            OfflineResolutionStatus.REVIVED_OFFLINE -> {
                val revivedState = PlayerReviveState.initial().copy(
                    trauma = record.traumaOnRevive
                )
                player.setReviveState(revivedState)
                val targetHp = if (record.revivedHealth > 0f) record.revivedHealth else 6f
                player.health = targetHp.coerceIn(1f, player.maxHealth)
                TraumaAttributeHandler.syncPlayerTraumaModifiers(player, revivedState.trauma, ReviveServerConfig.toConfigData())
                DownedPhysicsHelper.restoreStandingImmediately(player)
                ReviveNetwork.syncToTrackingAndSelf(player, revivedState)
            }

            OfflineResolutionStatus.DIED_OFFLINE -> {
                val resetState = PlayerReviveState.initial()
                player.setReviveState(resetState)
                DownedPhysicsHelper.restoreStandingImmediately(player)
                ReviveNetwork.syncToTrackingAndSelf(player, resetState)

                // Defer by 1 server tick so vanilla login packet flushing & gameMode sync complete cleanly!
                val uuid = player.uuid
                server.execute {
                    val livePlayer = server.playerList.getPlayer(uuid) ?: return@execute
                    if (record.inventoryDroppedOffline) {
                        livePlayer.inventory.clearContent()
                    }
                    sendPrivateOfflineDeathNotice(livePlayer, record.incidentLog)
                    pendingOfflineDeaths.add(uuid)
                    suppressedDeathMessages.add(uuid)
                    try {
                        livePlayer.kill()
                    } finally {
                        pendingOfflineDeaths.remove(uuid)
                        suppressedDeathMessages.remove(uuid)
                    }
                }
            }
        }
    }

    fun onServerStopping(server: MinecraftServer) {
        val savedData = OfflineDownedSavedData.get(server)
        if (savedData.manager.activeRecords().isNotEmpty()) {
            savedData.setDirty()
        }
        clearRuntimeCaches()
    }

    fun clearRuntimeCaches() {
        loadedEntities.clear()
        pendingOfflineDeaths.clear()
        suppressedDeathMessages.clear()
        tickCounter = 0L
    }

    private fun handleOfflineDeath(
        server: MinecraftServer,
        savedData: OfflineDownedSavedData,
        record: OfflineDownedRecord,
        culpritPlayer: ServerPlayer?,
        config: org.ian.revivemod.common.config.ReviveConfigData
    ) {
        ServerReviveService.cancelSessionByTargetUuid(server, record.playerUuid)
        ServerCarryService.onEntityRemovedOrInvalid(server, record.playerUuid)

        val body = findLoadedEntity(server, record.playerUuid)
        val dropX = body?.x ?: record.x
        val dropY = body?.y ?: record.y
        val dropZ = body?.z ?: record.z
        val level = (body?.level() as? ServerLevel) ?: findLevelById(server, record.dimensionId)

        // Drop captured player inventory into native PlayerCorpseEntity (or loose items if corpse disabled), respecting keepInventory
        if (level != null && !level.gameRules.getBoolean(GameRules.RULE_KEEPINVENTORY)) {
            val invList = savedData.consumeInventorySnapshot(record.playerUuid)
            if (invList != null) {
                val stacks = parseSavedInventoryStacks(level, invList)
                val profile = body?.getOwnerResolvableProfile()?.gameProfile() ?: GameProfile(record.playerUuid, record.playerName)
                val spawnedCorpse = ServerCorpseService.trySpawnCorpseForOfflineDeath(
                    level = level,
                    profile = profile,
                    x = dropX,
                    y = dropY,
                    z = dropZ,
                    posture = record.posture,
                    bodyYaw = record.bodyYaw,
                    incidentLog = record.incidentLog,
                    deathCauseSummary = record.incidentLog.resolveFinalCulprit() ?: "Offline Death",
                    drops = stacks,
                    entityScale = body?.entityScale ?: record.entityScale
                )
                if (!spawnedCorpse) {
                    dropSavedInventoryAt(level, invList, dropX, dropY, dropZ)
                }
                savedData.manager.markInventoryDroppedOffline(record.playerUuid)
            }
        } else {
            savedData.consumeInventorySnapshot(record.playerUuid)
        }

        discardEntityForOwner(server, record.playerUuid)
        savedData.setDirty()

        ReviveChatBroadcaster.broadcastOfflineFinalDeath(
            server = server,
            victimName = record.playerName,
            dimensionId = record.dimensionId,
            x = dropX,
            y = dropY,
            z = dropZ,
            incidentLog = record.incidentLog,
            culpritPlayer = culpritPlayer,
            config = config
        )
    }

    private fun parseSavedInventoryStacks(level: ServerLevel, invList: ListTag): List<ItemStack> {
        val registries = level.registryAccess()
        val out = ArrayList<ItemStack>(invList.size)
        for (i in 0 until invList.size) {
            val stack = ItemStack.parseOptional(registries, invList.getCompound(i))
            if (!stack.isEmpty) out.add(stack)
        }
        return out
    }

    private fun dropSavedInventoryAt(level: ServerLevel, invList: ListTag, x: Double, y: Double, z: Double) {
        val registries = level.registryAccess()
        for (i in 0 until invList.size) {
            val itemTag = invList.getCompound(i)
            val stack = ItemStack.parseOptional(registries, itemTag)
            if (stack.isEmpty) continue
            val vx = (level.random.nextDouble() - 0.5) * 0.22
            val vy = 0.16 + level.random.nextDouble() * 0.12
            val vz = (level.random.nextDouble() - 0.5) * 0.22
            val drop = ItemEntity(level, x, y + 0.35, z, stack, vx, vy, vz)
            drop.setDefaultPickUpDelay()
            level.addFreshEntity(drop)
        }
    }

    private fun sendPrivateOfflineDeathNotice(player: ServerPlayer, log: DownedIncidentLog) {
        val culprit = log.resolveFinalCulprit()
        val msg = if (culprit != null) {
            Component.translatable("revivemod.chat.offline_death_notice_by", culprit)
        } else {
            Component.translatable("revivemod.chat.offline_death_notice_bleedout")
        }.withStyle(ChatFormatting.RED)

        val hover = ReviveChatBroadcaster.buildTimelineTooltip(log)
        msg.withStyle { style ->
            style.withHoverEvent(HoverEvent(HoverEvent.Action.SHOW_TEXT, hover))
        }
        player.sendSystemMessage(msg)
    }

    private fun discardEntityForOwner(server: MinecraftServer, ownerUuid: UUID) {
        val found = findLoadedEntity(server, ownerUuid)
        found?.discard()
        loadedEntities.remove(ownerUuid)
    }

    private fun findLevelById(server: MinecraftServer, dimensionId: String): ServerLevel? =
        server.allLevels.firstOrNull { it.dimension().location().toString() == dimensionId }

    private fun transferNearbyMobAggro(level: ServerLevel, player: ServerPlayer, body: OfflineDownedEntity) {
        val nearbyMobs = level.getEntitiesOfClass(Mob::class.java, player.boundingBox.inflate(32.0))
        for (mob in nearbyMobs) {
            if (mob.target == player) {
                mob.target = body
            }
            val brain = mob.brain
            if (brain.hasMemoryValue(MemoryModuleType.ATTACK_TARGET) &&
                brain.getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null) == player
            ) {
                brain.setMemory(MemoryModuleType.ATTACK_TARGET, body)
            }
        }
    }
}
