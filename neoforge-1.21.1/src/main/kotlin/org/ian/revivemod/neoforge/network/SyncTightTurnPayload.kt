package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Client-to-server payload synchronizing transient `TIGHT_TURN` adaptive hitbox activation
 * while actively crawling in `PRONE` around narrow 1-block L-corners.
 */
data class SyncTightTurnPayload(
    val active: Boolean
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SyncTightTurnPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncTightTurnPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_tight_turn")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncTightTurnPayload> =
            StreamCodec.of(
                { buf, p -> buf.writeBoolean(p.active) },
                { buf -> SyncTightTurnPayload(buf.readBoolean()) }
            )
    }
}
