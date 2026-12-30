package org.ian.revivemod.neoforge.attachment

import net.minecraft.world.entity.player.Player
import net.neoforged.neoforge.attachment.AttachmentType
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredRegister
import net.neoforged.neoforge.registries.NeoForgeRegistries
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.neoforge.ReviveMod
import java.util.function.Supplier

/**
 * Registers NeoForge Data Attachments for persisting [PlayerReviveState] on players.
 */
object ReviveAttachments {
    val REGISTRY: DeferredRegister<AttachmentType<*>> =
        DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, ReviveMod.ID)

    val PLAYER_REVIVE_STATE: DeferredHolder<AttachmentType<*>, AttachmentType<PlayerReviveState>> =
        REGISTRY.register("player_revive_state") { ->
            AttachmentType.builder(Supplier { PlayerReviveState.initial() })
                .serialize(ReviveCodecs.PLAYER_REVIVE_STATE_CODEC)
                .build()
        }
}

fun Player.getReviveState(): PlayerReviveState =
    this.getData(ReviveAttachments.PLAYER_REVIVE_STATE.get())

fun Player.setReviveState(state: PlayerReviveState) {
    this.setData(ReviveAttachments.PLAYER_REVIVE_STATE.get(), state)
}
