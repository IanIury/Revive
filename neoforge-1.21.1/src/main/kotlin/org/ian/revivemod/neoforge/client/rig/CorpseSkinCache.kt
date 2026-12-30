package org.ian.revivemod.neoforge.client.rig

import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.renderer.texture.HttpTexture
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.client.resources.PlayerSkin
import net.minecraft.resources.ResourceLocation
import org.ian.revivemod.common.corpse.CorpseDecompositionCalculator
import org.ian.revivemod.common.corpse.DecompositionStage
import org.ian.revivemod.neoforge.ReviveMod
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Client-side cache of progressively eroded corpse skin [DynamicTexture]s.
 *
 * Guarantees:
 * - Generated AT MOST ONCE per `(playerUuid, DecompositionStage)` across the 5 discrete stages
 *   (`0% / 25% / 50% / 75% / 100%`) — NEVER regenerated per frame!
 * - `FRESH` (`0%`) reuses the vanilla skin texture directly (zero allocation).
 * - `SKELETON` (`100%`) returns `null` so the renderer skips the skin pass entirely and reveals
 *   the full internal articulated skeleton + equipped armor.
 */
object CorpseSkinCache {
    private const val MAX_CACHED_TEXTURES = 128
    private val cacheLock = Any()
    private val cache = LinkedHashMap<String, ResourceLocation>(32, 0.75f, true)
    private val dynamicTextures = HashMap<String, DynamicTexture>()

    private val httpTextureFileField by lazy {
        HttpTexture::class.java.declaredFields.firstOrNull { it.type == File::class.java }?.apply {
            isAccessible = true
        }
    }

    /**
     * Returns the texture to use for the corpse's skin layer, or `null` when fully decomposed (`SKELETON`).
     * Enforces an LRU VRAM cap (`MAX_CACHED_TEXTURES = 128`) releasing evicted `DynamicTexture`s cleanly.
     */
    fun resolveSkinTexture(
        ownerUuid: UUID,
        skin: PlayerSkin,
        stage: DecompositionStage
    ): ResourceLocation? {
        if (stage == DecompositionStage.FRESH) return skin.texture
        if (stage == DecompositionStage.SKELETON) return null

        val key = "${ownerUuid}_${stage.index}_${skin.texture.hashCode()}"
        synchronized(cacheLock) {
            cache[key]?.let { return it }
        }

        val sourceImage = loadSkinNativeImage(skin.texture, ownerUuid) ?: return skin.texture
        val eroded = buildErodedCopy(sourceImage, stage, ownerUuid.leastSignificantBits)
        sourceImage.close()

        val dyn = DynamicTexture(eroded)
        val loc = ResourceLocation.fromNamespaceAndPath(
            ReviveMod.ID,
            "corpse_skin_${ownerUuid.toString().replace("-", "").take(12)}_${stage.index}"
        )
        val tm = Minecraft.getInstance().textureManager
        tm.register(loc, dyn)
        synchronized(cacheLock) {
            cache[key] = loc
            dynamicTextures[key] = dyn
            while (cache.size > MAX_CACHED_TEXTURES) {
                val eldestKey = cache.entries.firstOrNull()?.key ?: break
                val evictedLoc = cache.remove(eldestKey)
                val evictedDyn = dynamicTextures.remove(eldestKey)
                if (evictedLoc != null) {
                    try { tm.release(evictedLoc) } catch (_: Throwable) {}
                }
                try { evictedDyn?.close() } catch (_: Throwable) {}
            }
        }
        return loc
    }

    fun clear() {
        val tm = Minecraft.getInstance().textureManager
        synchronized(cacheLock) {
            for ((key, loc) in cache) {
                try {
                    tm.release(loc)
                } catch (_: Throwable) {
                    // Ignore shutdown race
                }
                dynamicTextures.remove(key)?.close()
            }
            cache.clear()
            dynamicTextures.clear()
        }
        CorpseDecayShader.clearCache()
    }

    private fun buildErodedCopy(source: NativeImage, stage: DecompositionStage, seed: Long): NativeImage {
        val w = source.width
        val h = source.height
        val out = NativeImage(w, h, false)
        val paleBlend = when (stage) {
            DecompositionStage.FRESH -> 0f
            DecompositionStage.EARLY -> 0.14f
            DecompositionStage.ADVANCED -> 0.28f
            DecompositionStage.DECAYED -> 0.42f
            DecompositionStage.SKELETON -> 1.0f
        }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val abgr = source.getPixelRGBA(x, y)
                val alpha = (abgr ushr 24) and 0xFF
                if (alpha == 0) {
                    out.setPixelRGBA(x, y, 0)
                    continue
                }
                if (CorpseDecompositionCalculator.shouldErodeSkinPixel(x, y, stage, seed)) {
                    out.setPixelRGBA(x, y, 0)
                    continue
                }

                // Subtle pale/weathered corpse tint on remaining flesh pixels
                if (paleBlend > 0f) {
                    val b = (abgr ushr 16) and 0xFF
                    val g = (abgr ushr 8) and 0xFF
                    val r = abgr and 0xFF
                    val luma = (r * 0.299f + g * 0.587f + b * 0.114f)
                    val targetR = luma * 0.84f + 22f
                    val targetG = luma * 0.88f + 24f
                    val targetB = luma * 0.78f + 20f
                    val nr = (r + (targetR - r) * paleBlend).toInt().coerceIn(0, 255)
                    val ng = (g + (targetG - g) * paleBlend).toInt().coerceIn(0, 255)
                    val nb = (b + (targetB - b) * paleBlend).toInt().coerceIn(0, 255)
                    val packed = (alpha shl 24) or (nb shl 16) or (ng shl 8) or nr
                    out.setPixelRGBA(x, y, packed)
                } else {
                    out.setPixelRGBA(x, y, abgr)
                }
            }
        }
        return out
    }

    private fun loadSkinNativeImage(textureLoc: ResourceLocation, ownerUuid: UUID): NativeImage? {
        val mc = Minecraft.getInstance()

        // 1. Try local ResourceManager (covers default skins & resourcepack skins)
        val resource = mc.resourceManager.getResource(textureLoc)
        if (resource.isPresent) {
            try {
                resource.get().open().use { stream ->
                    return NativeImage.read(stream)
                }
            } catch (_: Throwable) {
                // Fall through
            }
        }

        // 2. Try HttpTexture cached file on disk (online Mojang/Ely skins downloaded by SkinManager)
        val tex = mc.textureManager.getTexture(textureLoc)
        if (tex is HttpTexture) {
            try {
                val file = httpTextureFileField?.get(tex) as? File
                if (file != null && file.isFile && file.canRead()) {
                    FileInputStream(file).use { stream ->
                        return NativeImage.read(stream)
                    }
                }
            } catch (_: Throwable) {
                // Fall through to default skin
            }
        }

        // 3. NEVER fall back to DefaultPlayerSkin (Alex/Steve) — return null so callers preserve
        //    the player's actual GPU skin texture (e.g. QuickSkin / HD 512x512 DynamicTextures)!
        return null
    }
}
