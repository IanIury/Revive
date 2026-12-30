package org.ian.revivemod.neoforge.sound

import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceLocation
import net.minecraft.sounds.SoundEvent
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredRegister
import org.ian.revivemod.neoforge.ReviveMod
import java.util.function.Supplier

/**
 * Custom SoundEvents for ReviveMod mapped via `assets/revivemod/sounds.json` with crisp
 * vanilla sound fallbacks so every gameplay cue works out of the box.
 */
object ReviveSounds {
    val REGISTRY: DeferredRegister<SoundEvent> =
        DeferredRegister.create(Registries.SOUND_EVENT, ReviveMod.ID)

    val FALL_IMPACT: DeferredHolder<SoundEvent, SoundEvent> = register("player.fall_impact")
    val TURN_OVER: DeferredHolder<SoundEvent, SoundEvent> = register("player.turn_over")
    val BACK_CRAWL_PUSH: DeferredHolder<SoundEvent, SoundEvent> = register("player.back_crawl")
    val CHECKPOINT_HALF: DeferredHolder<SoundEvent, SoundEvent> = register("revive.checkpoint_half")
    val STAGE_WORSEN_MEDIUM: DeferredHolder<SoundEvent, SoundEvent> = register("stage.worsen_medium")
    val STAGE_WORSEN_SEVERE: DeferredHolder<SoundEvent, SoundEvent> = register("stage.worsen_severe")
    val REVIVE_COMPLETE: DeferredHolder<SoundEvent, SoundEvent> = register("revive.complete")
    val HEARTBEAT: DeferredHolder<SoundEvent, SoundEvent> = register("player.heartbeat")

    private fun register(path: String): DeferredHolder<SoundEvent, SoundEvent> {
        val loc = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, path)
        return REGISTRY.register(path, Supplier { SoundEvent.createVariableRangeEvent(loc) })
    }
}
