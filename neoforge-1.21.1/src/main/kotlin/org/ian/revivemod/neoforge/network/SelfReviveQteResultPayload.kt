package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Client-to-server payload reporting the outcome of a `LIGHT`-stage Self-Revive QTE mini-challenge.
 * Server re-validates eligibility (`selfReviveQteMode`, `LIGHT`, no `SEVERE` trauma) before applying.
 */
data class SelfReviveQteResultPayload(
    val succeeded: Boolean
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SelfReviveQteResultPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SelfReviveQteResultPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "self_revive_qte_result")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SelfReviveQteResultPayload> =
            StreamCodec.of(
                { buf, p -> buf.writeBoolean(p.succeeded) },
                { buf -> SelfReviveQteResultPayload(buf.readBoolean()) }
            )
    }
}
