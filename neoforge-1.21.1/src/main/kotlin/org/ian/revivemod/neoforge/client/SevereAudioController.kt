package org.ian.revivemod.neoforge.client

import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.Sound
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.client.sounds.SoundManager
import net.minecraft.client.sounds.WeighedSoundEvents
import net.minecraft.resources.ResourceLocation
import net.minecraft.sounds.SoundSource
import net.neoforged.fml.ModList
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import org.lwjgl.openal.AL10
import org.lwjgl.openal.ALC10
import org.lwjgl.openal.EXTEfx
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Manages immersive audio during the `SEVERE` downed stage:
 * 1. **OpenAL EFX Low-Pass Filter** (attenuating high frequencies for a muffled/underwater feel),
 *    automatically disabled when `sound_physics_remastered` is loaded or the OpenAL driver lacks `ALC_EXT_EFX`.
 * 2. **Automatic Fallback (`PlaySoundEvent`)** that attenuates volume (`0.38x`) and lowers pitch (`0.86x`)
 *    for world sounds (`HOSTILE`, `AMBIENT`, `BLOCKS`, `WEATHER`, `PLAYERS`, `NEUTRAL`) while preserving
 *    `revivemod:*` and voice/UI channels.
 * 3. **Dynamic Heartbeat (`HeartbeatSoundInstance`)** accelerating as the remaining SEVERE timer drops.
 */
object SevereAudioController {
    private val MUFFLED_CATEGORIES = setOf(
        SoundSource.HOSTILE,
        SoundSource.AMBIENT,
        SoundSource.BLOCKS,
        SoundSource.WEATHER,
        SoundSource.PLAYERS,
        SoundSource.NEUTRAL
    )

    @Volatile
    private var severeMuffleActive = false

    @Volatile
    private var efxChecked = false

    @Volatile
    private var efxAvailable = false

    @Volatile
    private var lowPassFilterId = 0

    private val exemptChannelCount = AtomicInteger(0)
    private val muffledSources = ConcurrentHashMap.newKeySet<Int>()

    private var heartbeatCooldownTicks = 0

    fun onClientTickPost(event: ClientTickEvent.Post) {
        val mc = Minecraft.getInstance()
        val player = mc.player
        if (player == null || !player.isAlive || player.isSpectator) {
            severeMuffleActive = false
            heartbeatCooldownTicks = 0
            return
        }

        val state = player.getReviveState()
        val inSevere = state.stage == DownedStage.SEVERE
        severeMuffleActive = inSevere && ReviveClientConfig.enableSevereAudioMuffle.get()

        if (inSevere && !mc.isPaused && ReviveClientConfig.enableHeartbeatAudio.get()) {
            if (heartbeatCooldownTicks > 0) {
                heartbeatCooldownTicks--
            } else {
                val remFraction = if (state.maxStageTicks > 0) {
                    (state.remainingStageTicks.toFloat() / state.maxStageTicks.toFloat()).coerceIn(0f, 1f)
                } else 1f
                // Ramp smoothly from 24 ticks (~50 BPM) down to 11 ticks (~109 BPM) as bleedout nears 0
                heartbeatCooldownTicks = (11f + remFraction * 13f).toInt().coerceIn(11, 26)
                mc.soundManager.play(HeartbeatSoundInstance())
            }
        } else {
            heartbeatCooldownTicks = 0
        }
    }

    fun onPlaySound(event: PlaySoundEvent) {
        if (!severeMuffleActive) return
        val original = event.sound ?: return

        val isExempt = original.location.namespace == ReviveMod.ID ||
            original.source !in MUFFLED_CATEGORIES

        if (isExempt) {
            if (efxAvailable) {
                exemptChannelCount.incrementAndGet()
            }
            return
        }

        // If OpenAL EFX is unavailable (or disabled for Sound Physics Remastered), apply clean volume/pitch fallback!
        if (!efxAvailable) {
            event.sound = MuffledSoundInstance(original, volumeScale = 0.38f, pitchScale = 0.86f)
        }
    }

    /** Called from `ChannelAudioMixin` on the OpenAL sound thread. */
    @JvmStatic
    fun onChannelPlay(source: Int) {
        if (source <= 0) return
        ensureEfxInitializedOnSoundThread()
        if (!efxAvailable || lowPassFilterId == 0) return

        try {
            if (severeMuffleActive) {
                if (consumeExemptToken()) {
                    AL10.alSourcei(source, EXTEfx.AL_DIRECT_FILTER, EXTEfx.AL_FILTER_NULL)
                    muffledSources.remove(source)
                } else {
                    AL10.alSourcei(source, EXTEfx.AL_DIRECT_FILTER, lowPassFilterId)
                    muffledSources.add(source)
                }
            } else {
                // Cleanly detach filter from any previously muffled sources once leaving SEVERE
                if (muffledSources.isNotEmpty()) {
                    for (prevSource in muffledSources.toList()) {
                        if (AL10.alIsSource(prevSource)) {
                            AL10.alSourcei(prevSource, EXTEfx.AL_DIRECT_FILTER, EXTEfx.AL_FILTER_NULL)
                        }
                    }
                    muffledSources.clear()
                }
                AL10.alSourcei(source, EXTEfx.AL_DIRECT_FILTER, EXTEfx.AL_FILTER_NULL)
            }
        } catch (_: Throwable) {
            efxAvailable = false
        }
    }

    /** Called from `ChannelAudioMixin` on the OpenAL sound thread when a channel stops. */
    @JvmStatic
    fun onChannelStop(source: Int) {
        if (source <= 0 || !efxAvailable) return
        if (muffledSources.remove(source)) {
            try {
                if (AL10.alIsSource(source)) {
                    AL10.alSourcei(source, EXTEfx.AL_DIRECT_FILTER, EXTEfx.AL_FILTER_NULL)
                }
            } catch (_: Throwable) {
                // Ignore teardown error
            }
        }
    }

    fun reset() {
        severeMuffleActive = false
        heartbeatCooldownTicks = 0
        exemptChannelCount.set(0)
    }

    private fun consumeExemptToken(): Boolean {
        while (true) {
            val current = exemptChannelCount.get()
            if (current <= 0) return false
            if (exemptChannelCount.compareAndSet(current, current - 1)) return true
        }
    }

    private fun ensureEfxInitializedOnSoundThread() {
        if (efxChecked) return
        efxChecked = true

        if (ModList.get().isLoaded("sound_physics_remastered")) {
            ReviveMod.LOGGER.info("Detected Sound Physics Remastered; using PlaySoundEvent fallback for SEVERE audio muffling.")
            efxAvailable = false
            return
        }

        try {
            val context = ALC10.alcGetCurrentContext()
            if (context == 0L) {
                efxAvailable = false
                return
            }
            val device = ALC10.alcGetContextsDevice(context)
            if (device == 0L || !ALC10.alcIsExtensionPresent(device, "ALC_EXT_EFX")) {
                ReviveMod.LOGGER.info("OpenAL ALC_EXT_EFX not available; using PlaySoundEvent fallback for SEVERE audio muffling.")
                efxAvailable = false
                return
            }

            val filter = EXTEfx.alGenFilters()
            if (filter != 0 && AL10.alGetError() == AL10.AL_NO_ERROR) {
                EXTEfx.alFilteri(filter, EXTEfx.AL_FILTER_TYPE, EXTEfx.AL_FILTER_LOWPASS)
                EXTEfx.alFilterf(filter, EXTEfx.AL_LOWPASS_GAIN, 0.72f)
                EXTEfx.alFilterf(filter, EXTEfx.AL_LOWPASS_GAINHF, 0.14f)
                if (AL10.alGetError() == AL10.AL_NO_ERROR) {
                    lowPassFilterId = filter
                    efxAvailable = true
                    ReviveMod.LOGGER.info("Initialized OpenAL EFX low-pass filter for SEVERE audio muffling.")
                } else {
                    EXTEfx.alDeleteFilters(filter)
                    efxAvailable = false
                }
            }
        } catch (ex: Throwable) {
            ReviveMod.LOGGER.warn("OpenAL EFX initialization failed; falling back to PlaySoundEvent muffling.", ex)
            efxAvailable = false
        }
    }

    /** Fallback wrapper attenuating volume and lowering pitch of world sounds while in SEVERE. */
    private class MuffledSoundInstance(
        private val delegate: SoundInstance,
        private val volumeScale: Float,
        private val pitchScale: Float
    ) : SoundInstance {
        override fun getLocation(): ResourceLocation = delegate.location
        override fun resolve(manager: SoundManager): WeighedSoundEvents? = delegate.resolve(manager)
        override fun getSound(): Sound = delegate.sound
        override fun getSource(): SoundSource = delegate.source
        override fun isLooping(): Boolean = delegate.isLooping
        override fun isRelative(): Boolean = delegate.isRelative
        override fun getDelay(): Int = delegate.delay
        override fun getVolume(): Float = (delegate.volume * volumeScale).coerceAtLeast(0.02f)
        override fun getPitch(): Float = (delegate.pitch * pitchScale).coerceIn(0.5f, 2.0f)
        override fun getX(): Double = delegate.x
        override fun getY(): Double = delegate.y
        override fun getZ(): Double = delegate.z
        override fun getAttenuation(): SoundInstance.Attenuation = delegate.attenuation
        override fun canStartSilent(): Boolean = delegate.canStartSilent()
        override fun canPlaySound(): Boolean = delegate.canPlaySound()
    }
}
