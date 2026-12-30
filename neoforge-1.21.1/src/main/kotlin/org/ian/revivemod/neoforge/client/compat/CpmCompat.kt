package org.ian.revivemod.neoforge.client.compat

import net.minecraft.client.player.AbstractClientPlayer
import net.neoforged.fml.ModList
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.config.CpmCompatMode
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Client-isolated zero-hard-dependency compatibility bridge for *Customizable Player Models (CPM)*.
 * Lives strictly under `client/compat/` so dedicated servers can NEVER load `AbstractClientPlayer`.
 */
object CpmCompat {
    private const val CPM_MOD_ID = "cpm"

    @Volatile
    private var initialized = false

    @Volatile
    private var cpmLoaded = false

    private var mcField: Field? = null
    private var getPlayerRenderManagerMethod: Method? = null
    private var getModelDefinitionMethod: Method? = null
    private var getPlayerObjectMethod: Method? = null
    private var playerGetModelDefMethod: Method? = null
    private var reflectionReady = false

    fun isCpmLoaded(): Boolean {
        ensureInitialized()
        return cpmLoaded
    }

    @JvmStatic
    fun shouldUseVanillaModelBridge(player: AbstractClientPlayer): Boolean {
        val mode = if (ReviveClientConfig.SPEC.isLoaded) {
            ReviveClientConfig.cpmCompatMode.get()
        } else {
            CpmCompatMode.AUTO
        }
        return when (mode) {
            CpmCompatMode.FORCE_ARTICULATED_RIG -> false
            CpmCompatMode.ALWAYS_VANILLA_MODEL_BRIDGE -> true
            CpmCompatMode.AUTO -> isCpmLoaded() && hasCustomCpmModel(player)
        }
    }

    fun hasCustomCpmModel(player: AbstractClientPlayer): Boolean {
        ensureInitialized()
        if (!cpmLoaded) return false
        if (!reflectionReady) return true
        return try {
            val mcBridge = mcField?.get(null) ?: return true
            val playerObj = getPlayerObjectMethod?.invoke(mcBridge, player)
            if (playerObj != null && playerGetModelDefMethod != null) {
                return playerGetModelDefMethod!!.invoke(playerObj) != null
            }
            val renderMgr = getPlayerRenderManagerMethod?.invoke(mcBridge)
            if (renderMgr != null && getModelDefinitionMethod != null) {
                return getModelDefinitionMethod!!.invoke(renderMgr, player) != null
            }
            true
        } catch (_: Throwable) {
            true
        }
    }

    private fun ensureInitialized() {
        if (initialized) return
        initialized = true
        cpmLoaded = ModList.get().isLoaded(CPM_MOD_ID)
        if (!cpmLoaded) return

        try {
            val clientClass = Class.forName("com.tom.cpm.client.CustomPlayerModelsClient")
            mcField = clientClass.getDeclaredField("mc").apply { isAccessible = true }
            val mcBridgeType = mcField?.type
            if (mcBridgeType != null) {
                getPlayerObjectMethod = mcBridgeType.methods.firstOrNull { m ->
                    m.name == "getPlayerObj" && m.parameterCount == 1
                }
                if (getPlayerObjectMethod != null) {
                    val playerType = getPlayerObjectMethod!!.returnType
                    playerGetModelDefMethod = playerType.methods.firstOrNull { m ->
                        m.name == "getModelDefinition" && m.parameterCount == 0
                    }
                }
                getPlayerRenderManagerMethod = mcBridgeType.methods.firstOrNull { m ->
                    m.name == "getPlayerRenderManager" && m.parameterCount == 0
                }
                if (getPlayerRenderManagerMethod != null) {
                    val mgrType = getPlayerRenderManagerMethod!!.returnType
                    getModelDefinitionMethod = mgrType.methods.firstOrNull { m ->
                        m.name == "getModelDefinition" && m.parameterCount == 1
                    }
                }
            }
            reflectionReady = (getPlayerObjectMethod != null && playerGetModelDefMethod != null) ||
                (getPlayerRenderManagerMethod != null && getModelDefinitionMethod != null)
            ReviveMod.LOGGER.info("Detected Customizable Player Models (CPM); Vanilla Model Bridge ready (reflection={}).", reflectionReady)
        } catch (t: Throwable) {
            reflectionReady = false
            ReviveMod.LOGGER.info("Detected CPM mod; using safe fallback Vanilla Model Bridge ({}).", t.javaClass.simpleName)
        }
    }
}
