package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Client-to-server payload toggling slow self-standup while in LIGHT `HALF_KNEELING` checkpoint.
 */
data class SelfStandupPayload(
    val active: Boolean
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SelfStandupPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SelfStandupPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "self_standup")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SelfStandupPayload> =
            StreamCodec.of(
                { buf, p -> buf.writeBoolean(p.active) },
                { buf -> SelfStandupPayload(buf.readBoolean()) }
            )
    }
}
