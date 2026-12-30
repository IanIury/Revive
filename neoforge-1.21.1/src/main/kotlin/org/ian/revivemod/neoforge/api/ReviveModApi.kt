package org.ian.revivemod.neoforge.api

import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.network.ReviveNetwork
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.ian.revivemod.neoforge.revive.ServerReviveService

/**
 * Public API allowing external mods (magic, healing items, spells, artifacts) to query
 * a player's downed state, advance revive progress programmatically (including in MEDIUM/SEVERE),
 * or revive/down players cleanly.
 */
interface ReviveModApi {
    fun getState(player: Player): PlayerReviveState
    fun getStage(player: Player): DownedStage
    fun isDowned(player: Player): Boolean
    fun getReviveProgress(player: ServerPlayer): Double

    /**
     * Advances a downed player's revive progress by [deltaProgress] (e.g. `0.25` = +25%).
     * Works in all stages (`LIGHT`, `MEDIUM`, `SEVERE`). Automatically completes the revive at `>= 1.0`.
     * Returns `true` if the player was downed and progress was applied.
     */
    fun advanceReviveProgress(player: ServerPlayer, deltaProgress: Double): Boolean

    /**
     * Immediately revives [player] from any downed stage back to [DownedStage.ALIVE].
     * Applies [restoredHealth] if provided, otherwise uses the configured stage revive health.
     */
    fun revivePlayer(player: ServerPlayer, restoredHealth: Float? = null): Boolean

    /**
     * Forces [player] into [stage] with optional [causeName] logged in `DownedIncidentLog`.
     */
    fun setDownedStage(player: ServerPlayer, stage: DownedStage, causeName: String? = null): Boolean

    companion object {
        @JvmStatic
        fun get(): ReviveModApi = ReviveModApiImpl
    }
}

private object ReviveModApiImpl : ReviveModApi {
    override fun getState(player: Player): PlayerReviveState = player.getReviveState()

    override fun getStage(player: Player): DownedStage = player.getReviveState().stage

    override fun isDowned(player: Player): Boolean = player.getReviveState().isDowned

    override fun getReviveProgress(player: ServerPlayer): Double {
        val activeSession = ServerReviveService.getSessionForTarget(player.uuid)
        if (activeSession != null) return activeSession.progress
        return player.getReviveState().checkpointProgress
    }

    override fun advanceReviveProgress(player: ServerPlayer, deltaProgress: Double): Boolean =
        ServerReviveService.advanceProgressViaApi(player, deltaProgress)

    override fun revivePlayer(player: ServerPlayer, restoredHealth: Float?): Boolean =
        ServerReviveService.revivePlayerViaApi(player, restoredHealth)

    override fun setDownedStage(player: ServerPlayer, stage: DownedStage, causeName: String?): Boolean {
        val config = ReviveServerConfig.toConfigData()
        val gameTime = player.serverLevel().gameTime
        val result = DownedStateMachine.forceStage(
            state = player.getReviveState(),
            targetStage = stage,
            currentTick = gameTime,
            config = config,
            bodyYaw = player.yRot.toDouble(),
            causeName = causeName
        )
        var finalState = result.state
        if (finalState.isDowned) {
            val fitPosture = DownedPhysicsHelper.resolveFitPostureAndPushOut(player, finalState.posture, finalState.bodyYaw)
            if (fitPosture != finalState.posture) {
                finalState = finalState.copy(posture = fitPosture)
            }
            player.health = config.entryHealthFor(finalState.stage).coerceIn(1.0f, player.maxHealth)
            player.setReviveState(finalState)
            DownedPhysicsHelper.syncPoseAndDimensions(player, true)
            org.ian.revivemod.neoforge.event.MobAggroHandler.clearNearbyMobAggroIfIgnored(player)
        } else {
            player.setReviveState(finalState)
            ServerReviveService.onPlayerRemovedOrReset(player)
            DownedPhysicsHelper.restoreStandingImmediately(player)
        }
        ReviveNetwork.syncToTrackingAndSelf(player, finalState)
        return true
    }
}
