package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.carry.CarryTargetKind
import org.ian.revivemod.neoforge.ReviveMod
import java.util.UUID

enum class CarryClientAction {
    PICKUP,
    DROP,
    SWAP
}

/**
 * Client-to-server request to pick up a downed player / offline body / corpse,
 * swap between `PRINCESS_CARRY` <-> `PIGGYBACK`, or voluntarily drop safely onto the ground.
 */
data class CarryActionPayload(
    val action: CarryClientAction,
    val targetEntityId: Int = -1
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<CarryActionPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<CarryActionPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "carry_action"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, CarryActionPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeByte(p.action.ordinal)
                buf.writeInt(p.targetEntityId)
            },
            { buf ->
                val action = CarryClientAction.entries.getOrElse(buf.readByte().toInt()) { CarryClientAction.DROP }
                CarryActionPayload(action, buf.readInt())
            }
        )
    }
}

/**
 * Client-to-server toggle for carrier crouched stabilization (`PRINCESS_CARRY` + Shift + Right-Click).
 */
data class CarryStabilizePayload(
    val active: Boolean
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<CarryStabilizePayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<CarryStabilizePayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "carry_stabilize"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, CarryStabilizePayload> = StreamCodec.of(
            { buf, p -> buf.writeBoolean(p.active) },
            { buf -> CarryStabilizePayload(buf.readBoolean()) }
        )
    }
}

/**
 * Client-to-server toggle for 2nd-player cooperative assist on a carried ally while moving.
 */
data class CarryCoopAssistPayload(
    val carriedEntityId: Int,
    val active: Boolean
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<CarryCoopAssistPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<CarryCoopAssistPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "carry_coop_assist"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, CarryCoopAssistPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeInt(p.carriedEntityId)
                buf.writeBoolean(p.active)
            },
            { buf -> CarryCoopAssistPayload(buf.readInt(), buf.readBoolean()) }
        )
    }
}

/**
 * Server-to-client lightweight position-only anchor update for the carried player (NEVER touches `yRot`/`xRot`!).
 */
data class SyncCarryAnchorPayload(
    val carriedEntityId: Int,
    val x: Double,
    val y: Double,
    val z: Double
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<SyncCarryAnchorPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncCarryAnchorPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_carry_anchor"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncCarryAnchorPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeInt(p.carriedEntityId)
                buf.writeDouble(p.x)
                buf.writeDouble(p.y)
                buf.writeDouble(p.z)
            },
            { buf -> SyncCarryAnchorPayload(buf.readInt(), buf.readDouble(), buf.readDouble(), buf.readDouble()) }
        )
    }
}

/**
 * Server-to-client synchronization of an active (or ended) carry session so carrier, carried entity,
 * and all nearby observers render coupled articulated `PRINCESS_CARRY` / `PIGGYBACK` poses with 0ms lag.
 */
data class SyncCarrySessionPayload(
    val carrierEntityId: Int,
    val carriedEntityId: Int,
    val carrierUuid: UUID,
    val carriedUuid: UUID,
    val targetKind: CarryTargetKind,
    val mode: CarryMode,
    val previousMode: CarryMode,
    val pickupProgress: Double,
    val swapProgress: Double,
    val stabilizing: Boolean,
    val stabilizeBonus: Double,
    val coopAssistProgress: Double,
    val coopActive: Boolean,
    val removed: Boolean
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<SyncCarrySessionPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SyncCarrySessionPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sync_carry_session"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SyncCarrySessionPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeInt(p.carrierEntityId)
                buf.writeInt(p.carriedEntityId)
                buf.writeUUID(p.carrierUuid)
                buf.writeUUID(p.carriedUuid)
                buf.writeByte(p.targetKind.ordinal)
                buf.writeByte(p.mode.ordinal)
                buf.writeByte(p.previousMode.ordinal)
                buf.writeDouble(p.pickupProgress)
                buf.writeDouble(p.swapProgress)
                buf.writeBoolean(p.stabilizing)
                buf.writeDouble(p.stabilizeBonus)
                buf.writeDouble(p.coopAssistProgress)
                buf.writeBoolean(p.coopActive)
                buf.writeBoolean(p.removed)
            },
            { buf ->
                val carrierEntityId = buf.readInt()
                val carriedEntityId = buf.readInt()
                val carrierUuid = buf.readUUID()
                val carriedUuid = buf.readUUID()
                val kind = CarryTargetKind.entries.getOrElse(buf.readByte().toInt()) { CarryTargetKind.ONLINE_PLAYER }
                val mode = CarryMode.entries.getOrElse(buf.readByte().toInt()) { CarryMode.PRINCESS_CARRY }
                val prev = CarryMode.entries.getOrElse(buf.readByte().toInt()) { mode }
                val pickupProgress = buf.readDouble()
                val swapProgress = buf.readDouble()
                val stabilizing = buf.readBoolean()
                val stabilizeBonus = buf.readDouble()
                val coopAssistProgress = buf.readDouble()
                val coopActive = buf.readBoolean()
                val removed = buf.readBoolean()
                SyncCarrySessionPayload(
                    carrierEntityId, carriedEntityId, carrierUuid, carriedUuid, kind,
                    mode, prev, pickupProgress, swapProgress,
                    stabilizing, stabilizeBonus, coopAssistProgress, coopActive, removed
                )
            }
        )
    }
}

/**
 * Client-to-server request triggered by the `"Pegar Tudo"` (`Transfer All`) button in `CorpseInventoryScreen`.
 */
data class CorpseTransferAllPayload(
    val containerId: Int
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<CorpseTransferAllPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<CorpseTransferAllPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "corpse_transfer_all"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, CorpseTransferAllPayload> = StreamCodec.of(
            { buf, p -> buf.writeInt(p.containerId) },
            { buf -> CorpseTransferAllPayload(buf.readInt()) }
        )
    }
}

/**
 * Client-to-server request to launch the carried player or corpse forward/upward using charged `Shift + C`.
 */
data class CarryThrowPayload(
    val charge: Double
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<CarryThrowPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<CarryThrowPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "carry_throw"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, CarryThrowPayload> = StreamCodec.of(
            { buf, p -> buf.writeDouble(p.charge) },
            { buf -> CarryThrowPayload(buf.readDouble()) }
        )
    }
}

/**
 * Server-to-client notification starting the smooth ~25-tick dust dissolution animation on a despawning corpse.
 */
data class CorpseDissolvePayload(
    val corpseEntityId: Int,
    val durationTicks: Int,
    val decompStageOrdinal: Int
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<CorpseDissolvePayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<CorpseDissolvePayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "corpse_dissolve"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, CorpseDissolvePayload> = StreamCodec.of(
            { buf, p ->
                buf.writeInt(p.corpseEntityId)
                buf.writeVarInt(p.durationTicks)
                buf.writeByte(p.decompStageOrdinal)
            },
            { buf -> CorpseDissolvePayload(buf.readInt(), buf.readVarInt(), buf.readByte().toInt()) }
        )
    }
}

/**
 * Client-to-server toggle for the expandable Curios drawer & Extra overflow tab in `CorpseContainerMenu`
 * (updates `isActive()` on fixed-coordinate slots without ever mutating `final Slot.x/y`!).
 */
data class CorpseViewModePayload(
    val containerId: Int,
    val curiosDrawerOpen: Boolean,
    val showExtrasTab: Boolean
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<CorpseViewModePayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<CorpseViewModePayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "corpse_view_mode"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, CorpseViewModePayload> = StreamCodec.of(
            { buf, p ->
                buf.writeInt(p.containerId)
                buf.writeBoolean(p.curiosDrawerOpen)
                buf.writeBoolean(p.showExtrasTab)
            },
            { buf -> CorpseViewModePayload(buf.readInt(), buf.readBoolean(), buf.readBoolean()) }
        )
    }
}
