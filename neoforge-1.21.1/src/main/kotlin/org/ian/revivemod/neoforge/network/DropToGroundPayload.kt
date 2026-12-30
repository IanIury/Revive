package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Client-to-server payload dropping a LIGHT `HALF_KNEELING` player back to the ground (0%)
 * so they can crawl or defend again.
 */
data object DropToGroundPayload : CustomPacketPayload {
    val TYPE: CustomPacketPayload.Type<DropToGroundPayload> =
        CustomPacketPayload.Type(
            ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "drop_to_ground")
        )

    val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, DropToGroundPayload> =
        StreamCodec.unit(DropToGroundPayload)

    override fun type(): CustomPacketPayload.Type<DropToGroundPayload> = TYPE
}
