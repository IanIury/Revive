package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Client-to-server payload requesting a SUPINE <-> PRONE posture roll while downed.
 */
data object RequestRollPayload : CustomPacketPayload {
    val TYPE: CustomPacketPayload.Type<RequestRollPayload> =
        CustomPacketPayload.Type(
            ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "request_roll")
        )

    val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, RequestRollPayload> =
        StreamCodec.unit(RequestRollPayload)

    override fun type(): CustomPacketPayload.Type<RequestRollPayload> = TYPE
}
