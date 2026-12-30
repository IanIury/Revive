package org.ian.revivemod.neoforge.client

import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.sounds.SoundSource
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import org.ian.revivemod.neoforge.sound.ReviveSounds

/**
 * Dynamic ticking heartbeat sound played while the local player is in the `SEVERE` stage.
 * Smoothly ramps volume and pitch as the remaining SEVERE timer drops toward 0.
 */
class HeartbeatSoundInstance : AbstractTickableSoundInstance(
    ReviveSounds.HEARTBEAT.get(),
    SoundSource.PLAYERS,
    SoundInstance.createUnseededRandom()
) {
    init {
        this.looping = false
        this.delay = 0
        this.relative = true
        this.attenuation = SoundInstance.Attenuation.NONE
        this.volume = 0.50f
        this.pitch = 0.85f
    }

    override fun tick() {
        val player = Minecraft.getInstance().player
        if (player == null || !player.isAlive || player.isSpectator || !ReviveClientConfig.enableHeartbeatAudio.get()) {
            stop()
            return
        }
        val state = player.getReviveState()
        if (state.stage != DownedStage.SEVERE) {
            stop()
            return
        }
        val remFraction = if (state.maxStageTicks > 0) {
            (state.remainingStageTicks.toFloat() / state.maxStageTicks.toFloat()).coerceIn(0f, 1f)
        } else 1f
        val urgency = 1f - remFraction
        this.volume = 0.42f + urgency * 0.36f
        this.pitch = 0.80f + urgency * 0.25f
    }
}
