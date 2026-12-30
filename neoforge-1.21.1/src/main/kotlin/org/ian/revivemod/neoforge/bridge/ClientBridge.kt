package org.ian.revivemod.neoforge.bridge

import net.neoforged.neoforge.network.handling.IPayloadContext
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.state.LedgeClimbState
import org.ian.revivemod.neoforge.network.CorpseDissolvePayload
import org.ian.revivemod.neoforge.network.OpenAdminCorpseControlPayload
import org.ian.revivemod.neoforge.network.OpenAdminDownedControlPayload
import org.ian.revivemod.neoforge.network.OpenConfigGuiPayload
import org.ian.revivemod.neoforge.network.OpenStatusGuiPayload
import org.ian.revivemod.neoforge.network.SyncActiveFlarePayload
import org.ian.revivemod.neoforge.network.SyncCarryAnchorPayload
import org.ian.revivemod.neoforge.network.SyncCarrySessionPayload
import org.ian.revivemod.neoforge.network.SyncCorpseForensicsPayload
import org.ian.revivemod.neoforge.network.SyncDebugPosePayload
import org.ian.revivemod.neoforge.network.SyncDownedTimerPayload
import org.ian.revivemod.neoforge.network.SyncPlayerReviveStatePayload
import org.ian.revivemod.neoforge.network.SyncReviveConfigPayload
import org.ian.revivemod.neoforge.network.SyncReviveSessionPayload
import org.ian.revivemod.neoforge.network.SyncSelfReviveQtePayload

/**
 * Dedicated-server-safe bridge for all client-only UI and S2C packet actions.
 * Defaults to a strict no-op implementation on dedicated servers; overridden strictly in
 * `ReviveClientSetup.init()` on `Dist.CLIENT` so common/server classes NEVER reference `net.minecraft.client.*`.
 */
interface ReviveClientBridge {
    fun openMedicalManual() {}
    fun openConfigScreen(canEditServer: Boolean) {}

    fun getClientSyncedConfig(): ReviveConfigData = ReviveConfigData.DEFAULT
    fun canClientCarrierAttack(entityId: Int): Boolean = true
    fun canClientCarrierUseShield(entityId: Int): Boolean = true
    fun isClientEntityCarried(entityId: Int): Boolean = false
    fun getClientCarriedMode(entityId: Int): org.ian.revivemod.common.carry.CarryMode? = null
    fun getClientLocalLedgeClimbState(): LedgeClimbState = LedgeClimbState.IDLE
    fun isClientEntityInActiveReviveSession(entityId: Int): Boolean = false
    fun isClientEntityInAnyCarrySession(entityId: Int): Boolean = false

    fun handleSyncState(payload: SyncPlayerReviveStatePayload, context: IPayloadContext) {}
    fun handleSyncDownedTimer(payload: SyncDownedTimerPayload, context: IPayloadContext) {}
    fun handleSyncConfig(payload: SyncReviveConfigPayload, context: IPayloadContext) {}
    fun handleSyncSession(payload: SyncReviveSessionPayload, context: IPayloadContext) {}
    fun handleSyncDebugPose(payload: SyncDebugPosePayload, context: IPayloadContext) {}
    fun handleSyncSelfReviveQte(payload: SyncSelfReviveQtePayload, context: IPayloadContext) {}
    fun handleSyncCarrySession(payload: SyncCarrySessionPayload, context: IPayloadContext) {}
    fun handleSyncCarryAnchor(payload: SyncCarryAnchorPayload, context: IPayloadContext) {}
    fun handleCorpseDissolve(payload: CorpseDissolvePayload, context: IPayloadContext) {}
    fun handleOpenConfigGui(payload: OpenConfigGuiPayload, context: IPayloadContext) {}
    fun handleOpenStatusGui(payload: OpenStatusGuiPayload, context: IPayloadContext) {}
    fun handleOpenAdminDowned(payload: OpenAdminDownedControlPayload, context: IPayloadContext) {}
    fun handleOpenAdminCorpse(payload: OpenAdminCorpseControlPayload, context: IPayloadContext) {}
    fun handleSyncActiveFlare(payload: SyncActiveFlarePayload, context: IPayloadContext) {}
    fun handleSyncCorpseForensics(payload: SyncCorpseForensicsPayload, context: IPayloadContext) {}

    companion object {
        @Volatile
        var INSTANCE: ReviveClientBridge = object : ReviveClientBridge {}
            private set

        fun installClientBridge(bridge: ReviveClientBridge) {
            INSTANCE = bridge
        }
    }
}
