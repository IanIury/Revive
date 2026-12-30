package org.ian.revivemod.neoforge.client.rig

import com.mojang.authlib.GameProfile
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.client.resources.PlayerSkin
import net.minecraft.core.particles.DustParticleOptions
import net.minecraft.resources.ResourceLocation
import net.minecraft.util.Mth
import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.corpse.DecompositionStage
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.neoforge.client.ClientReviveStateCache
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.joml.Vector3f
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Renders [PlayerCorpseEntity] in its exact death posture (or cradled in `PRINCESS_CARRY`)
 * with progressive 5-stage decomposition revealing an internal articulated Minecraft skeleton
 * underneath a cached eroded skin texture, keeping equipped armor layers rendered on top.
 */
class PlayerCorpseEntityRenderer(
    context: EntityRendererProvider.Context
) : EntityRenderer<PlayerCorpseEntity>(context) {

    override fun render(
        entity: PlayerCorpseEntity,
        entityYaw: Float,
        partialTick: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ) {
        val carrySession = ClientReviveStateCache.getCarryByCarriedEntityId(entity.id)
        // Phase 5.5 Coupled Carry Rendering: suppress standalone world render while carrier is in level!
        if (carrySession != null && !carrySession.removed && entity.level().getEntity(carrySession.carrierEntityId) != null) {
            return
        }
        val skin = resolveSkin(entity)
        val ownerUuid = entity.ownerUuid ?: entity.uuid
        val stage = entity.decompositionStage
        val decayProgress = org.ian.revivemod.common.corpse.CorpseLifecycleManager
            .resolveDecompositionProgress(entity.corpseAgeTicks, ClientReviveStateCache.syncedConfig)
            .toFloat()
            .coerceIn(0f, 1f)
        val decaySeed = ((ownerUuid.leastSignificantBits xor ownerUuid.mostSignificantBits) and 0xFFFFL).toFloat()

        val rawPose = if (carrySession != null && !carrySession.removed) {
            val carrier = entity.level().getEntity(carrySession.carrierEntityId) as? net.minecraft.world.entity.LivingEntity
            val carrierYaw = if (carrier != null) Mth.rotLerp(partialTick, carrier.yBodyRotO, carrier.yBodyRot) else entity.bodyYaw.toFloat()
            ArticulatedPoseSynthesizer.calculateCarriedPose(
                mode = carrySession.mode,
                previousMode = carrySession.previousMode,
                pickupProgress = carrySession.pickupProgress,
                swapProgress = carrySession.swapProgress,
                stage = DownedStage.SEVERE,
                isCorpse = true,
                carrierYawDegrees = carrierYaw,
                ageSeconds = 0f
            )
        } else {
            ArticulatedPoseSynthesizer.calculateCorpsePose(
                posture = entity.deathPosture,
                bodyYawDegrees = entity.bodyYaw.toFloat()
            )
        }

        val smoothed = ArticulatedPlayerRigRenderer.smoothPose(entity.id, rawPose)
        val resolvedYaw = if (smoothed.overrideBodyYaw) smoothed.bodyYawDegrees else entity.bodyYaw.toFloat()

        // Phase 5.95: Dust dissolution animation (fade alpha + sink slightly + ~50-60 lightweight DustParticles)
        val dissolveClock = ClientReviveStateCache.getCorpseDissolve(entity.id)
        var dissolveAlpha = 1.0f
        var dissolveSinkY = 0.0f
        if (dissolveClock != null || entity.isDissolving) {
            val gameTime = entity.level().gameTime
            val progress = if (dissolveClock != null) {
                val elapsed = (gameTime - dissolveClock.clientStartGameTime).toFloat() + partialTick
                (elapsed / dissolveClock.durationTicks.toFloat()).coerceIn(0f, 1f)
            } else {
                0.5f
            }
            dissolveAlpha = (1.0f - progress).coerceIn(0.03f, 1.0f)
            dissolveSinkY = -0.14f * progress

            if (dissolveClock != null && dissolveClock.lastParticleTick != gameTime) {
                dissolveClock.lastParticleTick = gameTime
                if (org.ian.revivemod.neoforge.config.ReviveClientConfig.enableCorpseDecayParticles.get()) {
                    spawnDissolveDustBurst(entity, stage, resolvedYaw)
                }
            }
        }

        ArticulatedPlayerRigRenderer.renderArticulatedHumanoid(
            entity = entity,
            skin = skin,
            pose = smoothed,
            resolvedYaw = resolvedYaw,
            layers = SkinLayerVisibility.ALL,
            poseStack = poseStack,
            bufferSource = bufferSource,
            packedLight = packedLight,
            skinTextureOverride = null,
            skipSkinLayer = (decayProgress >= 0.999f),
            renderInternalSkeleton = (decayProgress > 0.005f),
            dissolveAlpha = dissolveAlpha,
            dissolveSinkY = dissolveSinkY,
            embeddedProjectiles = entity.embeddedProjectiles,
            corpseDecayProgress = decayProgress,
            corpseDecaySeed = decaySeed
        )

        val name = entity.displayName
        if (name != null && shouldShowName(entity) && dissolveAlpha > 0.35f) {
            renderNameTag(entity, name, poseStack, bufferSource, packedLight, partialTick)
        }
    }

    private fun spawnDissolveDustBurst(
        entity: PlayerCorpseEntity,
        stage: DecompositionStage,
        yawDeg: Float
    ) {
        val level = entity.level()
        val rand = entity.random
        val scale = DownedPhysicsHelper.entityScaleOf(entity)
        val forward = Vec3d.fromYawDegrees(yawDeg.toDouble())
        val right = forward.horizontalRight()

        val dustColor = when (stage) {
            DecompositionStage.FRESH -> Vector3f(0.82f, 0.72f, 0.62f)
            DecompositionStage.EARLY -> Vector3f(0.72f, 0.70f, 0.65f)
            DecompositionStage.ADVANCED -> Vector3f(0.54f, 0.56f, 0.50f)
            DecompositionStage.DECAYED -> Vector3f(0.68f, 0.66f, 0.60f)
            DecompositionStage.SKELETON -> Vector3f(0.88f, 0.87f, 0.82f)
        }

        // 2-3 particles per tick over ~25 ticks = ~55 particles total (lightweight, zero FPS drop!)
        val count = 2 + rand.nextInt(2)
        for (i in 0 until count) {
            val along = (rand.nextDouble() - 0.5) * 1.35 * scale
            val across = (rand.nextDouble() - 0.5) * 0.48 * scale
            val py = entity.y + 0.08 + rand.nextDouble() * 0.32 * scale
            val px = entity.x + forward.x * along + right.x * across
            val pz = entity.z + forward.z * along + right.z * across
            val size = 0.72f + rand.nextFloat() * 0.38f
            val opts = DustParticleOptions(dustColor, size)
            level.addParticle(
                opts,
                px, py, pz,
                (rand.nextDouble() - 0.5) * 0.015,
                -0.018 - rand.nextDouble() * 0.012,
                (rand.nextDouble() - 0.5) * 0.015
            )
        }
    }

    override fun shouldShowName(entity: PlayerCorpseEntity): Boolean =
        entity.hasCustomName() && super.shouldShowName(entity)

    override fun getTextureLocation(entity: PlayerCorpseEntity): ResourceLocation =
        resolveSkin(entity).texture

    private fun resolveSkin(entity: PlayerCorpseEntity): PlayerSkin = resolveSkinStatic(entity)

    companion object {
        private const val MAX_PROFILE_CACHE_SIZE = 256
        private val resolvedProfiles: MutableMap<UUID, GameProfile> =
            java.util.Collections.synchronizedMap(
                object : LinkedHashMap<UUID, GameProfile>(64, 0.75f, true) {
                    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, GameProfile>): Boolean =
                        size > MAX_PROFILE_CACHE_SIZE
                }
            )
        private val pendingProfileLookups = ConcurrentHashMap.newKeySet<UUID>()

        fun resolveSkinStatic(entity: PlayerCorpseEntity): PlayerSkin {
            val ownerUuid: UUID = entity.ownerUuid ?: return DefaultPlayerSkin.get(entity.uuid)
            val mc = Minecraft.getInstance()

            // 1. Prefer live AbstractClientPlayer in level FIRST so skin-override mods like QuickSkin (including HD 512x512 skins)
            //    are preserved verbatim using their active GPU texture ResourceLocation!
            val livePlayer = mc.level?.getPlayerByUUID(ownerUuid) as? net.minecraft.client.player.AbstractClientPlayer
            if (livePlayer != null) {
                return livePlayer.skin
            }

            // 2. Next check PlayerInfo in client connection (also preserves QuickSkin / online custom skins across chunks)
            val info = mc.connection?.getPlayerInfo(ownerUuid)
            if (info != null) {
                return info.skin
            }

            // 3. Fallback to synced ResolvableProfile for offline / staged corpses
            val resolvable = entity.getOwnerResolvableProfile()
            if (resolvable != null) {
                val syncedProfile = resolvable.gameProfile()
                if (syncedProfile.properties.containsKey("textures")) {
                    return mc.skinManager.getInsecureSkin(syncedProfile)
                }
                val resolved = resolvedProfiles[ownerUuid]
                if (resolved != null) {
                    return mc.skinManager.getInsecureSkin(resolved)
                }
                if (pendingProfileLookups.add(ownerUuid)) {
                    resolvable.resolve().thenAccept { completed ->
                        resolvedProfiles[ownerUuid] = completed.gameProfile()
                    }
                }
            }

            return mc.skinManager.getInsecureSkin(GameProfile(ownerUuid, entity.ownerName.ifBlank { "Player" }))
        }

        fun clearSkinCache() {
            resolvedProfiles.clear()
            pendingProfileLookups.clear()
        }
    }
}
