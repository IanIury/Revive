package org.ian.revivemod.neoforge.item

import net.minecraft.ChatFormatting
import net.minecraft.core.Holder
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Equipable
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.level.Level
import org.ian.revivemod.neoforge.compat.CuriosCorpseCompat

/**
 * Life Vest (`revivemod:life_vest`):
 * - Equipable in vanilla CHEST armor slot (`Equipable`) AND in Curios `body` slot.
 * - Tagged `revivemod:usable_while_downed` so downed players in `LIGHT`/`MEDIUM` can equip it right-clicking!
 * - When inflated in water while downed, generates positive buoyancy bringing & keeping the player afloat even in `SEVERE`.
 */
class LifeVestItem(properties: Properties) : Item(properties), Equipable {

    override fun getEquipmentSlot(): EquipmentSlot = EquipmentSlot.CHEST

    override fun getEquipSound(): Holder<SoundEvent> = SoundEvents.ARMOR_EQUIP_LEATHER

    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> =
        swapWithEquipmentSlot(this, level, player, hand)

    override fun appendHoverText(
        stack: ItemStack,
        context: TooltipContext,
        tooltip: MutableList<Component>,
        flag: TooltipFlag
    ) {
        tooltip.add(Component.translatable("item.revivemod.life_vest.tooltip_1").withStyle(ChatFormatting.AQUA))
        tooltip.add(Component.translatable("item.revivemod.life_vest.tooltip_2").withStyle(ChatFormatting.GRAY))
    }
}

/**
 * Identification Dog Tag (`revivemod:dog_tag`):
 * - Equipable in Curios `necklace` / `charm` slots (or carried in inventory).
 * - Preserves the deceased player's identity legibly in corpse autopsy reports even at >= 75% skeletal decomposition.
 */
class DogTagItem(properties: Properties) : Item(properties) {
    override fun appendHoverText(
        stack: ItemStack,
        context: TooltipContext,
        tooltip: MutableList<Component>,
        flag: TooltipFlag
    ) {
        tooltip.add(Component.translatable("item.revivemod.dog_tag.tooltip_1").withStyle(ChatFormatting.AQUA))
        tooltip.add(Component.translatable("item.revivemod.dog_tag.tooltip_2").withStyle(ChatFormatting.GRAY))
    }
}

/**
 * Rescue Harness (`revivemod:rescue_harness`):
 * - Equipable in Curios `belt` / `back` slots (or held in offhand when Curios is absent).
 * - Distributes load evenly, cutting the `body_weight` slowdown penalty in half when carrying allies and corpses.
 */
class RescueHarnessItem(properties: Properties) : Item(properties) {
    override fun appendHoverText(
        stack: ItemStack,
        context: TooltipContext,
        tooltip: MutableList<Component>,
        flag: TooltipFlag
    ) {
        tooltip.add(Component.translatable("item.revivemod.rescue_harness.tooltip_1").withStyle(ChatFormatting.AQUA))
        tooltip.add(Component.translatable("item.revivemod.rescue_harness.tooltip_2").withStyle(ChatFormatting.GRAY))
    }
}

/**
 * Server- and client-safe equipment lookup helpers supporting BOTH vanilla slots and Curios slots seamlessly.
 */
object RpEquipmentHelper {
    fun hasLifeVestEquipped(player: Player): Boolean {
        val vest = ReviveItems.LIFE_VEST.get()
        if (player.getItemBySlot(EquipmentSlot.CHEST).`is`(vest)) return true
        return CuriosCorpseCompat.hasEquippedItem(player, vest)
    }

    fun hasRescueHarnessEquipped(player: Player): Boolean {
        val harness = ReviveItems.RESCUE_HARNESS.get()
        if (player.offhandItem.`is`(harness)) return true
        return CuriosCorpseCompat.hasEquippedItem(player, harness)
    }

    fun hasDogTag(player: Player): Boolean {
        val tag = ReviveItems.DOG_TAG.get()
        if (CuriosCorpseCompat.hasEquippedItem(player, tag)) return true
        for (i in 0 until player.inventory.containerSize) {
            if (player.inventory.getItem(i).`is`(tag)) return true
        }
        return false
    }
}
