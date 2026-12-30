package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Client-to-server payload syncing smooth `PRONE` bodyYaw rotation toward the player's mouse look.
 */
data class UpdateProneYawPayload(
    val bodyYaw: Double
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<UpdateProneYawPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<UpdateProneYawPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "update_prone_yaw")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, UpdateProneYawPayload> =
            StreamCodec.of(
                { buf, p -> buf.writeDouble(p.bodyYaw) },
                { buf -> UpdateProneYawPayload(buf.readDouble()) }
            )
    }
}
