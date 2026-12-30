package org.ian.revivemod.neoforge.network

import net.minecraft.nbt.CompoundTag
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

/**
 * Compact 20-byte delta packet sent every 20 ticks to update a downed player's remaining timer
 * and active slowdown bonus without re-sending traumas, incident logs, or embedded arrows.
 */
data class SyncDownedTimerPayload(
    val entityId: Int,
    val remainingStageTicks: Int,
    val maxStageTicks: Int,
    val activeTimerReduction: Double
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SyncDownedTimerPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncDownedTimerPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_downed_timer")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncDownedTimerPayload> =
            StreamCodec.of(
                { buf, p ->
                    buf.writeInt(p.entityId)
                    buf.writeInt(p.remainingStageTicks)
                    buf.writeInt(p.maxStageTicks)
                    buf.writeDouble(p.activeTimerReduction)
                },
                { buf ->
                    SyncDownedTimerPayload(
                        entityId = buf.readInt(),
                        remainingStageTicks = buf.readInt(),
                        maxStageTicks = buf.readInt(),
                        activeTimerReduction = buf.readDouble()
                    )
                }
            )
    }
}

/**
 * On-demand forensic payload sent ONLY when a player opens a corpse or requests a contextual forensic
 * inspection (keeps heavy mod `customEvidence` NBT completely out of `SynchedEntityData`!).
 */
data class SyncCorpseForensicsPayload(
    val corpseEntityId: Int,
    val originalDeathX: Double,
    val originalDeathY: Double,
    val originalDeathZ: Double,
    val originalDeathDim: String,
    val deathWorldTime: Long,
    val customEvidence: CompoundTag,
    val contextualLines: List<String>
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SyncCorpseForensicsPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncCorpseForensicsPayload> =
            CustomPacketPayload.Type(
                ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_corpse_forensics")
            )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncCorpseForensicsPayload> =
            StreamCodec.of(
                { buf, p ->
                    buf.writeInt(p.corpseEntityId)
                    buf.writeDouble(p.originalDeathX)
                    buf.writeDouble(p.originalDeathY)
                    buf.writeDouble(p.originalDeathZ)
                    buf.writeUtf(p.originalDeathDim, 128)
                    buf.writeLong(p.deathWorldTime)
                    buf.writeNbt(p.customEvidence)
                    buf.writeVarInt(p.contextualLines.size)
                    for (line in p.contextualLines) {
                        buf.writeUtf(line, 256)
                    }
                },
                { buf ->
                    val entityId = buf.readInt()
                    val ox = buf.readDouble()
                    val oy = buf.readDouble()
                    val oz = buf.readDouble()
                    val dim = buf.readUtf(128)
                    val worldTime = buf.readLong()
                    val tag = buf.readNbt() ?: CompoundTag()
                    val count = buf.readVarInt().coerceIn(0, 64)
                    val lines = List(count) { buf.readUtf(256) }
                    SyncCorpseForensicsPayload(entityId, ox, oy, oz, dim, worldTime, tag, lines)
                }
            )
    }
}

/**
 * Phase 7.5A: Client -> Server request to inflate an equipped Life Vest while downed in water.
 */
object InflateLifeVestPayload : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<InflateLifeVestPayload> = TYPE

    val TYPE: CustomPacketPayload.Type<InflateLifeVestPayload> =
        CustomPacketPayload.Type(
            ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "inflate_life_vest")
        )

    val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, InflateLifeVestPayload> =
        StreamCodec.unit(InflateLifeVestPayload)
}
