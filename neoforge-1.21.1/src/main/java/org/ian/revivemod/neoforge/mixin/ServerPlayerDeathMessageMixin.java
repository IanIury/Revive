package org.ian.revivemod.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import org.ian.revivemod.neoforge.event.ReviveEventHandler;
import org.ian.revivemod.neoforge.offline.OfflineDownedService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Suppresses the generic vanilla `"<Player> was killed"` broadcast whenever ReviveMod already
 * announced a detailed final death message (both live downed death and pending `DIED_OFFLINE` reconnect).
 *
 * Uses MixinExtras {@code @WrapOperation} (instead of exclusive {@code @Redirect}) so it chains
 * safely with other death/chat mods in modpacks without boot conflicts.
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerDeathMessageMixin {

    @WrapOperation(
        method = "die(Lnet/minecraft/world/damagesource/DamageSource;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/GameRules;getBoolean(Lnet/minecraft/world/level/GameRules$Key;)Z"
        )
    )
    private boolean revivemod$suppressDuplicateDeathMessage(
        GameRules gameRules,
        GameRules.Key<GameRules.BooleanValue> key,
        Operation<Boolean> original
    ) {
        if (key == GameRules.RULE_SHOWDEATHMESSAGES) {
            ServerPlayer self = (ServerPlayer) (Object) this;
            if (OfflineDownedService.isSuppressingDeathMessage(self.getUUID()) ||
                ReviveEventHandler.consumeSuppressedVanillaDeathMessage(self.getUUID())
            ) {
                return false;
            }
        }
        return original.call(gameRules, key);
    }
}
