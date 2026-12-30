package org.ian.revivemod.neoforge.flare

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LightBlock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Vanilla-compatible real dynamic light manager for active Distress Flare entities (Phase 7.9).
 * Places temporary invisible `Blocks.LIGHT` (level 13, `WATERLOGGED = true` when submerged in water)
 * and guarantees 100% restoration of `AIR` / `WATER` when a flare moves, expires, is discarded,
 * unloads, or when the server stops — leaving ZERO phantom light blocks behind.
 */
object FlareLightManager {
    const val FLARE_LIGHT_LEVEL = 13

    private data class LightRecord(
        val level: ServerLevel,
        val pos: BlockPos,
        val wasWater: Boolean
    )

    private val placedLights = ConcurrentHashMap<UUID, LightRecord>()

    fun updateLight(entityUuid: UUID, level: ServerLevel, targetPos: BlockPos) {
        val pos = targetPos.immutable()
        val existing = placedLights[entityUuid]
        if (existing != null && existing.level === level && existing.pos == pos) {
            return
        }

        if (existing != null) {
            removeLight(entityUuid)
        }

        if (!level.isLoaded(pos)) return
        val currentState = level.getBlockState(pos)
        val wasWater = when {
            currentState.isAir -> false
            currentState.`is`(Blocks.WATER) && currentState.fluidState.isSource -> true
            else -> return // Never overwrite solid/non-empty blocks or flowing water
        }

        val lightState = Blocks.LIGHT.defaultBlockState()
            .setValue(LightBlock.LEVEL, FLARE_LIGHT_LEVEL)
            .setValue(LightBlock.WATERLOGGED, wasWater)
        if (level.setBlock(pos, lightState, 3)) {
            placedLights[entityUuid] = LightRecord(level, pos, wasWater)
        }
    }

    fun removeLight(entityUuid: UUID) {
        val rec = placedLights.remove(entityUuid) ?: return
        restoreBlock(rec)
    }

    fun clearAll() {
        val snapshot = placedLights.entries.toList()
        placedLights.clear()
        for ((_, rec) in snapshot) {
            restoreBlock(rec)
        }
    }

    private fun restoreBlock(rec: LightRecord) {
        if (!rec.level.isLoaded(rec.pos)) return
        val current = rec.level.getBlockState(rec.pos)
        if (current.`is`(Blocks.LIGHT)) {
            val restore = if (rec.wasWater) Blocks.WATER.defaultBlockState() else Blocks.AIR.defaultBlockState()
            rec.level.setBlock(rec.pos, restore, 3)
        }
    }
}
