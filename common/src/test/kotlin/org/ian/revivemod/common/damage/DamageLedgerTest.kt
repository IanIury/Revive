package org.ian.revivemod.common.damage

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DamageLedgerTest {

    @Test
    fun `empty ledger returns OTHER as dominant category`() {
        assertEquals(DamageCategory.OTHER, DamageLedger.EMPTY.dominantCategory())
        assertTrue(DamageLedger.EMPTY.totalsByCategory().isEmpty())
    }

    @Test
    fun `accumulates damage by category and returns highest total`() {
        val ledger = DamageLedger.EMPTY
            .record(DamageCategory.PHYSICAL, 4.0, currentTick = 100L)
            .record(DamageCategory.FIRE, 3.5, currentTick = 110L)
            .record(DamageCategory.FIRE, 4.0, currentTick = 120L)
            .record(DamageCategory.POISON, 2.0, currentTick = 130L)

        assertEquals(DamageCategory.FIRE, ledger.dominantCategory(currentTick = 140L))
        val totals = ledger.totalsByCategory(currentTick = 140L)
        assertEquals(4.0, totals[DamageCategory.PHYSICAL]!!, 1e-6)
        assertEquals(7.5, totals[DamageCategory.FIRE]!!, 1e-6)
        assertEquals(2.0, totals[DamageCategory.POISON]!!, 1e-6)
    }

    @Test
    fun `prunes expired entries outside sliding window`() {
        val window = 100L
        val ledger = DamageLedger.EMPTY
            .record(DamageCategory.EXPLOSION, 15.0, currentTick = 10L, windowTicks = window)
            .record(DamageCategory.POISON, 4.0, currentTick = 150L, windowTicks = window)

        // At tick 150 with window 100, tick 10 is outside [50, 150]
        assertEquals(1, ledger.entries.size)
        assertEquals(DamageCategory.POISON, ledger.dominantCategory(currentTick = 150L, windowTicks = window))
    }

    @Test
    fun `breaks ties by most recent damage timestamp`() {
        val ledger = DamageLedger.EMPTY
            .record(DamageCategory.FALL, 8.0, currentTick = 100L)
            .record(DamageCategory.MAGIC, 8.0, currentTick = 120L)

        assertEquals(DamageCategory.MAGIC, ledger.dominantCategory(currentTick = 130L))
    }

    @Test
    fun `ignores non-positive and NaN damage amounts`() {
        val ledger = DamageLedger.EMPTY
            .record(DamageCategory.PHYSICAL, 0.0, currentTick = 10L)
            .record(DamageCategory.FIRE, -5.0, currentTick = 20L)
            .record(DamageCategory.MAGIC, Double.NaN, currentTick = 30L)

        assertTrue(ledger.isEmpty())
        assertEquals(DamageCategory.OTHER, ledger.dominantCategory())
    }

    @Test
    fun `caps ledger size to maxEntries keeping most recent`() {
        var ledger = DamageLedger.EMPTY
        for (i in 1..10) {
            ledger = ledger.record(
                category = if (i <= 5) DamageCategory.PHYSICAL else DamageCategory.POISON,
                amount = 2.0,
                currentTick = i.toLong(),
                windowTicks = 1000L,
                maxEntries = 4
            )
        }
        assertEquals(4, ledger.entries.size)
        assertEquals(DamageCategory.POISON, ledger.dominantCategory(currentTick = 10L, windowTicks = 1000L))
    }
}
