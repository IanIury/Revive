package org.ian.revivemod.neoforge.client

import net.minecraft.resources.ResourceLocation
import net.neoforged.fml.InterModComms
import net.neoforged.fml.ModList
import net.neoforged.fml.event.lifecycle.InterModEnqueueEvent
import org.ian.revivemod.neoforge.ReviveMod
import java.util.function.BooleanSupplier

/**
 * Optional zero-hard-dependency soft compatibility with `easykeybind`.
 *
 * Matches `org.ian.easykeybind.api.EasyKeybindCompatApi` and IMC method `"register_radial_suppressor"`
 * exactly, registering a suppressor returning `true` EXCLUSIVELY while the Self-Revive QTE is active
 * (preserving EasyKeybind's radial menu everywhere else, including downed actions outside the QTE).
 */
object EasyKeybindCompat {
    private const val EASYKEYBIND_MOD_ID = "easykeybind"
    private const val IMC_METHOD_REGISTER_RADIAL_SUPPRESSOR = "register_radial_suppressor"
    private const val API_CLASS_NAME = "org.ian.easykeybind.api.EasyKeybindCompatApi"
    private val SUPPRESSOR_ID: ResourceLocation =
        ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "self_revive_qte_suppressor")

    fun onInterModEnqueue(event: InterModEnqueueEvent) {
        if (!ModList.get().isLoaded(EASYKEYBIND_MOD_ID)) {
            ReviveMod.LOGGER.info("EasyKeybind not detected; skipping radial suppressor registration.")
            return
        }

        val qteSuppressor = BooleanSupplier { ClientReviveStateCache.localQteState.active }

        // 1. Direct safe reflection against `org.ian.easykeybind.api.EasyKeybindCompatApi.registerRadialSuppressor(ResourceLocation, BooleanSupplier)`
        var registeredViaApi = false
        try {
            val apiClass = Class.forName(API_CLASS_NAME)
            val method = apiClass.getMethod(
                "registerRadialSuppressor",
                ResourceLocation::class.java,
                BooleanSupplier::class.java
            )
            method.invoke(null, SUPPRESSOR_ID, qteSuppressor)
            registeredViaApi = true
            ReviveMod.LOGGER.info(
                "Registered EasyKeybind QTE radial suppressor via {} (id={}).",
                API_CLASS_NAME,
                SUPPRESSOR_ID
            )
        } catch (t: Throwable) {
            ReviveMod.LOGGER.info(
                "EasyKeybindCompatApi reflection unavailable ({}: {}); falling back to NeoForge IMC '{}'.",
                t.javaClass.simpleName,
                t.message ?: "no message",
                IMC_METHOD_REGISTER_RADIAL_SUPPRESSOR
            )
        }

        // 2. Also enqueue standard NeoForge IMC `"register_radial_suppressor"` with Pair<ResourceLocation, BooleanSupplier>
        // (idempotent in EasyKeybind's RadialSuppressionRegistry by key, guarantees hook even if classloader differs)
        val sent = InterModComms.sendTo(EASYKEYBIND_MOD_ID, IMC_METHOD_REGISTER_RADIAL_SUPPRESSOR) {
            SUPPRESSOR_ID to qteSuppressor
        }
        ReviveMod.LOGGER.info(
            "EasyKeybind IMC '{}' enqueued={} (directApiRegistered={}).",
            IMC_METHOD_REGISTER_RADIAL_SUPPRESSOR,
            sent,
            registeredViaApi
        )
    }
}
