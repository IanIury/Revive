package org.ian.revivemod.neoforge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.ian.revivemod.neoforge.client.ReviveClientPoseRenderer;
import org.ian.revivemod.neoforge.client.rig.ArticulatedPlayerRigRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1. Delegates rendering to [ArticulatedPlayerRigRenderer] ONLY when the player is in a mod pose
 *    and NOT using the CPM Vanilla Model Bridge.
 * 2. When CPM Vanilla Model Bridge is active (e.g. player has a custom CPM model), leaves
 *    `PlayerRenderer.render` uncanceled, applies global scale-aware `PoseStack` transforms in
 *    `setupRotations`, and renders any coupled carried entity at `render` TAIL with 0ms lag!
 */
@Mixin(PlayerRenderer.class)
public abstract class PlayerRendererMixin {

    @Inject(
        method = "render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void revivemod$renderArticulatedRig(
        AbstractClientPlayer entity,
        float entityYaw,
        float partialTick,
        PoseStack poseStack,
        MultiBufferSource bufferSource,
        int packedLight,
        CallbackInfo ci
    ) {
        if (ArticulatedPlayerRigRenderer.tryRender(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight)) {
            ci.cancel();
        }
    }

    @Inject(
        method = "render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
        at = @At("TAIL")
    )
    private void revivemod$renderCoupledCarryAfterVanillaOrCpm(
        AbstractClientPlayer entity,
        float entityYaw,
        float partialTick,
        PoseStack poseStack,
        MultiBufferSource bufferSource,
        int packedLight,
        CallbackInfo ci
    ) {
        ArticulatedPlayerRigRenderer.renderCoupledCarriedEntityIfCarrier(
            entity, partialTick, poseStack, bufferSource, packedLight
        );
    }

    @Inject(
        method = "setupRotations(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;FFFF)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void revivemod$setupProceduralRotations(
        AbstractClientPlayer entity,
        PoseStack poseStack,
        float bob,
        float yBodyRot,
        float partialTick,
        float scale,
        CallbackInfo ci
    ) {
        if (ReviveClientPoseRenderer.applyBodyTransforms(entity, poseStack, yBodyRot, partialTick, scale)) {
            ci.cancel();
        }
    }
}
