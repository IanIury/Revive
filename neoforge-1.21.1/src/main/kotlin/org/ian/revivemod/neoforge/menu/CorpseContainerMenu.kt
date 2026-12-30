package org.ian.revivemod.neoforge.menu

import net.minecraft.network.FriendlyByteBuf
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Container
import net.minecraft.world.SimpleContainer
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.ClickType
import net.minecraft.world.inventory.DataSlot
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ArmorItem
import net.minecraft.world.item.Equipable
import net.minecraft.world.item.ItemStack
import org.ian.revivemod.common.corpse.CorpseStructuredLayout
import org.ian.revivemod.neoforge.bridge.ReviveClientBridge
import org.ian.revivemod.neoforge.compat.CuriosCorpseCompat
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity

/**
 * Fixed-coordinate (`final x, y`) corpse slot that NEVER mutates `Slot.x` or `Slot.y`.
 * Visibility for expandable Curios drawer and Extras tab is controlled purely via [isActive].
 * Supports configurable item deposit (`allowCorpseItemDeposit`) with armor-slot validation and anti-dupe guards.
 */
class CorpseFixedSlot(
    container: Container,
    slotIndex: Int,
    fixedX: Int,
    fixedY: Int,
    private val activePredicate: () -> Boolean = { true },
    private val placeValidator: (ItemStack) -> Boolean = { false }
) : Slot(container, slotIndex, fixedX, fixedY) {

    override fun mayPlace(stack: ItemStack): Boolean = isActive && placeValidator(stack)

    override fun isActive(): Boolean = activePredicate()
}

/**
 * Server-authoritative structured container menu for [PlayerCorpseEntity] (Phase 5.95):
 * - Left panel: Armor (4 slots: Head/Chest/Legs/Feet) + Offhand (1 slot)
 * - Center panel: Corpse Main (3x9) + visual gap + Corpse Hotbar (1x9), or Extras tab (slots 53..71) when toggled
 * - Side expandable drawer (only when Curios is loaded & items stored): Curios (2x6, slots 41..52)
 * - Bottom center: Player Inventory (3x9 + 1x9 Hotbar)
 * - Strictly immutable `Slot.x` / `Slot.y` coordinates (zero `IllegalAccessError`!)
 * - Server-authoritative `"Pegar Tudo"` restoring armor, offhand, and Curios when empty
 */
class CorpseContainerMenu : AbstractContainerMenu {
    val corpseEntityId: Int
    val corpseEntity: PlayerCorpseEntity?
    private val corpseContainer: Container

    var curiosDrawerOpen: Boolean = false
        private set

    var showExtrasTab: Boolean = false
        private set

    private val isClientSideMenu: Boolean

    constructor(containerId: Int, playerInv: Inventory, corpse: PlayerCorpseEntity) : super(
        ReviveMenus.CORPSE_MENU.get(),
        containerId
    ) {
        this.corpseEntityId = corpse.id
        this.corpseEntity = corpse
        this.corpseContainer = corpse.inventory
        this.isClientSideMenu = playerInv.player.level().isClientSide
        setupSlots(playerInv)
    }

    constructor(containerId: Int, playerInv: Inventory, buf: FriendlyByteBuf) : super(
        ReviveMenus.CORPSE_MENU.get(),
        containerId
    ) {
        val entityId = buf.readInt()
        this.corpseEntityId = entityId
        val resolved = playerInv.player.level().getEntity(entityId) as? PlayerCorpseEntity
        this.corpseEntity = resolved
        this.corpseContainer = resolved?.inventory ?: SimpleContainer(PlayerCorpseEntity.CORPSE_SLOT_COUNT)
        this.isClientSideMenu = playerInv.player.level().isClientSide
        setupSlots(playerInv)
    }

    private fun canDepositIntoCorpse(): Boolean {
        val entity = corpseEntity ?: return false
        if (entity.isDiscarding || entity.isDissolving || entity.isRemoved || !entity.isAlive || entity.isLockedForProcedure) {
            return false
        }
        val cfg = if (isClientSideMenu) {
            ReviveClientBridge.INSTANCE.getClientSyncedConfig()
        } else {
            ReviveServerConfig.toConfigData()
        }
        return cfg.allowCorpseItemDeposit
    }

    private fun isValidForArmorSlot(stack: ItemStack, expected: EquipmentSlot): Boolean {
        if (stack.isEmpty) return false
        val armor = stack.item as? ArmorItem
        if (armor != null && armor.equipmentSlot == expected) return true
        val equipable = Equipable.get(stack)
        return equipable != null && equipable.equipmentSlot == expected
    }

    private fun setupSlots(playerInv: Inventory) {
        // Sync view mode flags between server & client via DataSlots
        addDataSlot(object : DataSlot() {
            override fun get(): Int = if (curiosDrawerOpen) 1 else 0
            override fun set(value: Int) {
                curiosDrawerOpen = value != 0
            }
        })
        addDataSlot(object : DataSlot() {
            override fun get(): Int = if (showExtrasTab) 1 else 0
            override fun set(value: Int) {
                showExtrasTab = value != 0
            }
        })

        // 1. Armor (slots 0..3: Head, Chest, Legs, Feet) + Offhand (slot 4) — always visible
        val armorSlots = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
        for (i in 0 until CorpseStructuredLayout.ARMOR_COUNT) {
            val expectedSlot = armorSlots[i]
            addSlot(
                CorpseFixedSlot(
                    container = corpseContainer,
                    slotIndex = CorpseStructuredLayout.ARMOR_START + i,
                    fixedX = ARMOR_X + i * 18,
                    fixedY = ARMOR_Y,
                    placeValidator = { stack -> canDepositIntoCorpse() && isValidForArmorSlot(stack, expectedSlot) }
                )
            )
        }
        addSlot(
            CorpseFixedSlot(
                container = corpseContainer,
                slotIndex = CorpseStructuredLayout.OFFHAND_SLOT,
                fixedX = OFFHAND_X,
                fixedY = ARMOR_Y,
                placeValidator = { canDepositIntoCorpse() }
            )
        )

        // 2. Corpse Main 3x9 (slots 14..40) — active when !showExtrasTab
        for (row in 0 until 3) {
            for (col in 0 until 9) {
                val containerIdx = CorpseStructuredLayout.MAIN_START + row * 9 + col
                addSlot(
                    CorpseFixedSlot(
                        container = corpseContainer,
                        slotIndex = containerIdx,
                        fixedX = CORPSE_GRID_X + col * 18,
                        fixedY = CORPSE_MAIN_Y + row * 18,
                        activePredicate = { !showExtrasTab },
                        placeValidator = { canDepositIntoCorpse() }
                    )
                )
            }
        }

        // 3. Corpse Hotbar 1x9 (slots 5..13) — active when !showExtrasTab
        for (col in 0 until 9) {
            addSlot(
                CorpseFixedSlot(
                    container = corpseContainer,
                    slotIndex = CorpseStructuredLayout.HOTBAR_START + col,
                    fixedX = CORPSE_GRID_X + col * 18,
                    fixedY = CORPSE_HOTBAR_Y,
                    activePredicate = { !showExtrasTab },
                    placeValidator = { canDepositIntoCorpse() }
                )
            )
        }

        // 4. Corpse Extra Drops (slots 53..71, up to 19 slots) — active only when showExtrasTab
        for (i in 0 until CorpseStructuredLayout.EXTRA_COUNT) {
            val row = i / 9
            val col = i % 9
            addSlot(
                CorpseFixedSlot(
                    container = corpseContainer,
                    slotIndex = CorpseStructuredLayout.EXTRA_START + i,
                    fixedX = CORPSE_GRID_X + col * 18,
                    fixedY = CORPSE_MAIN_Y + row * 18,
                    activePredicate = { showExtrasTab },
                    placeValidator = { canDepositIntoCorpse() }
                )
            )
        }

        // 5. Expandable Curios Drawer (slots 41..52, 2x6) — active only when curiosDrawerOpen
        for (i in 0 until CorpseStructuredLayout.CURIOS_COUNT) {
            val row = i / 2
            val col = i % 2
            addSlot(
                CorpseFixedSlot(
                    container = corpseContainer,
                    slotIndex = CorpseStructuredLayout.CURIOS_START + i,
                    fixedX = CURIOS_DRAWER_X + col * 18,
                    fixedY = CURIOS_DRAWER_Y + row * 18,
                    activePredicate = { curiosDrawerOpen },
                    placeValidator = { canDepositIntoCorpse() }
                )
            )
        }

        // 6. Player main inventory (3x9)
        for (row in 0 until 3) {
            for (col in 0 until 9) {
                addSlot(Slot(playerInv, col + row * 9 + 9, PLAYER_INV_X + col * 18, PLAYER_INV_Y + row * 18))
            }
        }

        // 7. Player hotbar (1x9)
        for (col in 0 until 9) {
            addSlot(Slot(playerInv, col, PLAYER_INV_X + col * 18, PLAYER_HOTBAR_Y))
        }
    }

    fun applyViewMode(curiosOpen: Boolean, extrasTab: Boolean) {
        val allowCurios = curiosOpen && CuriosCorpseCompat.isCuriosLoaded() && (corpseEntity?.hasCuriosStored == true)
        val allowExtras = extrasTab && (corpseEntity?.hasExtraDropsStored == true)
        if (curiosDrawerOpen != allowCurios || showExtrasTab != allowExtras) {
            curiosDrawerOpen = allowCurios
            showExtrasTab = allowExtras
            broadcastChanges()
        }
    }

    override fun stillValid(player: Player): Boolean {
        val entity = corpseEntity ?: return false
        return !entity.isDiscarding && !entity.isDissolving && entity.isAlive && !entity.isRemoved &&
            player.distanceToSqr(entity) <= 25.0
    }

    override fun clicked(slotId: Int, button: Int, clickType: ClickType, player: Player) {
        super.clicked(slotId, button, clickType, player)
        if (!player.level().isClientSide) {
            corpseEntity?.syncVisualEquipment()
        }
    }

    override fun quickMoveStack(player: Player, index: Int): ItemStack {
        val slot = slots.getOrNull(index) ?: return ItemStack.EMPTY
        if (!slot.hasItem() || !slot.isActive) return ItemStack.EMPTY
        val stackInSlot = slot.item
        val copy = stackInSlot.copy()

        if (index < CORPSE_MENU_SLOT_COUNT) {
            if (!moveItemStackTo(stackInSlot, CORPSE_MENU_SLOT_COUNT, slots.size, true)) {
                return ItemStack.EMPTY
            }
            slot.onQuickCraft(stackInSlot, copy)
        } else {
            if (!canDepositIntoCorpse()) return ItemStack.EMPTY
            // Try matching empty armor slot first (0..3), then corpse Main + Hotbar (menu slots 5..40)
            var moved = false
            val armorOrder = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
            for (i in 0 until 4) {
                if (isValidForArmorSlot(stackInSlot, armorOrder[i]) && !slots[i].hasItem()) {
                    if (moveItemStackTo(stackInSlot, i, i + 1, false)) {
                        moved = true
                        break
                    }
                }
            }
            if (!moved && !showExtrasTab) {
                moved = moveItemStackTo(stackInSlot, 5, 41, false)
            }
            if (!moved) return ItemStack.EMPTY
            slot.onQuickCraft(stackInSlot, copy)
        }

        if (stackInSlot.isEmpty) {
            slot.set(ItemStack.EMPTY)
        } else {
            slot.setChanged()
        }

        if (!player.level().isClientSide) {
            corpseEntity?.syncVisualEquipment()
            corpseEntity?.checkEmptyDespawn()
        }
        return copy
    }

    /**
     * Server-authoritative `"Pegar Tudo"`:
     * Restores armor into empty armor slots, offhand into empty offhand, Curios into empty Curios slots,
     * and everything else into player inventory without overwriting existing items.
     */
    fun transferAllToPlayer(player: ServerPlayer) {
        if (!stillValid(player)) return
        val corpse = corpseEntity ?: return

        // 1. Armor (slots 0..3)
        val armorSlots = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
        for (i in 0 until CorpseStructuredLayout.ARMOR_COUNT) {
            val containerIdx = CorpseStructuredLayout.ARMOR_START + i
            val stack = corpseContainer.getItem(containerIdx)
            if (stack.isEmpty) continue
            val equipSlot = (stack.item as? ArmorItem)?.equipmentSlot ?: armorSlots[i]
            if (player.getItemBySlot(equipSlot).isEmpty) {
                player.setItemSlot(equipSlot, stack.copy())
                corpseContainer.setItem(containerIdx, ItemStack.EMPTY)
                continue
            }
            transferToMainInventory(player, containerIdx, stack)
        }

        // 2. Offhand (slot 4)
        val offStack = corpseContainer.getItem(CorpseStructuredLayout.OFFHAND_SLOT)
        if (!offStack.isEmpty) {
            if (player.offhandItem.isEmpty) {
                player.setItemSlot(EquipmentSlot.OFFHAND, offStack.copy())
                corpseContainer.setItem(CorpseStructuredLayout.OFFHAND_SLOT, ItemStack.EMPTY)
            } else {
                transferToMainInventory(player, CorpseStructuredLayout.OFFHAND_SLOT, offStack)
            }
        }

        // 3. Curios (slots 41..52)
        for (offset in 0 until CorpseStructuredLayout.CURIOS_COUNT) {
            val containerIdx = CorpseStructuredLayout.CURIOS_START + offset
            val stack = corpseContainer.getItem(containerIdx)
            if (stack.isEmpty) continue
            val meta = corpse.getCuriosSlotMeta(offset)
            if (meta != null && CuriosCorpseCompat.tryRestoreCuriosItem(player, meta.slotIdentifier, meta.slotIndex, stack)) {
                corpseContainer.setItem(containerIdx, ItemStack.EMPTY)
            } else {
                transferToMainInventory(player, containerIdx, stack)
            }
        }

        // 4. Hotbar (5..13), Main (14..40), Extras (53..71)
        val remainingRanges = listOf(
            CorpseStructuredLayout.HOTBAR_START..CorpseStructuredLayout.HOTBAR_END,
            CorpseStructuredLayout.MAIN_START..CorpseStructuredLayout.MAIN_END,
            CorpseStructuredLayout.EXTRA_START..CorpseStructuredLayout.EXTRA_END
        )
        for (range in remainingRanges) {
            for (idx in range) {
                val stack = corpseContainer.getItem(idx)
                if (stack.isEmpty) continue
                transferToMainInventory(player, idx, stack)
            }
        }

        corpseContainer.setChanged()
        broadcastChanges()
        corpse.syncVisualEquipment()
        corpse.checkEmptyDespawn()
    }

    private fun transferToMainInventory(player: ServerPlayer, containerIdx: Int, original: ItemStack) {
        val working = original.copy()
        if (player.inventory.add(working)) {
            corpseContainer.setItem(containerIdx, ItemStack.EMPTY)
        } else if (working.count != original.count) {
            corpseContainer.setItem(containerIdx, working)
        }
    }

    override fun removed(player: Player) {
        super.removed(player)
        if (!player.level().isClientSide) {
            val corpse = corpseEntity
            if (corpse != null && !corpse.isDiscarding && !corpse.isDissolving && !corpse.isRemoved) {
                corpse.syncVisualEquipment()
                corpse.checkEmptyDespawn()
            }
        }
    }

    companion object {
        // Total corpse menu slots before player inventory:
        // 4 armor + 1 offhand + 27 main + 9 hotbar + 19 extras + 12 curios = 72
        const val CORPSE_MENU_SLOT_COUNT = CorpseStructuredLayout.TOTAL_SLOTS

        // Left column (Armor + Offhand + Autopsy panel)
        const val ARMOR_X = 14
        const val ARMOR_Y = 30
        const val OFFHAND_X = 92

        // Center column (Corpse Main 3x9 + Hotbar 1x9 + Player Inv)
        const val CORPSE_GRID_X = 172
        const val CORPSE_MAIN_Y = 30
        const val CORPSE_HOTBAR_Y = 89

        const val PLAYER_INV_X = 172
        const val PLAYER_INV_Y = 128
        const val PLAYER_HOTBAR_Y = 187

        // Expandable Curios Side Drawer (right wing outside main panel)
        const val CURIOS_DRAWER_X = 358
        const val CURIOS_DRAWER_Y = 42
    }
}
