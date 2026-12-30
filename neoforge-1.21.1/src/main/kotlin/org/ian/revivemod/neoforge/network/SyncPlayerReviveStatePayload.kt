package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.attachment.ReviveCodecs

/**
 * Server-to-client packet synchronizing a player's [PlayerReviveState]
 * (stage, posture, timer, fallDirection, trauma) to tracking clients and the player themselves.
 */
data class SyncPlayerReviveStatePayload(
    val entityId: Int,
    val state: PlayerReviveState
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SyncPlayerReviveStatePayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncPlayerReviveStatePayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_player_revive_state")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncPlayerReviveStatePayload> =
            StreamCodec.of(
                { buf, payload ->
                    buf.writeVarInt(payload.entityId)
                    ReviveCodecs.PLAYER_REVIVE_STATE_STREAM_CODEC.encode(buf, payload.state)
                },
                { buf ->
                    val entityId = buf.readVarInt()
                    val state = ReviveCodecs.PLAYER_REVIVE_STATE_STREAM_CODEC.decode(buf)
                    SyncPlayerReviveStatePayload(entityId, state)
                }
            )
    }
}
