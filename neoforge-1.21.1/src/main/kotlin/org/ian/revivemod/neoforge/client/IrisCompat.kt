package org.ian.revivemod.neoforge.client

import net.neoforged.fml.ModList
import java.lang.reflect.Method

/**
 * Reflection-based soft compatibility bridge for Iris / Oculus shader mods.
 * Prevents loading Minecraft's vanilla `PostChain` while an Iris shader pack is active,
 * avoiding FBO conflicts and black-screen artifacts with zero compile-time dependency.
 */
object IrisCompat {
    private var initialized = false
    private var getInstanceMethod: Method? = null
    private var isShaderPackInUseMethod: Method? = null

    fun isShaderPackInUse(): Boolean {
        if (!initialized) {
            initialized = true
            if (ModList.get().isLoaded("iris") || ModList.get().isLoaded("oculus")) {
                try {
                    val apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi")
                    getInstanceMethod = apiClass.getMethod("getInstance")
                    isShaderPackInUseMethod = apiClass.getMethod("isShaderPackInUse")
                } catch (_: Throwable) {
                    getInstanceMethod = null
                    isShaderPackInUseMethod = null
                }
            }
        }
        val getInst = getInstanceMethod ?: return false
        val isInUse = isShaderPackInUseMethod ?: return false
        return try {
            val api = getInst.invoke(null) ?: return false
            (isInUse.invoke(api) as? Boolean) ?: false
        } catch (_: Throwable) {
            false
        }
    }
}
