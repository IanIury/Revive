package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Server-to-client payload toggling `/revive debug pose` visual preview on a player's client
 * for third-person (F5) procedural animation inspection.
 */
data class SyncDebugPosePayload(
    val entityId: Int,
    val active: Boolean,
    val poseKey: String,
    val progress: Float,
    val helperRole: Boolean
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SyncDebugPosePayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncDebugPosePayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_debug_pose")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncDebugPosePayload> =
            StreamCodec.of(
                { buf, p ->
                    buf.writeVarInt(p.entityId)
                    buf.writeBoolean(p.active)
                    buf.writeUtf(p.poseKey, 32)
                    buf.writeFloat(p.progress)
                    buf.writeBoolean(p.helperRole)
                },
                { buf ->
                    SyncDebugPosePayload(
                        entityId = buf.readVarInt(),
                        active = buf.readBoolean(),
                        poseKey = buf.readUtf(32),
                        progress = buf.readFloat(),
                        helperRole = buf.readBoolean()
                    )
                }
            )
    }
}
