package org.ian.revivemod.neoforge.client.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.Tesselator
import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.math.Axis
import net.minecraft.client.GraphicsStatus
import net.minecraft.client.Minecraft
import net.minecraft.client.ParticleStatus
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.core.Direction
import net.minecraft.core.particles.DustParticleOptions
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.common.flare.FlareLodLevel
import org.ian.revivemod.common.flare.FlareShotBehavior
import org.ian.revivemod.common.flare.FlareVisualQuality
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import org.ian.revivemod.neoforge.entity.FlareProjectileEntity
import org.joml.Matrix4f
import org.joml.Vector3f
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sin

/**
 * Renders [FlareProjectileEntity] (sticky wall/ceiling/floor flares & lit ground/water flares):
 * - 3D crimson flare cartridge + incandescent glowing tip aligned to impact surface
 * - Camera-facing pulsing crimson glow halo
 * - LOD-aware & `flareVisualQuality`-aware smoke/spark/underwater bubble emission (0 particles at LOD2!)
 */
class FlareProjectileEntityRenderer(
    context: EntityRendererProvider.Context
) : EntityRenderer<FlareProjectileEntity>(context) {

    private val lastParticleTicks = ConcurrentHashMap<Int, Long>()

    override fun render(
        entity: FlareProjectileEntity,
        entityYaw: Float,
        partialTick: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ) {
        val mc = Minecraft.getInstance()
        val camPos = entityRenderDispatcher.camera.position
        val dist = entity.position().distanceTo(camPos)
        val lod = FlareShotBehavior.resolveLodLevel(dist)
        val quality = resolveClientQuality()
        val particleDensity = FlareShotBehavior.particleDensityMultiplier(
            lod = lod,
            quality = quality,
            vanillaParticleLevel = vanillaParticleOrdinal(mc),
            vanillaGraphicsLevel = vanillaGraphicsOrdinal(mc)
        )

        // Emit client particles once per tick according to LOD & quality (strictly 0 in LOD2_FAR!)
        val gameTime = entity.level().gameTime
        if (particleDensity > 0.01 && lastParticleTicks.put(entity.id, gameTime) != gameTime) {
            spawnFlareParticles(entity, lod, particleDensity)
        }

        val fade = (entity.remainingTicks.toFloat() / 40f).coerceIn(0f, 1f)
        if (fade <= 0.01f) return
        val age = entity.tickCount + partialTick
        val pulse = 0.88f + 0.12f * sin(age * 0.55f)

        val baseR = (((entity.colorArgb ushr 16) and 0xFF) / 255f).coerceIn(0f, 1f)
        val baseG = (((entity.colorArgb ushr 8) and 0xFF) / 255f).coerceIn(0f, 1f)
        val baseB = ((entity.colorArgb and 0xFF) / 255f).coerceIn(0f, 1f)

        RenderSystem.enableBlend()
        RenderSystem.defaultBlendFunc()
        RenderSystem.enableDepthTest()
        RenderSystem.disableCull()
        RenderSystem.setShader(GameRenderer::getPositionColorShader)

        val tesselator = Tesselator.getInstance()
        val buffer = tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR)

        // 1. Small 3D flare cartridge stick aligned to stuck surface (visible in LOD0 & LOD1)
        if (lod != FlareLodLevel.LOD2_FAR) {
            poseStack.pushPose()
            orientToFace(poseStack, entity.stuckFace, entity.isStuck)
            val mat = poseStack.last().pose()
            // Crimson metallic tube
            emitBox(buffer, mat, -0.045f, 0.0f, -0.045f, 0.045f, 0.22f, 0.045f, 0.72f, 0.14f, 0.18f, 0.96f * fade)
            // White-hot incandescent tip
            emitBox(buffer, mat, -0.055f, 0.20f, -0.055f, 0.055f, 0.28f, 0.055f, 1.0f, 0.94f, 0.86f, 0.98f * fade)
            poseStack.popPose()
        }

        // 2. Camera-facing pulsing incandescent glow halo (scaled smoothly with distance)
        RenderSystem.depthMask(false)
        poseStack.pushPose()
        val tipOffset = if (entity.isStuck) {
            val f = entity.stuckFace
            Triple(f.stepX * 0.18, f.stepY * 0.18 + 0.04, f.stepZ * 0.18)
        } else {
            Triple(0.0, 0.10, 0.0)
        }
        poseStack.translate(tipOffset.first, tipOffset.second, tipOffset.third)
        poseStack.mulPose(entityRenderDispatcher.cameraOrientation())
        val billMat = poseStack.last().pose()
        val haloRadius = (0.38f + dist.toFloat() * 0.008f).coerceIn(0.38f, 4.5f) * pulse
        emitHaloDiamond(buffer, billMat, haloRadius, baseR, baseG, baseB, 0.42f * fade)
        emitHaloDiamond(buffer, billMat, haloRadius * 0.55f, 1.0f, 0.56f, 0.45f, 0.72f * fade)
        emitHaloDiamond(buffer, billMat, haloRadius * 0.26f, 1.0f, 0.97f, 0.92f, 0.95f * fade)
        poseStack.popPose()

        val mesh = buffer.build()
        if (mesh != null) {
            BufferUploader.drawWithShader(mesh)
        }
        RenderSystem.depthMask(true)
        RenderSystem.enableCull()
        RenderSystem.disableBlend()
    }

    private fun spawnFlareParticles(entity: FlareProjectileEntity, lod: FlareLodLevel, density: Double) {
        val level = entity.level()
        val rand = entity.random
        val f = entity.stuckFace
        val ox = entity.x + (if (entity.isStuck) f.stepX * 0.20 else 0.0)
        val oy = entity.y + (if (entity.isStuck) f.stepY * 0.20 + 0.06 else 0.12)
        val oz = entity.z + (if (entity.isStuck) f.stepZ * 0.20 else 0.0)

        val crimsonDust = DustParticleOptions(Vector3f(0.98f, 0.18f, 0.24f), if (lod == FlareLodLevel.LOD0_NEAR) 1.15f else 1.45f)

        if (entity.isInWater) {
            if (rand.nextDouble() < density) {
                level.addParticle(
                    ParticleTypes.BUBBLE,
                    ox + (rand.nextDouble() - 0.5) * 0.14,
                    oy + 0.05,
                    oz + (rand.nextDouble() - 0.5) * 0.14,
                    (rand.nextDouble() - 0.5) * 0.02,
                    0.07 + rand.nextDouble() * 0.04,
                    (rand.nextDouble() - 0.5) * 0.02
                )
            }
            if (rand.nextDouble() < density * 0.75) {
                level.addParticle(
                    crimsonDust,
                    ox + (rand.nextDouble() - 0.5) * 0.18,
                    oy + 0.08,
                    oz + (rand.nextDouble() - 0.5) * 0.18,
                    0.0, 0.04, 0.0
                )
            }
            return
        }

        // In air: crimson smoke plume + white-hot sparks in LOD0
        if (rand.nextDouble() < density) {
            level.addParticle(
                crimsonDust,
                ox + (rand.nextDouble() - 0.5) * 0.16,
                oy + 0.06,
                oz + (rand.nextDouble() - 0.5) * 0.16,
                (rand.nextDouble() - 0.5) * 0.02,
                0.045 + rand.nextDouble() * 0.03,
                (rand.nextDouble() - 0.5) * 0.02
            )
        }
        if (lod == FlareLodLevel.LOD0_NEAR && rand.nextDouble() < density * 0.45) {
            level.addParticle(
                ParticleTypes.FLAME,
                ox + (rand.nextDouble() - 0.5) * 0.08,
                oy,
                oz + (rand.nextDouble() - 0.5) * 0.08,
                (rand.nextDouble() - 0.5) * 0.05,
                0.04 + rand.nextDouble() * 0.04,
                (rand.nextDouble() - 0.5) * 0.05
            )
        }
        if (lod == FlareLodLevel.LOD0_NEAR && rand.nextDouble() < density * 0.25) {
            level.addParticle(
                ParticleTypes.CAMPFIRE_COSY_SMOKE,
                ox, oy + 0.14, oz,
                (rand.nextDouble() - 0.5) * 0.015,
                0.06,
                (rand.nextDouble() - 0.5) * 0.015
            )
        }
    }

    private fun orientToFace(poseStack: PoseStack, face: Direction, stuck: Boolean) {
        if (!stuck) {
            poseStack.mulPose(Axis.XP.rotationDegrees(25f))
            return
        }
        when (face) {
            Direction.UP -> {}
            Direction.DOWN -> poseStack.mulPose(Axis.XP.rotationDegrees(180f))
            Direction.NORTH -> poseStack.mulPose(Axis.XP.rotationDegrees(-90f))
            Direction.SOUTH -> poseStack.mulPose(Axis.XP.rotationDegrees(90f))
            Direction.WEST -> poseStack.mulPose(Axis.ZP.rotationDegrees(90f))
            Direction.EAST -> poseStack.mulPose(Axis.ZP.rotationDegrees(-90f))
        }
    }

    private fun emitBox(
        c: com.mojang.blaze3d.vertex.VertexConsumer,
        m: Matrix4f,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        r: Float, g: Float, b: Float, a: Float
    ) {
        // Front / Back
        c.addVertex(m, x0, y0, z1).setColor(r, g, b, a)
        c.addVertex(m, x1, y0, z1).setColor(r, g, b, a)
        c.addVertex(m, x1, y1, z1).setColor(r, g, b, a)
        c.addVertex(m, x0, y1, z1).setColor(r, g, b, a)

        c.addVertex(m, x1, y0, z0).setColor(r, g, b, a)
        c.addVertex(m, x0, y0, z0).setColor(r, g, b, a)
        c.addVertex(m, x0, y1, z0).setColor(r, g, b, a)
        c.addVertex(m, x1, y1, z0).setColor(r, g, b, a)

        // Left / Right
        c.addVertex(m, x0, y0, z0).setColor(r, g, b, a)
        c.addVertex(m, x0, y0, z1).setColor(r, g, b, a)
        c.addVertex(m, x0, y1, z1).setColor(r, g, b, a)
        c.addVertex(m, x0, y1, z0).setColor(r, g, b, a)

        c.addVertex(m, x1, y0, z1).setColor(r, g, b, a)
        c.addVertex(m, x1, y0, z0).setColor(r, g, b, a)
        c.addVertex(m, x1, y1, z0).setColor(r, g, b, a)
        c.addVertex(m, x1, y1, z1).setColor(r, g, b, a)

        // Top / Bottom
        c.addVertex(m, x0, y1, z1).setColor(r, g, b, a)
        c.addVertex(m, x1, y1, z1).setColor(r, g, b, a)
        c.addVertex(m, x1, y1, z0).setColor(r, g, b, a)
        c.addVertex(m, x0, y1, z0).setColor(r, g, b, a)

        c.addVertex(m, x0, y0, z0).setColor(r, g, b, a)
        c.addVertex(m, x1, y0, z0).setColor(r, g, b, a)
        c.addVertex(m, x1, y0, z1).setColor(r, g, b, a)
        c.addVertex(m, x0, y0, z1).setColor(r, g, b, a)
    }

    private fun emitHaloDiamond(
        c: com.mojang.blaze3d.vertex.VertexConsumer,
        m: Matrix4f,
        radius: Float,
        r: Float, g: Float, b: Float, a: Float
    ) {
        c.addVertex(m, -radius, 0f, 0f).setColor(r, g, b, a * 0.65f)
        c.addVertex(m, 0f, -radius, 0f).setColor(r, g, b, a * 0.65f)
        c.addVertex(m, radius, 0f, 0f).setColor(r, g, b, a * 0.65f)
        c.addVertex(m, 0f, radius, 0f).setColor(r, g, b, a * 0.65f)

        val sq = radius * 0.55f
        c.addVertex(m, -sq, -sq, 0f).setColor(r, g, b, a)
        c.addVertex(m, sq, -sq, 0f).setColor(r, g, b, a)
        c.addVertex(m, sq, sq, 0f).setColor(r, g, b, a)
        c.addVertex(m, -sq, sq, 0f).setColor(r, g, b, a)
    }

    override fun getTextureLocation(entity: FlareProjectileEntity): ResourceLocation =
        ResourceLocation.withDefaultNamespace("textures/misc/white.png")

    companion object {
        fun resolveClientQuality(): FlareVisualQuality =
            if (ReviveClientConfig.SPEC.isLoaded) ReviveClientConfig.flareVisualQuality.get() else FlareVisualQuality.AUTO

        fun vanillaParticleOrdinal(mc: Minecraft): Int = when (mc.options.particles().get()) {
            ParticleStatus.ALL -> 0
            ParticleStatus.DECREASED -> 1
            ParticleStatus.MINIMAL -> 2
        }

        fun vanillaGraphicsOrdinal(mc: Minecraft): Int = when (mc.options.graphicsMode().get()) {
            GraphicsStatus.FAST -> 0
            GraphicsStatus.FANCY -> 1
            GraphicsStatus.FABULOUS -> 2
        }
    }
}
