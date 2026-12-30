package org.ian.revivemod.neoforge.client

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.KeyMapping
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent
import net.neoforged.neoforge.client.settings.KeyConflictContext
import net.neoforged.neoforge.client.settings.KeyModifier
import org.lwjgl.glfw.GLFW

/**
 * Client-only key mappings for ReviveMod.
 *
 * Phase 5.5 audit: ALL gameplay actions strictly use [KeyConflictContext.IN_GAME] so none of them
 * falsely conflict with GUI-only keybinds (`UNIVERSAL` is intentionally NOT used anywhere!).
 */
object ReviveKeyMappings {
    const val CATEGORY_REVIVEMOD = "key.categories.revivemod"

    val ROLL_KEY: KeyMapping = KeyMapping(
        "key.revivemod.roll",
        KeyConflictContext.IN_GAME,
        KeyModifier.NONE,
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_R,
        CATEGORY_REVIVEMOD
    )

    val REVIVE_KEY: KeyMapping = KeyMapping(
        "key.revivemod.revive",
        KeyConflictContext.IN_GAME,
        KeyModifier.NONE,
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_V,
        CATEGORY_REVIVEMOD
    )

    val CLIMB_KEY: KeyMapping = KeyMapping(
        "key.revivemod.climb",
        KeyConflictContext.IN_GAME,
        KeyModifier.NONE,
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_SPACE,
        CATEGORY_REVIVEMOD
    )

    val INSPECT_TRAUMA_KEY: KeyMapping = KeyMapping(
        "key.revivemod.inspect_trauma",
        KeyConflictContext.IN_GAME,
        KeyModifier.NONE,
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_H,
        CATEGORY_REVIVEMOD
    )

    val GIVE_UP_KEY: KeyMapping = KeyMapping(
        "key.revivemod.give_up",
        KeyConflictContext.IN_GAME,
        KeyModifier.NONE,
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_G,
        CATEGORY_REVIVEMOD
    )

    val CARRY_KEY: KeyMapping = KeyMapping(
        "key.revivemod.carry",
        KeyConflictContext.IN_GAME,
        KeyModifier.NONE,
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_C,
        CATEGORY_REVIVEMOD
    )

    val CARRY_SWAP_KEY: KeyMapping = KeyMapping(
        "key.revivemod.carry_swap",
        KeyConflictContext.IN_GAME,
        KeyModifier.NONE,
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_X,
        CATEGORY_REVIVEMOD
    )

    fun register(event: RegisterKeyMappingsEvent) {
        event.register(ROLL_KEY)
        event.register(REVIVE_KEY)
        event.register(CLIMB_KEY)
        event.register(INSPECT_TRAUMA_KEY)
        event.register(GIVE_UP_KEY)
        event.register(CARRY_KEY)
        event.register(CARRY_SWAP_KEY)
    }
}
