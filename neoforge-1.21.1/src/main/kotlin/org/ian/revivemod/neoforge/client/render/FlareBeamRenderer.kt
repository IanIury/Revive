package org.ian.revivemod.neoforge.client.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.Tesselator
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.blaze3d.vertex.VertexFormat
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.core.particles.DustParticleOptions
import net.minecraft.core.particles.ParticleTypes
import net.neoforged.neoforge.client.event.RenderLevelStageEvent
import org.ian.revivemod.common.flare.ActiveFlare
import org.ian.revivemod.common.flare.FlareLodLevel
import org.ian.revivemod.common.flare.FlareShotBehavior
import org.ian.revivemod.neoforge.client.ClientReviveStateCache
import org.joml.Matrix4f
import org.joml.Vector3f
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Long-range Distress Flare renderer (up to 1000+ blocks, completely independent of entity render distance):
 * - Renders a rising crimson light/smoke trail column up to `+500` blocks above the launch origin
 *   plus a bright white-hot core and pulsing crimson halo billboard at the ascending flare head.
 * - Scales column width and billboard halo gently with distance so the beacon remains unmistakable
 *   from 1000 blocks away, while keeping `depthTest` enabled so mountains/structures occlude naturally.
 */
object FlareBeamRenderer {
    private val lastBeamParticleTicks = ConcurrentHashMap<UUID, Long>()

    fun onRenderLevelStage(event: RenderLevelStageEvent) {
        if (event.stage != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val activeFlares = ClientReviveStateCache.getActiveFlares()
        if (activeFlares.isEmpty()) return

        val dimId = level.dimension().location().toString()
        val gameTime = level.gameTime
        val partialTick = event.partialTick.getGameTimeDeltaPartialTick(false)
        val camPos = event.camera.position
        val camLookRot = event.camera.rotation()
        val poseStack = event.poseStack
        val visRange = ClientReviveStateCache.syncedConfig.flareVisibilityRangeBlocks.coerceIn(64.0, 2000.0)

        var beganRender = false
        val tesselator = Tesselator.getInstance()
        var buffer: com.mojang.blaze3d.vertex.BufferBuilder? = null

        for (flare in activeFlares) {
            if (flare.dimensionId != dimId) continue
            val elapsed = flare.elapsedTicks(gameTime) + partialTick.toDouble()
            if (elapsed >= flare.durationTicks) {
                ClientReviveStateCache.removeActiveFlare(flare.id)
                continue
            }
            if (!flare.isWithinVisibilityRange(camPos.x, camPos.z, visRange)) continue

            if (!beganRender) {
                beganRender = true
                RenderSystem.enableBlend()
                RenderSystem.defaultBlendFunc()
                RenderSystem.enableDepthTest()
                RenderSystem.depthMask(false)
                RenderSystem.disableCull()
                RenderSystem.setShader(GameRenderer::getPositionColorShader)
                buffer = tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR)
            }

            val rx = (flare.x - camPos.x).toFloat()
            val ry = (flare.y - camPos.y).toFloat()
            val rz = (flare.z - camPos.z).toFloat()
            val horizDist = hypot(rx.toDouble(), rz.toDouble()).toFloat()

            val lod = FlareShotBehavior.resolveLodLevel(horizDist.toDouble())
            val quality = FlareProjectileEntityRenderer.resolveClientQuality()
            val particleDensity = FlareShotBehavior.particleDensityMultiplier(
                lod = lod,
                quality = quality,
                vanillaParticleLevel = FlareProjectileEntityRenderer.vanillaParticleOrdinal(mc),
                vanillaGraphicsLevel = FlareProjectileEntityRenderer.vanillaGraphicsOrdinal(mc)
            )

            val headHeight = flare.computeCurrentHeadHeight(elapsed).toFloat().coerceAtLeast(1.5f)
            val alpha = flare.computeAlpha(elapsed)
            if (alpha <= 0.01f) continue

            val baseR = (((flare.colorArgb ushr 16) and 0xFF) / 255f).coerceIn(0f, 1f)
            val baseG = (((flare.colorArgb ushr 8) and 0xFF) / 255f).coerceIn(0f, 1f)
            val baseB = ((flare.colorArgb and 0xFF) / 255f).coerceIn(0f, 1f)

            // Distance-adaptive beam & halo sizing so it stays sharp at 10m AND 1000m without looking bloated nearby!
            val trailHalfW = (0.32f + horizDist * 0.0055f).coerceIn(0.32f, 5.2f)
            val coreHalfW = (0.14f + horizDist * 0.0022f).coerceIn(0.14f, 2.2f)
            val pulse = 0.88f + 0.12f * sin(elapsed * 0.45).toFloat()
            val haloRadius = (1.6f + horizDist * 0.022f).coerceIn(1.6f, 22.0f) * pulse
            val coreRadius = haloRadius * 0.42f

            val mat = poseStack.last().pose()
            val consumer = buffer!!

            // 1. Vertical luminous trail column (LOD2 uses lightweight 2-quad silhouette; LOD0/LOD1 include incandescent core)
            val trailBottomAlpha = 0.16f * alpha
            val trailTopAlpha = 0.72f * alpha
            emitVerticalRibbon(consumer, mat, rx, ry, rz, headHeight, trailHalfW, 0f, baseR, baseG, baseB, trailBottomAlpha, trailTopAlpha)
            emitVerticalRibbon(consumer, mat, rx, ry, rz, headHeight, 0f, trailHalfW, baseR, baseG, baseB, trailBottomAlpha, trailTopAlpha)

            if (lod != FlareLodLevel.LOD2_FAR) {
                emitVerticalRibbon(consumer, mat, rx, ry, rz, headHeight, coreHalfW, 0f, 1.0f, 0.85f, 0.82f, 0.25f * alpha, 0.90f * alpha)
                emitVerticalRibbon(consumer, mat, rx, ry, rz, headHeight, 0f, coreHalfW, 1.0f, 0.85f, 0.82f, 0.25f * alpha, 0.90f * alpha)
            }

            // 2. Camera-facing glowing billboard halo + bright core at the rising flare head (lightweight in LOD2)
            poseStack.pushPose()
            poseStack.translate(rx.toDouble(), (ry + headHeight).toDouble(), rz.toDouble())
            poseStack.mulPose(camLookRot)
            val billMat = poseStack.last().pose()
            emitBillboardDiamond(consumer, billMat, haloRadius, baseR, baseG, baseB, 0.52f * alpha)
            if (lod != FlareLodLevel.LOD2_FAR) {
                emitBillboardDiamond(consumer, billMat, haloRadius * 0.70f, 1.0f, 0.48f, 0.42f, 0.78f * alpha)
            }
            emitBillboardDiamond(consumer, billMat, coreRadius, 1.0f, 0.96f, 0.92f, 0.95f * alpha)
            poseStack.popPose()

            // 3. LOD-aware particle emission (LOD0 rich smoke & embers, LOD1 ~60% reduced, LOD2 strictly 0 particles!)
            if (particleDensity > 0.01 && lastBeamParticleTicks.put(flare.id, gameTime) != gameTime) {
                val rand = level.random
                if (rand.nextDouble() < particleDensity * 0.75) {
                    level.addParticle(
                        ParticleTypes.CAMPFIRE_COSY_SMOKE,
                        flare.x + (rand.nextDouble() - 0.5) * 0.45,
                        flare.y + 0.6,
                        flare.z + (rand.nextDouble() - 0.5) * 0.45,
                        0.0, 0.09, 0.0
                    )
                }
                if (lod == FlareLodLevel.LOD0_NEAR && rand.nextDouble() < particleDensity * 0.60) {
                    val crimsonDust = DustParticleOptions(Vector3f(baseR, baseG, baseB), 1.35f)
                    level.addParticle(
                        crimsonDust,
                        flare.x + (rand.nextDouble() - 0.5) * 0.55,
                        flare.y + 1.0 + rand.nextDouble() * 3.0,
                        flare.z + (rand.nextDouble() - 0.5) * 0.55,
                        (rand.nextDouble() - 0.5) * 0.02,
                        0.12,
                        (rand.nextDouble() - 0.5) * 0.02
                    )
                }
            }
        }

        if (beganRender && buffer != null) {
            val mesh = buffer.build()
            if (mesh != null) {
                BufferUploader.drawWithShader(mesh)
            }
            RenderSystem.enableCull()
            RenderSystem.depthMask(true)
            RenderSystem.disableBlend()
        }
    }

    private fun emitVerticalRibbon(
        consumer: VertexConsumer,
        mat: Matrix4f,
        cx: Float,
        cy: Float,
        cz: Float,
        height: Float,
        dx: Float,
        dz: Float,
        r: Float,
        g: Float,
        b: Float,
        alphaBottom: Float,
        alphaTop: Float
    ) {
        val x0 = cx - dx
        val z0 = cz - dz
        val x1 = cx + dx
        val z1 = cz + dz
        val y1 = cy + height

        consumer.addVertex(mat, x0, cy, z0).setColor(r, g, b, alphaBottom)
        consumer.addVertex(mat, x1, cy, z1).setColor(r, g, b, alphaBottom)
        consumer.addVertex(mat, x1, y1, z1).setColor(r, g, b, alphaTop)
        consumer.addVertex(mat, x0, y1, z0).setColor(r, g, b, alphaTop)
    }

    private fun emitBillboardDiamond(
        consumer: VertexConsumer,
        mat: Matrix4f,
        radius: Float,
        r: Float,
        g: Float,
        b: Float,
        a: Float
    ) {
        // Rotated square / diamond glow reads crisply like a high-altitude emergency flare star!
        consumer.addVertex(mat, -radius, 0f, 0f).setColor(r, g, b, a * 0.65f)
        consumer.addVertex(mat, 0f, -radius, 0f).setColor(r, g, b, a * 0.65f)
        consumer.addVertex(mat, radius, 0f, 0f).setColor(r, g, b, a * 0.65f)
        consumer.addVertex(mat, 0f, radius, 0f).setColor(r, g, b, a * 0.65f)

        val sq = radius * 0.58f
        consumer.addVertex(mat, -sq, -sq, 0f).setColor(r, g, b, a)
        consumer.addVertex(mat, sq, -sq, 0f).setColor(r, g, b, a)
        consumer.addVertex(mat, sq, sq, 0f).setColor(r, g, b, a)
        consumer.addVertex(mat, -sq, sq, 0f).setColor(r, g, b, a)
    }
}
