package org.ian.revivemod.neoforge.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 1. Replaces the player's bounding box with the posture-accurate downed AABB
 *    (`1.65 x 0.6 x 0.5` lying, `0.6 x 0.85 x 0.6` CRAMPED, `0.6 x 1.15 x 0.6` HALF_KNEELING).
 * 2. Cancels passive entity-to-entity collision push whenever either entity is participating
 *    in an active `ReviveSession` (`APPROACHING` or `LIFTING`), while keeping real damage
 *    knockback (`LivingEntity#knockback`), pistons, and explosions intact.
 */
@Mixin(Entity.class)
public abstract class EntityMixin {

    @Inject(
        method = "makeBoundingBox()Lnet/minecraft/world/phys/AABB;",
        at = @At("RETURN"),
        cancellable = true
    )
    private void revivemod$makeDownedBoundingBox(CallbackInfoReturnable<AABB> cir) {
        if ((Object) this instanceof Player player) {
            AABB downedBox = DownedPhysicsHelper.tryMakeDownedBoundingBox(player);
            if (downedBox != null) {
                cir.setReturnValue(downedBox);
            }
        }
    }

    @Inject(
        method = "push(Lnet/minecraft/world/entity/Entity;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void revivemod$ignoreReviveSessionPush(Entity other, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (DownedPhysicsHelper.shouldIgnoreEntityPush(self, other)) {
            ci.cancel();
        }
    }
}
