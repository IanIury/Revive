package org.ian.revivemod.neoforge.flare

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.neoforged.neoforge.network.PacketDistributor
import org.ian.revivemod.common.flare.ActiveFlare
import org.ian.revivemod.common.flare.ActiveFlareManager
import org.ian.revivemod.common.flare.FlareMode
import org.ian.revivemod.common.flare.FlareShotBehavior
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.entity.FlareProjectileEntity
import org.ian.revivemod.neoforge.entity.ReviveEntities
import org.ian.revivemod.neoforge.network.SyncActiveFlarePayload
import java.util.UUID

/**
 * Server-authoritative manager for the 3-mode Emergency Distress Flare Gun (Phase 7.9):
 * 1. `SKY_BEACON`: aiming up (`pitch < -35°`) in open sky -> +500-block sky beacon visible to 1000m + companion lit ground flare.
 * 2. `DIRECTIONAL_STICKY`: aiming in caves/horizontal/underwater -> ballistic sticky flare adhering to walls/ceilings/floors + companion lit ground flare.
 * 3. `GROUND_DROP`: `Shift + Right-Click` -> drops only a lit ground/water flare beside the player.
 */
object ServerFlareService {
    private val manager = ActiveFlareManager()
    private var tickCounter = 0

    fun fireFlare(player: ServerPlayer): FlareMode? {
        val config = ReviveServerConfig.toConfigData()
        if (!config.enableDistressFlare) return null

        val level = player.serverLevel()
        val canSeeSky = level.canSeeSky(player.blockPosition().above())
        val mode = FlareShotBehavior.classifyShot(
            pitchDeg = player.xRot.toDouble(),
            isSneaking = player.isShiftKeyDown,
            hasOpenSky = canSeeSky,
            isSubmerged = player.isUnderWater
        )
        val durationTicks = (config.flareDurationSeconds.coerceIn(5, 300) * 20)

        when (mode) {
            FlareMode.SKY_BEACON -> {
                launchSkyBeacon(player, level, durationTicks, config)
                if (FlareShotBehavior.shouldDropCompanionGroundFlare(mode)) {
                    spawnGroundFlareBeside(player, level, durationTicks)
                }
            }

            FlareMode.DIRECTIONAL_STICKY -> {
                spawnDirectionalStickyFlare(player, level, durationTicks)
                if (FlareShotBehavior.shouldDropCompanionGroundFlare(mode)) {
                    spawnGroundFlareBeside(player, level, durationTicks)
                }
                level.playSound(
                    null, player.x, player.y, player.z,
                    SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 1.05f, 1.15f
                )
            }

            FlareMode.GROUND_DROP -> {
                spawnGroundFlareBeside(player, level, durationTicks)
                level.playSound(
                    null, player.x, player.y, player.z,
                    SoundEvents.FLINTANDSTEEL_USE, SoundSource.PLAYERS, 0.85f, 1.10f
                )
            }
        }
        return mode
    }

    /** Backwards-compatible sky beacon entry point. */
    fun launchFlare(player: ServerPlayer): ActiveFlare? {
        val config = ReviveServerConfig.toConfigData()
        if (!config.enableDistressFlare) return null
        val level = player.serverLevel()
        val durationTicks = (config.flareDurationSeconds.coerceIn(5, 300) * 20)
        return launchSkyBeacon(player, level, durationTicks, config)
    }

    private fun launchSkyBeacon(
        player: ServerPlayer,
        level: ServerLevel,
        durationTicks: Int,
        config: org.ian.revivemod.common.config.ReviveConfigData
    ): ActiveFlare {
        val dimId = level.dimension().location().toString()
        val maxHeight = config.flareMaxHeightBlocks.coerceIn(32, 1000)

        val flare = ActiveFlare(
            id = UUID.randomUUID(),
            dimensionId = dimId,
            x = player.x,
            y = player.y + 0.5,
            z = player.z,
            colorArgb = ActiveFlare.DEFAULT_CRIMSON_COLOR,
            startTick = level.gameTime,
            durationTicks = durationTicks,
            maxHeightBlocks = maxHeight,
            launcherName = player.gameProfile.name
        )
        manager.addFlare(flare)

        level.playSound(
            null, player.x, player.y, player.z,
            SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 1.35f, 0.82f
        )
        level.playSound(
            null, player.x, player.y, player.z,
            SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.9f, 1.35f
        )

        val payload = toPayload(flare, removed = false)
        val visRange = config.flareVisibilityRangeBlocks.coerceIn(64.0, 2000.0)
        val chatRadius = config.flareChatAlertRadius

        for (other in level.players()) {
            if (flare.isWithinVisibilityRange(other.x, other.z, visRange)) {
                PacketDistributor.sendToPlayer(other, payload)
            }
            if (chatRadius > 0.0 && flare.isWithinVisibilityRange(other.x, other.z, chatRadius)) {
                other.sendSystemMessage(
                    Component.translatable("revivemod.flare.chat_alert", player.displayName)
                        .withStyle(ChatFormatting.RED)
                )
            }
        }
        return flare
    }

    private fun spawnDirectionalStickyFlare(player: ServerPlayer, level: ServerLevel, durationTicks: Int) {
        val eye = player.eyePosition
        val look = player.lookAngle.normalize()
        val speed = if (player.isUnderWater) 0.95 else 1.38
        val proj = FlareProjectileEntity(ReviveEntities.FLARE_PROJECTILE.get(), level)
        proj.setPos(eye.x + look.x * 0.35, eye.y + look.y * 0.35, eye.z + look.z * 0.35)
        proj.setDeltaMovement(look.x * speed, look.y * speed + 0.06, look.z * speed)
        proj.flareMode = FlareMode.DIRECTIONAL_STICKY
        proj.remainingTicks = durationTicks
        proj.maxTicks = durationTicks
        proj.colorArgb = ActiveFlare.DEFAULT_CRIMSON_COLOR
        level.addFreshEntity(proj)
    }

    private fun spawnGroundFlareBeside(player: ServerPlayer, level: ServerLevel, durationTicks: Int) {
        val look = player.lookAngle
        val horizLen = kotlin.math.hypot(look.x, look.z).coerceAtLeast(1e-4)
        val dx = look.x / horizLen
        val dz = look.z / horizLen
        val proj = FlareProjectileEntity(ReviveEntities.FLARE_PROJECTILE.get(), level)
        proj.setPos(player.x + dx * 0.45, player.y + 0.35, player.z + dz * 0.45)
        proj.setDeltaMovement(dx * 0.14, 0.06, dz * 0.14)
        proj.flareMode = FlareMode.GROUND_DROP
        proj.remainingTicks = durationTicks
        proj.maxTicks = durationTicks
        proj.colorArgb = ActiveFlare.DEFAULT_CRIMSON_COLOR
        level.addFreshEntity(proj)
    }

    fun onServerTick(server: MinecraftServer) {
        if (++tickCounter % 20 != 0) return
        val overworldTime = server.overworld().gameTime
        // Prune using each dimension's own gameTime
        val activeSnapshot = manager.allActive()
        for (flare in activeSnapshot) {
            val dimLevel = server.allLevels.firstOrNull { it.dimension().location().toString() == flare.dimensionId }
            val currentTime = dimLevel?.gameTime ?: overworldTime
            if (flare.isExpired(currentTime)) {
                manager.removeFlare(flare.id)
                if (dimLevel != null) {
                    val removePayload = toPayload(flare, removed = true)
                    for (p in dimLevel.players()) {
                        PacketDistributor.sendToPlayer(p, removePayload)
                    }
                }
            }
        }
    }

    fun syncActiveFlaresToPlayer(player: ServerPlayer) {
        val config = ReviveServerConfig.toConfigData()
        val level = player.serverLevel()
        val dimId = level.dimension().location().toString()
        val visible = manager.visibleToViewer(
            dimensionId = dimId,
            viewerX = player.x,
            viewerZ = player.z,
            visibilityRangeBlocks = config.flareVisibilityRangeBlocks,
            currentTick = level.gameTime
        )
        for (flare in visible) {
            PacketDistributor.sendToPlayer(player, toPayload(flare, removed = false))
        }
    }

    fun clear() {
        manager.clear()
        tickCounter = 0
    }

    private fun toPayload(f: ActiveFlare, removed: Boolean): SyncActiveFlarePayload =
        SyncActiveFlarePayload(
            flareId = f.id,
            dimensionId = f.dimensionId,
            x = f.x,
            y = f.y,
            z = f.z,
            colorArgb = f.colorArgb,
            startTick = f.startTick,
            durationTicks = f.durationTicks,
            maxHeightBlocks = f.maxHeightBlocks,
            removed = removed
        )
}
