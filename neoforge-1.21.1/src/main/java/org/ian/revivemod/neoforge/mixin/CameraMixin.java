package org.ian.revivemod.neoforge.mixin;

import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.ian.revivemod.neoforge.client.DownedFirstPersonCamera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Offsets the first-person camera smoothly to the downed player's real head position
 * along `bodyYaw` (with solid-block raycast protection) without affecting 3rd-person camera.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {

    @Shadow
    protected abstract void setPosition(Vec3 pos);

    @Inject(
        method = "setup(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V",
        at = @At("TAIL")
    )
    private void revivemod$positionFirstPersonHeadCamera(
        BlockGetter level,
        Entity entity,
        boolean detached,
        boolean thirdPersonReverse,
        float partialTick,
        CallbackInfo ci
    ) {
        if (detached) return; // Only adjust 1st-person camera!
        if (entity instanceof Player player) {
            Vec3 headPos = DownedFirstPersonCamera.computeFirstPersonHeadPosition(player, partialTick);
            if (headPos != null) {
                this.setPosition(headPos);
            }
        }
    }
}
