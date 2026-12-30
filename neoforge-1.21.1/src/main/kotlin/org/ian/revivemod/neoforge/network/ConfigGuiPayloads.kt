package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.attachment.ReviveCodecs

/**
 * Client -> Server payload sent when an OP admin (or singleplayer host) clicks "Save & Apply"
 * in `ReviveConfigScreen`. The server re-validates `player.hasPermissions(2)`, persists to TOML,
 * and broadcasts the updated [ReviveConfigData] to all connected clients in real time.
 */
data class UpdateServerConfigPayload(
    val config: ReviveConfigData
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<UpdateServerConfigPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<UpdateServerConfigPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "update_server_config")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, UpdateServerConfigPayload> =
            StreamCodec.of(
                { buf, payload ->
                    ReviveCodecs.REVIVE_CONFIG_DATA_STREAM_CODEC.encode(buf, payload.config)
                },
                { buf ->
                    UpdateServerConfigPayload(ReviveCodecs.REVIVE_CONFIG_DATA_STREAM_CODEC.decode(buf))
                }
            )
    }
}

/**
 * Server -> Client payload sent by `/revive config gui` to open `ReviveConfigScreen`
 * directly in-game with the authoritative server config and permission level.
 */
data class OpenConfigGuiPayload(
    val canEditServer: Boolean,
    val config: ReviveConfigData
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<OpenConfigGuiPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<OpenConfigGuiPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "open_config_gui")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, OpenConfigGuiPayload> =
            StreamCodec.of(
                { buf, payload ->
                    buf.writeBoolean(payload.canEditServer)
                    ReviveCodecs.REVIVE_CONFIG_DATA_STREAM_CODEC.encode(buf, payload.config)
                },
                { buf ->
                    OpenConfigGuiPayload(
                        canEditServer = buf.readBoolean(),
                        config = ReviveCodecs.REVIVE_CONFIG_DATA_STREAM_CODEC.decode(buf)
                    )
                }
            )
    }
}
