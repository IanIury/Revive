package org.ian.revivemod.neoforge.client.ui

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.Tesselator
import com.mojang.blaze3d.vertex.VertexFormat
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.renderer.ShaderInstance
import net.minecraft.resources.ResourceLocation
import net.minecraft.util.Mth
import net.neoforged.neoforge.client.event.RegisterShadersEvent
import org.ian.revivemod.neoforge.ReviveMod
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * High-sharpness SDF Fragment Shader UI renderer (anti-aliased via `fwidth()`) for Dark Glass Medical UI:
 * - Zero `fill()` for curved shapes (panels, cards, bars, keycaps, circular rings).
 * - Pixel-snapped typography without dirty drop shadows.
 * - Real `deltaTime`-based exponential smoothing for flicker-free hover/bar transitions.
 */
object MedicalSdfRenderer {
    private val SDF_ROUNDED_RECT_ID = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sdf_rounded_rect")
    private val SDF_RING_ID = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "sdf_ring")

    @Volatile
    private var roundedRectShader: ShaderInstance? = null

    @Volatile
    private var ringShader: ShaderInstance? = null

    fun onRegisterShaders(event: RegisterShadersEvent) {
        try {
            event.registerShader(
                ShaderInstance(event.resourceProvider, SDF_ROUNDED_RECT_ID, DefaultVertexFormat.POSITION_TEX_COLOR)
            ) { shader -> roundedRectShader = shader }
            event.registerShader(
                ShaderInstance(event.resourceProvider, SDF_RING_ID, DefaultVertexFormat.POSITION_TEX_COLOR)
            ) { shader -> ringShader = shader }
        } catch (ex: Throwable) {
            ReviveMod.LOGGER.error("Failed to register ReviveMod SDF UI shaders", ex)
        }
    }

    /** Frame-rate independent exponential smoothing using real deltaTime in seconds. */
    fun damp(current: Float, target: Float, speed: Float, dtSec: Float): Float {
        val alpha = 1f - exp((-speed * dtSec.coerceIn(0.0005f, 0.1f)).toDouble()).toFloat()
        return Mth.lerp(alpha, current, target)
    }

    /** Draws a sub-pixel anti-aliased SDF rounded rectangle with optional 1px border following the exact corner radius. */
    fun drawRoundedRect(
        guiGraphics: GuiGraphics,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        radius: Float,
        fillArgb: Int,
        borderArgb: Int = 0,
        borderWidth: Float = 1f
    ) {
        if (width <= 0.5f || height <= 0.5f) return
        val shader = roundedRectShader
        if (shader == null) {
            // Safe fallback only if shader failed to compile on exotic driver
            val ix = x.roundToInt()
            val iy = y.roundToInt()
            guiGraphics.fill(ix, iy, ix + width.roundToInt(), iy + height.roundToInt(), fillArgb)
            return
        }

        val matrix = guiGraphics.pose().last().pose()
        val a = ((fillArgb ushr 24) and 0xFF) / 255f
        val r = ((fillArgb ushr 16) and 0xFF) / 255f
        val g = ((fillArgb ushr 8) and 0xFF) / 255f
        val b = (fillArgb and 0xFF) / 255f

        val ba = ((borderArgb ushr 24) and 0xFF) / 255f
        val br = ((borderArgb ushr 16) and 0xFF) / 255f
        val bg = ((borderArgb ushr 8) and 0xFF) / 255f
        val bb = (borderArgb and 0xFF) / 255f

        RenderSystem.enableBlend()
        RenderSystem.defaultBlendFunc()
        RenderSystem.setShader { shader }
        shader.getUniform("uSize")?.set(width, height)
        shader.getUniform("uRadius")?.set(radius.coerceIn(0f, minOf(width, height) * 0.5f))
        shader.getUniform("uBorderWidth")?.set(if (ba > 0.001f) borderWidth else 0f)
        shader.getUniform("uBorderColor")?.set(br, bg, bb, ba)

        val buf = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR)
        buf.addVertex(matrix, x, y + height, 0f).setUv(0f, 1f).setColor(r, g, b, a)
        buf.addVertex(matrix, x + width, y + height, 0f).setUv(1f, 1f).setColor(r, g, b, a)
        buf.addVertex(matrix, x + width, y, 0f).setUv(1f, 0f).setColor(r, g, b, a)
        buf.addVertex(matrix, x, y, 0f).setUv(0f, 0f).setColor(r, g, b, a)
        BufferUploader.drawWithShader(buf.buildOrThrow())
        RenderSystem.disableBlend()
    }

    /**
     * Draws a sub-pixel anti-aliased circular SDF progress ring with dark glass inner backing disc,
     * track, clockwise progress arc starting at 12 o'clock, and optional checkpoint marker (e.g. `0.50f`).
     */
    fun drawRing(
        guiGraphics: GuiGraphics,
        centerX: Float,
        centerY: Float,
        diameter: Float,
        progress: Float,
        fillArgb: Int,
        trackArgb: Int = MedicalUiPalette.TRACK_BG,
        bgArgb: Int = MedicalUiPalette.PANEL_BG,
        thicknessRatio: Float = 0.14f,
        markerProgress: Float = -1f,
        markerArgb: Int = MedicalUiPalette.TEXT_PRIMARY
    ) {
        if (diameter <= 2f) return
        val shader = ringShader ?: return
        val half = diameter * 0.5f
        val x0 = centerX - half
        val y0 = centerY - half
        val matrix = guiGraphics.pose().last().pose()

        val fa = ((fillArgb ushr 24) and 0xFF) / 255f
        val fr = ((fillArgb ushr 16) and 0xFF) / 255f
        val fg = ((fillArgb ushr 8) and 0xFF) / 255f
        val fb = (fillArgb and 0xFF) / 255f

        RenderSystem.enableBlend()
        RenderSystem.defaultBlendFunc()
        RenderSystem.setShader { shader }
        shader.getUniform("uProgress")?.set(progress.coerceIn(0f, 1f))
        shader.getUniform("uThickness")?.set(thicknessRatio.coerceIn(0.05f, 0.35f))
        shader.getUniform("uTrackColor")?.set(
            ((trackArgb ushr 16) and 0xFF) / 255f,
            ((trackArgb ushr 8) and 0xFF) / 255f,
            (trackArgb and 0xFF) / 255f,
            ((trackArgb ushr 24) and 0xFF) / 255f
        )
        shader.getUniform("uBgColor")?.set(
            ((bgArgb ushr 16) and 0xFF) / 255f,
            ((bgArgb ushr 8) and 0xFF) / 255f,
            (bgArgb and 0xFF) / 255f,
            ((bgArgb ushr 24) and 0xFF) / 255f
        )
        shader.getUniform("uMarkerPos")?.set(markerProgress)
        shader.getUniform("uMarkerColor")?.set(
            ((markerArgb ushr 16) and 0xFF) / 255f,
            ((markerArgb ushr 8) and 0xFF) / 255f,
            (markerArgb and 0xFF) / 255f,
            ((markerArgb ushr 24) and 0xFF) / 255f
        )

        val buf = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR)
        buf.addVertex(matrix, x0, y0 + diameter, 0f).setUv(0f, 1f).setColor(fr, fg, fb, fa)
        buf.addVertex(matrix, x0 + diameter, y0 + diameter, 0f).setUv(1f, 1f).setColor(fr, fg, fb, fa)
        buf.addVertex(matrix, x0 + diameter, y0, 0f).setUv(1f, 0f).setColor(fr, fg, fb, fa)
        buf.addVertex(matrix, x0, y0, 0f).setUv(0f, 0f).setColor(fr, fg, fb, fa)
        BufferUploader.drawWithShader(buf.buildOrThrow())
        RenderSystem.disableBlend()
    }

    /** Draws a clean horizontal SDF rounded progress bar with optional center marker. */
    fun drawProgressBar(
        guiGraphics: GuiGraphics,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        progress: Float,
        fillArgb: Int,
        trackArgb: Int = MedicalUiPalette.TRACK_BG
    ) {
        val r = (height * 0.5f).coerceAtMost(4f)
        drawRoundedRect(guiGraphics, x, y, width, height, r, trackArgb, MedicalUiPalette.SUBPANEL_BORDER, 1f)
        val fillW = (width * progress.coerceIn(0f, 1f))
        if (fillW >= 2f) {
            drawRoundedRect(guiGraphics, x, y, fillW, height, r, fillArgb, 0, 0f)
        }
    }

    /**
     * Draws a crisp Dark Glass keycap pill `[KEY] Label` and returns its rendered total width.
     * Uses pixel-snapped text without dirty dropShadow.
     */
    fun drawKeycapPill(
        guiGraphics: GuiGraphics,
        font: Font,
        x: Int,
        y: Int,
        keyText: String,
        actionLabel: String,
        accentArgb: Int = MedicalUiPalette.TEXT_PRIMARY
    ): Int {
        val keyW = (font.width(keyText) + 8).coerceAtLeast(16)
        val labelW = font.width(actionLabel)
        val totalW = keyW + 5 + labelW + 8
        val h = 16

        drawRoundedRect(
            guiGraphics = guiGraphics,
            x = x.toFloat(),
            y = y.toFloat(),
            width = totalW.toFloat(),
            height = h.toFloat(),
            radius = MedicalUiPalette.KEYCAP_RADIUS,
            fillArgb = MedicalUiPalette.PANEL_BG,
            borderArgb = MedicalUiPalette.PANEL_BORDER,
            borderWidth = 1f
        )
        drawRoundedRect(
            guiGraphics = guiGraphics,
            x = (x + 2).toFloat(),
            y = (y + 2).toFloat(),
            width = keyW.toFloat(),
            height = (h - 4).toFloat(),
            radius = 3.5f,
            fillArgb = MedicalUiPalette.KEYCAP_BG,
            borderArgb = MedicalUiPalette.KEYCAP_BORDER,
            borderWidth = 1f
        )
        val keyTextX = x + 2 + ((keyW - font.width(keyText)) / 2)
        guiGraphics.drawString(font, keyText, keyTextX, y + 4, accentArgb, false)
        guiGraphics.drawString(font, actionLabel, x + 2 + keyW + 4, y + 4, MedicalUiPalette.TEXT_SECONDARY, false)
        return totalW
    }

    /** Crisp geometric clinical cross icon (no Unicode emoji!). */
    fun drawClinicalCross(guiGraphics: GuiGraphics, x: Int, y: Int, size: Int, argb: Int) {
        val arm = (size / 3).coerceAtLeast(2)
        val off = (size - arm) / 2
        drawRoundedRect(guiGraphics, (x + off).toFloat(), y.toFloat(), arm.toFloat(), size.toFloat(), 1f, argb)
        drawRoundedRect(guiGraphics, x.toFloat(), (y + off).toFloat(), size.toFloat(), arm.toFloat(), 1f, argb)
    }

    /** Crisp geometric checkmark icon drawn via rounded bars (no Unicode emoji!). */
    fun drawCheckmarkBadge(guiGraphics: GuiGraphics, x: Int, y: Int, size: Int, bgArgb: Int, checkArgb: Int) {
        val r = size * 0.5f
        drawRoundedRect(guiGraphics, x.toFloat(), y.toFloat(), size.toFloat(), size.toFloat(), r, bgArgb)
        val cx = x + size / 2
        val cy = y + size / 2
        drawRoundedRect(guiGraphics, (cx - 3).toFloat(), (cy).toFloat(), 2.5f, 2f, 0.8f, checkArgb)
        drawRoundedRect(guiGraphics, (cx - 1).toFloat(), (cy + 1).toFloat(), 2.2f, 2f, 0.8f, checkArgb)
        drawRoundedRect(guiGraphics, (cx + 1).toFloat(), (cy - 1).toFloat(), 2.2f, 2f, 0.8f, checkArgb)
        drawRoundedRect(guiGraphics, (cx + 2.5f), (cy - 3).toFloat(), 2.0f, 2.2f, 0.8f, checkArgb)
    }

    /** Geometric pause bars icon (`||`) indicating the bleedout timer is paused. */
    fun drawPauseIcon(guiGraphics: GuiGraphics, x: Int, y: Int, size: Int, argb: Int) {
        val barW = (size * 0.28f).coerceAtLeast(2f)
        val gap = (size * 0.22f).coerceAtLeast(1.5f)
        val startX = x + (size - (barW * 2f + gap)) * 0.5f
        drawRoundedRect(guiGraphics, startX, (y + 1).toFloat(), barW, (size - 2).toFloat(), 0.8f, argb)
        drawRoundedRect(guiGraphics, startX + barW + gap, (y + 1).toFloat(), barW, (size - 2).toFloat(), 0.8f, argb)
    }

    /** Geometric stability/shield icon indicating active survival/attribute timer slowdown. */
    fun drawShieldIcon(guiGraphics: GuiGraphics, x: Int, y: Int, size: Int, argb: Int) {
        val w = size.toFloat()
        drawRoundedRect(guiGraphics, x + 1f, y + 1f, w - 2f, w * 0.48f, 1.5f, argb)
        drawRoundedRect(guiGraphics, x + 2.2f, y + w * 0.50f, w - 4.4f, w * 0.26f, 1.0f, argb)
        drawRoundedRect(guiGraphics, x + 3.4f, y + w * 0.72f, (w - 6.8f).coerceAtLeast(2f), w * 0.20f, 0.8f, argb)
    }

    /** Geometric main-hand item/tool icon for active revive penalty badges (`+0.6s`). */
    fun drawHandItemIcon(guiGraphics: GuiGraphics, x: Int, y: Int, size: Int, isTool: Boolean, argb: Int) {
        if (isTool) {
            // Crisp diagonal sword/pickaxe silhouette (blade + crossguard + pommel)
            drawRoundedRect(guiGraphics, x + size * 0.55f, y + 1f, 2.2f, 2.2f, 0.6f, argb)
            drawRoundedRect(guiGraphics, x + size * 0.38f, y + size * 0.28f, 2.2f, 2.2f, 0.6f, argb)
            drawRoundedRect(guiGraphics, x + size * 0.22f, y + size * 0.46f, 4.5f, 1.6f, 0.5f, argb)
            drawRoundedRect(guiGraphics, x + 1.2f, y + size * 0.65f, 2.2f, 2.2f, 0.6f, argb)
        } else {
            // Compact held cube/item icon
            drawRoundedRect(guiGraphics, x + 1.5f, y + 1.5f, size - 3f, size - 3f, 1.6f, argb)
        }
    }

    /** Geometric cramped-walls icon (`]|[`) indicating obstructed 3x3x2 revive area (`+0.3s`). */
    fun drawCrampedIcon(guiGraphics: GuiGraphics, x: Int, y: Int, size: Int, argb: Int) {
        val h = (size - 2).toFloat()
        drawRoundedRect(guiGraphics, x + 0.8f, y + 1f, 1.8f, h, 0.6f, argb)
        drawRoundedRect(guiGraphics, x + size - 2.6f, y + 1f, 1.8f, h, 0.6f, argb)
        drawRoundedRect(guiGraphics, x + size * 0.36f, y + size * 0.36f, size * 0.28f, size * 0.28f, 1.0f, argb)
    }

    fun drawTextCrisp(guiGraphics: GuiGraphics, font: Font, text: String, x: Float, y: Float, argb: Int) {
        guiGraphics.drawString(font, text, x.roundToInt(), y.roundToInt(), argb, false)
    }
}
