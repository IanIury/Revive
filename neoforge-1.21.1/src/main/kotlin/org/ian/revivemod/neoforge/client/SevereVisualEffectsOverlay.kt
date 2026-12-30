package org.ian.revivemod.neoforge.client

import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.core.particles.DustParticleOptions
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.resources.ResourceLocation
import net.minecraft.util.Mth
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent
import net.neoforged.neoforge.client.event.ViewportEvent
import net.neoforged.neoforge.client.gui.VanillaGuiLayers
import org.ian.revivemod.common.animation.rig.HeadRotationClamp
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * 2-Layer Iris/Sodium-safe visual immersion controller for the `SEVERE` downed stage
 * (and subtle `HEAD` trauma fatigue):
 *
 * - **Layer 1 (Universal HUD via `RegisterGuiLayersEvent`):**
 *   - Pulsing dark/crimson vignette synchronized with the heartbeat tempo as remaining SEVERE time drops.
 *   - Smooth "heavy eyelids" top/bottom closing bars during the final 20% of SEVERE (capped so chat and
 *     approaching teammates remain readable; never 100% black).
 *   - Subtle world particles (bleeding droplets in MEDIUM/SEVERE respecting `bloodParticlesEnabled`,
 *     plus faint breath puffs in SEVERE).
 * - **Layer 2 (Optional `PostChain`):**
 *   - Loads `revivemod:shaders/post/severe_vision.json` ONLY when `enableSeverePostShader` is true
 *     AND `!IrisCompat.isShaderPackInUse()`. Cleanly shuts down when leaving SEVERE.
 */
object SevereVisualEffectsOverlay {
    private val LAYER_ID: ResourceLocation = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "severe_vision_overlay")
    private val SEVERE_POST_SHADER: ResourceLocation = ResourceLocation.fromNamespaceAndPath(
        ReviveMod.ID,
        "shaders/post/severe_vision.json"
    )

    private val BLOOD_DUST = DustParticleOptions(Vector3f(0.58f, 0.04f, 0.06f), 0.72f)
    private val NEUTRAL_DUST = DustParticleOptions(Vector3f(0.55f, 0.55f, 0.58f), 0.65f)

    private var weLoadedPostShader = false
    private var smoothedSeverityIntensity = 0f
    private var smoothedEyelidClose = 0f
    private var smoothedHeadTrauma = 0f
    private var particleTickCounter = 0
    private var lastCameraClampNanos = 0L
    private var lastCarriedModeForCamera: org.ian.revivemod.common.carry.CarryMode? = null

    fun registerGuiLayers(event: RegisterGuiLayersEvent) {
        event.registerAbove(VanillaGuiLayers.CAMERA_OVERLAYS, LAYER_ID, ::renderOverlay)
    }

    fun onClientTickPost(event: ClientTickEvent.Post) {
        val mc = Minecraft.getInstance()
        val player = mc.player
        val level = mc.level
        if (player == null || level == null) {
            unloadOurPostShaderIfActive(mc)
            smoothedSeverityIntensity = 0f
            smoothedEyelidClose = 0f
            smoothedHeadTrauma = 0f
            return
        }

        val state = player.getReviveState()
        val inSevere = player.isAlive && !player.isSpectator && state.stage == DownedStage.SEVERE
        val remainingFraction = if (inSevere && state.maxStageTicks > 0) {
            (state.remainingStageTicks.toFloat() / state.maxStageTicks.toFloat()).coerceIn(0f, 1f)
        } else {
            1f
        }

        // Smooth visual intensity ramp
        val targetSeverity = if (inSevere) (0.55f + (1f - remainingFraction) * 0.45f) else 0f
        smoothedSeverityIntensity = Mth.lerp(0.14f, smoothedSeverityIntensity, targetSeverity)

        // Heavy eyelids activate smoothly during the final 20% of SEVERE timer
        val targetEyelid = if (inSevere && remainingFraction < 0.20f) {
            ((0.20f - remainingFraction) / 0.20f).coerceIn(0f, 1f)
        } else {
            0f
        }
        smoothedEyelidClose = Mth.lerp(0.10f, smoothedEyelidClose, targetEyelid)

        // Subtle fatigue overlay for alive SEVERE HEAD trauma (multi-trauma aware)
        val targetHeadTrauma = if (!state.isDowned && state.resolvedActiveTraumas().hasSevereHeadTrauma()) 0.45f else 0f
        smoothedHeadTrauma = Mth.lerp(0.08f, smoothedHeadTrauma, targetHeadTrauma)

        // Layer 2: Optional PostChain (ONLY if enabled in client config AND no Iris shader pack is active!)
        val wantPostShader = inSevere &&
            ReviveClientConfig.enableSeverePostShader.get() &&
            !IrisCompat.isShaderPackInUse()

        if (wantPostShader) {
            if (!weLoadedPostShader && mc.gameRenderer.currentEffect() == null) {
                try {
                    mc.gameRenderer.loadEffect(SEVERE_POST_SHADER)
                    weLoadedPostShader = true
                } catch (ex: Throwable) {
                    ReviveMod.LOGGER.warn("Could not load SEVERE post shader; falling back to Layer 1 overlay only.", ex)
                    weLoadedPostShader = false
                }
            }
        } else {
            unloadOurPostShaderIfActive(mc)
        }

        // Subtle world particles for nearby downed players / offline bodies
        particleTickCounter++
        if (!mc.isPaused && particleTickCounter % 8 == 0) {
            spawnDownedWorldParticles(mc)
        }
    }

    /**
     * Phase 7.5B: Applies anatomical first-person head rotation limits (`HeadRotationClamp`) with soft
     * spring clamping across `SUPINE`, `PRONE`, `HALF_KNEELING`, `CRAMPED`, `PRINCESS_CARRY`, `PIGGYBACK`,
     * and strict `SEVERE` lock when `enableDownedCameraLimits` is enabled, plus subtle camera roll sway
     * for SEVERE HEAD trauma (disabled when `reducedMotionEffects` is true).
     */
    fun onComputeCameraAngles(event: ViewportEvent.ComputeCameraAngles) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val state = player.getReviveState()

        val nowNanos = System.nanoTime()
        val dtSec = if (lastCameraClampNanos > 0L) {
            ((nowNanos - lastCameraClampNanos) / 1_000_000_000.0).coerceIn(0.001, 0.1)
        } else {
            0.016
        }
        lastCameraClampNanos = nowNanos

        if (state.isDowned && ReviveClientConfig.enableDownedCameraLimits.get()) {
            val isFirstPerson = mc.options.cameraType.isFirstPerson
            val partialTick = event.partialTick.toFloat()
            val carry = ClientReviveStateCache.getCarryByCarriedEntityId(player.id)
            val activeCarryMode = if (carry != null && !carry.removed) carry.mode else null
            val carrier = if (carry != null && !carry.removed) {
                player.level().getEntity(carry.carrierEntityId) as? net.minecraft.world.entity.LivingEntity
            } else null
            val carrierYaw = carrier?.let { Mth.rotLerp(partialTick, it.yBodyRotO, it.yBodyRot).toDouble() }

            val bounds = HeadRotationClamp.resolveBounds(
                stage = state.stage,
                posture = state.posture,
                bodyYawDeg = state.bodyYaw,
                carryMode = activeCarryMode,
                carrierYawDeg = carrierYaw,
                lockCameraInSevere = ReviveClientConfig.lockCameraInSevere.get()
            )
            // On entering PRINCESS_CARRY while conscious (LIGHT/MEDIUM), align initial neutral gaze upward
            // toward the sky/carrier's face so the player starts looking naturally face-up instead of downward!
            if (activeCarryMode != lastCarriedModeForCamera) {
                if (activeCarryMode == org.ian.revivemod.common.carry.CarryMode.PRINCESS_CARRY &&
                    state.stage != DownedStage.SEVERE &&
                    bounds != null && bounds.neutralPitchDeg != null
                ) {
                    val initYaw = bounds.referenceYawDeg.toFloat()
                    val initPitch = bounds.neutralPitchDeg!!.toFloat()
                    player.yRot = initYaw
                    player.yRotO = initYaw
                    player.xRot = initPitch
                    player.xRotO = initPitch
                    event.yaw = initYaw
                    event.pitch = initPitch
                }
                lastCarriedModeForCamera = activeCarryMode
            }
            // Apply anatomical limits in 1st person (and preserve strict SEVERE lock in any camera if enabled)
            if (bounds != null && (isFirstPerson || bounds.strict)) {
                val clamped = HeadRotationClamp.clampSoft(
                    currentYawDeg = event.yaw.toDouble(),
                    currentPitchDeg = event.pitch.toDouble(),
                    bounds = bounds,
                    dtSec = dtSec
                )
                if (clamped.wasClamped) {
                    val outYaw = clamped.yawDeg.toFloat()
                    val outPitch = clamped.pitchDeg.toFloat()
                    event.yaw = outYaw
                    event.pitch = outPitch
                    if (isFirstPerson) {
                        // Sync gently back onto LocalPlayer so mouse never accumulates dead travel past neck limit!
                        player.yRot = outYaw
                        player.yRotO = outYaw
                        player.xRot = outPitch
                        player.xRotO = outPitch
                    }
                }
            }
        } else {
            lastCarriedModeForCamera = null
        }

        if (smoothedHeadTrauma <= 0.02f) return
        if (ReviveClientConfig.reducedMotionEffects.get()) return
        val time = (player.tickCount + event.partialTick.toFloat()) / 20f
        val sway = sin(time * 1.15f) * 1.35f * smoothedHeadTrauma
        event.roll = event.roll + sway
    }

    private fun renderOverlay(guiGraphics: GuiGraphics, deltaTracker: DeltaTracker) {
        if (smoothedSeverityIntensity <= 0.01f && smoothedHeadTrauma <= 0.01f) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return

        val width = guiGraphics.guiWidth()
        val height = guiGraphics.guiHeight()
        if (width <= 0 || height <= 0) return

        val reducedMotion = ReviveClientConfig.reducedMotionEffects.get()
        val timeSec = (player.tickCount + deltaTracker.getGameTimeDeltaPartialTick(false)) / 20.0f

        RenderSystem.enableBlend()
        RenderSystem.defaultBlendFunc()

        // 1. SEVERE pulsing radial dark/crimson vignette (multi-ring soft gradient around edges)
        if (smoothedSeverityIntensity > 0.01f) {
            val state = player.getReviveState()
            val remFrac = if (state.stage == DownedStage.SEVERE && state.maxStageTicks > 0) {
                (state.remainingStageTicks.toFloat() / state.maxStageTicks.toFloat()).coerceIn(0f, 1f)
            } else 1f
            // Heartbeat frequency ramps from ~1.0 Hz to ~2.1 Hz as bleedout nears 0
            val bpmHz = 1.0f + (1f - remFrac) * 1.1f
            val rawPulse = max(0f, sin(timeSec * bpmHz * 2f * PI.toFloat()))
            val pulseAmp = if (reducedMotion) 0.05f else 0.16f
            val pulse = rawPulse * rawPulse * pulseAmp

            val baseAlpha = (smoothedSeverityIntensity * 0.48f + pulse).coerceIn(0f, 0.72f)
            drawVignetteBorder(guiGraphics, width, height, baseAlpha, red = 46, green = 6, blue = 10)

            // Heavy eyelids in last 20% of SEVERE (capped at ~26% height top/bottom and max 66% opacity)
            if (smoothedEyelidClose > 0.01f) {
                val blinkWave = if (reducedMotion) 0f else (sin(timeSec * 1.6f) * 0.06f * smoothedEyelidClose)
                val lidFraction = (smoothedEyelidClose * 0.25f + blinkWave).coerceIn(0f, 0.28f)
                val lidPixels = (height * lidFraction).toInt().coerceAtLeast(1)
                val lidAlpha = (smoothedEyelidClose * 0.66f).coerceIn(0f, 0.66f)
                val topBottomSolid = argb((lidAlpha * 255).toInt(), 6, 4, 6)
                val transparent = argb(0, 6, 4, 6)

                // Top eyelid with soft feathered lower edge
                guiGraphics.fill(0, 0, width, (lidPixels * 0.65f).toInt(), topBottomSolid)
                guiGraphics.fillGradient(0, (lidPixels * 0.65f).toInt(), width, lidPixels + 18, topBottomSolid, transparent)

                // Bottom eyelid with soft feathered upper edge
                val bottomTop = height - lidPixels
                guiGraphics.fillGradient(0, bottomTop - 18, width, height - (lidPixels * 0.65f).toInt(), transparent, topBottomSolid)
                guiGraphics.fill(0, height - (lidPixels * 0.65f).toInt(), width, height, topBottomSolid)
            }
        }

        // 2. Subtle fatigue vignette when alive with SEVERE HEAD trauma
        if (smoothedHeadTrauma > 0.01f) {
            val headAlpha = (smoothedHeadTrauma * 0.24f).coerceIn(0f, 0.28f)
            drawVignetteBorder(guiGraphics, width, height, headAlpha, red = 18, green = 16, blue = 22)
        }

        RenderSystem.disableBlend()
    }

    private fun drawVignetteBorder(
        guiGraphics: GuiGraphics,
        width: Int,
        height: Int,
        alpha: Float,
        red: Int,
        green: Int,
        blue: Int
    ) {
        val edgeThicknessY = (height * 0.24f).toInt().coerceAtLeast(16)
        val edgeThicknessX = (width * 0.14f).toInt().coerceAtLeast(16)
        val edgeColor = argb((alpha * 255f).toInt().coerceIn(0, 210), red, green, blue)
        val midColor = argb((alpha * 115f).toInt().coerceIn(0, 140), red, green, blue)
        val clear = argb(0, red, green, blue)

        // Top & bottom soft radial bands
        guiGraphics.fillGradient(0, 0, width, edgeThicknessY, edgeColor, clear)
        guiGraphics.fillGradient(0, height - edgeThicknessY, width, height, clear, edgeColor)

        // Left & right soft strips (2 concentric bands for smooth frame without heavy overdraw)
        val outerX = (edgeThicknessX * 0.45f).toInt().coerceAtLeast(8)
        guiGraphics.fill(0, 0, outerX, height, midColor)
        guiGraphics.fill(outerX, 0, edgeThicknessX, height, argb((alpha * 55f).toInt().coerceIn(0, 90), red, green, blue))

        guiGraphics.fill(width - outerX, 0, width, height, midColor)
        guiGraphics.fill(width - edgeThicknessX, 0, width - outerX, height, argb((alpha * 55f).toInt().coerceIn(0, 90), red, green, blue))
    }

    private fun spawnDownedWorldParticles(mc: Minecraft) {
        val level = mc.level ?: return
        val localPlayer = mc.player ?: return
        val useBlood = ReviveClientConfig.bloodParticlesEnabled.get()
        val droplet = if (useBlood) BLOOD_DUST else NEUTRAL_DUST

        for (p in level.players()) {
            if (!p.isAlive || p.isSpectator) continue
            if (p.distanceToSqr(localPlayer) > 24.0 * 24.0) continue
            val st = p.getReviveState()
            if (st.stage != DownedStage.MEDIUM && st.stage != DownedStage.SEVERE) continue

            // Subtle bleeding droplet
            if (level.random.nextFloat() < (if (st.stage == DownedStage.SEVERE) 0.55f else 0.30f)) {
                val ox = (level.random.nextDouble() - 0.5) * 0.55
                val oz = (level.random.nextDouble() - 0.5) * 0.55
                level.addParticle(droplet, p.x + ox, p.y + 0.14, p.z + oz, 0.0, 0.01, 0.0)
            }
            // Subtle breath puff in SEVERE every ~2.5s
            if (st.stage == DownedStage.SEVERE && particleTickCounter % 48 == 0) {
                val yawRad = Math.toRadians(st.bodyYaw)
                val headX = p.x - kotlin.math.sin(yawRad) * 0.55
                val headZ = p.z + kotlin.math.cos(yawRad) * 0.55
                level.addParticle(ParticleTypes.CLOUD, headX, p.y + 0.28, headZ, 0.0, 0.015, 0.0)
            }
        }

        // Subtle droplets on nearby offline downed bodies in MEDIUM/SEVERE
        val bodies = level.getEntitiesOfClass(OfflineDownedEntity::class.java, localPlayer.boundingBox.inflate(16.0))
        for (body in bodies) {
            if (!body.isAlive) continue
            val stage = body.downedStage
            if (stage != DownedStage.MEDIUM && stage != DownedStage.SEVERE) continue
            if (level.random.nextFloat() < 0.35f) {
                val ox = (level.random.nextDouble() - 0.5) * 0.50
                val oz = (level.random.nextDouble() - 0.5) * 0.50
                level.addParticle(droplet, body.x + ox, body.y + 0.14, body.z + oz, 0.0, 0.01, 0.0)
            }
        }
    }

    private fun unloadOurPostShaderIfActive(mc: Minecraft) {
        if (!weLoadedPostShader) return
        weLoadedPostShader = false
        try {
            if (mc.gameRenderer.currentEffect() != null) {
                mc.gameRenderer.shutdownEffect()
            }
        } catch (_: Throwable) {
            // Safe cleanup
        }
    }

    fun reset() {
        val mc = Minecraft.getInstance()
        unloadOurPostShaderIfActive(mc)
        smoothedSeverityIntensity = 0f
        smoothedEyelidClose = 0f
        smoothedHeadTrauma = 0f
        particleTickCounter = 0
        lastCameraClampNanos = 0L
        lastCarriedModeForCamera = null
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}
