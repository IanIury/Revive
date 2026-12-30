package org.ian.revivemod.common.damage

/**
 * Single recorded damage event inside a [DamageLedger].
 */
data class DamageEntry(
    val category: DamageCategory,
    val amount: Double,
    val timestampTicks: Long
) {
    init {
        require(amount >= 0.0) { "Damage amount must be non-negative, got $amount" }
    }
}

/**
 * Immutable ledger of recent damage events used to identify the dominant cause of injury.
 */
data class DamageLedger(
    val entries: List<DamageEntry> = emptyList()
) {
    /**
     * Records a damage event and prunes entries older than [windowTicks] (and caps total entries).
     * Zero or negative damage amounts are ignored.
     */
    fun record(
        category: DamageCategory,
        amount: Double,
        currentTick: Long,
        windowTicks: Long = DEFAULT_WINDOW_TICKS,
        maxEntries: Int = DEFAULT_MAX_ENTRIES
    ): DamageLedger {
        if (amount <= 0.0 || amount.isNaN() || amount.isInfinite()) {
            return prune(currentTick, windowTicks)
        }
        val pruned = pruneEntries(entries, currentTick, windowTicks)
        val updated = pruned + DamageEntry(category, amount, currentTick)
        val bounded = if (updated.size > maxEntries) {
            updated.takeLast(maxEntries)
        } else {
            updated
        }
        return DamageLedger(bounded)
    }

    /**
     * Returns a ledger retaining only entries within [windowTicks] of [currentTick].
     */
    fun prune(currentTick: Long, windowTicks: Long = DEFAULT_WINDOW_TICKS): DamageLedger {
        if (entries.isEmpty()) return this
        val filtered = pruneEntries(entries, currentTick, windowTicks)
        return if (filtered.size == entries.size) this else DamageLedger(filtered)
    }

    /**
     * Aggregates total damage per [DamageCategory], optionally filtered to the recent window.
     */
    fun totalsByCategory(
        currentTick: Long? = null,
        windowTicks: Long = DEFAULT_WINDOW_TICKS
    ): Map<DamageCategory, Double> {
        val relevant = if (currentTick != null) {
            pruneEntries(entries, currentTick, windowTicks)
        } else {
            entries
        }
        if (relevant.isEmpty()) return emptyMap()
        val totals = LinkedHashMap<DamageCategory, Double>()
        for (entry in relevant) {
            totals[entry.category] = (totals[entry.category] ?: 0.0) + entry.amount
        }
        return totals
    }

    /**
     * Returns the [DamageCategory] with the highest accumulated damage.
     * Ties are broken by the category with the most recent damage entry, then enum declaration order.
     * Returns [DamageCategory.OTHER] when no damage entries exist in the window.
     */
    fun dominantCategory(
        currentTick: Long? = null,
        windowTicks: Long = DEFAULT_WINDOW_TICKS
    ): DamageCategory {
        val relevant = if (currentTick != null) {
            pruneEntries(entries, currentTick, windowTicks)
        } else {
            entries
        }
        if (relevant.isEmpty()) return DamageCategory.OTHER

        val totals = HashMap<DamageCategory, Double>()
        val lastSeen = HashMap<DamageCategory, Long>()
        for (entry in relevant) {
            totals[entry.category] = (totals[entry.category] ?: 0.0) + entry.amount
            val previous = lastSeen[entry.category]
            if (previous == null || entry.timestampTicks > previous) {
                lastSeen[entry.category] = entry.timestampTicks
            }
        }

        return totals.entries
            .sortedWith(
                compareByDescending<Map.Entry<DamageCategory, Double>> { it.value }
                    .thenByDescending { lastSeen[it.key] ?: Long.MIN_VALUE }
                    .thenBy { it.key.ordinal }
            )
            .first()
            .key
    }

    fun isEmpty(): Boolean = entries.isEmpty()

    companion object {
        const val DEFAULT_WINDOW_TICKS: Long = 600L // 30 seconds
        const val DEFAULT_MAX_ENTRIES: Int = 64

        val EMPTY = DamageLedger(emptyList())

        private fun pruneEntries(
            entries: List<DamageEntry>,
            currentTick: Long,
            windowTicks: Long
        ): List<DamageEntry> {
            if (entries.isEmpty()) return emptyList()
            val minTick = currentTick - windowTicks.coerceAtLeast(0L)
            return entries.filter { it.timestampTicks >= minTick && it.timestampTicks <= currentTick }
        }
    }
}
