package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.common.state.QteAttemptOutcome
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Server-to-client authoritative Self-Revive QTE synchronization payload so client rendering,
 * monotonic clock anchor, target zone, and hit/luck/fail flash feedback stay 100% synchronized.
 */
data class SyncSelfReviveQtePayload(
    val active: Boolean,
    val completedStages: Int,
    val totalStages: Int,
    val cursorSpeedPerTick: Double,
    val targetZoneStart: Double,
    val targetZoneEnd: Double,
    val stageAnchorPos: Double,
    val stageAnchorDirection: Int,
    val feedbackOutcome: QteAttemptOutcome
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<SyncSelfReviveQtePayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncSelfReviveQtePayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_self_revive_qte"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncSelfReviveQtePayload> = StreamCodec.of(
            { buf, p ->
                buf.writeBoolean(p.active)
                buf.writeVarInt(p.completedStages)
                buf.writeVarInt(p.totalStages)
                buf.writeDouble(p.cursorSpeedPerTick)
                buf.writeDouble(p.targetZoneStart)
                buf.writeDouble(p.targetZoneEnd)
                buf.writeDouble(p.stageAnchorPos)
                buf.writeByte(if (p.stageAnchorDirection >= 0) 1 else 0)
                buf.writeByte(p.feedbackOutcome.ordinal)
            },
            { buf ->
                val active = buf.readBoolean()
                val completed = buf.readVarInt()
                val total = buf.readVarInt()
                val speed = buf.readDouble()
                val zStart = buf.readDouble()
                val zEnd = buf.readDouble()
                val anchorPos = buf.readDouble()
                val anchorDir = if (buf.readByte().toInt() != 0) 1 else -1
                val outcome = QteAttemptOutcome.entries.getOrElse(buf.readByte().toInt()) { QteAttemptOutcome.NONE }
                SyncSelfReviveQtePayload(active, completed, total, speed, zStart, zEnd, anchorPos, anchorDir, outcome)
            }
        )
    }
}
