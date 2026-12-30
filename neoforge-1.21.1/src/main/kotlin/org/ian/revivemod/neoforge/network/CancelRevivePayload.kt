package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Client-to-server payload sent immediately (0 delay) when a helper cancels an active revive
 * by releasing the revive button, pressing WASD, jumping, sneaking, or attacking.
 */
data object CancelRevivePayload : CustomPacketPayload {
    val TYPE: CustomPacketPayload.Type<CancelRevivePayload> =
        CustomPacketPayload.Type(
            ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "cancel_revive")
        )

    val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, CancelRevivePayload> =
        StreamCodec.unit(CancelRevivePayload)

    override fun type(): CustomPacketPayload.Type<CancelRevivePayload> = TYPE
}
