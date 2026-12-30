package org.ian.revivemod.neoforge.client

import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent
import net.neoforged.neoforge.client.gui.VanillaGuiLayers
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.client.ui.MedicalSdfRenderer
import org.ian.revivemod.neoforge.client.ui.MedicalUiPalette
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import org.ian.revivemod.neoforge.config.SilhouetteHudPosition
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Minimalist semi-transparent 6-part stylized front player miniature HUD (`HEAD`, `TORSO`,
 * `LEFT_ARM`, `RIGHT_ARM`, `LEFT_LEG`, `RIGHT_LEG`):
 * - Positioned on the **right side** (`BOTTOM_RIGHT`) by default (configurable in client config).
 * - **Zero clutter rule:** completely invisible when the player has no active trauma.
 * - Soft translucent halo without heavy opaque box/border, 1px spacing between limbs, crisp 1px contour.
 * - Holding `INSPECT_TRAUMA_KEY` (`H` by default) opens a crisp Dark Glass side card listing active traumas.
 */
object TraumaSilhouetteOverlay {
    private val LAYER_ID: ResourceLocation = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "trauma_silhouette_hud")

    /** Logical unscaled miniature canvas dimensions in pixels (`28 x 44`). */
    const val BASE_WIDTH = 28
    const val BASE_HEIGHT = 44

    fun registerGuiLayers(event: RegisterGuiLayersEvent) {
        event.registerAbove(VanillaGuiLayers.HOTBAR, LAYER_ID, ::renderHud)
    }

    private fun renderHud(guiGraphics: GuiGraphics, deltaTracker: DeltaTracker) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (mc.options.hideGui || player.isSpectator) return
        if (!ReviveClientConfig.hudSilhouetteEnabled.get()) return

        val state = player.getReviveState()
        val activeTraumas = state.resolvedActiveTraumas()
        // Rule of invisibility: zero visual clutter when completely healthy!
        if (activeTraumas.isEmpty) return

        val scale = ReviveClientConfig.hudSilhouetteScale.get().toFloat().coerceIn(0.6f, 1.5f)
        val drawW = (BASE_WIDTH * scale).roundToInt()
        val drawH = (BASE_HEIGHT * scale).roundToInt()
        val sw = guiGraphics.guiWidth()
        val sh = guiGraphics.guiHeight()
        val margin = 10

        val pos = ReviveClientConfig.hudSilhouettePosition.get()
        val (baseX, baseY) = when (pos) {
            SilhouetteHudPosition.BOTTOM_RIGHT -> (sw - drawW - margin) to (sh - drawH - margin)
            SilhouetteHudPosition.TOP_RIGHT -> (sw - drawW - margin) to margin
            SilhouetteHudPosition.BOTTOM_LEFT -> margin to (sh - drawH - margin)
            SilhouetteHudPosition.TOP_LEFT -> margin to margin
            SilhouetteHudPosition.HOTBAR_LEFT -> (sw / 2 - 91 - drawW - 10).coerceAtLeast(margin) to (sh - drawH - 4)
        }
        val anchorX = (baseX + ReviveClientConfig.hudSilhouetteOffsetX.get()).coerceIn(4, (sw - drawW - 4).coerceAtLeast(4))
        val anchorY = (baseY + ReviveClientConfig.hudSilhouetteOffsetY.get()).coerceIn(4, (sh - drawH - 4).coerceAtLeast(4))

        val timeSec = (player.tickCount + deltaTracker.getGameTimeDeltaPartialTick(false)) / 20.0f
        val reducedMotion = ReviveClientConfig.reducedMotionEffects.get()

        // Ultra-subtle translucent halo so miniature stays crisp on snow/sand without a heavy box
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics = guiGraphics,
            x = (anchorX - 4).toFloat(),
            y = (anchorY - 4).toFloat(),
            width = (drawW + 8).toFloat(),
            height = (drawH + 8).toFloat(),
            radius = 7f,
            fillArgb = 0x3A0A0E16,
            borderArgb = 0x16FFFFFF,
            borderWidth = 1f
        )

        RenderSystem.enableBlend()
        RenderSystem.defaultBlendFunc()
        drawHumanSilhouette(guiGraphics, anchorX, anchorY, scale, activeTraumas, timeSec, reducedMotion)
        RenderSystem.disableBlend()

        // Optional Dark Glass inspection card when holding INSPECT_TRAUMA_KEY (H)
        if (mc.screen == null && ReviveKeyMappings.INSPECT_TRAUMA_KEY.isDown) {
            renderInspectCard(guiGraphics, mc, anchorX, anchorY, drawW, drawH, sw, sh, activeTraumas)
        }
    }

    /**
     * Stylized front-facing 6-part Minecraft humanoid miniature shared between the HUD overlay
     * and the First Aid Manual (`My Status` tab).
     * Viewer perspective: character's right arm/leg appear on the viewer's left, and left arm/leg on the viewer's right.
     */
    fun drawHumanSilhouette(
        guiGraphics: GuiGraphics,
        x: Int,
        y: Int,
        scale: Float,
        activeTraumas: ActiveTraumas,
        timeSec: Float,
        reducedMotion: Boolean
    ) {
        val headColor = colorForSeverity(activeTraumas.highestSeverityForRegion(BodyRegion.HEAD), timeSec, reducedMotion)
        val torsoColor = colorForSeverity(activeTraumas.highestSeverityForRegion(BodyRegion.TORSO), timeSec, reducedMotion)
        val rightArmColor = colorForSeverity(activeTraumas.highestSeverityForRegion(BodyRegion.RIGHT_ARM), timeSec, reducedMotion)
        val leftArmColor = colorForSeverity(activeTraumas.highestSeverityForRegion(BodyRegion.LEFT_ARM), timeSec, reducedMotion)
        val rightLegColor = colorForSeverity(activeTraumas.highestSeverityForRegion(BodyRegion.RIGHT_LEG), timeSec, reducedMotion)
        val leftLegColor = colorForSeverity(activeTraumas.highestSeverityForRegion(BodyRegion.LEFT_LEG), timeSec, reducedMotion)

        val pose = guiGraphics.pose()
        pose.pushPose()
        pose.translate(x.toFloat(), y.toFloat(), 0f)
        pose.scale(scale, scale, 1f)

        // 1. Head (8x8 at x=10..18, y=1..9) + subtle front-facing eye hints
        drawLimbPart(guiGraphics, 10, 1, 18, 9, headColor)
        guiGraphics.fill(11, 5, 13, 6, 0x48090D14)
        guiGraphics.fill(15, 5, 17, 6, 0x48090D14)

        // 2. Torso (8x13 at x=10..18, y=11..24) with clean 1px gap under head
        drawLimbPart(guiGraphics, 10, 11, 18, 24, torsoColor)

        // 3. Right Arm (character's right -> viewer's left: 3x12 at x=5..8, y=11..23)
        drawLimbPart(guiGraphics, 5, 11, 8, 23, rightArmColor)

        // 4. Left Arm (character's left -> viewer's right: 3x12 at x=20..23, y=11..23)
        drawLimbPart(guiGraphics, 20, 11, 23, 23, leftArmColor)

        // 5. Right Leg (character's right -> viewer's left: 3x16 at x=10..13, y=26..42)
        drawLimbPart(guiGraphics, 10, 26, 13, 42, rightLegColor)

        // 6. Left Leg (character's left -> viewer's right: 3x16 at x=15..18, y=26..42)
        drawLimbPart(guiGraphics, 15, 26, 18, 42, leftLegColor)

        pose.popPose()
    }

    fun colorForSeverity(severity: TraumaSeverity, timeSec: Float, reducedMotion: Boolean): Int = when (severity) {
        TraumaSeverity.NONE -> MedicalUiPalette.SILHOUETTE_HEALTHY
        TraumaSeverity.LIGHT -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_LIGHT_STAGE, 0.90f)
        TraumaSeverity.MEDIUM -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_MEDIUM_STAGE, 0.94f)
        TraumaSeverity.SEVERE -> {
            if (reducedMotion) {
                MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_SEVERE_STAGE, 0.95f)
            } else {
                val pulse = (sin(timeSec * 4.0f) * 0.5f + 0.5f)
                val alpha = (205 + (pulse * 44f).toInt()).coerceIn(200, 250)
                val r = (220 + (pulse * 28f).toInt()).coerceIn(215, 248)
                (alpha shl 24) or (r shl 16) or (0x3A shl 8) or 0x3A
            }
        }
    }

    private fun drawLimbPart(guiGraphics: GuiGraphics, x1: Int, y1: Int, x2: Int, y2: Int, fillColor: Int) {
        val outline = 0x88090D14.toInt()
        // Crisp 1px perimeter contour (top, bottom, left, right) + inner fill
        guiGraphics.fill(x1 - 1, y1 - 1, x2 + 1, y1, outline)
        guiGraphics.fill(x1 - 1, y2, x2 + 1, y2 + 1, outline)
        guiGraphics.fill(x1 - 1, y1, x1, y2, outline)
        guiGraphics.fill(x2, y1, x2 + 1, y2, outline)
        guiGraphics.fill(x1, y1, x2, y2, fillColor)
    }

    private fun renderInspectCard(
        guiGraphics: GuiGraphics,
        mc: Minecraft,
        anchorX: Int,
        anchorY: Int,
        drawW: Int,
        drawH: Int,
        sw: Int,
        sh: Int,
        activeTraumas: ActiveTraumas
    ) {
        val font = mc.font
        val rows = mutableListOf<Triple<String, Int, Int>>()
        rows.add(Triple(Component.translatable("revivemod.hud.trauma_inspect_title").string, MedicalUiPalette.TEXT_PRIMARY, 0))

        for (entry in activeTraumas.entries.take(8)) {
            val name = Component.translatable(entry.definition.displayNameKey).string
            val reg = Component.translatable("revivemod.region.${entry.region.serializedName}").string
            val stackTag = if (entry.stacks > 1) " x${entry.stacks}" else ""
            val timeStr = formatDuration(entry.remainingRecoveryTicks)
            val color = when (entry.severity) {
                TraumaSeverity.SEVERE -> MedicalUiPalette.ACCENT_SEVERE_STAGE
                TraumaSeverity.MEDIUM -> MedicalUiPalette.ACCENT_MEDIUM_STAGE
                TraumaSeverity.LIGHT -> MedicalUiPalette.ACCENT_LIGHT_STAGE
                TraumaSeverity.NONE -> MedicalUiPalette.TEXT_SECONDARY
            }
            rows.add(Triple("$name$stackTag  [$reg]  $timeStr", MedicalUiPalette.TEXT_PRIMARY, color))
        }

        val pad = 7
        val lineH = 12
        val maxTextW = rows.maxOf { font.width(it.first) + if (it.third != 0) 9 else 0 }
        val cardW = maxTextW + pad * 2
        val cardH = rows.size * lineH + pad * 2

        val placeLeft = anchorX - cardW - 10 >= 4 && anchorX > sw / 2
        val cardX = if (placeLeft) (anchorX - cardW - 10).coerceAtLeast(4) else (anchorX + drawW + 10).coerceAtMost((sw - cardW - 4).coerceAtLeast(4))
        val cardY = (anchorY + drawH - cardH + 4).coerceIn(4, (sh - cardH - 4).coerceAtLeast(4))

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics = guiGraphics,
            x = cardX.toFloat(),
            y = cardY.toFloat(),
            width = cardW.toFloat(),
            height = cardH.toFloat(),
            radius = MedicalUiPalette.SUBPANEL_RADIUS,
            fillArgb = MedicalUiPalette.PANEL_BG,
            borderArgb = MedicalUiPalette.PANEL_BORDER,
            borderWidth = 1f
        )

        var ty = cardY + pad
        for ((text, color, dotColor) in rows) {
            if (dotColor != 0) {
                MedicalSdfRenderer.drawRoundedRect(guiGraphics, (cardX + pad).toFloat(), (ty + 2).toFloat(), 5f, 5f, 2.5f, dotColor)
                guiGraphics.drawString(font, text, cardX + pad + 9, ty, color, false)
            } else {
                guiGraphics.drawString(font, text, cardX + pad, ty, color, false)
            }
            ty += lineH
        }
    }

    fun formatDuration(ticks: Int): String {
        val totalSec = (ticks / 20).coerceAtLeast(0)
        val min = totalSec / 60
        val sec = totalSec % 60
        return if (min > 0) "${min}m ${sec}s" else "${sec}s"
    }
}
