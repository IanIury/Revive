package org.ian.revivemod.neoforge.mixin;

import com.mojang.blaze3d.audio.Channel;
import org.ian.revivemod.neoforge.client.SevereAudioController;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Client-only hook on OpenAL {@link Channel} to attach/detach the SEVERE low-pass filter
 * via {@link SevereAudioController} when {@code ALC_EXT_EFX} is available and no incompatible
 * sound physics mod is loaded.
 *
 * Marked {@code require = 0} for graceful degradation if another audio overhaul mod replaces {@link Channel}.
 */
@Mixin(Channel.class)
public abstract class ChannelAudioMixin {

    @Shadow
    @Final
    private int source;

    @Inject(method = "play", at = @At("HEAD"), require = 0)
    private void revivemod$onChannelPlay(CallbackInfo ci) {
        SevereAudioController.onChannelPlay(this.source);
    }

    @Inject(method = "stop", at = @At("HEAD"), require = 0)
    private void revivemod$onChannelStop(CallbackInfo ci) {
        SevereAudioController.onChannelStop(this.source);
    }
}
