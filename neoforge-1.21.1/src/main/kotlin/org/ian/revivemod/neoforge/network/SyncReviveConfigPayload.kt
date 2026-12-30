package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.attachment.ReviveCodecs

/**
 * Server-to-client payload synchronizing active [ReviveConfigData] so client prediction
 * (movement speeds, roll rules, climb duration) matches server validation exactly.
 */
data class SyncReviveConfigPayload(
    val config: ReviveConfigData
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SyncReviveConfigPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncReviveConfigPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_revive_config")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncReviveConfigPayload> =
            StreamCodec.of(
                { buf, payload ->
                    ReviveCodecs.REVIVE_CONFIG_DATA_STREAM_CODEC.encode(buf, payload.config)
                },
                { buf ->
                    SyncReviveConfigPayload(ReviveCodecs.REVIVE_CONFIG_DATA_STREAM_CODEC.decode(buf))
                }
            )
    }
}
