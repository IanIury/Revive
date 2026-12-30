package org.ian.revivemod.neoforge.client.compat

import net.neoforged.fml.ModList
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.config.ReviveClientConfig

/**
 * Client-isolated compatibility guard for *First-Person Model* (`firstperson` / `firstpersonmod`).
 *
 * When *First-Person Model* is installed, ReviveMod automatically disables its own native
 * first-person full-body pass so the two mods never render overlapping duplicate bodies or
 * double-hide the player's head.
 */
object FirstPersonModelCompat {
    @Volatile
    private var initialized = false

    @Volatile
    private var firstPersonModLoaded = false

    fun isFirstPersonModelLoaded(): Boolean {
        if (!initialized) {
            initialized = true
            val list = ModList.get()
            firstPersonModLoaded = list.isLoaded("firstperson") || list.isLoaded("firstpersonmod")
            if (firstPersonModLoaded) {
                ReviveMod.LOGGER.info(
                    "Detected First-Person Model mod; delegating first-person body rendering to avoid duplicate bodies."
                )
            }
        }
        return firstPersonModLoaded
    }

    /**
     * Returns `true` ONLY when ReviveMod should draw its own native headless articulated body in 1st person.
     */
    fun shouldRenderNativeFirstPersonBody(): Boolean {
        if (isFirstPersonModelLoaded()) return false
        return if (ReviveClientConfig.SPEC.isLoaded) {
            ReviveClientConfig.enableFirstPersonDownedBody.get()
        } else {
            true
        }
    }
}
