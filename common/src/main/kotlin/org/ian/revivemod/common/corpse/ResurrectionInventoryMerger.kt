package org.ian.revivemod.common.corpse

/**
 * Structured slot category inside a native `PlayerCorpseEntity`, mirroring the exact
 * player inventory layout + optional Curios slots + overflow extra drops.
 */
enum class CorpseSlotCategory(val serializedName: String) {
    ARMOR("armor"),
    OFFHAND("offhand"),
    HOTBAR("hotbar"),
    MAIN_INVENTORY("main_inventory"),
    CURIOS("curios"),
    EXTRA("extra");

    companion object {
        fun fromName(name: String): CorpseSlotCategory? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Canonical slot index layout inside `PlayerCorpseEntity`'s 72-slot container:
 * - `0..3`: Armor (0=HEAD, 1=CHEST, 2=LEGS, 3=FEET)
 * - `4`: Offhand
 * - `5..13`: Hotbar (9 slots -> player inv `0..8`)
 * - `14..40`: Main Inventory (27 slots -> player inv `9..35`)
 * - `41..52`: Curios dedicated drawer (12 slots)
 * - `53..71`: Extra / modded overflow drops (19 slots)
 */
object CorpseStructuredLayout {
    const val TOTAL_SLOTS: Int = 72

    const val ARMOR_START: Int = 0
    const val ARMOR_COUNT: Int = 4 // 0=HEAD, 1=CHEST, 2=LEGS, 3=FEET

    const val OFFHAND_SLOT: Int = 4

    const val HOTBAR_START: Int = 5
    const val HOTBAR_COUNT: Int = 9 // 5..13 -> player inventory 0..8
    const val HOTBAR_END: Int = HOTBAR_START + HOTBAR_COUNT - 1

    const val MAIN_START: Int = 14
    const val MAIN_COUNT: Int = 27 // 14..40 -> player inventory 9..35
    const val MAIN_END: Int = MAIN_START + MAIN_COUNT - 1

    const val CURIOS_START: Int = 41
    const val CURIOS_COUNT: Int = 12 // 41..52
    const val CURIOS_END: Int = CURIOS_START + CURIOS_COUNT - 1

    const val EXTRA_START: Int = 53
    const val EXTRA_COUNT: Int = 19 // 53..71
    const val EXTRA_END: Int = EXTRA_START + EXTRA_COUNT - 1

    fun categoryOf(corpseIndex: Int): CorpseSlotCategory = when (corpseIndex) {
        in ARMOR_START until (ARMOR_START + ARMOR_COUNT) -> CorpseSlotCategory.ARMOR
        OFFHAND_SLOT -> CorpseSlotCategory.OFFHAND
        in HOTBAR_START until (HOTBAR_START + HOTBAR_COUNT) -> CorpseSlotCategory.HOTBAR
        in MAIN_START until (MAIN_START + MAIN_COUNT) -> CorpseSlotCategory.MAIN_INVENTORY
        in CURIOS_START until (CURIOS_START + CURIOS_COUNT) -> CorpseSlotCategory.CURIOS
        else -> CorpseSlotCategory.EXTRA
    }

    fun playerHotbarToCorpseIndex(hotbarIdx: Int): Int = HOTBAR_START + hotbarIdx.coerceIn(0, HOTBAR_COUNT - 1)
    fun playerMainToCorpseIndex(mainIdx0To26: Int): Int = MAIN_START + mainIdx0To26.coerceIn(0, MAIN_COUNT - 1)
}

/**
 * Pure Kotlin representation of a stored corpse item mapped to its exact original slot.
 */
data class StoredCorpseItem<T>(
    val category: CorpseSlotCategory,
    val originalIndex: Int,
    val item: T,
    val curiosSlotId: String = ""
)

/**
 * Target slot chosen by [ResurrectionInventoryMerger] guaranteeing ZERO overwriting of existing items
 * carried by a Spectator player before resurrection.
 */
data class MergedItemPlacement<T>(
    val targetCategory: CorpseSlotCategory,
    val targetIndex: Int,
    val item: T,
    val curiosSlotId: String = "",
    val relocatedFromOccupiedSlot: Boolean = false
)

data class InventoryMergePlan<T>(
    val placements: List<MergedItemPlacement<T>>,
    val groundDrops: List<T>,
    val relocatedCount: Int
)

/**
 * Pure Kotlin safe inventory merger for GM3 -> Corpse resurrection:
 * - Restores each corpse item to its **EXACT** original slot (`ARMOR`, `OFFHAND`, `HOTBAR`, `MAIN_INVENTORY`, `CURIOS`)
 *   whenever that slot is currently empty.
 * - If the target slot is ALREADY OCCUPIED (e.g. an item the Spectator player was holding in hotbar slot 0),
 *   **NEVER overwrites** it — relocates the corpse item into the first free slot in `HOTBAR (0..8)` then
 *   `MAIN_INVENTORY (0..26)`, or into `groundDrops` if the entire inventory is full!
 */
object ResurrectionInventoryMerger {

    fun <T> computeMergePlan(
        corpseItems: List<StoredCorpseItem<T>>,
        occupiedArmorIndices: Set<Int> = emptySet(),
        offhandOccupied: Boolean = false,
        occupiedHotbarIndices: Set<Int> = emptySet(),
        occupiedMainIndices: Set<Int> = emptySet(),
        isCuriosSlotFree: (slotId: String, slotIndex: Int) -> Boolean = { _, _ -> false }
    ): InventoryMergePlan<T> {
        val usedArmor = occupiedArmorIndices.toMutableSet()
        var usedOffhand = offhandOccupied
        val usedHotbar = occupiedHotbarIndices.toMutableSet()
        val usedMain = occupiedMainIndices.toMutableSet()
        val usedCurios = HashSet<Pair<String, Int>>()

        val placements = mutableListOf<MergedItemPlacement<T>>()
        val deferred = mutableListOf<StoredCorpseItem<T>>()
        val groundDrops = mutableListOf<T>()
        var relocatedCount = 0

        // Pass 1: Place every item whose EXACT original slot is currently free
        for (entry in corpseItems) {
            val placedExact = when (entry.category) {
                CorpseSlotCategory.ARMOR -> {
                    val idx = entry.originalIndex
                    if (idx in 0 until CorpseStructuredLayout.ARMOR_COUNT && idx !in usedArmor) {
                        usedArmor += idx
                        placements += MergedItemPlacement(CorpseSlotCategory.ARMOR, idx, entry.item)
                        true
                    } else false
                }

                CorpseSlotCategory.OFFHAND -> {
                    if (!usedOffhand) {
                        usedOffhand = true
                        placements += MergedItemPlacement(CorpseSlotCategory.OFFHAND, 0, entry.item)
                        true
                    } else false
                }

                CorpseSlotCategory.HOTBAR -> {
                    val idx = entry.originalIndex
                    if (idx in 0 until CorpseStructuredLayout.HOTBAR_COUNT && idx !in usedHotbar) {
                        usedHotbar += idx
                        placements += MergedItemPlacement(CorpseSlotCategory.HOTBAR, idx, entry.item)
                        true
                    } else false
                }

                CorpseSlotCategory.MAIN_INVENTORY -> {
                    val idx = entry.originalIndex
                    if (idx in 0 until CorpseStructuredLayout.MAIN_COUNT && idx !in usedMain) {
                        usedMain += idx
                        placements += MergedItemPlacement(CorpseSlotCategory.MAIN_INVENTORY, idx, entry.item)
                        true
                    } else false
                }

                CorpseSlotCategory.CURIOS -> {
                    val key = entry.curiosSlotId to entry.originalIndex
                    if (entry.curiosSlotId.isNotBlank() &&
                        key !in usedCurios &&
                        isCuriosSlotFree(entry.curiosSlotId, entry.originalIndex)
                    ) {
                        usedCurios += key
                        placements += MergedItemPlacement(
                            CorpseSlotCategory.CURIOS,
                            entry.originalIndex,
                            entry.item,
                            curiosSlotId = entry.curiosSlotId
                        )
                        true
                    } else false
                }

                CorpseSlotCategory.EXTRA -> false
            }

            if (!placedExact) {
                deferred += entry
            }
        }

        // Pass 2: Relocate any colliding / extra items into the FIRST free hotbar or main inventory slot (never overwrite!)
        for (entry in deferred) {
            val freeHotbar = (0 until CorpseStructuredLayout.HOTBAR_COUNT).firstOrNull { it !in usedHotbar }
            if (freeHotbar != null) {
                usedHotbar += freeHotbar
                relocatedCount++
                placements += MergedItemPlacement(
                    targetCategory = CorpseSlotCategory.HOTBAR,
                    targetIndex = freeHotbar,
                    item = entry.item,
                    relocatedFromOccupiedSlot = true
                )
                continue
            }

            val freeMain = (0 until CorpseStructuredLayout.MAIN_COUNT).firstOrNull { it !in usedMain }
            if (freeMain != null) {
                usedMain += freeMain
                relocatedCount++
                placements += MergedItemPlacement(
                    targetCategory = CorpseSlotCategory.MAIN_INVENTORY,
                    targetIndex = freeMain,
                    item = entry.item,
                    relocatedFromOccupiedSlot = true
                )
                continue
            }

            // Inventory completely full -> drop safely at player's feet!
            relocatedCount++
            groundDrops += entry.item
        }

        return InventoryMergePlan(
            placements = placements,
            groundDrops = groundDrops,
            relocatedCount = relocatedCount
        )
    }
}
