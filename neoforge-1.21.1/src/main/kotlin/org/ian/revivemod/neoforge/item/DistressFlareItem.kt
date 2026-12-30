package org.ian.revivemod.neoforge.item

import net.minecraft.ChatFormatting
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.TagKey
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.level.Level
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.flare.ServerFlareService

/**
 * Custom item tags used by ReviveMod gameplay rules.
 */
object ReviveItemTags {
    /** Items tagged here can be used even while downed in `LIGHT` or `MEDIUM` (blocked in `SEVERE`). */
    val USABLE_WHILE_DOWNED: TagKey<Item> =
        TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "usable_while_downed"))
}

/**
 * Emergency Distress Flare (`revivemod:distress_flare`):
 * - Usable while standing OR while downed in `LIGHT` / `MEDIUM` (blocked in unconscious `SEVERE`).
 * - Fires a crimson luminous signal beam rising up to +500 blocks and visible up to 1000 blocks away.
 */
class DistressFlareItem(properties: Properties) : Item(properties) {

    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
        val stack = player.getItemInHand(hand)
        val state = player.getReviveState()
        if (state.stage == DownedStage.SEVERE) {
            return InteractionResultHolder.fail(stack)
        }

        if (!level.isClientSide && player is ServerPlayer) {
            val config = ReviveServerConfig.toConfigData()
            if (!config.enableDistressFlare) {
                player.displayClientMessage(
                    Component.translatable("revivemod.flare.disabled").withStyle(ChatFormatting.RED),
                    true
                )
                return InteractionResultHolder.fail(stack)
            }

            val firedMode = ServerFlareService.fireFlare(player)
            if (firedMode == null) {
                return InteractionResultHolder.fail(stack)
            }
            if (!player.abilities.instabuild) {
                stack.shrink(1)
            }
            player.cooldowns.addCooldown(this, 30)
        }

        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide)
    }

    override fun appendHoverText(
        stack: ItemStack,
        context: TooltipContext,
        tooltip: MutableList<Component>,
        flag: TooltipFlag
    ) {
        tooltip.add(Component.translatable("item.revivemod.distress_flare.tooltip_1").withStyle(ChatFormatting.RED))
        tooltip.add(Component.translatable("item.revivemod.distress_flare.tooltip_2").withStyle(ChatFormatting.GRAY))
        tooltip.add(Component.translatable("item.revivemod.distress_flare.tooltip_3").withStyle(ChatFormatting.DARK_GRAY))
    }
}
