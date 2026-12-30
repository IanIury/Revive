package org.ian.revivemod.neoforge.client.rig

import com.mojang.authlib.GameProfile
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.client.resources.PlayerSkin
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.neoforge.client.ClientReviveStateCache
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Renders [OfflineDownedEntity] using the player's real [GameProfile] skin (including texture
 * properties & Classic/Slim model), visual armor, red hurt flash, and continuous articulated
 * downed/revive animations shared with [ArticulatedPlayerRigRenderer].
 */
class OfflineDownedEntityRenderer(
    context: EntityRendererProvider.Context
) : EntityRenderer<OfflineDownedEntity>(context) {

    override fun render(
        entity: OfflineDownedEntity,
        entityYaw: Float,
        partialTick: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ) {
        val ageSeconds = (entity.tickCount + partialTick) / 20.0f
        val skin = resolveSkin(entity)

        val carrySession = ClientReviveStateCache.getCarryByCarriedEntityId(entity.id)
        // Phase 5.5 Coupled Carry Rendering: suppress standalone world render while carrier is in level!
        if (carrySession != null && !carrySession.removed && entity.level().getEntity(carrySession.carrierEntityId) != null) {
            return
        }
        val activeSession = ClientReviveStateCache.getSessionByTargetEntityId(entity.id)
        val rawPose = if (carrySession != null && !carrySession.removed) {
            val carrier = entity.level().getEntity(carrySession.carrierEntityId) as? net.minecraft.world.entity.LivingEntity
            val carrierYaw = if (carrier != null) {
                net.minecraft.util.Mth.rotLerp(partialTick, carrier.yBodyRotO, carrier.yBodyRot)
            } else {
                entity.bodyYaw.toFloat()
            }
            ArticulatedPoseSynthesizer.calculateCarriedPose(
                mode = carrySession.mode,
                previousMode = carrySession.previousMode,
                pickupProgress = carrySession.pickupProgress,
                swapProgress = carrySession.swapProgress,
                stage = entity.downedStage,
                isCorpse = false,
                carrierYawDegrees = carrierYaw,
                ageSeconds = ageSeconds
            )
        } else if (activeSession != null && !activeSession.removed && activeSession.liftingHelperCount > 0) {
            ArticulatedPoseSynthesizer.calculateReviveTargetPose(
                stage = entity.downedStage,
                animationType = activeSession.animationType,
                initialPosture = entity.downedPosture,
                bodyYawDegrees = activeSession.anchorYaw.toFloat(),
                progress = activeSession.progress.toFloat(),
                ageSeconds = ageSeconds
            )
        } else {
            ArticulatedPoseSynthesizer.calculateDownedPose(
                stage = entity.downedStage,
                posture = entity.downedPosture,
                bodyYawDegrees = entity.bodyYaw.toFloat(),
                ageSeconds = ageSeconds
            )
        }

        val smoothed = ArticulatedPlayerRigRenderer.smoothPose(entity.id, rawPose)
        val resolvedYaw = if (smoothed.overrideBodyYaw) smoothed.bodyYawDegrees else entity.bodyYaw.toFloat()

        ArticulatedPlayerRigRenderer.renderArticulatedHumanoid(
            entity = entity,
            skin = skin,
            pose = smoothed,
            resolvedYaw = resolvedYaw,
            layers = SkinLayerVisibility.ALL,
            poseStack = poseStack,
            bufferSource = bufferSource,
            packedLight = packedLight
        )

        val name = entity.displayName
        if (name != null && shouldShowName(entity)) {
            renderNameTag(entity, name, poseStack, bufferSource, packedLight, partialTick)
        }
    }

    override fun shouldShowName(entity: OfflineDownedEntity): Boolean =
        entity.hasCustomName() && super.shouldShowName(entity)

    override fun getTextureLocation(entity: OfflineDownedEntity): ResourceLocation =
        resolveSkin(entity).texture

    private fun resolveSkin(entity: OfflineDownedEntity): PlayerSkin = resolveSkinStatic(entity)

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

        fun resolveSkinStatic(entity: OfflineDownedEntity): PlayerSkin {
            val ownerUuid: UUID = entity.ownerUuid ?: return DefaultPlayerSkin.get(entity.uuid)
            val mc = Minecraft.getInstance()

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

            val info = mc.connection?.getPlayerInfo(ownerUuid)
            if (info != null) return info.skin
            val fallbackProfile = GameProfile(ownerUuid, entity.ownerName.ifBlank { "Player" })
            return mc.skinManager.getInsecureSkin(fallbackProfile)
        }

        fun clearSkinCache() {
            resolvedProfiles.clear()
            pendingProfileLookups.clear()
        }
    }
}
