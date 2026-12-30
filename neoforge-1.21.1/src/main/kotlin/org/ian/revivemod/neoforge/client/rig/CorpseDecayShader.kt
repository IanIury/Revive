package org.ian.revivemod.neoforge.client.rig

import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.VertexFormat
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderStateShard
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.ShaderInstance
import net.minecraft.resources.ResourceLocation
import net.neoforged.neoforge.client.event.RegisterShadersEvent
import org.ian.revivemod.neoforge.ReviveMod
import kotlin.math.roundToInt

/**
 * GPU dissolve/alpha-cutoff shader (`revivemod:corpse_decay`) for continuous `0.0f..1.0f` corpse
 * skin decomposition:
 * - Samples the player's actual GPU skin texture (`Sampler0`) at ANY resolution (64x64, 128x128,
 *   512x512 HD skins from mods like QuickSkin, etc.) — NEVER reloads PNGs on CPU and NEVER falls
 *   back to Alex/Steve default skins!
 * - Evaluates resolution-independent organic multi-octave noise in normalized UV `(0..1)` against
 *   `uDecayProgress` (`0.0 = 100% intact skin`, `1.0 = 0% skin, full skeleton`).
 * - Isolates every corpse's uniform state via BOTH immediate per-corpse `BufferSource.endBatch`
 *   flushing AND per-`(skinTexture, decayBucket, seedBucket)` immutable `RenderType` instances so
 *   multiple corpses in the same frame NEVER leak `uDecayProgress` into each other (even under
 *   deferred batching mods).
 */
object CorpseDecayShader {
    private val SHADER_ID = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "corpse_decay")
    private const val MAX_CACHED_TYPES = 128
    private const val DECAY_STEPS = 200f // 0.5% precision (every integer % 0..100 is exact)

    private data class DecayRenderKey(
        val skinTexture: ResourceLocation,
        val decayBucket: Int,
        val seedBucket: Int
    )

    @Volatile
    var shader: ShaderInstance? = null
        private set

    @Volatile
    private var activeDecayProgress: Float = 0f

    @Volatile
    private var activeDecaySeed: Float = 0f

    private val renderTypeLock = Any()
    private val renderTypeCache = object : LinkedHashMap<DecayRenderKey, RenderType>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<DecayRenderKey, RenderType>): Boolean =
            size > MAX_CACHED_TYPES
    }

    val isAvailable: Boolean
        get() = shader != null

    fun onRegisterShaders(event: RegisterShadersEvent) {
        try {
            event.registerShader(
                ShaderInstance(event.resourceProvider, SHADER_ID, DefaultVertexFormat.NEW_ENTITY)
            ) { instance ->
                shader = instance
            }
        } catch (ex: Throwable) {
            ReviveMod.LOGGER.error("Failed to register ReviveMod corpse_decay shader", ex)
        }
    }

    /**
     * Resolves a concrete flushable [MultiBufferSource.BufferSource], falling back safely to
     * `Minecraft.getInstance().renderBuffers().bufferSource()` whenever a caller passes a wrapped
     * [MultiBufferSource] implementation.
     */
    fun resolveBufferSource(bufferSource: MultiBufferSource): MultiBufferSource.BufferSource =
        (bufferSource as? MultiBufferSource.BufferSource)
            ?: Minecraft.getInstance().renderBuffers().bufferSource()

    /**
     * Updates the active shader uniforms (`uDecayProgress`, `uDecaySeed`) for the current corpse.
     * Callers must flush any pending batch before updating and flush immediately after submitting
     * this corpse's skin vertices.
     */
    fun setDecayProgress(decayProgress: Float, decaySeed: Float = 0f) {
        val clamped = decayProgress.coerceIn(0f, 1f)
        activeDecayProgress = clamped
        activeDecaySeed = decaySeed
        shader?.getUniform("uDecayProgress")?.set(clamped)
        shader?.getUniform("uDecaySeed")?.set(decaySeed)
    }

    /** Backwards-compatible alias for [setDecayProgress]. */
    fun prepareDraw(decayProgress: Float, decaySeed: Float) {
        setDecayProgress(decayProgress, decaySeed)
    }

    fun getRenderType(
        skinTexture: ResourceLocation,
        decayProgress: Float = activeDecayProgress,
        decaySeed: Float = activeDecaySeed
    ): RenderType {
        if (shader == null) {
            return RenderType.entityTranslucent(skinTexture)
        }
        val clamped = decayProgress.coerceIn(0f, 1f)
        val bucket = (clamped * DECAY_STEPS).roundToInt().coerceIn(0, DECAY_STEPS.toInt())
        val seedBucket = decaySeed.toInt() and 0xFFFF
        val key = DecayRenderKey(skinTexture, bucket, seedBucket)
        synchronized(renderTypeLock) {
            renderTypeCache[key]?.let { return it }
            val created = createCorpseDecayRenderType(
                skinTexture = skinTexture,
                fixedProgress = bucket / DECAY_STEPS,
                fixedSeed = seedBucket.toFloat()
            )
            renderTypeCache[key] = created
            return created
        }
    }

    fun clearCache() {
        synchronized(renderTypeLock) {
            renderTypeCache.clear()
        }
    }

    private fun createCorpseDecayRenderType(
        skinTexture: ResourceLocation,
        fixedProgress: Float,
        fixedSeed: Float
    ): RenderType {
        val state = RenderType.CompositeState.builder()
            .setShaderState(RenderStateShard.ShaderStateShard { shader })
            .setTextureState(RenderStateShard.TextureStateShard(skinTexture, false, false))
            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
            .setCullState(RenderStateShard.NO_CULL)
            .setLightmapState(RenderStateShard.LIGHTMAP)
            .setOverlayState(RenderStateShard.OVERLAY)
            .setTexturingState(
                RenderStateShard.TexturingStateShard(
                    "revivemod_corpse_decay_uniforms",
                    {
                        shader?.getUniform("uDecayProgress")?.set(fixedProgress)
                        shader?.getUniform("uDecaySeed")?.set(fixedSeed)
                    },
                    {
                        shader?.getUniform("uDecayProgress")?.set(0f)
                        shader?.getUniform("uDecaySeed")?.set(0f)
                    }
                )
            )
            .createCompositeState(true)

        return RenderType.create(
            "revivemod_corpse_decay",
            DefaultVertexFormat.NEW_ENTITY,
            VertexFormat.Mode.QUADS,
            1536,
            true,
            false,
            state
        )
    }
}
