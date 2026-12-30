package org.ian.revivemod.neoforge.client.rig

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import net.minecraft.client.Minecraft
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.geom.PartPose
import net.minecraft.client.model.geom.builders.CubeDeformation
import net.minecraft.client.model.geom.builders.CubeListBuilder
import net.minecraft.client.model.geom.builders.LayerDefinition
import net.minecraft.client.model.geom.builders.MeshDefinition
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.Sheets
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.client.resources.PlayerSkin
import net.minecraft.core.component.DataComponents
import net.minecraft.util.FastColor
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.PlayerModelPart
import net.minecraft.world.item.ArmorItem
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.DyedItemColor
import net.neoforged.neoforge.common.ItemAbilities
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent
import org.ian.revivemod.common.animation.rig.ArticulatedLimb
import org.ian.revivemod.common.animation.rig.ArticulatedPose
import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.animation.rig.JointAngles
import org.ian.revivemod.common.carry.CarryManager
import org.ian.revivemod.common.corpse.DecompositionStage
import org.ian.revivemod.common.forensics.EmbeddedProjectile
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.revive.HelperPhase
import org.ian.revivemod.common.revive.ReviveAnimationType
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.client.ClientReviveStateCache
import org.ian.revivemod.neoforge.client.compat.CpmCompat
import org.ian.revivemod.neoforge.client.compat.FirstPersonModelCompat
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.network.SyncCarrySessionPayload
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Baked head + hat `ModelPart` (64x64 skin UV) and dedicated `armorHead` `ModelPart`
 * (exact vanilla 64x32 armor UV with centered `CubeDeformation(1.0f)` — zero misalignment!).
 * Torso and all 4 articulated limbs (skin + overlays + armor) use seamless 2-segment
 * continuous meshes via [ContinuousLimbMesh].
 */
private class BakedHeadPart {
    val root: ModelPart = buildHeadLayer().bakeRoot()
    val head: ModelPart = root.getChild("head")
    val hat: ModelPart = head.getChild("hat")

    val armorHeadRoot: ModelPart = buildArmorHeadLayer(1.0f).bakeRoot()
    val armorHead: ModelPart = armorHeadRoot.getChild("head")

    val armorHeadTrimRoot: ModelPart = buildArmorHeadLayer(1.03f).bakeRoot()
    val armorHeadTrim: ModelPart = armorHeadTrimRoot.getChild("head")

    val skeletonHeadRoot: ModelPart = buildSkeletonHeadLayer().bakeRoot()
    val skeletonHead: ModelPart = skeletonHeadRoot.getChild("head")

    companion object {
        private fun buildHeadLayer(): LayerDefinition {
            val mesh = MeshDefinition()
            val head = mesh.root.addOrReplaceChild(
                "head",
                CubeListBuilder.create().texOffs(0, 0).addBox(-4f, -8f, -4f, 8f, 8f, 8f),
                PartPose.ZERO
            )
            head.addOrReplaceChild(
                "hat",
                CubeListBuilder.create().texOffs(32, 0).addBox(-4f, -8f, -4f, 8f, 8f, 8f, CubeDeformation(0.5f)),
                PartPose.ZERO
            )
            return LayerDefinition.create(mesh, 64, 64)
        }

        private fun buildArmorHeadLayer(deformation: Float): LayerDefinition {
            val mesh = MeshDefinition()
            mesh.root.addOrReplaceChild(
                "head",
                CubeListBuilder.create().texOffs(0, 0).addBox(-4f, -8f, -4f, 8f, 8f, 8f, CubeDeformation(deformation)),
                PartPose.ZERO
            )
            return LayerDefinition.create(mesh, 64, 32)
        }

        private fun buildSkeletonHeadLayer(): LayerDefinition {
            val mesh = MeshDefinition()
            mesh.root.addOrReplaceChild(
                "head",
                CubeListBuilder.create().texOffs(0, 0).addBox(-4f, -8f, -4f, 8f, 8f, 8f, CubeDeformation(-0.45f)),
                PartPose.ZERO
            )
            return LayerDefinition.create(mesh, 64, 32)
        }
    }
}

data class SkinLayerVisibility(
    val hat: Boolean = true,
    val jacket: Boolean = true,
    val leftSleeve: Boolean = true,
    val rightSleeve: Boolean = true,
    val leftPants: Boolean = true,
    val rightPants: Boolean = true
) {
    companion object {
        val ALL = SkinLayerVisibility()

        fun fromPlayer(player: AbstractClientPlayer): SkinLayerVisibility = SkinLayerVisibility(
            hat = player.isModelPartShown(PlayerModelPart.HAT),
            jacket = player.isModelPartShown(PlayerModelPart.JACKET),
            leftSleeve = player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE),
            rightSleeve = player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE),
            leftPants = player.isModelPartShown(PlayerModelPart.LEFT_PANTS_LEG),
            rightPants = player.isModelPartShown(PlayerModelPart.RIGHT_PANTS_LEG)
        )
    }
}

private data class SmoothedRigFrame(
    val pose: ArticulatedPose,
    val lastRenderNanos: Long
)

/**
 * Custom client-side articulated humanoid renderer active ONLY when the player (or an offline
 * downed body) is in a mod pose.
 *
 * Uses [ContinuousLimbMesh] for seamless 2-segment bending of arms, legs, and torso with exact
 * 64x64 Classic (4x12x4) and Slim (3x12x4) skin UVs and uniform `+0.25f` continuous overlays
 * (zero cracks, zero internal joint faces, zero Z-fighting).
 *
 * When a player is `ALIVE` (or walking naturally in `HelperPhase.APPROACHING`), returns `false`
 * so Minecraft delegates 100% to vanilla `PlayerRenderer`.
 */
object ArticulatedPlayerRigRenderer {
    private const val OVERLAY_INFLATION = 0.25f
    private const val PX = 1.0 / 16.0
    private val SKELETON_TEXTURE: net.minecraft.resources.ResourceLocation =
        net.minecraft.resources.ResourceLocation.withDefaultNamespace("textures/entity/skeleton/skeleton.png")
    private val EMBEDDED_ARROW_STACK: ItemStack by lazy { ItemStack(Items.ARROW) }

    private val headRig: BakedHeadPart by lazy { BakedHeadPart() }
    private val smoothedPoses = ConcurrentHashMap<Int, SmoothedRigFrame>()
    private var lastSweepNanos: Long = 0L
    private const val STALE_POSE_TTL_NANOS: Long = 5_000_000_000L
    private val renderingCoupledCarried: ThreadLocal<Boolean> = ThreadLocal.withInitial { false }

    @Volatile
    private var lastLocalCarriedRenderFrameId: Long = -1L

    fun consumeLocalCarriedRenderedInWorld(frameStamp: Long): Boolean {
        return lastLocalCarriedRenderFrameId == frameStamp
    }

    /** Current client render-frame counter updated by [FirstPersonBodyRenderer] before checking fallback. */
    @Volatile
    var currentFrameStamp: Long = 0L

    /**
     * Resolves and smooths the active [ArticulatedPose] for [player] so both [ArticulatedPlayerRigRenderer]
     * and the CPM Vanilla Model Bridge (`ReviveClientPoseRenderer`) share the exact same pose math and damping!
     */
    fun resolveSmoothedPoseForBridge(
        player: AbstractClientPlayer,
        partialTick: Float
    ): ArticulatedPose? {
        if (player.isSpectator || player.isInvisible) return null
        val target = resolveTargetArticulatedPose(player, partialTick) ?: return null
        val smoothed = smoothPose(player.id, target)
        return applyCombatArmOverlay(player, smoothed, partialTick)
    }

    /**
     * Attempts to render [player] using the continuous articulated rig.
     * Returns `true` if rendered (vanilla `PlayerRenderer.render` should cancel), or `false`
     * to delegate to vanilla rendering (including when CPM Vanilla Model Bridge is active!).
     */
    @JvmStatic
    fun tryRender(
        player: AbstractClientPlayer,
        entityYaw: Float,
        partialTick: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ): Boolean {
        if (player.isSpectator || player.isInvisible) {
            smoothedPoses.remove(player.id)
            return false
        }

        // Phase 5.8: Suppress vanilla red-falling death animation when Native Corpse is active,
        // so ONLY the articulated PlayerCorpseEntity appears cleanly on the ground!
        val syncedCfg = ClientReviveStateCache.syncedConfig
        if ((player.isDeadOrDying || player.deathTime > 0) &&
            org.ian.revivemod.common.corpse.CorpseDecompositionCalculator.isNativeCorpseActive(
                syncedCfg,
                net.neoforged.fml.ModList.get().isLoaded("corpse")
            )
        ) {
            smoothedPoses.remove(player.id)
            return true
        }

        // Phase 5.5 Coupled Carry Rendering: suppress standalone world render of a carried player
        // whenever their carrier is present in the level (unless we are currently inside the coupled sub-render!).
        if (!renderingCoupledCarried.get()) {
            val asCarried = ClientReviveStateCache.getCarryByCarriedEntityId(player.id)
            if (asCarried != null && !asCarried.removed && player.level().getEntity(asCarried.carrierEntityId) != null) {
                return true
            }
        }

        // Phase 5.9 CPM Compatibility: if player uses a custom CPM model (or ALWAYS_VANILLA_MODEL_BRIDGE),
        // do NOT cancel PlayerRenderer.render — let PlayerRendererMixin + PlayerModelMixin drive the pose!
        if (CpmCompat.shouldUseVanillaModelBridge(player)) {
            return false
        }

        val targetPose = resolveTargetArticulatedPose(player, partialTick)
        if (targetPose == null) {
            smoothedPoses.remove(player.id)
            return false
        }

        val finalPose = smoothPose(player.id, targetPose)
        val poseWithCombat = applyCombatArmOverlay(player, finalPose, partialTick)
        val yBodyRot = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot)
        val resolvedYaw = if (poseWithCombat.overrideBodyYaw) poseWithCombat.bodyYawDegrees else yBodyRot

        renderArticulatedHumanoid(
            entity = player,
            skin = player.skin,
            pose = poseWithCombat,
            resolvedYaw = resolvedYaw,
            layers = SkinLayerVisibility.fromPlayer(player),
            poseStack = poseStack,
            bufferSource = bufferSource,
            packedLight = packedLight,
            embeddedProjectiles = player.getReviveState().embeddedProjectiles
        )

        // Phase 5.5: If this player is a carrier, render the carried player/offline body/corpse DIRECTLY
        // inside the carrier's PoseStack using the carrier's exact interpolated yaw & partialTick!
        renderCoupledCarriedEntityIfCarrier(player, partialTick, poseStack, bufferSource, packedLight)
        return true
    }

    /**
     * Renders the carried player / offline body / corpse coupled directly inside [carrier]'s `PoseStack`
     * with 0ms lag. Invoked both by [tryRender] and by `PlayerRendererMixin` TAIL when the carrier
     * renders through the CPM Vanilla Model Bridge!
     */
    @JvmStatic
    fun renderCoupledCarriedEntityIfCarrier(
        carrier: AbstractClientPlayer,
        partialTick: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ) {
        if (renderingCoupledCarried.get()) return
        val asCarrier = ClientReviveStateCache.getCarryByCarrierEntityId(carrier.id) ?: return
        if (asCarrier.removed) return
        val yBodyRot = Mth.rotLerp(partialTick, carrier.yBodyRotO, carrier.yBodyRot)
        renderCoupledCarriedEntity(
            carrier = carrier,
            session = asCarrier,
            carrierYaw = yBodyRot,
            partialTick = partialTick,
            poseStack = poseStack,
            bufferSource = bufferSource,
            packedLight = packedLight
        )
    }

    /**
     * Phase 7.5B: Native first-person articulated body pass for the local player when downed
     * (torso, arms, legs, armor, and chest-tucked shield rendered with `renderHead = false`
     * so the camera is never inside the head or helmet).
     */
    fun renderFirstPersonDownedBody(
        player: AbstractClientPlayer,
        partialTick: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ): Boolean {
        if (player.isSpectator || player.isInvisible) return false
        val targetPose = resolveTargetArticulatedPose(player, partialTick) ?: return false
        val finalPose = smoothPose(player.id, targetPose)
        val poseWithCombat = applyCombatArmOverlay(player, finalPose, partialTick)
        val yBodyRot = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot)
        val resolvedYaw = if (poseWithCombat.overrideBodyYaw) poseWithCombat.bodyYawDegrees else yBodyRot

        renderArticulatedHumanoid(
            entity = player,
            skin = player.skin,
            pose = poseWithCombat,
            resolvedYaw = resolvedYaw,
            layers = SkinLayerVisibility.fromPlayer(player),
            poseStack = poseStack,
            bufferSource = bufferSource,
            packedLight = packedLight,
            embeddedProjectiles = player.getReviveState().embeddedProjectiles,
            renderHead = false
        )
        return true
    }

    /**
     * Phase 7.5B: Native first-person pass for a carrier holding a live ally or corpse in
     * `PRINCESS_CARRY`: renders the carrier's headless articulated torso/arms holding the cradled
     * body positioned slightly below the eye sightline so the path ahead stays clear while
     * providing full immersion.
     */
    fun renderFirstPersonCarrierPrincessCarry(
        carrier: AbstractClientPlayer,
        session: SyncCarrySessionPayload,
        partialTick: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ): Boolean {
        if (carrier.isSpectator || carrier.isInvisible) return false
        val targetPose = resolveTargetArticulatedPose(carrier, partialTick) ?: return false
        val finalPose = smoothPose(carrier.id, targetPose)
        val yBodyRot = Mth.rotLerp(partialTick, carrier.yBodyRotO, carrier.yBodyRot)
        val carrierScale = DownedPhysicsHelper.entityScaleOf(carrier)
        val forward = org.ian.revivemod.common.math.Vec3d.fromYawDegrees(yBodyRot.toDouble())

        poseStack.pushPose()
        // Lower gently below the eye line and nudge slightly forward so the cradled body sits naturally in lower FOV
        poseStack.translate(
            forward.x * (0.06 * carrierScale),
            -0.16 * carrierScale,
            forward.z * (0.06 * carrierScale)
        )
        renderArticulatedHumanoid(
            entity = carrier,
            skin = carrier.skin,
            pose = finalPose,
            resolvedYaw = yBodyRot,
            layers = SkinLayerVisibility.fromPlayer(carrier),
            poseStack = poseStack,
            bufferSource = bufferSource,
            packedLight = packedLight,
            renderHead = false
        )
        renderCoupledCarriedEntity(
            carrier = carrier,
            session = session,
            carrierYaw = yBodyRot,
            partialTick = partialTick,
            poseStack = poseStack,
            bufferSource = bufferSource,
            packedLight = packedLight
        )
        poseStack.popPose()
        return true
    }

    private fun renderCoupledCarriedEntity(
        carrier: AbstractClientPlayer,
        session: SyncCarrySessionPayload,
        carrierYaw: Float,
        partialTick: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ) {
        val carried = carrier.level().getEntity(session.carriedEntityId) as? LivingEntity ?: return
        if (!carried.isAlive || carried.isInvisible) return

        val mc = Minecraft.getInstance()
        val isLocalCarriedFirstPerson = (carried === mc.cameraEntity || carried.id == mc.player?.id) && mc.options.cameraType.isFirstPerson
        if (isLocalCarriedFirstPerson && !FirstPersonModelCompat.shouldRenderNativeFirstPersonBody()) {
            // Respect First-Person Model compat or disabled setting: never draw head over 1st-person camera
            return
        }
        if (isLocalCarriedFirstPerson) {
            lastLocalCarriedRenderFrameId = currentFrameStamp
        }
        val renderCarriedHead = !isLocalCarriedFirstPerson

        val carrierScale = DownedPhysicsHelper.entityScaleOf(carrier)
        val carriedScale = DownedPhysicsHelper.entityScaleOf(carried)
        val ageSeconds = (carried.tickCount + partialTick) / 20.0f
        val (smoothPickup, smoothSwap) = ClientReviveStateCache.getSmoothedCarryProgress(session)
        val local = CarryManager.computeCoupledLocalOffset(
            mode = session.mode,
            previousMode = session.previousMode,
            pickupProgress = smoothPickup,
            swapProgress = smoothSwap,
            carrierScale = carrierScale,
            carriedScale = carriedScale
        )

        // Convert carrier-local (right, up, forward) into world delta using carrier's exact interpolated yaw
        val forward = org.ian.revivemod.common.math.Vec3d.fromYawDegrees(carrierYaw.toDouble())
        val right = forward.horizontalRight()
        val worldDx = forward.x * local.forward + right.x * local.right
        val worldDy = local.up
        val worldDz = forward.z * local.forward + right.z * local.right

        val isCorpse = carried is PlayerCorpseEntity
        val stage = when (carried) {
            is AbstractClientPlayer -> carried.getReviveState().stage
            is OfflineDownedEntity -> carried.downedStage
            else -> DownedStage.SEVERE
        }

        val carriedHeadYaw = if (carried is AbstractClientPlayer && stage != DownedStage.SEVERE) {
            Mth.rotLerp(partialTick, carried.yHeadRotO, carried.yHeadRot)
        } else null
        val carriedHeadPitch = if (carried is AbstractClientPlayer && stage != DownedStage.SEVERE) {
            Mth.lerp(partialTick, carried.xRotO, carried.xRot)
        } else null

        val rawPose = ArticulatedPoseSynthesizer.calculateCarriedPose(
            mode = session.mode,
            previousMode = session.previousMode,
            pickupProgress = smoothPickup,
            swapProgress = smoothSwap,
            stage = stage,
            isCorpse = isCorpse,
            carrierYawDegrees = carrierYaw,
            ageSeconds = if (isCorpse) 0f else ageSeconds,
            carriedHeadYawDeg = carriedHeadYaw,
            carriedHeadPitchDeg = carriedHeadPitch
        )
        val smoothedCarried = smoothPose(carried.id, rawPose)
        val carriedYaw = org.ian.revivemod.common.math.Vec3d.normalizeYawDegrees(
            carrierYaw.toDouble() + local.relativeYawDegrees
        ).toFloat()

        poseStack.pushPose()
        poseStack.translate(worldDx, worldDy, worldDz)
        when (carried) {
            is AbstractClientPlayer -> {
                if (CpmCompat.shouldUseVanillaModelBridge(carried) && renderCarriedHead) {
                    // Render carried CPM player via vanilla PlayerRenderer inside carrier's PoseStack!
                    renderingCoupledCarried.set(true)
                    try {
                        val dispatcher = mc.entityRenderDispatcher
                        dispatcher.getRenderer(carried).render(
                            carried, carriedYaw, partialTick, poseStack, bufferSource, packedLight
                        )
                    } finally {
                        renderingCoupledCarried.set(false)
                    }
                } else {
                    renderArticulatedHumanoid(
                        entity = carried,
                        skin = carried.skin,
                        pose = smoothedCarried,
                        resolvedYaw = carriedYaw,
                        layers = SkinLayerVisibility.fromPlayer(carried),
                        poseStack = poseStack,
                        bufferSource = bufferSource,
                        packedLight = packedLight,
                        embeddedProjectiles = carried.getReviveState().embeddedProjectiles,
                        renderHead = renderCarriedHead
                    )
                }
            }

            is OfflineDownedEntity -> {
                val skin = OfflineDownedEntityRenderer.resolveSkinStatic(carried)
                renderArticulatedHumanoid(
                    entity = carried,
                    skin = skin,
                    pose = smoothedCarried,
                    resolvedYaw = carriedYaw,
                    layers = SkinLayerVisibility.ALL,
                    poseStack = poseStack,
                    bufferSource = bufferSource,
                    packedLight = packedLight
                )
            }

            is PlayerCorpseEntity -> {
                val skin = PlayerCorpseEntityRenderer.resolveSkinStatic(carried)
                val ownerUuid = carried.ownerUuid ?: carried.uuid
                val decayProgress = org.ian.revivemod.common.corpse.CorpseLifecycleManager
                    .resolveDecompositionProgress(carried.corpseAgeTicks, ClientReviveStateCache.syncedConfig)
                    .toFloat()
                    .coerceIn(0f, 1f)
                val decaySeed = ((ownerUuid.leastSignificantBits xor ownerUuid.mostSignificantBits) and 0xFFFFL).toFloat()
                renderArticulatedHumanoid(
                    entity = carried,
                    skin = skin,
                    pose = smoothedCarried,
                    resolvedYaw = carriedYaw,
                    layers = SkinLayerVisibility.ALL,
                    poseStack = poseStack,
                    bufferSource = bufferSource,
                    packedLight = packedLight,
                    skinTextureOverride = null,
                    skipSkinLayer = (decayProgress >= 0.999f),
                    renderInternalSkeleton = (decayProgress > 0.005f),
                    embeddedProjectiles = carried.embeddedProjectiles,
                    corpseDecayProgress = decayProgress,
                    corpseDecaySeed = decaySeed
                )
            }
        }
        poseStack.popPose()
    }

    /**
     * Reusable continuous articulated humanoid renderer shared by live players and
     * [org.ian.revivemod.neoforge.entity.OfflineDownedEntity].
     */
    fun renderArticulatedHumanoid(
        entity: LivingEntity,
        skin: PlayerSkin,
        pose: ArticulatedPose,
        resolvedYaw: Float,
        layers: SkinLayerVisibility,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int,
        skinTextureOverride: net.minecraft.resources.ResourceLocation? = null,
        skipSkinLayer: Boolean = false,
        renderInternalSkeleton: Boolean = false,
        dissolveAlpha: Float = 1.0f,
        dissolveSinkY: Float = 0.0f,
        embeddedProjectiles: List<EmbeddedProjectile> = emptyList(),
        renderHead: Boolean = true,
        corpseDecayProgress: Float = 0.0f,
        corpseDecaySeed: Float = 0.0f
    ) {
        val slim = skin.model == PlayerSkin.Model.SLIM
        val armWidth = if (slim) 3.0f else 4.0f
        val rightArmX0 = if (slim) -2.0f else -3.0f
        val leftArmX0 = -1.0f

        val overlay = LivingEntityRenderer.getOverlayCoords(entity, 0.0f)
        val entityScale = DownedPhysicsHelper.entityScaleOf(entity).toFloat()
        val clampedAlpha = dissolveAlpha.coerceIn(0.02f, 1.0f)
        val isDissolvingFade = clampedAlpha < 0.99f
        val alphaByte = (clampedAlpha * 255f).toInt().coerceIn(5, 255)
        val tintArgb = (alphaByte shl 24) or 0x00FFFFFF

        poseStack.pushPose()
        poseStack.mulPose(Axis.YP.rotationDegrees(180.0f - resolvedYaw))
        poseStack.translate(
            0.0,
            (pose.groundOffsetY * entityScale + dissolveSinkY).toDouble(),
            (pose.zOffset * entityScale).toDouble()
        )
        if (pose.bodyPitch != 0f) {
            poseStack.mulPose(Axis.XP.rotation(pose.bodyPitch))
        }
        if (pose.bodySpineSpin != 0f) {
            poseStack.mulPose(Axis.YP.rotation(pose.bodySpineSpin))
        }
        if (pose.bodyRoll != 0f) {
            poseStack.mulPose(Axis.ZP.rotation(pose.bodyRoll))
        }

        // Exact vanilla PlayerRenderer scale (0.9375 * Attributes.SCALE) and model-space inversion
        val scaledUnit = 0.9375f * entityScale
        poseStack.scale(-scaledUnit, -scaledUnit, scaledUnit)
        poseStack.translate(0.0, -1.501, 0.0)

        // Hips anchor at exact vanilla waist height (y = 12px)
        poseStack.translate(0.0, 12.0 * PX, 0.0)

        // 0. Internal articulated skeleton pass (hidden completely when decayProgress <= 0.5%,
        //    and cleanly inset inside both Classic 4px and Slim 3px skin shells when visible!)
        val shouldRenderSkeleton = renderInternalSkeleton && (corpseDecayProgress > 0.005f || skipSkinLayer)
        if (shouldRenderSkeleton) {
            renderInternalSkeletonPass(pose, slim, poseStack, bufferSource, packedLight, overlay, tintArgb, isDissolvingFade, renderHead)
        }

        // 1-3. Skin + Overlays (skipped at 100% decomposition; uses GPU continuous dissolve shader for 0%..100%!)
        if (!skipSkinLayer) {
            val activeSkinTex = skinTextureOverride ?: skin.texture
            val clampedDecay = corpseDecayProgress.coerceIn(0f, 1f)
            val useDecayShader = clampedDecay > 0.005f &&
                CorpseDecayShader.isAvailable &&
                !org.ian.revivemod.neoforge.client.IrisCompat.isShaderPackInUse()
            val decayBufferSource = if (useDecayShader) {
                CorpseDecayShader.resolveBufferSource(bufferSource)
            } else {
                null
            }
            val skinRenderType = if (useDecayShader) {
                val rt = CorpseDecayShader.getRenderType(activeSkinTex, clampedDecay, corpseDecaySeed)
                // Flush any pending batch of this RenderType BEFORE updating uDecayProgress
                decayBufferSource!!.endBatch(rt)
                CorpseDecayShader.setDecayProgress(clampedDecay, corpseDecaySeed)
                rt
            } else {
                RenderType.entityTranslucent(activeSkinTex)
            }
            val consumer = (decayBufferSource ?: bufferSource).getBuffer(skinRenderType)

            // 1. Torso + Upper Body (Head & Arms)
            poseStack.pushPose()
            applyJointRotation(poseStack, pose.torso.pitch, pose.torso.yaw, pose.torso.roll)

            ContinuousLimbMesh.renderTorso(
                poseStack = poseStack,
                consumer = consumer,
                packedLight = packedLight,
                packedOverlay = overlay,
                u = 16f,
                v = 16f,
                spineBend = pose.torso.spineBend,
                inflation = 0f,
                colorArgb = tintArgb
            )
            if (layers.jacket) {
                ContinuousLimbMesh.renderTorso(
                    poseStack = poseStack,
                    consumer = consumer,
                    packedLight = packedLight,
                    packedOverlay = overlay,
                    u = 16f,
                    v = 32f,
                    spineBend = pose.torso.spineBend,
                    inflation = OVERLAY_INFLATION,
                    colorArgb = tintArgb
                )
            }

            // Upper spine pivot at mid-torso (y = -6px) rotating by spineBend
            poseStack.translate(0.0, -6.0 * PX, 0.0)
            if (pose.torso.spineBend != 0f) {
                poseStack.mulPose(Axis.XP.rotation(pose.torso.spineBend))
            }

            // 1a. Head + Hat attached at top of torso (y = -6px above mid-torso); hidden in 1st-person local body pass
            if (renderHead) {
                poseStack.pushPose()
                poseStack.translate(0.0, -6.0 * PX, 0.0)
                headRig.hat.visible = layers.hat
                headRig.head.setRotation(pose.head.xRot, pose.head.yRot, pose.head.zRot)
                headRig.head.render(poseStack, consumer, packedLight, overlay, tintArgb)
                poseStack.popPose()
            }

            // 1b. Right Arm (continuous 2-segment mesh + sleeve overlay)
            val rightElbowBend = -abs(pose.rightArm.lowerBend)
            poseStack.pushPose()
            poseStack.translate(-5.0 * PX, -4.0 * PX, 0.0)
            applyJointRotation(poseStack, pose.rightArm.upper)
            ContinuousLimbMesh.renderLimb(
                poseStack = poseStack,
                consumer = consumer,
                packedLight = packedLight,
                packedOverlay = overlay,
                x0 = rightArmX0,
                yTop = -2.0f,
                width = armWidth,
                u = 40f,
                v = 16f,
                bendAngle = rightElbowBend,
                inflation = 0f,
                colorArgb = tintArgb
            )
            if (layers.rightSleeve) {
                ContinuousLimbMesh.renderLimb(
                    poseStack = poseStack,
                    consumer = consumer,
                    packedLight = packedLight,
                    packedOverlay = overlay,
                    x0 = rightArmX0,
                    yTop = -2.0f,
                    width = armWidth,
                    u = 40f,
                    v = 32f,
                    bendAngle = rightElbowBend,
                    inflation = OVERLAY_INFLATION,
                    colorArgb = tintArgb
                )
            }
            poseStack.popPose()

            // 1c. Left Arm (continuous 2-segment mesh + sleeve overlay)
            val leftElbowBend = -abs(pose.leftArm.lowerBend)
            poseStack.pushPose()
            poseStack.translate(5.0 * PX, -4.0 * PX, 0.0)
            applyJointRotation(poseStack, pose.leftArm.upper)
            ContinuousLimbMesh.renderLimb(
                poseStack = poseStack,
                consumer = consumer,
                packedLight = packedLight,
                packedOverlay = overlay,
                x0 = leftArmX0,
                yTop = -2.0f,
                width = armWidth,
                u = 32f,
                v = 48f,
                bendAngle = leftElbowBend,
                inflation = 0f,
                colorArgb = tintArgb
            )
            if (layers.leftSleeve) {
                ContinuousLimbMesh.renderLimb(
                    poseStack = poseStack,
                    consumer = consumer,
                    packedLight = packedLight,
                    packedOverlay = overlay,
                    x0 = leftArmX0,
                    yTop = -2.0f,
                    width = armWidth,
                    u = 48f,
                    v = 48f,
                    bendAngle = leftElbowBend,
                    inflation = OVERLAY_INFLATION,
                    colorArgb = tintArgb
                )
            }
            poseStack.popPose()

            poseStack.popPose() // end torso

            // 2. Right Leg (continuous 2-segment mesh + pants overlay)
            val rightKneeBend = abs(pose.rightLeg.lowerBend)
            poseStack.pushPose()
            poseStack.translate(-1.9 * PX, 0.0, 0.0)
            applyJointRotation(poseStack, pose.rightLeg.upper)
            ContinuousLimbMesh.renderLimb(
                poseStack = poseStack,
                consumer = consumer,
                packedLight = packedLight,
                packedOverlay = overlay,
                x0 = -2.0f,
                yTop = 0.0f,
                width = 4.0f,
                u = 0f,
                v = 16f,
                bendAngle = rightKneeBend,
                inflation = 0f,
                colorArgb = tintArgb
            )
            if (layers.rightPants) {
                ContinuousLimbMesh.renderLimb(
                    poseStack = poseStack,
                    consumer = consumer,
                    packedLight = packedLight,
                    packedOverlay = overlay,
                    x0 = -2.0f,
                    yTop = 0.0f,
                    width = 4.0f,
                    u = 0f,
                    v = 32f,
                    bendAngle = rightKneeBend,
                    inflation = OVERLAY_INFLATION,
                    colorArgb = tintArgb
                )
            }
            poseStack.popPose()

            // 3. Left Leg (continuous 2-segment mesh + pants overlay)
            val leftKneeBend = abs(pose.leftLeg.lowerBend)
            poseStack.pushPose()
            poseStack.translate(1.9 * PX, 0.0, 0.0)
            applyJointRotation(poseStack, pose.leftLeg.upper)
            ContinuousLimbMesh.renderLimb(
                poseStack = poseStack,
                consumer = consumer,
                packedLight = packedLight,
                packedOverlay = overlay,
                x0 = -2.0f,
                yTop = 0.0f,
                width = 4.0f,
                u = 16f,
                v = 48f,
                bendAngle = leftKneeBend,
                inflation = 0f,
                colorArgb = tintArgb
            )
            if (layers.leftPants) {
                ContinuousLimbMesh.renderLimb(
                    poseStack = poseStack,
                    consumer = consumer,
                    packedLight = packedLight,
                    packedOverlay = overlay,
                    x0 = -2.0f,
                    yTop = 0.0f,
                    width = 4.0f,
                    u = 0f,
                    v = 48f,
                    bendAngle = leftKneeBend,
                    inflation = OVERLAY_INFLATION,
                    colorArgb = tintArgb
                )
            }
            poseStack.popPose()
            if (useDecayShader && decayBufferSource != null) {
                decayBufferSource.endBatch(skinRenderType)
            }
        }

        // 4. Visual armor layers (helmet skipped when renderHead == false in 1st person)
        renderArmorLayers(entity, pose, slim, poseStack, bufferSource, packedLight, overlay, alphaByte, isDissolvingFade, renderHead)

        // 5. Held items rendered after skin/armor buffers using separate MultiBufferSource calls
        if (!isDissolvingFade || clampedAlpha > 0.35f) {
            renderHeldItemOnRig(entity, pose, HumanoidArm.RIGHT, poseStack, bufferSource, packedLight)
            renderHeldItemOnRig(entity, pose, HumanoidArm.LEFT, poseStack, bufferSource, packedLight)
        }

        // 6. Phase 5.95: Forensic embedded arrows stuck directly into their wounded bone!
        if (embeddedProjectiles.isNotEmpty() && clampedAlpha > 0.20f) {
            val visibleProjectiles = if (renderHead) embeddedProjectiles else embeddedProjectiles.filter { it.region != BodyRegion.HEAD }
            if (visibleProjectiles.isNotEmpty()) {
                renderEmbeddedProjectilesOnRig(entity, pose, visibleProjectiles, poseStack, bufferSource, packedLight)
            }
        }

        poseStack.popPose()
    }

    private fun renderEmbeddedProjectilesOnRig(
        entity: LivingEntity,
        pose: ArticulatedPose,
        projectiles: List<EmbeddedProjectile>,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ) {
        val itemRenderer = Minecraft.getInstance().itemRenderer
        for ((idx, proj) in projectiles.withIndex()) {
            poseStack.pushPose()
            when (proj.region) {
                BodyRegion.HEAD -> {
                    applyJointRotation(poseStack, pose.torso.pitch, pose.torso.yaw, pose.torso.roll)
                    poseStack.translate(0.0, -6.0 * PX, 0.0)
                    if (pose.torso.spineBend != 0f) poseStack.mulPose(Axis.XP.rotation(pose.torso.spineBend))
                    poseStack.translate(0.0, -6.0 * PX, 0.0)
                    applyJointRotation(poseStack, pose.head.xRot, pose.head.yRot, pose.head.zRot)
                    poseStack.translate(
                        (proj.offsetX * 0.6f).toDouble(),
                        (-4.0 * PX + proj.offsetY * 0.45f).toDouble(),
                        (proj.offsetZ * 0.6f).toDouble()
                    )
                }
                BodyRegion.TORSO -> {
                    applyJointRotation(poseStack, pose.torso.pitch, pose.torso.yaw, pose.torso.roll)
                    poseStack.translate(
                        (proj.offsetX * 0.7f).toDouble(),
                        (-6.0 * PX + proj.offsetY * 0.65f).toDouble(),
                        (proj.offsetZ * 0.55f).toDouble()
                    )
                }
                BodyRegion.RIGHT_ARM -> {
                    applyJointRotation(poseStack, pose.torso.pitch, pose.torso.yaw, pose.torso.roll)
                    poseStack.translate(0.0, -6.0 * PX, 0.0)
                    if (pose.torso.spineBend != 0f) poseStack.mulPose(Axis.XP.rotation(pose.torso.spineBend))
                    poseStack.translate(-5.0 * PX, -4.0 * PX, 0.0)
                    applyJointRotation(poseStack, pose.rightArm.upper)
                    poseStack.translate(-1.0 * PX, (4.0 * PX + proj.offsetY * 0.35f).toDouble(), 0.0)
                }
                BodyRegion.LEFT_ARM -> {
                    applyJointRotation(poseStack, pose.torso.pitch, pose.torso.yaw, pose.torso.roll)
                    poseStack.translate(0.0, -6.0 * PX, 0.0)
                    if (pose.torso.spineBend != 0f) poseStack.mulPose(Axis.XP.rotation(pose.torso.spineBend))
                    poseStack.translate(5.0 * PX, -4.0 * PX, 0.0)
                    applyJointRotation(poseStack, pose.leftArm.upper)
                    poseStack.translate(1.0 * PX, (4.0 * PX + proj.offsetY * 0.35f).toDouble(), 0.0)
                }
                BodyRegion.RIGHT_LEG -> {
                    poseStack.translate(-1.9 * PX, 0.0, 0.0)
                    applyJointRotation(poseStack, pose.rightLeg.upper)
                    poseStack.translate(0.0, (5.0 * PX + proj.offsetY * 0.35f).toDouble(), 0.0)
                }
                BodyRegion.LEFT_LEG -> {
                    poseStack.translate(1.9 * PX, 0.0, 0.0)
                    applyJointRotation(poseStack, pose.leftLeg.upper)
                    poseStack.translate(0.0, (5.0 * PX + proj.offsetY * 0.35f).toDouble(), 0.0)
                }
            }
            poseStack.mulPose(Axis.YP.rotationDegrees(proj.yawDeg + idx * 17f))
            poseStack.mulPose(Axis.XP.rotationDegrees(proj.pitchDeg + 35f))
            poseStack.mulPose(Axis.ZP.rotationDegrees(45f))
            poseStack.scale(0.58f, 0.58f, 0.58f)
            itemRenderer.renderStatic(
                EMBEDDED_ARROW_STACK,
                ItemDisplayContext.FIXED,
                packedLight,
                OverlayTexture.NO_OVERLAY,
                poseStack,
                bufferSource,
                entity.level(),
                entity.id + idx
            )
            poseStack.popPose()
        }
    }

    /**
     * Renders an internal articulated Minecraft skeleton aligned to the exact same joint hierarchy
     * (`torso`, `skull`, `arms`, `legs`) cleanly centered and shortened inside BOTH Classic (4px)
     * and Slim (3px) skin volumes (`>= 0.70px` lateral clearance and `~1.0px` fingertip/sole
     * clearance) so bones NEVER poke through un-eroded skin or cause Z-fighting!
     */
    private fun renderInternalSkeletonPass(
        pose: ArticulatedPose,
        slim: Boolean,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int,
        overlay: Int,
        tintArgb: Int = -1,
        translucent: Boolean = false,
        renderHead: Boolean = true
    ) {
        val skelConsumer = bufferSource.getBuffer(
            if (translucent) RenderType.entityTranslucent(SKELETON_TEXTURE)
            else RenderType.entityCutoutNoCull(SKELETON_TEXTURE)
        )

        // Center bone shafts strictly inside skin arm volumes:
        // Classic: Right [-3..+1] center=-1.0, Left [-1..+3] center=+1.0
        // Slim:    Right [-2..+1] center=-0.5, Left [-1..+2] center=+0.5
        val rightBoneArmX0 = (if (slim) -0.5f else -1.0f) - 1.0f
        val leftBoneArmX0 = (if (slim) 0.5f else 1.0f) - 1.0f

        // 1. Ribcage torso + skull + bone arms
        poseStack.pushPose()
        applyJointRotation(poseStack, pose.torso.pitch, pose.torso.yaw, pose.torso.roll)
        ContinuousLimbMesh.renderTorso(
            poseStack = poseStack,
            consumer = skelConsumer,
            packedLight = packedLight,
            packedOverlay = overlay,
            u = 16f,
            v = 16f,
            spineBend = pose.torso.spineBend,
            inflation = -0.35f,
            texH = 32f,
            colorArgb = tintArgb
        )

        poseStack.translate(0.0, -6.0 * PX, 0.0)
        if (pose.torso.spineBend != 0f) {
            poseStack.mulPose(Axis.XP.rotation(pose.torso.spineBend))
        }

        // Skull (slightly inset with CubeDeformation(-0.45f))
        if (renderHead) {
            poseStack.pushPose()
            poseStack.translate(0.0, -6.0 * PX, 0.0)
            headRig.skeletonHead.setRotation(pose.head.xRot, pose.head.yRot, pose.head.zRot)
            headRig.skeletonHead.render(poseStack, skelConsumer, packedLight, overlay, tintArgb)
            poseStack.popPose()
        }

        // Right bone arm (centered inside Classic/Slim skin arm; shortened y in [-1.1..+8.9] vs skin [-2.0..+10.0])
        poseStack.pushPose()
        poseStack.translate(-5.0 * PX, -4.0 * PX, 0.0)
        applyJointRotation(poseStack, pose.rightArm.upper)
        ContinuousLimbMesh.renderLimb(
            poseStack = poseStack,
            consumer = skelConsumer,
            packedLight = packedLight,
            packedOverlay = overlay,
            x0 = rightBoneArmX0,
            yTop = -1.3f,
            width = 2.0f,
            u = 40f,
            v = 16f,
            bendAngle = -abs(pose.rightArm.lowerBend),
            inflation = -0.20f,
            texH = 32f,
            colorArgb = tintArgb,
            depth = 2.0f,
            length = 10.4f
        )
        poseStack.popPose()

        // Left bone arm (centered inside Classic/Slim skin arm; shortened y in [-1.1..+8.9] vs skin [-2.0..+10.0])
        poseStack.pushPose()
        poseStack.translate(5.0 * PX, -4.0 * PX, 0.0)
        applyJointRotation(poseStack, pose.leftArm.upper)
        ContinuousLimbMesh.renderLimb(
            poseStack = poseStack,
            consumer = skelConsumer,
            packedLight = packedLight,
            packedOverlay = overlay,
            x0 = leftBoneArmX0,
            yTop = -1.3f,
            width = 2.0f,
            u = 40f,
            v = 16f,
            bendAngle = -abs(pose.leftArm.lowerBend),
            inflation = -0.20f,
            texH = 32f,
            mirror = true,
            colorArgb = tintArgb,
            depth = 2.0f,
            length = 10.4f
        )
        poseStack.popPose()

        poseStack.popPose() // end torso

        // Right bone leg (inset inside skin leg; shortened y in [+0.75..+11.05] vs skin [0.0..12.0])
        poseStack.pushPose()
        poseStack.translate(-1.9 * PX, 0.0, 0.0)
        applyJointRotation(poseStack, pose.rightLeg.upper)
        ContinuousLimbMesh.renderLimb(
            poseStack = poseStack,
            consumer = skelConsumer,
            packedLight = packedLight,
            packedOverlay = overlay,
            x0 = -1.0f,
            yTop = 0.6f,
            width = 2.0f,
            u = 0f,
            v = 16f,
            bendAngle = abs(pose.rightLeg.lowerBend),
            inflation = -0.15f,
            texH = 32f,
            colorArgb = tintArgb,
            depth = 2.0f,
            length = 10.6f
        )
        poseStack.popPose()

        // Left bone leg (inset inside skin leg; shortened y in [+0.75..+11.05] vs skin [0.0..12.0])
        poseStack.pushPose()
        poseStack.translate(1.9 * PX, 0.0, 0.0)
        applyJointRotation(poseStack, pose.leftLeg.upper)
        ContinuousLimbMesh.renderLimb(
            poseStack = poseStack,
            consumer = skelConsumer,
            packedLight = packedLight,
            packedOverlay = overlay,
            x0 = -1.0f,
            yTop = 0.6f,
            width = 2.0f,
            u = 0f,
            v = 16f,
            bendAngle = abs(pose.leftLeg.lowerBend),
            inflation = -0.15f,
            texH = 32f,
            mirror = true,
            colorArgb = tintArgb,
            depth = 2.0f,
            length = 10.6f
        )
        poseStack.popPose()
    }

    private fun renderArmorLayers(
        entity: LivingEntity,
        pose: ArticulatedPose,
        slim: Boolean,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int,
        overlay: Int,
        alphaByte: Int = 255,
        translucent: Boolean = false,
        renderHead: Boolean = true
    ) {
        val trimAtlas = Minecraft.getInstance().modelManager.getAtlas(Sheets.ARMOR_TRIMS_SHEET)

        val slots = if (renderHead) {
            listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
        } else {
            listOf(EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
        }
        for (slot in slots) {
            val stack = entity.getItemBySlot(slot)
            val armorItem = stack.item as? ArmorItem ?: continue
            val innerLayer = slot == EquipmentSlot.LEGS
            val baseInflation = if (innerLayer) 0.5f else 1.0f

            // 1. Base armor layers (with dyeable tint support for leather armor + dissolve alpha!)
            for (layer in armorItem.material.value().layers()) {
                val baseRgb = if (layer.dyeable()) {
                    DyedItemColor.getOrDefault(stack, -6265536) and 0x00FFFFFF
                } else {
                    0x00FFFFFF
                }
                val colorArgb = (alphaByte shl 24) or baseRgb
                val tex = layer.texture(innerLayer)
                val armorConsumer = bufferSource.getBuffer(
                    if (translucent) RenderType.entityTranslucent(tex) else RenderType.armorCutoutNoCull(tex)
                )
                renderArmorSlotGeometry(
                    slot = slot,
                    pose = pose,
                    slim = slim,
                    poseStack = poseStack,
                    consumer = armorConsumer,
                    packedLight = packedLight,
                    overlay = overlay,
                    inflation = baseInflation,
                    colorArgb = colorArgb,
                    useOuterTrimHead = false
                )
            }

            if (translucent && alphaByte < 110) continue

            // 2. Armor Trims (uses Sheets.ARMOR_TRIMS_SHEET sprite wrapper for exact 64x32 trim UV mapping!)
            val trim = stack.get(DataComponents.TRIM)
            if (trim != null) {
                val trimLoc = if (innerLayer) trim.innerTexture(armorItem.material) else trim.outerTexture(armorItem.material)
                val sprite = trimAtlas.getSprite(trimLoc)
                val trimConsumer = sprite.wrap(
                    bufferSource.getBuffer(Sheets.armorTrimsSheet(trim.pattern().value().decal()))
                )
                renderArmorSlotGeometry(
                    slot = slot,
                    pose = pose,
                    slim = slim,
                    poseStack = poseStack,
                    consumer = trimConsumer,
                    packedLight = packedLight,
                    overlay = overlay,
                    inflation = baseInflation + 0.03f,
                    colorArgb = (alphaByte shl 24) or 0x00FFFFFF,
                    useOuterTrimHead = true
                )
            }

            // 3. Enchantment Glint
            if (stack.hasFoil()) {
                val glintConsumer = bufferSource.getBuffer(RenderType.armorEntityGlint())
                renderArmorSlotGeometry(
                    slot = slot,
                    pose = pose,
                    slim = slim,
                    poseStack = poseStack,
                    consumer = glintConsumer,
                    packedLight = packedLight,
                    overlay = overlay,
                    inflation = baseInflation + 0.05f,
                    colorArgb = (alphaByte shl 24) or 0x00FFFFFF,
                    useOuterTrimHead = true
                )
            }
        }
    }

    /**
     * Renders a single armor slot following the EXACT same hierarchy, `PoseStack`, pivots,
     * `spineBend`, and continuous 2-segment bends as the articulated skin rig.
     * Always uses vanilla 4px armor arm UV width (`w = 4f`) centered on Classic/Slim arms,
     * with `mirror = true` on left arm and left leg matching `HumanoidArmorModel`.
     */
    private fun renderArmorSlotGeometry(
        slot: EquipmentSlot,
        pose: ArticulatedPose,
        slim: Boolean,
        poseStack: PoseStack,
        consumer: VertexConsumer,
        packedLight: Int,
        overlay: Int,
        inflation: Float,
        colorArgb: Int,
        useOuterTrimHead: Boolean
    ) {
        // Armor textures (layer_1) always have 4px wide sleeves; center them cleanly over Slim (3px) or Classic (4px) arms!
        val rightArmorArmX0 = if (slim) -2.5f else -3.0f
        val leftArmorArmX0 = if (slim) -1.5f else -1.0f

        when (slot) {
            EquipmentSlot.HEAD -> {
                poseStack.pushPose()
                applyJointRotation(poseStack, pose.torso.pitch, pose.torso.yaw, pose.torso.roll)
                poseStack.translate(0.0, -6.0 * PX, 0.0)
                if (pose.torso.spineBend != 0f) poseStack.mulPose(Axis.XP.rotation(pose.torso.spineBend))
                poseStack.translate(0.0, -6.0 * PX, 0.0)
                val helmetPart = if (useOuterTrimHead) headRig.armorHeadTrim else headRig.armorHead
                helmetPart.setRotation(pose.head.xRot, pose.head.yRot, pose.head.zRot)
                helmetPart.render(poseStack, consumer, packedLight, overlay, colorArgb)
                poseStack.popPose()
            }

            EquipmentSlot.CHEST -> {
                poseStack.pushPose()
                applyJointRotation(poseStack, pose.torso.pitch, pose.torso.yaw, pose.torso.roll)
                ContinuousLimbMesh.renderTorso(
                    poseStack = poseStack,
                    consumer = consumer,
                    packedLight = packedLight,
                    packedOverlay = overlay,
                    u = 16f,
                    v = 16f,
                    spineBend = pose.torso.spineBend,
                    inflation = inflation,
                    texH = 32f,
                    colorArgb = colorArgb
                )
                poseStack.translate(0.0, -6.0 * PX, 0.0)
                if (pose.torso.spineBend != 0f) poseStack.mulPose(Axis.XP.rotation(pose.torso.spineBend))

                // Right sleeve (continuous 2-segment bendable arm armor, exact 4px UV width)
                poseStack.pushPose()
                poseStack.translate(-5.0 * PX, -4.0 * PX, 0.0)
                applyJointRotation(poseStack, pose.rightArm.upper)
                ContinuousLimbMesh.renderLimb(
                    poseStack = poseStack,
                    consumer = consumer,
                    packedLight = packedLight,
                    packedOverlay = overlay,
                    x0 = rightArmorArmX0,
                    yTop = -2f,
                    width = 4f,
                    u = 40f,
                    v = 16f,
                    bendAngle = -abs(pose.rightArm.lowerBend),
                    inflation = inflation,
                    texH = 32f,
                    mirror = false,
                    colorArgb = colorArgb
                )
                poseStack.popPose()

                // Left sleeve (mirrored vanilla UV parity + continuous 2-segment bend)
                poseStack.pushPose()
                poseStack.translate(5.0 * PX, -4.0 * PX, 0.0)
                applyJointRotation(poseStack, pose.leftArm.upper)
                ContinuousLimbMesh.renderLimb(
                    poseStack = poseStack,
                    consumer = consumer,
                    packedLight = packedLight,
                    packedOverlay = overlay,
                    x0 = leftArmorArmX0,
                    yTop = -2f,
                    width = 4f,
                    u = 40f,
                    v = 16f,
                    bendAngle = -abs(pose.leftArm.lowerBend),
                    inflation = inflation,
                    texH = 32f,
                    mirror = true,
                    colorArgb = colorArgb
                )
                poseStack.popPose()
                poseStack.popPose()
            }

            EquipmentSlot.LEGS, EquipmentSlot.FEET -> {
                if (slot == EquipmentSlot.LEGS) {
                    poseStack.pushPose()
                    applyJointRotation(poseStack, pose.torso.pitch, pose.torso.yaw, pose.torso.roll)
                    ContinuousLimbMesh.renderTorso(
                        poseStack = poseStack,
                        consumer = consumer,
                        packedLight = packedLight,
                        packedOverlay = overlay,
                        u = 16f,
                        v = 16f,
                        spineBend = pose.torso.spineBend,
                        inflation = inflation,
                        texH = 32f,
                        colorArgb = colorArgb
                    )
                    poseStack.popPose()
                }

                // Right leg armor (leggings / boot)
                poseStack.pushPose()
                poseStack.translate(-1.9 * PX, 0.0, 0.0)
                applyJointRotation(poseStack, pose.rightLeg.upper)
                ContinuousLimbMesh.renderLimb(
                    poseStack = poseStack,
                    consumer = consumer,
                    packedLight = packedLight,
                    packedOverlay = overlay,
                    x0 = -2f,
                    yTop = 0f,
                    width = 4f,
                    u = 0f,
                    v = 16f,
                    bendAngle = abs(pose.rightLeg.lowerBend),
                    inflation = inflation,
                    texH = 32f,
                    mirror = false,
                    colorArgb = colorArgb
                )
                poseStack.popPose()

                // Left leg armor (mirrored vanilla UV parity + continuous 2-segment bend)
                poseStack.pushPose()
                poseStack.translate(1.9 * PX, 0.0, 0.0)
                applyJointRotation(poseStack, pose.leftLeg.upper)
                ContinuousLimbMesh.renderLimb(
                    poseStack = poseStack,
                    consumer = consumer,
                    packedLight = packedLight,
                    packedOverlay = overlay,
                    x0 = -2f,
                    yTop = 0f,
                    width = 4f,
                    u = 0f,
                    v = 16f,
                    bendAngle = abs(pose.leftLeg.lowerBend),
                    inflation = inflation,
                    texH = 32f,
                    mirror = true,
                    colorArgb = colorArgb
                )
                poseStack.popPose()
            }

            else -> {}
        }
    }

    fun smoothPose(entityId: Int, targetPose: ArticulatedPose): ArticulatedPose {
        val nowNanos = System.nanoTime()
        val prevFrame = smoothedPoses[entityId]
        val finalPose = if (prevFrame != null) {
            val dtSec = ((nowNanos - prevFrame.lastRenderNanos) / 1_000_000_000.0f).coerceIn(0.001f, 0.1f)
            // Canonicalize equivalent upright representations: (bodyYaw, spineSpin=PI) == (bodyYaw+180, spineSpin=0)
            val prevAligned = if (
                abs(abs(prevFrame.pose.bodySpineSpin - targetPose.bodySpineSpin) - ArticulatedPoseSynthesizer.FULL_PI) < 0.15f &&
                abs(prevFrame.pose.bodyPitch) < 0.25f &&
                abs(targetPose.bodyPitch) < 0.25f
            ) {
                prevFrame.pose.copy(
                    bodyYawDegrees = targetPose.bodyYawDegrees,
                    bodySpineSpin = targetPose.bodySpineSpin
                )
            } else {
                prevFrame.pose
            }
            val damped = prevAligned.dampToward(targetPose, dtSec, stiffness = 18f)
            // While lying flat or actively turning over, keep bodyPitch and spineSpin exact so it NEVER
            // drifts toward 0 (standing up) or lags on the final tick of SUPINE <-> PRONE turning!
            val bothLyingFlat = abs(prevAligned.bodyPitch - (-ArticulatedPoseSynthesizer.HALF_PI)) < 0.05f &&
                abs(targetPose.bodyPitch - (-ArticulatedPoseSynthesizer.HALF_PI)) < 0.05f
            if (bothLyingFlat) {
                damped.copy(
                    bodyPitch = targetPose.bodyPitch,
                    bodySpineSpin = targetPose.bodySpineSpin,
                    zOffset = targetPose.zOffset
                )
            } else {
                damped
            }
        } else {
            targetPose
        }
        smoothedPoses[entityId] = SmoothedRigFrame(finalPose, nowNanos)
        if (nowNanos - lastSweepNanos > STALE_POSE_TTL_NANOS) {
            lastSweepNanos = nowNanos
            smoothedPoses.entries.removeIf { (_, frame) -> nowNanos - frame.lastRenderNanos > STALE_POSE_TTL_NANOS }
        }
        return finalPose
    }

    fun onClientEntityLeaveLevel(event: EntityLeaveLevelEvent) {
        if (!event.level.isClientSide) return
        smoothedPoses.remove(event.entity.id)
    }

    fun clearCache() {
        smoothedPoses.clear()
    }

    fun removeEntityCache(entityId: Int) {
        smoothedPoses.remove(entityId)
    }

    private fun applyJointRotation(poseStack: PoseStack, angles: JointAngles) {
        applyJointRotation(poseStack, angles.xRot, angles.yRot, angles.zRot)
    }

    /** Matches exact vanilla `ModelPart.translateAndRotate` Z -> Y -> X rotation order. */
    private fun applyJointRotation(poseStack: PoseStack, xRot: Float, yRot: Float, zRot: Float) {
        if (zRot != 0f) poseStack.mulPose(Axis.ZP.rotation(zRot))
        if (yRot != 0f) poseStack.mulPose(Axis.YP.rotation(yRot))
        if (xRot != 0f) poseStack.mulPose(Axis.XP.rotation(xRot))
    }

    private fun renderHeldItemOnRig(
        entity: LivingEntity,
        pose: ArticulatedPose,
        arm: HumanoidArm,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ) {
        val itemStack: ItemStack = if (entity.mainArm == arm) entity.mainHandItem else entity.offhandItem
        if (itemStack.isEmpty) return

        val isLeft = arm == HumanoidArm.LEFT
        val limb = if (isLeft) pose.leftArm else pose.rightArm
        val elbowBend = -abs(limb.lowerBend)

        poseStack.pushPose()
        applyJointRotation(poseStack, pose.torso.pitch, pose.torso.yaw, pose.torso.roll)
        poseStack.translate(0.0, -6.0 * PX, 0.0)
        if (pose.torso.spineBend != 0f) {
            poseStack.mulPose(Axis.XP.rotation(pose.torso.spineBend))
        }
        poseStack.translate((if (isLeft) 5.0 else -5.0) * PX, -4.0 * PX, 0.0)
        applyJointRotation(poseStack, limb.upper)
        // Forearm elbow joint pivot at y = +4px from shoulder
        poseStack.translate(0.0, 4.0 * PX, 0.0)
        if (elbowBend != 0f) {
            poseStack.mulPose(Axis.XP.rotation(elbowBend))
        }

        poseStack.mulPose(Axis.XP.rotationDegrees(-90.0f))
        poseStack.mulPose(Axis.YP.rotationDegrees(180.0f))

        // Phase 7.5B: Bring blocking shield close & angled defensively across chest/face in LIGHT + SUPINE
        val isSupineShieldBlocking = entity is AbstractClientPlayer &&
            entity.getReviveState().let { it.isDowned && it.posture == DownedPosture.SUPINE } &&
            entity.isUsingItem &&
            itemStack.canPerformAction(ItemAbilities.SHIELD_BLOCK) &&
            ((entity.usedItemHand == InteractionHand.MAIN_HAND) == (entity.mainArm == arm))

        if (isSupineShieldBlocking) {
            val sideSign = if (isLeft) 1.0f else -1.0f
            poseStack.translate(sideSign * 1.6 * PX, 0.04, -0.17)
            poseStack.mulPose(Axis.XP.rotationDegrees(-16.0f))
            poseStack.mulPose(Axis.YP.rotationDegrees(14.0f * sideSign))
            poseStack.mulPose(Axis.ZP.rotationDegrees(18.0f * sideSign))
        } else {
            poseStack.translate((if (isLeft) 1 else -1) * PX, 0.125, -0.35)
        }
        val displayContext = if (isLeft) ItemDisplayContext.THIRD_PERSON_LEFT_HAND else ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
        Minecraft.getInstance().gameRenderer.itemInHandRenderer.renderItem(
            entity, itemStack, displayContext, isLeft, poseStack, bufferSource, packedLight
        )
        poseStack.popPose()
    }

    private fun applyCombatArmOverlay(
        player: AbstractClientPlayer,
        pose: ArticulatedPose,
        partialTick: Float
    ): ArticulatedPose {
        if (!pose.preserveRightArm && !pose.preserveLeftArm) return pose

        val swing = player.getAttackAnim(partialTick)
        val swingPitch = if (swing > 0f) -1.25f - sin(swing * Math.PI.toFloat()) * 1.15f else 0f

        var rightArm = pose.rightArm
        var leftArm = pose.leftArm

        val mainIsRight = player.mainArm == HumanoidArm.RIGHT
        val blocking = player.isUsingItem && player.useItem.canPerformAction(ItemAbilities.SHIELD_BLOCK)
        val shieldArm = if (blocking) {
            if (player.usedItemHand == InteractionHand.MAIN_HAND) player.mainArm else player.mainArm.opposite
        } else null

        if (pose.preserveRightArm) {
            rightArm = when {
                shieldArm == HumanoidArm.RIGHT -> ArticulatedPoseSynthesizer.buildSupineShieldBlockingArm(isRightArm = true)
                mainIsRight && swing > 0f -> ArticulatedLimb(JointAngles(xRot = swingPitch, zRot = 0.12f), lowerBend = 0.35f)
                else -> rightArm
            }
        }
        if (pose.preserveLeftArm) {
            leftArm = when {
                shieldArm == HumanoidArm.LEFT -> ArticulatedPoseSynthesizer.buildSupineShieldBlockingArm(isRightArm = false)
                !mainIsRight && swing > 0f -> ArticulatedLimb(JointAngles(xRot = swingPitch, zRot = -0.12f), lowerBend = 0.35f)
                else -> leftArm
            }
        }
        return pose.copy(rightArm = rightArm, leftArm = leftArm)
    }

    private fun resolveTargetArticulatedPose(
        player: AbstractClientPlayer,
        partialTick: Float
    ): ArticulatedPose? {
        val ageSeconds = (player.tickCount + partialTick) / 20.0f

        // 1. Debug pose preview (`/revive debug pose ...`)
        val debugPose = ClientReviveStateCache.getDebugPose(player.id)
        if (debugPose != null && debugPose.active) {
            return resolveDebugPose(player, debugPose.poseKey, debugPose.progress, debugPose.helperRole, ageSeconds)
        }

        val state = player.getReviveState()

        // 1b. Phase 5.5/7.5B: Player is being carried (fallback if carrier is culled/out of sight)
        val asCarried = ClientReviveStateCache.getCarryByCarriedEntityId(player.id)
        if (asCarried != null && !asCarried.removed && state.isDowned) {
            val carrier = player.level().getEntity(asCarried.carrierEntityId) as? LivingEntity
            val carrierYaw = if (carrier != null) Mth.rotLerp(partialTick, carrier.yBodyRotO, carrier.yBodyRot) else state.bodyYaw.toFloat()
            val (smoothPickup, smoothSwap) = ClientReviveStateCache.getSmoothedCarryProgress(asCarried)
            val carriedHeadYaw = if (state.stage != DownedStage.SEVERE) {
                Mth.rotLerp(partialTick, player.yHeadRotO, player.yHeadRot)
            } else null
            val carriedHeadPitch = if (state.stage != DownedStage.SEVERE) {
                Mth.lerp(partialTick, player.xRotO, player.xRot)
            } else null
            return ArticulatedPoseSynthesizer.calculateCarriedPose(
                mode = asCarried.mode,
                previousMode = asCarried.previousMode,
                pickupProgress = smoothPickup,
                swapProgress = smoothSwap,
                stage = state.stage,
                isCorpse = false,
                carrierYawDegrees = carrierYaw,
                ageSeconds = ageSeconds,
                carriedHeadYawDeg = carriedHeadYaw,
                carriedHeadPitchDeg = carriedHeadPitch
            )
        }

        // 1c. Phase 5.5/7.5B: Player is carrying a downed ally or corpse (with pickup/swap/stabilize animation)
        val asCarrier = ClientReviveStateCache.getCarryByCarrierEntityId(player.id)
        if (asCarrier != null && !asCarrier.removed && !state.isDowned) {
            val walkDist = player.walkAnimation.position(partialTick)
            val walkSpeed = player.walkAnimation.speed(partialTick)
            val bodyYaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot)
            val (smoothPickup, smoothSwap) = ClientReviveStateCache.getSmoothedCarryProgress(asCarrier)
            return ArticulatedPoseSynthesizer.calculateCarrierPose(
                mode = asCarrier.mode,
                previousMode = asCarrier.previousMode,
                pickupProgress = smoothPickup,
                swapProgress = smoothSwap,
                stabilizing = asCarrier.stabilizing,
                walkDistance = walkDist,
                moveSpeed = walkSpeed,
                ageSeconds = ageSeconds,
                carrierYawDegrees = bodyYaw
            )
        }

        // 2. Active revive session where this player is the downed target (only animate lift once a helper is LIFTING)
        val asTarget = ClientReviveStateCache.getSessionByTargetEntityId(player.id)
        if (asTarget != null && !asTarget.removed && state.isDowned && asTarget.liftingHelperCount > 0) {
            return ArticulatedPoseSynthesizer.calculateReviveTargetPose(
                stage = state.stage,
                animationType = asTarget.animationType,
                initialPosture = state.posture,
                bodyYawDegrees = asTarget.anchorYaw.toFloat(),
                progress = asTarget.progress.toFloat(),
                ageSeconds = ageSeconds
            )
        }

        // 3. Active revive session where this player is a helper
        val asHelper = ClientReviveStateCache.getSessionForHelperEntityId(player.id)
        if (asHelper != null && !asHelper.removed && !state.isDowned) {
            val syncedSlot = asHelper.slotForEntity(player.id)
            // While walking naturally toward the slot in APPROACHING phase, let vanilla walk animation play!
            if (syncedSlot?.phase == HelperPhase.APPROACHING) {
                return null
            }
            val slotIndex = asHelper.slotIndexForEntity(player.id).coerceAtLeast(0)
            val facingYaw = syncedSlot?.slotYaw?.toFloat() ?: player.yBodyRot
            val deltaY = syncedSlot?.deltaY?.toFloat() ?: (player.y - asHelper.anchorY).toFloat()
            val inPlaceSafe = syncedSlot?.inPlaceSafe == true
            val hScale = syncedSlot?.helperScale ?: DownedPhysicsHelper.entityScaleOf(player).toFloat()
            return ArticulatedPoseSynthesizer.calculateReviveHelperPose(
                animationType = asHelper.animationType,
                slotIndex = slotIndex,
                facingYawDegrees = facingYaw,
                progress = asHelper.progress.toFloat(),
                helperDeltaY = deltaY,
                inPlaceSafe = inPlaceSafe,
                helperScale = hScale,
                targetScale = asHelper.targetScale
            )
        }

        if (!state.isDowned) return null

        val gameTime = player.level().gameTime

        val fallClock = ClientReviveStateCache.getFallClock(player.id)
        val fallProgress = if (fallClock != null && fallClock.durationTicks > 0) {
            (((gameTime - fallClock.clientStartGameTime).toFloat() + partialTick) / fallClock.durationTicks.toFloat()).coerceIn(0f, 1f)
        } else if (state.fall.active && state.fall.durationTicks > 0) {
            ((state.fall.elapsedTicks + partialTick) / state.fall.durationTicks.toFloat()).coerceIn(0f, 1f)
        } else 1f
        val fallTransitionType = fallClock?.transitionType ?: state.fall.transitionType
        val preFallState = fallClock?.preFallState ?: state.fall.preFallState
        val fallInitialYaw = (fallClock?.initialYawDegrees ?: state.fall.initialYawDegrees).toFloat()

        val dropClock = ClientReviveStateCache.getDropBackClock(player.id)
        val dropBackProgress: Float
        val dropBackFrom: Float
        if (dropClock != null && dropClock.durationTicks > 0) {
            dropBackProgress = (((gameTime - dropClock.clientStartGameTime).toFloat() + partialTick) / dropClock.durationTicks.toFloat()).coerceIn(0f, 1f)
            dropBackFrom = dropClock.fromProgress.toFloat()
        } else if (state.dropBack.active && state.dropBack.durationTicks > 0) {
            dropBackProgress = ((state.dropBack.elapsedTicks + partialTick) / state.dropBack.durationTicks.toFloat()).coerceIn(0f, 1f)
            dropBackFrom = state.dropBack.fromProgress.toFloat()
        } else {
            dropBackProgress = 1f
            dropBackFrom = 0f
        }

        val rollClock = ClientReviveStateCache.getRollClock(player.id)
        val rollProgress: Float
        val rollFrom: DownedPosture
        val rollTo: DownedPosture
        if (rollClock != null && rollClock.durationTicks > 0) {
            rollProgress = (((gameTime - rollClock.clientStartGameTime).toFloat() + partialTick) / rollClock.durationTicks.toFloat()).coerceIn(0f, 1f)
            rollFrom = rollClock.fromPosture
            rollTo = rollClock.targetPosture
        } else if (state.roll.active && state.roll.durationTicks > 0) {
            rollProgress = ((state.roll.elapsedTicks + partialTick) / state.roll.durationTicks.toFloat()).coerceIn(0f, 1f)
            rollFrom = state.roll.fromPosture
            rollTo = state.roll.targetPosture
        } else {
            rollProgress = 0f
            rollFrom = state.posture
            rollTo = state.posture
        }

        val isLocalPlayer = Minecraft.getInstance().player?.id == player.id
        val localLedge = if (isLocalPlayer) ClientReviveStateCache.localLedgeClimbState else null
        val climbProgress: Float
        val climbDirection: org.ian.revivemod.common.model.ClimbDirection
        val climbCancelDropping: Boolean
        val climbCancelDropProgress: Float
        val climbCancelledFromProgress: Float
        val climbFromCramped: Boolean
        if (localLedge != null && localLedge.active) {
            climbProgress = localLedge.progress.toFloat()
            climbDirection = localLedge.direction
            climbCancelDropping = localLedge.isCancelDropping
            climbCancelDropProgress = localLedge.cancelDropProgress.toFloat()
            climbCancelledFromProgress = localLedge.cancelledFromProgress.toFloat()
            climbFromCramped = localLedge.fromCramped
        } else if (state.isClimbing) {
            climbProgress = state.climb.progress.toFloat()
            climbDirection = state.climb.direction
            climbCancelDropping = state.climb.cancelDropping
            climbCancelDropProgress = state.climb.cancelDropProgress.toFloat()
            climbCancelledFromProgress = state.climb.cancelledFromProgress.toFloat()
            climbFromCramped = state.climb.fromCramped
        } else {
            climbProgress = 0f
            climbDirection = org.ian.revivemod.common.model.ClimbDirection.FORWARD
            climbCancelDropping = false
            climbCancelDropProgress = 0f
            climbCancelledFromProgress = 0f
            climbFromCramped = false
        }

        val dx = player.x - player.xo
        val dz = player.z - player.zo
        val horizSpeed = sqrt(dx * dx + dz * dz).toFloat()
        val refSpeed = if (state.posture == DownedPosture.PRONE) {
            ClientReviveStateCache.syncedConfig.lightProneSpeed.toFloat().coerceAtLeast(0.08f) * 0.65f
        } else {
            0.06f
        }
        val normalizedMoveSpeed = (horizSpeed / refSpeed).coerceIn(0f, 1f)
        val walkDist = player.walkAnimation.position(partialTick)

        val headYaw = Mth.rotLerp(partialTick, player.yHeadRotO, player.yHeadRot)
        val headPitch = Mth.lerp(partialTick, player.xRotO, player.xRot)
        val bodyYawF = state.bodyYaw.toFloat()
        val netHeadYaw = Mth.wrapDegrees(headYaw - bodyYawF)

        val (rightCombat, leftCombat) = detectCombatArms(player)

        val bc = if (isLocalPlayer && state.stage == DownedStage.LIGHT && state.posture == DownedPosture.SUPINE) {
            ClientReviveStateCache.localBackCrawlState
        } else null
        val cfg = ClientReviveStateCache.syncedConfig
        val backCrawlActive: Boolean
        val backCrawlPushing: Boolean
        val backCrawlRightLeg: Boolean
        val backCrawlProgress: Float
        if (bc != null && bc.active) {
            backCrawlActive = true
            backCrawlPushing = bc.isPushing
            backCrawlRightLeg = bc.activeLegRight
            val pushDur = cfg.backCrawlPushTicks.coerceAtLeast(1)
            val pauseDur = cfg.backCrawlPauseTicks.coerceAtLeast(1)
            backCrawlProgress = if (bc.isPushing) {
                ((bc.phaseTicks.toFloat() + partialTick) / pushDur.toFloat()).coerceIn(0f, 1f)
            } else {
                (((bc.phaseTicks - pushDur).toFloat() + partialTick) / pauseDur.toFloat()).coerceIn(0f, 1f)
            }
        } else if (!isLocalPlayer && state.stage == DownedStage.LIGHT && state.posture == DownedPosture.SUPINE && normalizedMoveSpeed > 0.15f) {
            // Remote player visual approximation of pulsed Back Crawl leg push
            val wave = (ageSeconds * 1.4f) % 2f
            backCrawlActive = true
            backCrawlPushing = (wave % 1f) < 0.60f
            backCrawlRightLeg = wave < 1f
            backCrawlProgress = if (backCrawlPushing) (wave % 1f) / 0.60f else ((wave % 1f) - 0.60f) / 0.40f
        } else {
            backCrawlActive = false
            backCrawlPushing = false
            backCrawlRightLeg = true
            backCrawlProgress = 0f
        }

        val pc = if (isLocalPlayer && state.posture == DownedPosture.PRONE && state.stage != DownedStage.SEVERE) {
            ClientReviveStateCache.localProneCrawlState
        } else null
        val proneCrawlActive = pc != null && pc.active
        val proneCrawlPulling = pc?.isPulling == true
        val proneCrawlRightLead = pc?.rightArmLeading != false
        val proneCrawlProgress = if (pc != null && pc.active) {
            val pullDur = org.ian.revivemod.common.state.ProneCrawlController.PULL_TICKS
            val pauseDur = org.ian.revivemod.common.state.ProneCrawlController.PAUSE_TICKS
            if (pc.isPulling) {
                ((pc.phaseTicks.toFloat() + partialTick) / pullDur.toFloat()).coerceIn(0f, 1f)
            } else {
                (((pc.phaseTicks - pullDur).toFloat() + partialTick) / pauseDur.toFloat()).coerceIn(0f, 1f)
            }
        } else 0f

        return ArticulatedPoseSynthesizer.calculateDownedPose(
            stage = state.stage,
            posture = state.posture,
            bodyYawDegrees = bodyYawF,
            fallProgress = fallProgress,
            dropBackProgress = dropBackProgress,
            dropBackFromProgress = dropBackFrom,
            rollProgress = rollProgress,
            rollFromPosture = rollFrom,
            rollTargetPosture = rollTo,
            climbProgress = climbProgress,
            checkpointProgress = state.checkpointProgress,
            walkDistance = walkDist,
            moveSpeed = normalizedMoveSpeed,
            ageSeconds = ageSeconds,
            headYawOffsetDeg = netHeadYaw,
            headPitchDeg = headPitch,
            rightArmCombatActive = rightCombat,
            leftArmCombatActive = leftCombat,
            backCrawlActive = backCrawlActive,
            backCrawlPushing = backCrawlPushing,
            backCrawlRightLeg = backCrawlRightLeg,
            backCrawlProgress = backCrawlProgress,
            climbDirection = climbDirection,
            climbCancelDropping = climbCancelDropping,
            climbCancelDropProgress = climbCancelDropProgress,
            climbCancelledFromProgress = climbCancelledFromProgress,
            climbCommitThreshold = cfg.climbCommitThreshold.toFloat(),
            climbFromCramped = climbFromCramped,
            tightTurnActive = state.tightTurnActive,
            proneCrawlActive = proneCrawlActive,
            proneCrawlPulling = proneCrawlPulling,
            proneCrawlRightLead = proneCrawlRightLead,
            proneCrawlProgress = proneCrawlProgress,
            fallTransitionType = fallTransitionType,
            preFallState = preFallState,
            fallInitialYawDegrees = fallInitialYaw
        )
    }

    private fun resolveDebugPose(
        player: AbstractClientPlayer,
        poseKey: String,
        progress: Float,
        helperRole: Boolean,
        ageSeconds: Float
    ): ArticulatedPose {
        val yaw = player.yRot
        return when (poseKey) {
            "supine" -> ArticulatedPoseSynthesizer.buildSupinePose(
                DownedStage.LIGHT, yaw, walkDistance = progress * 6f, moveSpeed = if (progress > 0f) 1f else 0f, ageSeconds = ageSeconds
            )
            "prone" -> ArticulatedPoseSynthesizer.buildPronePose(
                DownedStage.LIGHT, yaw, walkDistance = progress * 6f, moveSpeed = if (progress > 0f) 1f else 0f, ageSeconds = ageSeconds
            )
            "cramped" -> ArticulatedPoseSynthesizer.buildCrampedPose(DownedStage.LIGHT, yaw, ageSeconds)
            "half_kneeling" -> ArticulatedPoseSynthesizer.evaluateHalfKneelingToStanding(yaw, 0.50f + progress * 0.50f, ageSeconds)
            "fall_supine" -> ArticulatedPoseSynthesizer.calculateDownedPose(
                DownedStage.LIGHT, DownedPosture.SUPINE, yaw, fallProgress = progress, ageSeconds = ageSeconds
            )
            "fall_prone" -> ArticulatedPoseSynthesizer.calculateDownedPose(
                DownedStage.LIGHT, DownedPosture.PRONE, yaw, fallProgress = progress, ageSeconds = ageSeconds
            )
            "fall_left" -> ArticulatedPoseSynthesizer.calculateDownedPose(
                DownedStage.LIGHT, DownedPosture.SUPINE, yaw + 90f, fallProgress = progress, ageSeconds = ageSeconds,
                fallTransitionType = org.ian.revivemod.common.model.FallTransitionType.LATERAL_LEFT_ROLL,
                fallInitialYawDegrees = yaw
            )
            "fall_right" -> ArticulatedPoseSynthesizer.calculateDownedPose(
                DownedStage.LIGHT, DownedPosture.SUPINE, yaw - 90f, fallProgress = progress, ageSeconds = ageSeconds,
                fallTransitionType = org.ian.revivemod.common.model.FallTransitionType.LATERAL_RIGHT_ROLL,
                fallInitialYawDegrees = yaw
            )
            "fall_sprint" -> ArticulatedPoseSynthesizer.calculateDownedPose(
                DownedStage.LIGHT, DownedPosture.PRONE, yaw, fallProgress = progress, ageSeconds = ageSeconds,
                fallTransitionType = org.ian.revivemod.common.model.FallTransitionType.SPRINT_SLIDE,
                preFallState = org.ian.revivemod.common.model.PreFallState.SPRINTING,
                fallInitialYawDegrees = yaw
            )
            "fall_crouch" -> ArticulatedPoseSynthesizer.calculateDownedPose(
                DownedStage.LIGHT, DownedPosture.SUPINE, yaw, fallProgress = progress, ageSeconds = ageSeconds,
                fallTransitionType = org.ian.revivemod.common.model.FallTransitionType.CROUCH_SLUMP,
                preFallState = org.ian.revivemod.common.model.PreFallState.CROUCHING,
                fallInitialYawDegrees = yaw
            )
            "fall_elytra" -> ArticulatedPoseSynthesizer.calculateDownedPose(
                DownedStage.LIGHT, DownedPosture.PRONE, yaw, fallProgress = progress, ageSeconds = ageSeconds,
                fallTransitionType = org.ian.revivemod.common.model.FallTransitionType.ELYTRA_CRASH,
                preFallState = org.ian.revivemod.common.model.PreFallState.ELYTRA_GLIDING,
                fallInitialYawDegrees = yaw
            )
            "corpse_carry" -> ArticulatedPoseSynthesizer.buildCorpseCarryLimpPose(yaw)
            "hand_pull" -> if (helperRole) {
                ArticulatedPoseSynthesizer.calculateReviveHelperPose(ReviveAnimationType.HAND_PULL, 0, yaw, progress)
            } else {
                ArticulatedPoseSynthesizer.calculateReviveTargetPose(DownedStage.LIGHT, ReviveAnimationType.HAND_PULL, DownedPosture.SUPINE, yaw, progress, ageSeconds)
            }
            "side_arm_lift", "side" -> if (helperRole) {
                ArticulatedPoseSynthesizer.calculateReviveHelperPose(ReviveAnimationType.SIDE_ARM_LIFT, 0, yaw, progress)
            } else {
                ArticulatedPoseSynthesizer.calculateReviveTargetPose(DownedStage.LIGHT, ReviveAnimationType.SIDE_ARM_LIFT, DownedPosture.PRONE, yaw, progress, ageSeconds)
            }
            "heavy", "heavy_two_hand_lift", "shoulder", "shoulder_support" -> if (helperRole) {
                ArticulatedPoseSynthesizer.calculateReviveHelperPose(ReviveAnimationType.HEAVY_TWO_HAND_LIFT, 0, yaw, progress)
            } else {
                ArticulatedPoseSynthesizer.calculateReviveTargetPose(DownedStage.MEDIUM, ReviveAnimationType.HEAVY_TWO_HAND_LIFT, DownedPosture.PRONE, yaw, progress, ageSeconds)
            }
            "dual", "dual_assist" -> if (helperRole) {
                ArticulatedPoseSynthesizer.calculateReviveHelperPose(ReviveAnimationType.DUAL_ASSIST, 0, yaw, progress)
            } else {
                ArticulatedPoseSynthesizer.calculateReviveTargetPose(DownedStage.MEDIUM, ReviveAnimationType.DUAL_ASSIST, DownedPosture.SUPINE, yaw, progress, ageSeconds)
            }
            "crouch_reach" -> ArticulatedPoseSynthesizer.calculateReviveHelperPose(
                ReviveAnimationType.HEAVY_TWO_HAND_LIFT, 0, yaw, progress, helperDeltaY = 1.0f
            )
            else -> ArticulatedPose.STANDING
        }
    }

    private fun detectCombatArms(player: AbstractClientPlayer): Pair<Boolean, Boolean> {
        var rightActive = false
        var leftActive = false
        val mainIsRight = player.mainArm == HumanoidArm.RIGHT
        if (player.attackAnim > 0f) {
            if (mainIsRight) rightActive = true else leftActive = true
        }
        if (player.isUsingItem && player.useItem.canPerformAction(ItemAbilities.SHIELD_BLOCK)) {
            val shieldArm = if (player.usedItemHand == InteractionHand.MAIN_HAND) player.mainArm else player.mainArm.opposite
            if (shieldArm == HumanoidArm.RIGHT) rightActive = true else leftActive = true
        }
        return rightActive to leftActive
    }
}
