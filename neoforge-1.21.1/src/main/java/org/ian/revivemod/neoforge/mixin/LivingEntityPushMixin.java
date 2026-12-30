package org.ian.revivemod.neoforge.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Eliminates passive hitbox nudging (`pushEntities`, `doPush`, `isPushable`) during any active
 * `ReviveSession` (`APPROACHING` and `LIFTING`) while preserving real combat knockback (`knockback`).
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityPushMixin {

    @Inject(method = "pushEntities()V", at = @At("HEAD"), cancellable = true)
    private void revivemod$cancelPushEntitiesInRevive(CallbackInfo ci) {
        if (DownedPhysicsHelper.isInActiveReviveSession((Entity) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "doPush(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void revivemod$cancelDoPushInRevive(Entity other, CallbackInfo ci) {
        if (DownedPhysicsHelper.shouldIgnoreEntityPush((Entity) (Object) this, other)) {
            ci.cancel();
        }
    }

    @Inject(method = "isPushable()Z", at = @At("HEAD"), cancellable = true)
    private void revivemod$notPushableInRevive(CallbackInfoReturnable<Boolean> cir) {
        if (DownedPhysicsHelper.isInActiveReviveSession((Entity) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
