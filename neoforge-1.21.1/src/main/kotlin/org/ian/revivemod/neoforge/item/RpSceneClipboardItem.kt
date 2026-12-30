package org.ian.revivemod.neoforge.item

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.level.Level
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.network.ReviveNetwork
import org.ian.revivemod.neoforge.network.ServerAdminControlHandlers

/**
 * Phase 7.8: Creative/OP-only RP Scene Control Clipboard (`revivemod:rp_scene_clipboard`):
 * - Right-click downed player or `OfflineDownedEntity` -> opens `AdminDownedControlScreen`
 * - Right-click `PlayerCorpseEntity` -> opens `AdminCorpseControlScreen`
 * - Right-click in air -> raycasts up to 8 blocks for nearby player/offline/corpse to inspect
 * - Shift + Right-click in air -> opens `ReviveConfigScreen`
 * - Non-OP players receive a discreet access-denied message.
 */
class RpSceneClipboardItem(properties: Properties) : Item(properties) {

    override fun interactLivingEntity(
        stack: ItemStack,
        player: Player,
        interactionTarget: LivingEntity,
        usedHand: InteractionHand
    ): InteractionResult {
        if (usedHand != InteractionHand.MAIN_HAND) return InteractionResult.PASS
        if (player.level().isClientSide) return InteractionResult.SUCCESS
        val serverPlayer = player as? ServerPlayer ?: return InteractionResult.PASS
        if (!serverPlayer.hasPermissions(2)) {
            serverPlayer.displayClientMessage(
                Component.translatable("revivemod.clipboard.op_only").withStyle(ChatFormatting.RED),
                true
            )
            return InteractionResult.FAIL
        }

        return when (interactionTarget) {
            is ServerPlayer -> {
                ServerAdminControlHandlers.sendAdminDownedGuiTo(serverPlayer, interactionTarget)
                InteractionResult.CONSUME
            }
            is OfflineDownedEntity -> {
                ServerAdminControlHandlers.sendAdminDownedGuiTo(serverPlayer, interactionTarget)
                InteractionResult.CONSUME
            }
            is PlayerCorpseEntity -> {
                ServerAdminControlHandlers.sendAdminCorpseGuiTo(serverPlayer, interactionTarget)
                InteractionResult.CONSUME
            }
            else -> InteractionResult.PASS
        }
    }

    override fun use(level: Level, player: Player, usedHand: InteractionHand): InteractionResultHolder<ItemStack> {
        val stack = player.getItemInHand(usedHand)
        if (usedHand != InteractionHand.MAIN_HAND) return InteractionResultHolder.pass(stack)
        if (level.isClientSide) return InteractionResultHolder.success(stack)

        val serverPlayer = player as? ServerPlayer ?: return InteractionResultHolder.pass(stack)
        if (!serverPlayer.hasPermissions(2)) {
            serverPlayer.displayClientMessage(
                Component.translatable("revivemod.clipboard.op_only").withStyle(ChatFormatting.RED),
                true
            )
            return InteractionResultHolder.fail(stack)
        }

        if (serverPlayer.isShiftKeyDown) {
            ReviveNetwork.openConfigGuiForPlayer(serverPlayer)
            return InteractionResultHolder.consume(stack)
        }

        // Raycast up to 8 blocks for a corpse, offline body, or player in crosshair
        val aimed = findAimedInspectableEntity(serverPlayer, 8.0)
        when (aimed) {
            is PlayerCorpseEntity -> ServerAdminControlHandlers.sendAdminCorpseGuiTo(serverPlayer, aimed)
            is OfflineDownedEntity -> ServerAdminControlHandlers.sendAdminDownedGuiTo(serverPlayer, aimed)
            is ServerPlayer -> ServerAdminControlHandlers.sendAdminDownedGuiTo(serverPlayer, aimed)
            else -> ServerAdminControlHandlers.sendAdminDownedGuiTo(serverPlayer, serverPlayer)
        }
        return InteractionResultHolder.consume(stack)
    }

    override fun appendHoverText(
        stack: ItemStack,
        context: TooltipContext,
        tooltipComponents: MutableList<Component>,
        tooltipFlag: TooltipFlag
    ) {
        tooltipComponents.add(Component.translatable("item.revivemod.rp_scene_clipboard.desc1").withStyle(ChatFormatting.GRAY))
        tooltipComponents.add(Component.translatable("item.revivemod.rp_scene_clipboard.desc2").withStyle(ChatFormatting.DARK_AQUA))
        tooltipComponents.add(Component.translatable("item.revivemod.rp_scene_clipboard.op_badge").withStyle(ChatFormatting.RED))
    }

    companion object {
        fun findAimedInspectableEntity(viewer: ServerPlayer, range: Double): LivingEntity? {
            val eye = viewer.eyePosition
            val look = viewer.lookAngle
            val end = eye.add(look.scale(range))
            val searchBox = viewer.boundingBox.expandTowards(look.scale(range)).inflate(1.25)
            val candidates = viewer.serverLevel().getEntitiesOfClass(LivingEntity::class.java, searchBox) { entity ->
                entity !== viewer && entity.isAlive && !entity.isRemoved && (
                    entity is PlayerCorpseEntity || entity is OfflineDownedEntity || entity is ServerPlayer
                    )
            }
            return candidates
                .filter { it.boundingBox.inflate(0.45).clip(eye, end).isPresent }
                .minByOrNull { it.distanceToSqr(eye) }
        }
    }
}
