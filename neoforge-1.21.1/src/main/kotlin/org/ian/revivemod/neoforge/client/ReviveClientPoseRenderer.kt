package org.ian.revivemod.neoforge.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.minecraft.client.model.PlayerModel
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.util.Mth
import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.client.rig.ArticulatedPlayerRigRenderer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Client-side Vanilla `PlayerModel` / `PlayerRenderer` bridge called from
 * [org.ian.revivemod.neoforge.mixin.PlayerRendererMixin] (`setupRotations`) and
 * [org.ian.revivemod.neoforge.mixin.PlayerModelMixin] (`setupAnim`).
 *
 * Phase 5.9 (CPM Compatibility Bridge):
 * Consumes the exact smoothed `ArticulatedPose` from [ArticulatedPlayerRigRenderer.resolveSmoothedPoseForBridge]
 * so custom *Customizable Player Models (CPM)* models animate seamlessly through all downed postures,
 * `HALF_KNEELING`, `CRAMPED`, scale-ratio revives (`TWO_HAND_BRACED_LIFT`, `GENTLE_PICKUP_AND_DUST`),
 * and `CarrySession` carrier/carried poses without disappearing or breaking!
 */
object ReviveClientPoseRenderer {
    private const val TORSO_LENGTH_PX = 12.0f

    @JvmStatic
    fun shouldSuppressVanillaCrouch(player: AbstractClientPlayer): Boolean {
        val debugPose = ClientReviveStateCache.getDebugPose(player.id)
        if (debugPose != null && debugPose.active) return true
        if (player.getReviveState().isDowned) return true
        val asHelper = ClientReviveStateCache.getSessionForHelperEntityId(player.id)
        if (asHelper != null && !asHelper.removed) return true
        val asCarrier = ClientReviveStateCache.getCarryByCarrierEntityId(player.id)
        return asCarrier != null && !asCarrier.removed
    }

    @JvmStatic
    fun applyBodyTransforms(
        player: AbstractClientPlayer,
        poseStack: PoseStack,
        yBodyRot: Float,
        partialTick: Float,
        scale: Float = 1.0f
    ): Boolean {
        val pose = ArticulatedPlayerRigRenderer.resolveSmoothedPoseForBridge(player, partialTick)
            ?: return false

        val entityScale = ScaleAwareMetrics.clampScaleFloat(scale)
        val resolvedYaw = if (pose.overrideBodyYaw) pose.bodyYawDegrees else yBodyRot
        poseStack.mulPose(Axis.YP.rotationDegrees(180.0f - resolvedYaw))
        poseStack.translate(
            0.0,
            (pose.groundOffsetY * entityScale).toDouble(),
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
        return true
    }

    @JvmStatic
    fun applyModelPose(
        player: AbstractClientPlayer,
        model: PlayerModel<*>,
        limbSwing: Float,
        limbSwingAmount: Float,
        ageInTicks: Float,
        netHeadYaw: Float,
        headPitch: Float
    ) {
        val partialTick = Mth.frac(ageInTicks)
        val pose = ArticulatedPlayerRigRenderer.resolveSmoothedPoseForBridge(player, partialTick)
            ?: return

        val torsoPitch = pose.torso.pitch + pose.torso.spineBend * 0.55f

        model.head.xRot = pose.head.xRot
        model.head.yRot = pose.head.yRot
        model.head.zRot = pose.head.zRot

        model.body.xRot = torsoPitch
        model.body.yRot = pose.torso.yaw
        model.body.zRot = pose.torso.roll

        if (!pose.preserveLeftArm) {
            model.leftArm.xRot = pose.leftArm.upper.xRot - abs(pose.leftArm.lowerBend) * 0.35f
            model.leftArm.yRot = pose.leftArm.upper.yRot
            model.leftArm.zRot = pose.leftArm.upper.zRot
        }
        if (!pose.preserveRightArm) {
            model.rightArm.xRot = pose.rightArm.upper.xRot - abs(pose.rightArm.lowerBend) * 0.35f
            model.rightArm.yRot = pose.rightArm.upper.yRot
            model.rightArm.zRot = pose.rightArm.upper.zRot
        }

        model.leftLeg.xRot = pose.leftLeg.upper.xRot + abs(pose.leftLeg.lowerBend) * 0.30f
        model.leftLeg.yRot = pose.leftLeg.upper.yRot
        model.leftLeg.zRot = pose.leftLeg.upper.zRot

        model.rightLeg.xRot = pose.rightLeg.upper.xRot + abs(pose.rightLeg.lowerBend) * 0.30f
        model.rightLeg.yRot = pose.rightLeg.upper.yRot
        model.rightLeg.zRot = pose.rightLeg.upper.zRot

        // Weld torso & legs cleanly in vanilla PlayerModel coordinates when leaning forward
        if (abs(torsoPitch) > 1e-4f) {
            val hipDeltaZ = sin(torsoPitch) * TORSO_LENGTH_PX
            val shoulderDeltaY = (1f - cos(torsoPitch)) * TORSO_LENGTH_PX
            model.head.y += shoulderDeltaY
            model.body.y += shoulderDeltaY
            model.leftArm.y += shoulderDeltaY
            model.rightArm.y += shoulderDeltaY
            model.leftLeg.z += hipDeltaZ
            model.rightLeg.z += hipDeltaZ
        }

        model.hat.copyFrom(model.head)
        model.jacket.copyFrom(model.body)
        model.leftSleeve.copyFrom(model.leftArm)
        model.rightSleeve.copyFrom(model.rightArm)
        model.leftPants.copyFrom(model.leftLeg)
        model.rightPants.copyFrom(model.rightLeg)
    }
}
