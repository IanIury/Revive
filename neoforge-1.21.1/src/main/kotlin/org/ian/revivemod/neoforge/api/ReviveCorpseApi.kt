package org.ian.revivemod.neoforge.api

import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameType
import net.neoforged.neoforge.common.NeoForge
import org.ian.revivemod.common.corpse.CorpseLifecycleManager
import org.ian.revivemod.common.corpse.CorpseSlotCategory
import org.ian.revivemod.common.corpse.CorpseStructuredLayout
import org.ian.revivemod.common.corpse.ResurrectionInventoryMerger
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.neoforge.api.event.CorpseResurrectPreEvent
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.attribute.getDownedHealthBonus
import org.ian.revivemod.neoforge.carry.ServerCarryService
import org.ian.revivemod.neoforge.compat.CuriosCorpseCompat
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.corpse.CorpseRegistrySavedData
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.network.ReviveNetwork
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.ian.revivemod.neoforge.sound.ReviveSounds
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Provider allowing Medical / Morgue / Environment addons to dynamically scale a corpse's decomposition rate
 * (`0.0` = frozen/preserved e.g. morgue table or freezer, `< 1.0` = slowed, `> 1.0` = accelerated).
 * Returning `null` leaves the rate unaffected.
 */
fun interface CorpseDecompositionRateProvider {
    fun getDecompositionRateMultiplier(corpse: PlayerCorpseEntity): Double?
}

enum class ResurrectionStatus {
    SUCCESS,
    CORPSE_INVALID,
    NOT_SPECTATOR,
    TOO_DECOMPOSED,
    CANCELED_BY_EVENT
}

data class ResurrectionResult(
    val status: ResurrectionStatus,
    val restoredItemsCount: Int = 0,
    val relocatedItemsCount: Int = 0,
    val groundDroppedCount: Int = 0,
    val stageEntered: DownedStage = DownedStage.ALIVE
) {
    val isSuccess: Boolean get() = status == ResurrectionStatus.SUCCESS
}

/**
 * Public API foundation for Medical / Resurrection addons to bring a Spectator (GM3) player back
 * into their physical [PlayerCorpseEntity] with exact slot restoration and zero item overwriting.
 */
object ReviveCorpseApi {

    private val decompositionRateProviders = CopyOnWriteArrayList<CorpseDecompositionRateProvider>()

    private val ARMOR_EQUIP_ORDER = listOf(
        EquipmentSlot.HEAD,
        EquipmentSlot.CHEST,
        EquipmentSlot.LEGS,
        EquipmentSlot.FEET
    )

    @JvmStatic
    fun registerDecompositionRateProvider(provider: CorpseDecompositionRateProvider) {
        decompositionRateProviders.add(provider)
    }

    @JvmStatic
    fun unregisterDecompositionRateProvider(provider: CorpseDecompositionRateProvider) {
        decompositionRateProviders.remove(provider)
    }

    /**
     * Resolves the combined decomposition aging rate for [corpse] (`0.0` = frozen, `1.0` = vanilla server config).
     */
    @JvmStatic
    fun resolveDecompositionRate(corpse: PlayerCorpseEntity): Double {
        if (corpse.freezeDecomposition) return 0.0
        var rate = 1.0
        for (provider in decompositionRateProviders) {
            val mult = provider.getDecompositionRateMultiplier(corpse) ?: continue
            rate *= mult.coerceAtLeast(0.0)
            if (rate <= 0.0) return 0.0
        }
        return rate
    }

    /**
     * Locks [corpse] for an active medical / surgical / autopsy procedure owned by [ownerId].
     * While locked, looting the corpse inventory and picking it up via Carry are blocked.
     */
    @JvmStatic
    fun lockCorpseForProcedure(corpse: PlayerCorpseEntity, ownerId: UUID): Boolean =
        corpse.lockForProcedure(ownerId)

    @JvmStatic
    @JvmOverloads
    fun unlockCorpse(corpse: PlayerCorpseEntity, ownerId: UUID? = null): Boolean =
        corpse.unlockForProcedure(ownerId)

    @JvmStatic
    fun isCorpseLocked(corpse: PlayerCorpseEntity): Boolean = corpse.isLockedForProcedure

    @JvmStatic
    fun getCorpseLockOwner(corpse: PlayerCorpseEntity): UUID? = corpse.procedureLockOwner

    /**
     * Resurrects [target] back into [corpse]:
     * 1. Fires [CorpseResurrectPreEvent] on `NeoForge.EVENT_BUS` (allowing cancellation and overriding
     *    `initialStage` / `bypassChecks`).
     * 2. Validates corpse is live/non-dissolving, target is in `GameType.SPECTATOR` (unless `bypassChecks`),
     *    and decomposition `< maxResurrectDecomposition` (default `0.75`, unless `bypassChecks`).
     * 3. Teleports [target] to [corpse]'s exact `(level, x, y, z, bodyYaw)` and switches to `GameType.SURVIVAL`.
     * 4. Runs [ResurrectionInventoryMerger] so every corpse item returns to its original slot (`Armor`, `Offhand`,
     *    `Hotbar`, `Main`, `Curios`) while **NEVER overwriting** any item the Spectator player already holds.
     * 5. Places [target] in `initialStage` (default `config.resurrectInitialStage` / `LIGHT`) with the corpse's
     *    exact posture/yaw and immediately discards [corpse] (NO dust dissolution!).
     */
    @JvmStatic
    @JvmOverloads
    fun resurrectPlayerFromCorpse(
        corpse: PlayerCorpseEntity,
        target: ServerPlayer,
        force: Boolean = false,
        executor: ServerPlayer? = null
    ): ResurrectionResult {
        if (!corpse.isAlive || corpse.isRemoved || corpse.isDissolving || corpse.isDiscarding) {
            return ResurrectionResult(ResurrectionStatus.CORPSE_INVALID)
        }
        val config = ReviveServerConfig.toConfigData()
        val preEvent = CorpseResurrectPreEvent(
            corpse = corpse,
            target = target,
            executor = executor,
            initialStage = config.resurrectInitialStage,
            bypassChecks = force
        )
        NeoForge.EVENT_BUS.post(preEvent)
        if (preEvent.isCanceled) {
            return ResurrectionResult(ResurrectionStatus.CANCELED_BY_EVENT)
        }

        val bypassChecks = preEvent.bypassChecks
        val initialStage = preEvent.initialStage
        if (!bypassChecks && target.gameMode.gameModeForPlayer != GameType.SPECTATOR) {
            return ResurrectionResult(ResurrectionStatus.NOT_SPECTATOR)
        }
        val decompProgress = CorpseLifecycleManager.resolveDecompositionProgress(corpse.corpseAgeTicks, config)
        if (!bypassChecks && !CorpseLifecycleManager.canResurrectAtDecomposition(decompProgress, config)) {
            return ResurrectionResult(ResurrectionStatus.TOO_DECOMPOSED)
        }

        val corpseLevel = corpse.level() as? ServerLevel
            ?: return ResurrectionResult(ResurrectionStatus.CORPSE_INVALID)
        val cx = corpse.x
        val cy = corpse.y
        val cz = corpse.z
        val cYaw = corpse.bodyYaw
        val cPosture = corpse.deathPosture
        val cEmbedded = corpse.embeddedProjectiles

        // Stop any carry session holding this corpse before consuming it
        ServerCarryService.onEntityRemovedOrInvalid(corpseLevel.server, corpse.uuid)

        // 1. Teleport target to corpse location and switch to SURVIVAL
        target.teleportTo(corpseLevel, cx, cy, cz, cYaw.toFloat(), 0f)
        target.setGameMode(GameType.SURVIVAL)
        target.deltaMovement = net.minecraft.world.phys.Vec3.ZERO
        target.fallDistance = 0f

        // 2. Inspect currently occupied slots on target (ZERO overwriting!)
        val occupiedArmor = mutableSetOf<Int>()
        for (i in 0 until CorpseStructuredLayout.ARMOR_COUNT) {
            if (!target.getItemBySlot(ARMOR_EQUIP_ORDER[i]).isEmpty) {
                occupiedArmor += i
            }
        }
        val offhandOccupied = !target.offhandItem.isEmpty
        val occupiedHotbar = (0 until CorpseStructuredLayout.HOTBAR_COUNT)
            .filter { !target.inventory.getItem(it).isEmpty }
            .toSet()
        val occupiedMain = (0 until CorpseStructuredLayout.MAIN_COUNT)
            .filter { !target.inventory.getItem(9 + it).isEmpty }
            .toSet()

        val corpseItems = corpse.extractStructuredItems()
        val mergePlan = ResurrectionInventoryMerger.computeMergePlan(
            corpseItems = corpseItems,
            occupiedArmorIndices = occupiedArmor,
            offhandOccupied = offhandOccupied,
            occupiedHotbarIndices = occupiedHotbar,
            occupiedMainIndices = occupiedMain,
            isCuriosSlotFree = { slotId, slotIdx ->
                CuriosCorpseCompat.isCuriosSlotFree(target, slotId, slotIdx)
            }
        )

        var restoredCount = 0
        var droppedCount = 0

        for (placement in mergePlan.placements) {
            val stack = placement.item.copy()
            if (stack.isEmpty) continue
            when (placement.targetCategory) {
                CorpseSlotCategory.ARMOR -> {
                    val slot = ARMOR_EQUIP_ORDER[placement.targetIndex.coerceIn(0, 3)]
                    target.setItemSlot(slot, stack)
                    restoredCount++
                }

                CorpseSlotCategory.OFFHAND -> {
                    target.setItemSlot(EquipmentSlot.OFFHAND, stack)
                    restoredCount++
                }

                CorpseSlotCategory.HOTBAR -> {
                    target.inventory.setItem(placement.targetIndex.coerceIn(0, 8), stack)
                    restoredCount++
                }

                CorpseSlotCategory.MAIN_INVENTORY -> {
                    target.inventory.setItem(9 + placement.targetIndex.coerceIn(0, 26), stack)
                    restoredCount++
                }

                CorpseSlotCategory.CURIOS -> {
                    if (CuriosCorpseCompat.tryRestoreCuriosItem(target, placement.curiosSlotId, placement.targetIndex, stack)) {
                        restoredCount++
                    } else if (target.inventory.add(stack)) {
                        restoredCount++
                    } else {
                        spawnDropAtFeet(corpseLevel, cx, cy, cz, stack)
                        droppedCount++
                    }
                }

                CorpseSlotCategory.EXTRA -> {
                    if (target.inventory.add(stack)) {
                        restoredCount++
                    } else {
                        spawnDropAtFeet(corpseLevel, cx, cy, cz, stack)
                        droppedCount++
                    }
                }
            }
        }

        for (overflow in mergePlan.groundDrops) {
            if (!overflow.isEmpty) {
                spawnDropAtFeet(corpseLevel, cx, cy, cz, overflow.copy())
                droppedCount++
            }
        }

        // Clear corpse inventory & remove from persistent registry, then discard immediately (NO dust dissolve!)
        corpse.inventory.clearContent()
        corpse.inventory.setChanged()
        val saved = CorpseRegistrySavedData.get(corpseLevel.server)
        if (saved.manager.removeRecord(corpse.uuid) != null) {
            saved.setDirty()
        }
        corpse.discardImmediatelyForResurrection()

        // 3. Place target in event-resolved initialStage (default LIGHT) or ALIVE
        val gameTime = corpseLevel.gameTime
        if (initialStage.isDowned) {
            val baseState = PlayerReviveState.initial().copy(
                posture = cPosture,
                bodyYaw = cYaw,
                embeddedProjectiles = cEmbedded
            )
            val forced = DownedStateMachine.forceStage(
                state = baseState,
                targetStage = initialStage,
                currentTick = gameTime,
                config = config,
                bodyYaw = cYaw
            )
            val resolvedPosture = DownedPhysicsHelper.resolveFitPostureAndPushOut(target, cPosture, cYaw)
            val finalState = forced.state.copy(
                posture = resolvedPosture,
                fall = org.ian.revivemod.common.model.FallTransitionState.NONE,
                embeddedProjectiles = cEmbedded
            )
            target.setReviveState(finalState)
            target.health = config.entryHealthFor(initialStage, target.getDownedHealthBonus()).coerceIn(1.0f, target.maxHealth)
            DownedPhysicsHelper.syncPoseAndDimensions(target, true)
            ReviveNetwork.syncToTrackingAndSelf(target, finalState)
        } else {
            val fresh = PlayerReviveState.initial()
            target.setReviveState(fresh)
            target.health = config.reviveHealthFor(DownedStage.LIGHT).coerceIn(1.0f, target.maxHealth)
            DownedPhysicsHelper.restoreStandingImmediately(target, cYaw.toFloat())
            ReviveNetwork.syncToTrackingAndSelf(target, fresh)
        }

        target.inventoryMenu.broadcastChanges()
        corpseLevel.playSound(
            null, cx, cy, cz,
            ReviveSounds.REVIVE_COMPLETE.get(), SoundSource.PLAYERS, 0.85f, 1.0f
        )

        return ResurrectionResult(
            status = ResurrectionStatus.SUCCESS,
            restoredItemsCount = restoredCount,
            relocatedItemsCount = mergePlan.relocatedCount,
            groundDroppedCount = droppedCount,
            stageEntered = initialStage
        )
    }

    private fun spawnDropAtFeet(level: ServerLevel, x: Double, y: Double, z: Double, stack: ItemStack) {
        val drop = ItemEntity(level, x, y + 0.25, z, stack)
        drop.setDefaultPickUpDelay()
        level.addFreshEntity(drop)
    }
}
