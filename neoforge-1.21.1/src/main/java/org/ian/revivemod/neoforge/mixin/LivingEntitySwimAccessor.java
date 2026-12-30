package org.ian.revivemod.neoforge.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes `swimAmount` and `swimAmountO` on {@link LivingEntity} so the mod can zero
 * vanilla crawl/swim interpolation while downed and immediately upon returning to ALIVE.
 */
@Mixin(LivingEntity.class)
public interface LivingEntitySwimAccessor {
    @Accessor("swimAmount")
    void revivemod$setSwimAmount(float value);

    @Accessor("swimAmountO")
    void revivemod$setSwimAmountO(float value);
}
