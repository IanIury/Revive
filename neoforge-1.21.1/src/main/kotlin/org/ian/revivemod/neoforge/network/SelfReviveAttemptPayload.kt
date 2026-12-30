package org.ian.revivemod.neoforge.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.neoforge.ReviveMod

enum class QteClientAction {
    START,
    PRESS,
    CANCEL_FAIL
}

/**
 * Client-to-server payload for starting, submitting a timed hit (carrying the exact monotonic
 * `clientCursorPos` displayed on screen at keypress time), or reporting a voluntary cancel-fail
 * during the `LIGHT` Self-Revive QTE.
 */
data class SelfReviveAttemptPayload(
    val action: QteClientAction,
    val clientCursorPos: Double = 0.0
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<SelfReviveAttemptPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SelfReviveAttemptPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "self_revive_attempt"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SelfReviveAttemptPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeByte(p.action.ordinal)
                buf.writeDouble(p.clientCursorPos)
            },
            { buf ->
                val action = QteClientAction.entries.getOrElse(buf.readByte().toInt()) { QteClientAction.PRESS }
                val pos = buf.readDouble()
                SelfReviveAttemptPayload(action, pos)
            }
        )
    }
}
