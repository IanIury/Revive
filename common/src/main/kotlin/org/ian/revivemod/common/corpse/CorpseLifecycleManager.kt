package org.ian.revivemod.common.corpse

import org.ian.revivemod.common.config.ReviveConfigData
import java.util.UUID

/**
 * Lightweight persisted metadata describing a native `PlayerCorpseEntity` for lag-free anti-spam
 * tracking across loaded & unloaded chunks (`CorpseRegistrySavedData`).
 */
data class CorpseMetadataRecord(
    val corpseUuid: UUID,
    val ownerUuid: UUID,
    val createdAtTick: Long,
    val dimensionId: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val hasItems: Boolean,
    val dominantItemSignature: String = "",
    val markedForRemoval: Boolean = false,
    val dropItemsOnRemoval: Boolean = false
)

/**
 * Action plan produced when registering or emptying a corpse under anti-spam policies.
 */
data class CorpseCleanupPlan(
    val removeWithoutDrop: List<UUID> = emptyList(),
    val removeAndDropItems: List<UUID> = emptyList()
) {
    val hasAny: Boolean get() = removeWithoutDrop.isNotEmpty() || removeAndDropItems.isNotEmpty()
}

/**
 * Pure Kotlin lifecycle & intelligent anti-spam manager for native player corpses (Phase 5.8):
 * - Minecraft-day decomposition clock (`1 MC day = 24,000 ticks = 20 minutes`):
 *   - Corpses WITH items: never despawn naturally by default (`corpseWithItemsDespawnDays = 0.0`).
 *   - Corpses WITHOUT items: remain in-world decaying across `corpseFullDecompositionDays` (default `3.0` days)
 *     plus `emptyCorpseDespawnAfterSkeletonDays` (default `2.0` days after reaching 100% skeleton).
 * - Per-player empty corpse cap (`maxEmptyCorpsesPerPlayer`, default `2`).
 * - Item-frequency duplicate spam protection (`corpseDuplicateItemThreshold`, default `5` corpses with the
 *   same dominant item signature -> removes oldest matching corpse and drops its items safely on the ground).
 */
object CorpseLifecycleManager {
    const val TICKS_PER_MC_DAY: Long = 24_000L

    /**
     * Phase 5.95: Empty-inventory deaths spawn native corpses whenever native corpses are enabled
     * (unless the server explicitly enables `corpseDespawnWhenEmpty = true` AND sets `maxEmptyCorpsesPerPlayer = 0`).
     * Empty corpses are governed by `maxEmptyCorpsesPerPlayer` + dust dissolution!
     */
    fun shouldAllowEmptyCorpseSpawn(config: ReviveConfigData): Boolean =
        config.enableNativeCorpse && (!config.corpseDespawnWhenEmpty || config.maxEmptyCorpsesPerPlayer > 0)

    fun canResurrectAtDecomposition(decompositionProgress: Double, config: ReviveConfigData): Boolean =
        decompositionProgress.coerceIn(0.0, 1.0) < config.maxResurrectDecomposition.coerceIn(0.05, 1.01)

    fun fullDecompositionTicks(config: ReviveConfigData): Long {
        if (!config.enableCorpseDecomposition) return 0L
        return if (config.corpseFullDecompositionDays > 0.0) {
            (config.corpseFullDecompositionDays * TICKS_PER_MC_DAY).toLong().coerceAtLeast(1L)
        } else {
            (config.corpseFullDecompositionMinutes.toLong().coerceAtLeast(1L)) * CorpseDecompositionCalculator.TICKS_PER_MINUTE
        }
    }

    fun resolveDecompositionProgress(ageTicks: Long, config: ReviveConfigData): Double {
        if (!config.enableCorpseDecomposition) return 0.0
        val fullTicks = fullDecompositionTicks(config)
        if (fullTicks <= 0L) return 0.0
        return (ageTicks.coerceAtLeast(0L).toDouble() / fullTicks.toDouble()).coerceIn(0.0, 1.0)
    }

    fun resolveDecompositionStage(ageTicks: Long, config: ReviveConfigData): DecompositionStage =
        DecompositionStage.fromProgress(resolveDecompositionProgress(ageTicks, config))

    fun shouldDespawn(ageTicks: Long, hasItems: Boolean, config: ReviveConfigData): Boolean {
        val safeAge = ageTicks.coerceAtLeast(0L)
        if (hasItems) {
            if (config.corpseWithItemsDespawnDays <= 0.0) return false
            val limit = (config.corpseWithItemsDespawnDays * TICKS_PER_MC_DAY).toLong()
            return limit > 0L && safeAge >= limit
        }

        // Empty corpse:
        if (config.corpseDespawnWhenEmpty) return true
        if (config.emptyCorpseDespawnAfterSkeletonDays <= 0.0) return false

        val decompTicks = if (config.enableCorpseDecomposition) fullDecompositionTicks(config) else 0L
        val postSkeletonTicks = (config.emptyCorpseDespawnAfterSkeletonDays * TICKS_PER_MC_DAY).toLong()
        return safeAge >= (decompTicks + postSkeletonTicks)
    }

    /**
     * Computes a canonical dominant item signature from `(itemId, count)` pairs so repeated spam deaths
     * with the same filler item (e.g. `1x minecraft:dirt`) share an identical signature.
     */
    fun computeDominantItemSignature(itemCounts: Map<String, Int>): String {
        if (itemCounts.isEmpty()) return ""
        val dominant = itemCounts.entries
            .filter { it.key.isNotBlank() && it.value > 0 }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .firstOrNull() ?: return ""
        return dominant.key
    }
}

/**
 * Stateful pure Kotlin corpse registry persisted via `CorpseRegistrySavedData`.
 */
class CorpseRegistryManager {
    private val records = LinkedHashMap<UUID, CorpseMetadataRecord>()

    fun putRecord(record: CorpseMetadataRecord) {
        records[record.corpseUuid] = record
    }

    fun getRecord(corpseUuid: UUID): CorpseMetadataRecord? = records[corpseUuid]

    fun allRecords(): List<CorpseMetadataRecord> = records.values.toList()

    fun removeRecord(corpseUuid: UUID): CorpseMetadataRecord? = records.remove(corpseUuid)

    fun updatePosition(corpseUuid: UUID, dimensionId: String, x: Double, y: Double, z: Double) {
        val existing = records[corpseUuid] ?: return
        records[corpseUuid] = existing.copy(dimensionId = dimensionId, x = x, y = y, z = z)
    }

    fun registerCorpseAndEvaluateCleanup(
        record: CorpseMetadataRecord,
        config: ReviveConfigData,
        loadedCorpseUuids: Set<UUID> = emptySet()
    ): CorpseCleanupPlan {
        records[record.corpseUuid] = record
        val removeNoDrop = mutableListOf<UUID>()
        val removeWithDrop = mutableListOf<UUID>()

        // 1. Cap empty corpses per player (`maxEmptyCorpsesPerPlayer`)
        if (!record.hasItems) {
            removeNoDrop += enforceEmptyLimitForOwner(record.ownerUuid, config)
        }

        // 2. Anti-abuse duplicate dominant item frequency (`corpseDuplicateItemThreshold`, default 5)
        val threshold = config.corpseDuplicateItemThreshold
        if (record.hasItems && threshold > 0 && record.dominantItemSignature.isNotBlank()) {
            val matching = records.values
                .filter { r ->
                    !r.markedForRemoval &&
                        r.ownerUuid == record.ownerUuid &&
                        r.hasItems &&
                        r.dominantItemSignature == record.dominantItemSignature &&
                        (config.corpseDuplicateCheckGlobal ||
                            r.corpseUuid == record.corpseUuid ||
                            r.corpseUuid in loadedCorpseUuids)
                }
                .sortedBy { it.createdAtTick }

            val excess = matching.size - threshold + 1
            if (matching.size >= threshold && excess > 0) {
                for (victim in matching.take(excess)) {
                    if (victim.corpseUuid == record.corpseUuid) continue
                    records[victim.corpseUuid] = victim.copy(markedForRemoval = true, dropItemsOnRemoval = true)
                    removeWithDrop += victim.corpseUuid
                }
            }
        }

        return CorpseCleanupPlan(removeNoDrop, removeWithDrop)
    }

    fun onCorpseEmptied(corpseUuid: UUID, config: ReviveConfigData): CorpseCleanupPlan {
        val existing = records[corpseUuid] ?: return CorpseCleanupPlan()
        if (!existing.hasItems) return CorpseCleanupPlan()
        records[corpseUuid] = existing.copy(hasItems = false, dominantItemSignature = "")
        val toRemove = enforceEmptyLimitForOwner(existing.ownerUuid, config)
        return CorpseCleanupPlan(removeWithoutDrop = toRemove)
    }

    private fun enforceEmptyLimitForOwner(ownerUuid: UUID, config: ReviveConfigData): List<UUID> {
        val maxEmpty = config.maxEmptyCorpsesPerPlayer
        if (maxEmpty <= 0) return emptyList()
        val empties = records.values
            .filter { !it.markedForRemoval && it.ownerUuid == ownerUuid && !it.hasItems }
            .sortedBy { it.createdAtTick }
        val excess = empties.size - maxEmpty
        if (excess <= 0) return emptyList()

        val removedIds = mutableListOf<UUID>()
        for (oldest in empties.take(excess)) {
            records[oldest.corpseUuid] = oldest.copy(markedForRemoval = true, dropItemsOnRemoval = false)
            removedIds += oldest.corpseUuid
        }
        return removedIds
    }

    fun clear() {
        records.clear()
    }
}
