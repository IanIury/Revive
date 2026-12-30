package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod
import java.util.UUID

/**
 * Lightweight long-range Server -> Client sync for active Distress Flares (sent up to `flareVisibilityRangeBlocks`,
 * default 1000 blocks, completely bypassing entity render distance limits!).
 */
data class SyncActiveFlarePayload(
    val flareId: UUID,
    val dimensionId: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val colorArgb: Int,
    val startTick: Long,
    val durationTicks: Int,
    val maxHeightBlocks: Int,
    val removed: Boolean = false
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SyncActiveFlarePayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncActiveFlarePayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_active_flare")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncActiveFlarePayload> =
            StreamCodec.of(
                { buf, p ->
                    buf.writeUUID(p.flareId)
                    buf.writeUtf(p.dimensionId, 128)
                    buf.writeDouble(p.x)
                    buf.writeDouble(p.y)
                    buf.writeDouble(p.z)
                    buf.writeInt(p.colorArgb)
                    buf.writeLong(p.startTick)
                    buf.writeInt(p.durationTicks)
                    buf.writeInt(p.maxHeightBlocks)
                    buf.writeBoolean(p.removed)
                },
                { buf ->
                    SyncActiveFlarePayload(
                        flareId = buf.readUUID(),
                        dimensionId = buf.readUtf(128),
                        x = buf.readDouble(),
                        y = buf.readDouble(),
                        z = buf.readDouble(),
                        colorArgb = buf.readInt(),
                        startTick = buf.readLong(),
                        durationTicks = buf.readInt(),
                        maxHeightBlocks = buf.readInt(),
                        removed = buf.readBoolean()
                    )
                }
            )
    }
}
