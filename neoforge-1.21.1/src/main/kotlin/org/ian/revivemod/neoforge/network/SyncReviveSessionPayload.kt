package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.revive.HelperPhase
import org.ian.revivemod.common.revive.ReviveAnimationType
import org.ian.revivemod.neoforge.ReviveMod
import java.util.UUID

/**
 * Server-authoritative helper slot transmitted inside [SyncReviveSessionPayload].
 */
data class SyncedHelperSlot(
    val uuid: UUID,
    val entityId: Int,
    val slotX: Double,
    val slotY: Double,
    val slotZ: Double,
    val slotYaw: Double,
    val deltaY: Double,
    val phase: HelperPhase = HelperPhase.LIFTING,
    val inPlaceSafe: Boolean = false,
    val helperScale: Float = 1.0f
)

/**
 * Server-to-client snapshot of an active (or removed) revive session, including
 * exact added seconds from helper+target main-hand items/tools and cramped space for crisp HUD icons.
 */
data class SyncReviveSessionPayload(
    val targetUuid: UUID,
    val targetEntityId: Int,
    val removed: Boolean,
    val helperSlots: List<SyncedHelperSlot>,
    val animationType: ReviveAnimationType,
    val progress: Double,
    val anchorX: Double,
    val anchorY: Double,
    val anchorZ: Double,
    val anchorYaw: Double,
    val crampedArea: Boolean = false,
    val simulatedHelperCount: Int = 0,
    val completedSuccess: Boolean = false,
    val targetStage: DownedStage = DownedStage.LIGHT,
    val handAddedSeconds: Double = 0.0,
    val crampedAddedSeconds: Double = 0.0,
    val scaleAddedSeconds: Double = 0.0,
    val hasToolPenalty: Boolean = false,
    val hasNormalItemPenalty: Boolean = false,
    val targetScale: Float = 1.0f
) : CustomPacketPayload {

    val helperUuids: List<UUID> get() = helperSlots.map(SyncedHelperSlot::uuid)
    val helperEntityIds: List<Int> get() = helperSlots.map(SyncedHelperSlot::entityId)

    val effectiveHelperCount: Int
        get() = helperSlots.size + simulatedHelperCount.coerceAtLeast(0)

    val liftingHelperCount: Int
        get() = helperSlots.count { it.phase == HelperPhase.LIFTING } + simulatedHelperCount.coerceAtLeast(0)

    fun slotForEntity(entityId: Int): SyncedHelperSlot? =
        helperSlots.firstOrNull { it.entityId == entityId }

    fun slotIndexForEntity(entityId: Int): Int =
        helperSlots.indexOfFirst { it.entityId == entityId }

    override fun type(): CustomPacketPayload.Type<SyncReviveSessionPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncReviveSessionPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_revive_session")
            )

        fun removed(
            targetUuid: UUID,
            targetEntityId: Int,
            completedSuccess: Boolean = false
        ): SyncReviveSessionPayload =
            SyncReviveSessionPayload(
                targetUuid = targetUuid,
                targetEntityId = targetEntityId,
                removed = true,
                helperSlots = emptyList(),
                animationType = ReviveAnimationType.HAND_PULL,
                progress = if (completedSuccess) 1.0 else 0.0,
                anchorX = 0.0,
                anchorY = 0.0,
                anchorZ = 0.0,
                anchorYaw = 0.0,
                crampedArea = false,
                simulatedHelperCount = 0,
                completedSuccess = completedSuccess
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncReviveSessionPayload> =
            StreamCodec.of(
                { buf, p ->
                    buf.writeUUID(p.targetUuid)
                    buf.writeVarInt(p.targetEntityId)
                    buf.writeBoolean(p.removed)
                    buf.writeVarInt(p.helperSlots.size)
                    for (slot in p.helperSlots) {
                        buf.writeUUID(slot.uuid)
                        buf.writeVarInt(slot.entityId)
                        buf.writeDouble(slot.slotX)
                        buf.writeDouble(slot.slotY)
                        buf.writeDouble(slot.slotZ)
                        buf.writeDouble(slot.slotYaw)
                        buf.writeDouble(slot.deltaY)
                        buf.writeByte(slot.phase.ordinal)
                        buf.writeBoolean(slot.inPlaceSafe)
                        buf.writeFloat(slot.helperScale)
                    }
                    buf.writeByte(p.animationType.ordinal)
                    buf.writeDouble(p.progress)
                    buf.writeDouble(p.anchorX)
                    buf.writeDouble(p.anchorY)
                    buf.writeDouble(p.anchorZ)
                    buf.writeDouble(p.anchorYaw)
                    buf.writeBoolean(p.crampedArea)
                    buf.writeVarInt(p.simulatedHelperCount)
                    buf.writeBoolean(p.completedSuccess)
                    buf.writeByte(p.targetStage.ordinal)
                    buf.writeDouble(p.handAddedSeconds)
                    buf.writeDouble(p.crampedAddedSeconds)
                    buf.writeDouble(p.scaleAddedSeconds)
                    buf.writeBoolean(p.hasToolPenalty)
                    buf.writeBoolean(p.hasNormalItemPenalty)
                    buf.writeFloat(p.targetScale)
                },
                { buf ->
                    val targetUuid = buf.readUUID()
                    val targetEntityId = buf.readVarInt()
                    val removed = buf.readBoolean()
                    val slotCount = buf.readVarInt()
                    val helperSlots = List(slotCount) {
                        val uuid = buf.readUUID()
                        val entityId = buf.readVarInt()
                        val sx = buf.readDouble()
                        val sy = buf.readDouble()
                        val sz = buf.readDouble()
                        val sYaw = buf.readDouble()
                        val deltaY = buf.readDouble()
                        val phaseOrd = buf.readByte().toInt()
                        val phase = HelperPhase.entries.getOrElse(phaseOrd) { HelperPhase.LIFTING }
                        val inPlaceSafe = buf.readBoolean()
                        val hScale = buf.readFloat()
                        SyncedHelperSlot(uuid, entityId, sx, sy, sz, sYaw, deltaY, phase, inPlaceSafe, hScale)
                    }
                    val animIdx = buf.readByte().toInt()
                    val anim = ReviveAnimationType.entries.getOrElse(animIdx) { ReviveAnimationType.HAND_PULL }
                    val progress = buf.readDouble()
                    val anchorX = buf.readDouble()
                    val anchorY = buf.readDouble()
                    val anchorZ = buf.readDouble()
                    val anchorYaw = buf.readDouble()
                    val crampedArea = buf.readBoolean()
                    val simulatedCount = buf.readVarInt()
                    val completedSuccess = buf.readBoolean()
                    val targetStage = DownedStage.entries.getOrElse(buf.readByte().toInt()) { DownedStage.LIGHT }
                    val handAdded = buf.readDouble()
                    val crampedAdded = buf.readDouble()
                    val scaleAdded = buf.readDouble()
                    val hasTool = buf.readBoolean()
                    val hasNormal = buf.readBoolean()
                    val tScale = buf.readFloat()
                    SyncReviveSessionPayload(
                        targetUuid = targetUuid,
                        targetEntityId = targetEntityId,
                        removed = removed,
                        helperSlots = helperSlots,
                        animationType = anim,
                        progress = progress,
                        anchorX = anchorX,
                        anchorY = anchorY,
                        anchorZ = anchorZ,
                        anchorYaw = anchorYaw,
                        crampedArea = crampedArea,
                        simulatedHelperCount = simulatedCount,
                        completedSuccess = completedSuccess,
                        targetStage = targetStage,
                        handAddedSeconds = handAdded,
                        crampedAddedSeconds = crampedAdded,
                        scaleAddedSeconds = scaleAdded,
                        hasToolPenalty = hasTool,
                        hasNormalItemPenalty = hasNormal,
                        targetScale = tScale
                    )
                }
            )
    }
}
