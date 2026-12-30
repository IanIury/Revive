package org.ian.revivemod.neoforge.compat

import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.neoforged.fml.ModList
import org.ian.revivemod.neoforge.ReviveMod
import java.lang.reflect.Method
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * Snapshot of a single Curios slot captured upon player death so it can be displayed in the
 * expandable Curios drawer of `CorpseInventoryScreen` and restored into its exact Curios slot on resurrection.
 */
data class CuriosSnapshotEntry(
    val slotIdentifier: String,
    val slotIndex: Int,
    val stack: ItemStack
)

/**
 * Zero-compile-dependency reflection bridge for **Curios API** (`modid = "curios"`).
 * Compiles and runs cleanly both with and without Curios installed!
 */
object CuriosCorpseCompat {
    private const val CURIOS_MOD_ID = "curios"

    @Volatile
    private var initialized = false
    @Volatile
    private var loaded = false

    private var getCuriosInventoryMethod: Method? = null
    private var getSlotMethod2Args: Method? = null
    private var getSlotMethod1Arg: Method? = null
    private val slotIconCache = ConcurrentHashMap<String, Optional<ResourceLocation>>()

    fun isCuriosLoaded(): Boolean {
        ensureInitialized()
        return loaded
    }

    /**
     * Checks whether [entity] currently has [item] equipped in any active Curios slot.
     */
    fun hasEquippedItem(entity: LivingEntity, item: Item): Boolean {
        ensureInitialized()
        if (!loaded) return false
        val getInv = getCuriosInventoryMethod ?: return false
        return try {
            val opt = getInv.invoke(null, entity) as? Optional<*> ?: return false
            val handler = opt.orElse(null) ?: return false
            val findMethod = handler.javaClass.getMethod("findFirstCurio", Item::class.java)
            val found = findMethod.invoke(handler, item) as? Optional<*>
            found != null && found.isPresent
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Resolves the registered Curios empty-slot sprite [ResourceLocation] for [slotIdentifier]
     * (e.g. `"charm"`, `"body"`, `"necklace"`, `"belt"`, `"bracelet"`), cached per slot ID.
     */
    fun getCuriosSlotIcon(slotIdentifier: String): ResourceLocation? {
        ensureInitialized()
        if (!loaded || slotIdentifier.isBlank()) return null
        return slotIconCache.computeIfAbsent(slotIdentifier) { id ->
            val resolved = resolveSlotIconReflection(id)
            Optional.ofNullable(resolved)
        }.orElse(null)
    }

    private fun resolveSlotIconReflection(slotIdentifier: String): ResourceLocation? {
        try {
            val slotOpt: Optional<*>? = when {
                getSlotMethod2Args != null -> getSlotMethod2Args!!.invoke(null, slotIdentifier, true) as? Optional<*>
                getSlotMethod1Arg != null -> getSlotMethod1Arg!!.invoke(null, slotIdentifier) as? Optional<*>
                else -> null
            }
            val slotType = slotOpt?.orElse(null)
            if (slotType != null) {
                val getIcon = slotType.javaClass.getMethod("getIcon")
                val icon = getIcon.invoke(slotType) as? ResourceLocation
                if (icon != null) return icon
            }
        } catch (_: Throwable) {
            // Fallback to conventional Curios sprite path below
        }
        return ResourceLocation.fromNamespaceAndPath(CURIOS_MOD_ID, "slot/empty_${slotIdentifier}_slot")
    }

    /**
     * Captures a read-only snapshot of all non-empty Curios slots currently equipped on [player]
     * (used right before drops so matching Curios stacks are routed to the corpse's dedicated Curios drawer).
     */
    fun captureCuriosSnapshot(player: ServerPlayer): List<CuriosSnapshotEntry> {
        ensureInitialized()
        if (!loaded) return emptyList()
        val getInv = getCuriosInventoryMethod ?: return emptyList()
        val out = mutableListOf<CuriosSnapshotEntry>()
        try {
            val opt = getInv.invoke(null, player) as? Optional<*> ?: return emptyList()
            val handler = opt.orElse(null) ?: return emptyList()
            val getCurios = handler.javaClass.getMethod("getCurios")
            val curiosMap = getCurios.invoke(handler) as? Map<*, *> ?: return emptyList()
            for ((rawId, stacksHandler) in curiosMap) {
                val slotId = rawId?.toString() ?: continue
                if (stacksHandler == null) continue
                val getStacks = stacksHandler.javaClass.getMethod("getStacks")
                val dynamicHandler = getStacks.invoke(stacksHandler) ?: continue
                val getSlots = dynamicHandler.javaClass.getMethod("getSlots")
                val getStackInSlot = dynamicHandler.javaClass.getMethod("getStackInSlot", Int::class.javaPrimitiveType)
                val count = (getSlots.invoke(dynamicHandler) as? Int) ?: 0
                for (i in 0 until count) {
                    val stack = getStackInSlot.invoke(dynamicHandler, i) as? ItemStack ?: continue
                    if (!stack.isEmpty) {
                        out += CuriosSnapshotEntry(slotId, i, stack.copy())
                    }
                }
            }
        } catch (t: Throwable) {
            ReviveMod.LOGGER.debug("Curios snapshot skipped ({}): {}", t.javaClass.simpleName, t.message)
        }
        return out
    }

    /**
     * Checks whether Curios slot `(slotIdentifier, slotIndex)` on [player] is currently empty.
     */
    fun isCuriosSlotFree(player: ServerPlayer, slotIdentifier: String, slotIndex: Int): Boolean {
        ensureInitialized()
        if (!loaded || slotIdentifier.isBlank() || slotIndex < 0) return false
        val getInv = getCuriosInventoryMethod ?: return false
        return try {
            val opt = getInv.invoke(null, player) as? Optional<*> ?: return false
            val handler = opt.orElse(null) ?: return false
            val getCurios = handler.javaClass.getMethod("getCurios")
            val curiosMap = getCurios.invoke(handler) as? Map<*, *> ?: return false
            val stacksHandler = curiosMap[slotIdentifier] ?: return false
            val getStacks = stacksHandler.javaClass.getMethod("getStacks")
            val dynamicHandler = getStacks.invoke(stacksHandler) ?: return false
            val getSlots = dynamicHandler.javaClass.getMethod("getSlots")
            val count = (getSlots.invoke(dynamicHandler) as? Int) ?: 0
            if (slotIndex >= count) return false
            val getStackInSlot = dynamicHandler.javaClass.getMethod("getStackInSlot", Int::class.javaPrimitiveType)
            val existing = getStackInSlot.invoke(dynamicHandler, slotIndex) as? ItemStack ?: return false
            existing.isEmpty
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Safely restores [stack] into the exact Curios slot `(slotIdentifier, slotIndex)` ONLY if that slot is
     * currently empty (NEVER overwrites an already-equipped item!). Returns `true` if restored directly.
     */
    fun tryRestoreCuriosItem(
        player: ServerPlayer,
        slotIdentifier: String,
        slotIndex: Int,
        stack: ItemStack
    ): Boolean {
        if (stack.isEmpty || !isCuriosSlotFree(player, slotIdentifier, slotIndex)) return false
        val getInv = getCuriosInventoryMethod ?: return false
        return try {
            val opt = getInv.invoke(null, player) as? Optional<*> ?: return false
            val handler = opt.orElse(null) ?: return false
            val getCurios = handler.javaClass.getMethod("getCurios")
            val curiosMap = getCurios.invoke(handler) as? Map<*, *> ?: return false
            val stacksHandler = curiosMap[slotIdentifier] ?: return false
            val getStacks = stacksHandler.javaClass.getMethod("getStacks")
            val dynamicHandler = getStacks.invoke(stacksHandler) ?: return false
            val setStack = dynamicHandler.javaClass.getMethod(
                "setStackInSlot",
                Int::class.javaPrimitiveType,
                ItemStack::class.java
            )
            setStack.invoke(dynamicHandler, slotIndex, stack.copy())
            true
        } catch (t: Throwable) {
            ReviveMod.LOGGER.debug("Curios restore fallback ({}): {}", t.javaClass.simpleName, t.message)
            false
        }
    }

    private fun ensureInitialized() {
        if (initialized) return
        initialized = true
        loaded = ModList.get().isLoaded(CURIOS_MOD_ID)
        if (!loaded) return
        try {
            val apiClass = Class.forName("top.theillusivec4.curios.api.CuriosApi")
            getCuriosInventoryMethod = apiClass.getMethod("getCuriosInventory", LivingEntity::class.java)
            getSlotMethod2Args = runCatching {
                apiClass.getMethod("getSlot", String::class.java, Boolean::class.javaPrimitiveType)
            }.getOrNull()
            getSlotMethod1Arg = runCatching {
                apiClass.getMethod("getSlot", String::class.java)
            }.getOrNull()
            ReviveMod.LOGGER.info("Curios API detected; structured Curios corpse drawer & resurrection restore enabled.")
        } catch (t: Throwable) {
            ReviveMod.LOGGER.info("Curios mod detected, reflection API unavailable ({}); Curios items fall back to extra slots.", t.javaClass.simpleName)
            getCuriosInventoryMethod = null
        }
    }
}
