package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Client-to-server payload reporting whether the downed player is actively holding the Give Up key.
 */
data class GiveUpHoldPayload(
    val holding: Boolean
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<GiveUpHoldPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<GiveUpHoldPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "give_up_hold")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, GiveUpHoldPayload> =
            StreamCodec.of(
                { buf, p -> buf.writeBoolean(p.holding) },
                { buf -> GiveUpHoldPayload(buf.readBoolean()) }
            )
    }
}
