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
import net.minecraft.util.Mth
import org.ian.revivemod.common.animation.rig.ArticulatedLimb
import org.ian.revivemod.common.animation.rig.ArticulatedPose
import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.animation.rig.ArticulatedTorso
import org.ian.revivemod.common.animation.rig.JointAngles
import org.ian.revivemod.neoforge.client.ClientReviveStateCache
import org.ian.revivemod.neoforge.entity.GuardianRescuerEntity
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sin

/**
 * Phase 7.8: Renders [GuardianRescuerEntity] using [ArticulatedPlayerRigRenderer] with the resolved
 * player skin (Classic/Slim + async profile lookup), full synchronized revive helper pose while
 * reviving, and crisp articulated running/walking pose while approaching or fleeing!
 */
class GuardianRescuerEntityRenderer(
    context: EntityRendererProvider.Context
) : EntityRenderer<GuardianRescuerEntity>(context) {

    override fun render(
        entity: GuardianRescuerEntity,
        entityYaw: Float,
        partialTick: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ) {
        val skin = resolveSkin(entity)
        val bodyYaw = Mth.rotLerp(partialTick, entity.yBodyRotO, entity.yBodyRot)
        val headYaw = Mth.rotLerp(partialTick, entity.yHeadRotO, entity.yHeadRot)
        val netHeadYaw = Mth.wrapDegrees(headYaw - bodyYaw)
        val headPitch = Mth.lerp(partialTick, entity.xRotO, entity.xRot)

        val asHelper = ClientReviveStateCache.getSessionForHelperEntityId(entity.id)
        val rawPose = if (asHelper != null && !asHelper.removed) {
            val slot = asHelper.slotForEntity(entity.id)
            val slotIdx = asHelper.slotIndexForEntity(entity.id).coerceAtLeast(0)
            val facingYaw = slot?.slotYaw?.toFloat() ?: bodyYaw
            val deltaY = slot?.deltaY?.toFloat() ?: (entity.y - asHelper.anchorY).toFloat()
            val hScale = slot?.helperScale ?: DownedPhysicsHelper.entityScaleOf(entity).toFloat()
            ArticulatedPoseSynthesizer.calculateReviveHelperPose(
                animationType = asHelper.animationType,
                slotIndex = slotIdx,
                facingYawDegrees = facingYaw,
                progress = asHelper.progress.toFloat(),
                helperDeltaY = deltaY,
                inPlaceSafe = slot?.inPlaceSafe == true,
                helperScale = hScale,
                targetScale = asHelper.targetScale
            )
        } else {
            val walkPos = entity.walkAnimation.position(partialTick)
            val walkSpeed = entity.walkAnimation.speed(partialTick).coerceIn(0f, 1.2f)
            val swing = sin(walkPos * 0.6662f) * walkSpeed
            val degToRad = (Math.PI / 180.0).toFloat()
            ArticulatedPose(
                overrideBodyYaw = false,
                bodyYawDegrees = bodyYaw,
                head = JointAngles(
                    xRot = headPitch * degToRad,
                    yRot = netHeadYaw.coerceIn(-60f, 60f) * degToRad
                ),
                torso = ArticulatedTorso(pitch = 0.08f * walkSpeed, spineBend = 0.04f * walkSpeed),
                rightArm = ArticulatedLimb(
                    upper = JointAngles(xRot = -swing * 0.85f, zRot = 0.05f),
                    lowerBend = (swing.coerceAtLeast(0f) * 0.45f + 0.14f)
                ),
                leftArm = ArticulatedLimb(
                    upper = JointAngles(xRot = swing * 0.85f, zRot = -0.05f),
                    lowerBend = ((-swing).coerceAtLeast(0f) * 0.45f + 0.14f)
                ),
                rightLeg = ArticulatedLimb(
                    upper = JointAngles(xRot = swing * 0.95f),
                    lowerBend = ((-swing).coerceAtLeast(0f) * 0.55f + 0.06f)
                ),
                leftLeg = ArticulatedLimb(
                    upper = JointAngles(xRot = -swing * 0.95f),
                    lowerBend = (swing.coerceAtLeast(0f) * 0.55f + 0.06f)
                )
            )
        }

        val smoothed = ArticulatedPlayerRigRenderer.smoothPose(entity.id, rawPose)
        val resolvedYaw = if (smoothed.overrideBodyYaw) smoothed.bodyYawDegrees else bodyYaw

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

        val name = entity.customName
        if (entity.showNametag && name != null && super.shouldShowName(entity)) {
            renderNameTag(entity, name, poseStack, bufferSource, packedLight, partialTick)
        }
    }

    override fun getTextureLocation(entity: GuardianRescuerEntity): ResourceLocation =
        resolveSkin(entity).texture

    private fun resolveSkin(entity: GuardianRescuerEntity): PlayerSkin {
        val nick = entity.skinName
        if (nick.isBlank()) return DefaultPlayerSkin.get(entity.uuid)

        val mc = Minecraft.getInstance()
        val key = nick.lowercase()
        val resolvable = entity.getSkinResolvableProfile()
        if (resolvable != null) {
            val syncedProfile = resolvable.gameProfile()
            if (syncedProfile.properties.containsKey("textures")) {
                return mc.skinManager.getInsecureSkin(syncedProfile)
            }
            val cached = resolvedProfiles[key]
            if (cached != null) {
                return mc.skinManager.getInsecureSkin(cached)
            }
            if (pendingLookups.add(key)) {
                resolvable.resolve().thenAccept { completed ->
                    resolvedProfiles[key] = completed.gameProfile()
                }
            }
        }
        return DefaultPlayerSkin.get(entity.uuid)
    }

    companion object {
        private const val MAX_CACHE = 256
        private val resolvedProfiles: MutableMap<String, GameProfile> = Collections.synchronizedMap(
            object : LinkedHashMap<String, GameProfile>(32, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, GameProfile>): Boolean =
                    size > MAX_CACHE
            }
        )
        private val pendingLookups = ConcurrentHashMap.newKeySet<String>()

        fun clearSkinCache() {
            resolvedProfiles.clear()
            pendingLookups.clear()
        }
    }
}
