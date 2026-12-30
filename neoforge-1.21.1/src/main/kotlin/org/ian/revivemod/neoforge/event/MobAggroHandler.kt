package org.ian.revivemod.neoforge.event

import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.ai.memory.MemoryModuleType
import net.minecraft.world.entity.player.Player
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.state.MobAggroPolicy
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity

/**
 * Enforces stage-based mob targeting rules (`mobsIgnoreLight`, `mobsIgnoreMedium`, `mobsIgnoreSevere`):
 * - Clears existing mob targets and AI Brain memories (`ATTACK_TARGET`, `NEAREST_VISIBLE_ATTACKABLE_PLAYER`,
 *   `ANGRY_AT`) when a player enters an ignored downed stage so mobs switch to other valid targets.
 * - Cancels new targeting attempts via [LivingChangeTargetEvent].
 */
object MobAggroHandler {
    private const val DEFAULT_CLEAR_RADIUS: Double = 48.0

    fun onLivingChangeTarget(event: LivingChangeTargetEvent) {
        val candidate = event.newAboutToBeSetTarget ?: return
        if (candidate.level().isClientSide) return

        val stage: DownedStage = when (candidate) {
            is org.ian.revivemod.neoforge.entity.GuardianRescuerEntity -> {
                event.newAboutToBeSetTarget = null
                event.isCanceled = true
                return
            }
            is Player -> {
                val state = candidate.getReviveState()
                if (!state.isDowned) return
                state.stage
            }
            is OfflineDownedEntity -> {
                if (!candidate.downedStage.isDowned) return
                candidate.downedStage
            }
            else -> return
        }

        val config = ReviveServerConfig.toConfigData()
        if (MobAggroPolicy.shouldMobsIgnore(stage, config)) {
            event.newAboutToBeSetTarget = null
            event.isCanceled = true
        }
    }

    /**
     * Scans nearby mobs around [player] and clears both standard `Mob.target` and `Brain` memories
     * whenever the player's current downed stage is configured to be ignored by mobs.
     */
    fun clearNearbyMobAggroIfIgnored(player: ServerPlayer, radius: Double = DEFAULT_CLEAR_RADIUS) {
        val state = player.getReviveState()
        if (!state.isDowned) return
        clearNearbyMobAggroAroundEntityIfIgnored(player, state.stage, radius)
    }

    fun clearNearbyMobAggroAroundEntityIfIgnored(
        target: LivingEntity,
        stage: DownedStage,
        radius: Double = DEFAULT_CLEAR_RADIUS
    ) {
        if (!stage.isDowned) return
        val config = ReviveServerConfig.toConfigData()
        if (!MobAggroPolicy.shouldMobsIgnore(stage, config)) return

        val level = target.level() as? ServerLevel ?: return
        val searchBox = target.boundingBox.inflate(radius)
        val nearbyMobs = level.getEntitiesOfClass(Mob::class.java, searchBox)

        for (mob in nearbyMobs) {
            if (mob.target == target) {
                mob.target = null
            }
            if (mob.lastHurtByMob == target) {
                mob.lastHurtByMob = null
            }
            if (mob is NeutralMob && mob.persistentAngerTarget == target.uuid) {
                mob.stopBeingAngry()
            }

            // Clear AI Brain memories (Piglins, Wardens, Hoglins, Zoglins, etc.)
            val brain = mob.brain
            if (brain.hasMemoryValue(MemoryModuleType.ATTACK_TARGET) &&
                brain.getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null) == target
            ) {
                brain.eraseMemory(MemoryModuleType.ATTACK_TARGET)
            }
            if (brain.hasMemoryValue(MemoryModuleType.NEAREST_VISIBLE_ATTACKABLE_PLAYER) &&
                brain.getMemory(MemoryModuleType.NEAREST_VISIBLE_ATTACKABLE_PLAYER).orElse(null) == target
            ) {
                brain.eraseMemory(MemoryModuleType.NEAREST_VISIBLE_ATTACKABLE_PLAYER)
            }
            if (brain.hasMemoryValue(MemoryModuleType.ANGRY_AT) &&
                brain.getMemory(MemoryModuleType.ANGRY_AT).orElse(null) == target.uuid
            ) {
                brain.eraseMemory(MemoryModuleType.ANGRY_AT)
            }
        }
    }
}
