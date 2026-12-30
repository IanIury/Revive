package org.ian.revivemod.neoforge.compat.curios

import com.google.common.collect.HashMultimap
import com.google.common.collect.Multimap
import net.minecraft.core.Holder
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.entity.ai.attributes.Attribute
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.item.Item
import net.neoforged.fml.ModList
import org.ian.revivemod.common.config.ArtifactsMode
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.item.ReviveArtifactItem
import org.ian.revivemod.neoforge.item.ReviveItems
import java.lang.reflect.Proxy

/**
 * Strictly isolated zero-compile-dependency Curios integration for ReviveMod artifacts.
 * Loaded and executed ONLY when `ModList.get().isLoaded("curios")` is true.
 * Never imports any `top.theillusivec4.curios.*` class directly -> 0 risk of `ClassNotFoundException` without Curios!
 */
object CuriosArtifactsCompat {
    private const val CURIOS_MOD_ID = "curios"

    fun registerIfLoaded() {
        if (!ModList.get().isLoaded(CURIOS_MOD_ID)) return
        try {
            val apiClass = Class.forName("top.theillusivec4.curios.api.CuriosApi")
            val iCurioItemClass = Class.forName("top.theillusivec4.curios.api.type.capability.ICurioItem")
            val registerMethod = apiClass.getMethod("registerCurio", Item::class.java, iCurioItemClass)

            var registered = 0
            for (artifact in ReviveItems.ALL_ARTIFACTS) {
                val proxy = createCurioItemProxy(iCurioItemClass, artifact)
                registerMethod.invoke(null, artifact, proxy)
                registered++
            }
            // Phase 7.5A: Always register RP utility Curios items (Life Vest, Dog Tag, Rescue Harness)
            val rpItems = listOf(
                ReviveItems.LIFE_VEST.get() to "life_vest",
                ReviveItems.DOG_TAG.get() to "dog_tag",
                ReviveItems.RESCUE_HARNESS.get() to "rescue_harness"
            )
            for ((item, id) in rpItems) {
                registerMethod.invoke(null, item, createSimpleCurioProxy(iCurioItemClass, id))
                registered++
            }
            ReviveMod.LOGGER.info("Registered {} ReviveMod items with Curios API natively.", registered)
        } catch (t: Throwable) {
            ReviveMod.LOGGER.warn("Curios detected but ICurioItem artifact registration failed ({}): {}", t.javaClass.simpleName, t.message)
        }
    }

    private fun createSimpleCurioProxy(iCurioItemClass: Class<*>, itemId: String): Any =
        Proxy.newProxyInstance(
            iCurioItemClass.classLoader,
            arrayOf(iCurioItemClass)
        ) { proxy, method, args ->
            when (method.name) {
                "canEquip", "canEquipFromUse" -> true
                "getAttributeModifiers" -> HashMultimap.create<Holder<Attribute>, AttributeModifier>()
                "toString" -> "ReviveRpCurioProxy($itemId)"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        }

    private fun createCurioItemProxy(iCurioItemClass: Class<*>, artifact: ReviveArtifactItem): Any =
        Proxy.newProxyInstance(
            iCurioItemClass.classLoader,
            arrayOf(iCurioItemClass)
        ) { proxy, method, args ->
            when (method.name) {
                "getAttributeModifiers" -> {
                    val map: Multimap<Holder<Attribute>, AttributeModifier> = HashMultimap.create()
                    val mode = ReviveServerConfig.toConfigData().artifactsMode
                    if (mode != ArtifactsMode.DISABLED) {
                        val baseId = (args?.getOrNull(1) as? ResourceLocation)
                            ?: ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "curio_${artifact.artifactId}")
                        for ((idx, bonus) in artifact.bonuses.withIndex()) {
                            if (!bonus.attributeHolder.isBound) continue
                            val modId = ResourceLocation.fromNamespaceAndPath(
                                baseId.namespace,
                                "${baseId.path}_${artifact.artifactId}_$idx"
                            )
                            map.put(bonus.attributeHolder, AttributeModifier(modId, bonus.amount, bonus.operation))
                        }
                    }
                    map
                }

                "canEquip" -> ReviveServerConfig.toConfigData().artifactsMode != ArtifactsMode.DISABLED

                "canEquipFromUse" -> ReviveServerConfig.toConfigData().artifactsMode != ArtifactsMode.DISABLED

                "toString" -> "ReviveCurioProxy(${artifact.artifactId})"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()

                else -> {
                    // Safely return default primitives for any optional ICurioItem callbacks
                    when (method.returnType) {
                        java.lang.Boolean.TYPE -> false
                        java.lang.Integer.TYPE -> 0
                        java.lang.Float.TYPE -> 0f
                        java.lang.Double.TYPE -> 0.0
                        else -> null
                    }
                }
            }
        }
}
