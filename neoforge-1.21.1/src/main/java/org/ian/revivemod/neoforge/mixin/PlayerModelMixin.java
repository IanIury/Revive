package org.ian.revivemod.neoforge.mixin;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.ian.revivemod.neoforge.client.ReviveClientPoseRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1. Suppresses vanilla `crouching` pose offsets while downed or participating in a revive animation
 *    so pressing Shift never detaches legs from the torso.
 * 2. Applies procedural limb rotations and connected torso/leg pivot offsets from `:common`
 *    `ProceduralPoseCalculator` at the tail of `PlayerModel.setupAnim`.
 */
@Mixin(PlayerModel.class)
public abstract class PlayerModelMixin {

    @Inject(
        method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",
        at = @At("HEAD")
    )
    private void revivemod$suppressDownedCrouch(
        LivingEntity entity,
        float limbSwing,
        float limbSwingAmount,
        float ageInTicks,
        float netHeadYaw,
        float headPitch,
        CallbackInfo ci
    ) {
        if (entity instanceof AbstractClientPlayer player) {
            if (ReviveClientPoseRenderer.shouldSuppressVanillaCrouch(player)) {
                ((HumanoidModel<?>) (Object) this).crouching = false;
            }
        }
    }

    @Inject(
        method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",
        at = @At("TAIL")
    )
    private void revivemod$applyProceduralPose(
        LivingEntity entity,
        float limbSwing,
        float limbSwingAmount,
        float ageInTicks,
        float netHeadYaw,
        float headPitch,
        CallbackInfo ci
    ) {
        if (entity instanceof AbstractClientPlayer player) {
            ReviveClientPoseRenderer.applyModelPose(
                player,
                (PlayerModel<?>) (Object) this,
                limbSwing,
                limbSwingAmount,
                ageInTicks,
                netHeadYaw,
                headPitch
            );
        }
    }
}
