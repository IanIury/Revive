package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.common.model.ClimbDirection
import org.ian.revivemod.common.model.ClimbHitboxPhase
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Client-to-server payload synchronizing the 3-phase dynamic-hitbox 1-block ledge climb
 * (both PRONE 3-direction and CRAMPED pit-exit), commit at 55%, cancel drop-back, and top settle.
 */
data class SyncLedgeClimbPayload(
    val active: Boolean,
    val direction: ClimbDirection,
    val progress: Double,
    val committed: Boolean,
    val cancelDropping: Boolean,
    val cancelDropProgress: Double,
    val cancelledFromProgress: Double,
    val targetX: Double,
    val targetY: Double,
    val targetZ: Double,
    val completed: Boolean,
    val fromCramped: Boolean = false,
    val hitboxPhase: ClimbHitboxPhase = ClimbHitboxPhase.PREPARE_LYING
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SyncLedgeClimbPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncLedgeClimbPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_ledge_climb")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncLedgeClimbPayload> =
            StreamCodec.of(
                { buf, p ->
                    buf.writeBoolean(p.active)
                    buf.writeByte(p.direction.ordinal)
                    buf.writeDouble(p.progress)
                    buf.writeBoolean(p.committed)
                    buf.writeBoolean(p.cancelDropping)
                    buf.writeDouble(p.cancelDropProgress)
                    buf.writeDouble(p.cancelledFromProgress)
                    buf.writeDouble(p.targetX)
                    buf.writeDouble(p.targetY)
                    buf.writeDouble(p.targetZ)
                    buf.writeBoolean(p.completed)
                    buf.writeBoolean(p.fromCramped)
                    buf.writeByte(p.hitboxPhase.ordinal)
                },
                { buf ->
                    val active = buf.readBoolean()
                    val dir = ClimbDirection.entries.getOrElse(buf.readByte().toInt()) { ClimbDirection.FORWARD }
                    val progress = buf.readDouble()
                    val committed = buf.readBoolean()
                    val cancelDropping = buf.readBoolean()
                    val cancelDropProgress = buf.readDouble()
                    val cancelledFromProgress = buf.readDouble()
                    val targetX = buf.readDouble()
                    val targetY = buf.readDouble()
                    val targetZ = buf.readDouble()
                    val completed = buf.readBoolean()
                    val fromCramped = buf.readBoolean()
                    val hbPhase = ClimbHitboxPhase.entries.getOrElse(buf.readByte().toInt()) { ClimbHitboxPhase.PREPARE_LYING }
                    SyncLedgeClimbPayload(
                        active = active,
                        direction = dir,
                        progress = progress,
                        committed = committed,
                        cancelDropping = cancelDropping,
                        cancelDropProgress = cancelDropProgress,
                        cancelledFromProgress = cancelledFromProgress,
                        targetX = targetX,
                        targetY = targetY,
                        targetZ = targetZ,
                        completed = completed,
                        fromCramped = fromCramped,
                        hitboxPhase = hbPhase
                    )
                }
            )
    }
}
