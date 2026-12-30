package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Client-to-server payload sent when a living player starts or stops holding the revive interaction
 * on a downed target player.
 */
data class ReviveInteractPayload(
    val targetEntityId: Int,
    val active: Boolean
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<ReviveInteractPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<ReviveInteractPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "revive_interact")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, ReviveInteractPayload> =
            StreamCodec.of(
                { buf, payload ->
                    buf.writeVarInt(payload.targetEntityId)
                    buf.writeBoolean(payload.active)
                },
                { buf ->
                    ReviveInteractPayload(buf.readVarInt(), buf.readBoolean())
                }
            )
    }
}
