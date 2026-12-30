package org.ian.revivemod.neoforge.item

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.level.Level
import org.ian.revivemod.neoforge.bridge.ReviveClientBridge

/**
 * In-game First Aid Manual item ("Manual de Primeiros Socorros").
 * Right-clicking opens the clean 3-tab [org.ian.revivemod.neoforge.client.MedicalManualScreen]
 * displaying live player traumas, a dynamic catalog from `TraumaRegistry`, and a survival guide.
 */
class MedicalManualItem(properties: Properties) : Item(properties) {

    override fun use(level: Level, player: Player, usedHand: InteractionHand): InteractionResultHolder<ItemStack> {
        val stack = player.getItemInHand(usedHand)
        if (level.isClientSide) {
            ReviveClientBridge.INSTANCE.openMedicalManual()
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide)
    }

    override fun appendHoverText(
        stack: ItemStack,
        context: TooltipContext,
        tooltipComponents: MutableList<Component>,
        tooltipFlag: TooltipFlag
    ) {
        tooltipComponents.add(
            Component.translatable("item.revivemod.medical_manual.tooltip").withStyle(ChatFormatting.GRAY)
        )
    }
}
