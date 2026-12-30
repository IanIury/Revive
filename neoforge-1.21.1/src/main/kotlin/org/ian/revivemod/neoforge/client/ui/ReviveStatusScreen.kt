package org.ian.revivemod.neoforge.client.ui

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.neoforge.client.TraumaSilhouetteOverlay
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import org.ian.revivemod.neoforge.network.OpenStatusGuiPayload
import java.util.Locale
import kotlin.math.abs

/**
 * Phase 7.8: Dark Glass Medical player status dashboard opened by `/revivemod status [player] gui`
 * or the clickable `[Open Panel]` button in chat:
 * - Left: 6-part anatomical silhouette, stage badge, posture, and timer progress bar (with FROZEN indicator)
 * - Right top: scrollable active traumas list (`enableScissor` + 3px rounded scrollbar)
 * - Right bottom: scrollable active/modified Revive attributes list (`enableScissor` + 3px rounded scrollbar)
 */
class ReviveStatusScreen(
    private val data: OpenStatusGuiPayload
) : Screen(Component.translatable("screen.revivemod.status.title", data.targetName)) {

    private var panelX = 0
    private var panelY = 0
    private var panelW = 420
    private var panelH = 260

    private var leftColX = 0
    private var leftColW = 138
    private var rightColX = 0
    private var rightColW = 250

    private var traumaListY = 0
    private var traumaListH = 115
    private var traumaScroll = 0f
    private var traumaMaxScroll = 0f

    private var attrListY = 0
    private var attrListH = 85
    private var attrScroll = 0f
    private var attrMaxScroll = 0f

    private var closeBtnX = 0
    private var closeBtnY = 0
    private var closeBtnW = 22
    private var closeBtnH = 18

    override fun isPauseScreen(): Boolean = false

    override fun init() {
        val compact = width < 520 || height < 290
        val margin = if (compact) 12 else 24
        panelW = (width - margin).coerceIn(290, 468).coerceAtMost((width - 4).coerceAtLeast(260))
        panelH = (height - margin).coerceIn(196, 294).coerceAtMost((height - 4).coerceAtLeast(184))
        panelX = ((width - panelW) / 2).coerceAtLeast(2)
        panelY = ((height - panelH) / 2).coerceAtLeast(2)

        closeBtnX = panelX + panelW - closeBtnW - 10
        closeBtnY = panelY + (if (compact) 6 else 9)

        leftColX = panelX + 10
        leftColW = (panelW * 0.33f).toInt().coerceIn(106, 152)
        rightColX = leftColX + leftColW + 8
        rightColW = panelX + panelW - 10 - rightColX

        val contentTop = panelY + (if (compact) 30 else 38)
        val contentH = (panelY + panelH - 10) - contentTop
        traumaListY = contentTop + 15
        traumaListH = ((contentH * 0.54f).toInt().coerceAtLeast(52) - 17).coerceAtLeast(32)
        attrListY = contentTop + (contentH * 0.54f).toInt() + 18
        attrListH = ((panelY + panelH - 10) - attrListY - 4).coerceAtLeast(28)
    }

    override fun renderBackground(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        guiGraphics.fill(0, 0, width, height, MedicalUiPalette.OVERLAY_BG)
    }

    override fun render(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        renderBackground(guiGraphics, mouseX, mouseY, partialTick)
        val mc = Minecraft.getInstance()
        val timeSec = ((mc.player?.tickCount ?: 0) + partialTick) / 20.0f
        val reducedMotion = ReviveClientConfig.reducedMotionEffects.get()

        // Main panel
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, panelX.toFloat(), panelY.toFloat(), panelW.toFloat(), panelH.toFloat(),
            MedicalUiPalette.PANEL_RADIUS, MedicalUiPalette.PANEL_BG, MedicalUiPalette.PANEL_BORDER, 1f
        )

        // Header bar
        val stageColor = stageColor(data.state.stage)
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, (panelX + 12).toFloat(), (panelY + 12).toFloat(), 4f, 14f, 2f, stageColor
        )
        guiGraphics.drawString(font, title, panelX + 22, panelY + 15, MedicalUiPalette.TEXT_PRIMARY, false)

        val stageText = Component.translatable("revivemod.stage.${data.state.stage.serializedName}").string
        val badgeW = font.width(stageText) + 12
        val badgeX = closeBtnX - badgeW - 8
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, badgeX.toFloat(), (panelY + 10).toFloat(), badgeW.toFloat(), 16f, 6f,
            MedicalUiPalette.withAlpha(stageColor, 0.24f), MedicalUiPalette.withAlpha(stageColor, 0.72f), 1f
        )
        guiGraphics.drawString(font, stageText, badgeX + 6, panelY + 14, stageColor, false)

        // Close button
        val closeHover = mouseX in closeBtnX..(closeBtnX + closeBtnW) && mouseY in closeBtnY..(closeBtnY + closeBtnH)
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, closeBtnX.toFloat(), closeBtnY.toFloat(), closeBtnW.toFloat(), closeBtnH.toFloat(), 5f,
            if (closeHover) MedicalUiPalette.CARD_ACTIVE_BG else MedicalUiPalette.CARD_BG,
            MedicalUiPalette.CARD_BORDER, 1f
        )
        guiGraphics.drawCenteredString(font, "×", closeBtnX + closeBtnW / 2, closeBtnY + 5, MedicalUiPalette.TEXT_PRIMARY)

        // Left column: Silhouette + vitals card (scissored cleanly for guiScale=4)
        val compact = width < 520 || height < 290
        val contentTop = panelY + (if (compact) 30 else 38)
        val contentH = (panelY + panelH - 10) - contentTop
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, leftColX.toFloat(), contentTop.toFloat(), leftColW.toFloat(), contentH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )

        guiGraphics.enableScissor(leftColX + 2, contentTop + 2, leftColX + leftColW - 2, contentTop + contentH - 2)
        val silScale = ((contentH - 76).coerceAtLeast(36) / TraumaSilhouetteOverlay.BASE_HEIGHT.toFloat()).coerceIn(1.05f, 2.3f)
        val silW = (TraumaSilhouetteOverlay.BASE_WIDTH * silScale).toInt()
        val silH = (TraumaSilhouetteOverlay.BASE_HEIGHT * silScale).toInt()
        val silX = leftColX + (leftColW - silW) / 2
        val silY = contentTop + (if (compact) 6 else 10)
        val activeTraumas = data.state.resolvedActiveTraumas()
        TraumaSilhouetteOverlay.drawHumanSilhouette(guiGraphics, silX, silY, silScale, activeTraumas, timeSec, reducedMotion)

        var infoY = silY + silH + (if (compact) 6 else 10)
        val postureLabel = Component.translatable("revivemod.posture.${data.state.posture.serializedName}").string
        guiGraphics.drawCenteredString(font, postureLabel, leftColX + leftColW / 2, infoY, MedicalUiPalette.TEXT_SECONDARY)
        infoY += 12

        if (data.state.isDowned) {
            val ratio = data.state.stageProgressRatio.toFloat()
            val barW = leftColW - 16
            val barX = leftColX + 8
            MedicalSdfRenderer.drawRoundedRect(guiGraphics, barX.toFloat(), infoY.toFloat(), barW.toFloat(), 6f, 3f, MedicalUiPalette.TRACK_BG)
            val fillColor = if (data.state.timerFrozen) 0xFF38BDF8.toInt() else stageColor
            MedicalSdfRenderer.drawRoundedRect(guiGraphics, barX.toFloat(), infoY.toFloat(), (barW * ratio).coerceAtLeast(3f), 6f, 3f, fillColor)
            infoY += 10
            val remStr = String.format(Locale.ROOT, "%.1fs / %.0fs", data.state.remainingStageTicks / 20.0, data.state.maxStageTicks / 20.0)
            guiGraphics.drawCenteredString(font, remStr, leftColX + leftColW / 2, infoY, MedicalUiPalette.TEXT_PRIMARY)
            infoY += 11
            if (data.state.timerFrozen) {
                val fStr = Component.translatable("revivemod.command.status.timer_frozen").string
                guiGraphics.drawCenteredString(font, fStr, leftColX + leftColW / 2, infoY, 0xFF38BDF8.toInt())
            } else if (data.state.activeTimerReduction > 0.01) {
                val pct = (data.state.activeTimerReduction * 100.0).toInt()
                guiGraphics.drawCenteredString(font, "-$pct% bleedout", leftColX + leftColW / 2, infoY, MedicalUiPalette.ACCENT_HEAL)
            }
        } else {
            val healthyStr = Component.translatable("screen.revivemod.status.vital_ok").string
            guiGraphics.drawCenteredString(font, healthyStr, leftColX + leftColW / 2, infoY, MedicalUiPalette.ACCENT_HEAL)
        }
        guiGraphics.disableScissor()

        // Right top subpanel: Active Traumas
        val traumaPanelH = (contentH * 0.54f).toInt().coerceAtLeast(64)
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, rightColX.toFloat(), contentTop.toFloat(), rightColW.toFloat(), traumaPanelH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        guiGraphics.drawString(
            font,
            Component.translatable("screen.revivemod.status.traumas_section", activeTraumas.size),
            rightColX + 8, contentTop + 5, MedicalUiPalette.TEXT_PRIMARY, false
        )

        val rowH = 26
        val totalTraumaH = activeTraumas.size * rowH
        traumaMaxScroll = (totalTraumaH - traumaListH).coerceAtLeast(0).toFloat()
        traumaScroll = traumaScroll.coerceIn(0f, traumaMaxScroll)

        guiGraphics.enableScissor(rightColX + 4, traumaListY, rightColX + rightColW - 4, traumaListY + traumaListH)
        if (activeTraumas.isEmpty) {
            guiGraphics.drawString(
                font,
                Component.translatable("revivemod.command.status.traumas_none"),
                rightColX + 10, traumaListY + 8, MedicalUiPalette.ACCENT_HEAL, false
            )
        } else {
            var ry = traumaListY - traumaScroll.toInt()
            for (entry in activeTraumas.entries) {
                if (ry + rowH >= traumaListY && ry <= traumaListY + traumaListH) {
                    val c = severityColor(entry.severity)
                    MedicalSdfRenderer.drawRoundedRect(
                        guiGraphics, (rightColX + 6).toFloat(), ry.toFloat(), (rightColW - 16).toFloat(), (rowH - 3).toFloat(),
                        6f, MedicalUiPalette.CARD_BG, MedicalUiPalette.withAlpha(c, 0.35f), 1f
                    )
                    MedicalSdfRenderer.drawRoundedRect(guiGraphics, (rightColX + 10).toFloat(), (ry + 5).toFloat(), 4f, 12f, 2f, c)
                    val titleStr = Component.translatable(entry.definition.displayNameKey).string +
                        if (entry.stacks > 1) " x${entry.stacks}" else ""
                    val regStr = Component.translatable("revivemod.region.${entry.region.serializedName}").string
                    val timeStr = TraumaSilhouetteOverlay.formatDuration(entry.remainingRecoveryTicks)
                    guiGraphics.drawString(font, titleStr, rightColX + 18, ry + 3, MedicalUiPalette.TEXT_PRIMARY, false)
                    guiGraphics.drawString(font, "$regStr  •  $timeStr", rightColX + 18, ry + 13, MedicalUiPalette.TEXT_SECONDARY, false)
                }
                ry += rowH
            }
        }
        guiGraphics.disableScissor()
        drawScrollbar(guiGraphics, rightColX + rightColW - 6, traumaListY, traumaListH, traumaScroll, traumaMaxScroll)

        // Right bottom subpanel: Active Attributes
        val attrPanelY = contentTop + traumaPanelH + 6
        val attrPanelH = (panelY + panelH - 12) - attrPanelY
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, rightColX.toFloat(), attrPanelY.toFloat(), rightColW.toFloat(), attrPanelH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        guiGraphics.drawString(
            font,
            Component.translatable("screen.revivemod.status.attributes_section"),
            rightColX + 8, attrPanelY + 5, MedicalUiPalette.TEXT_PRIMARY, false
        )

        val attrRowH = 14
        val sortedAttrs = data.attributes.sortedByDescending { abs(it.value - it.defaultValue) > 0.005 }
        val totalAttrH = sortedAttrs.size * attrRowH
        attrMaxScroll = (totalAttrH - attrListH).coerceAtLeast(0).toFloat()
        attrScroll = attrScroll.coerceIn(0f, attrMaxScroll)

        guiGraphics.enableScissor(rightColX + 4, attrListY, rightColX + rightColW - 4, attrListY + attrListH)
        var ay = attrListY - attrScroll.toInt()
        for (a in sortedAttrs) {
            if (ay + attrRowH >= attrListY && ay <= attrListY + attrListH) {
                val modified = abs(a.value - a.defaultValue) > 0.005
                val name = Component.translatable(a.langKey).string
                val valStr = String.format(Locale.ROOT, "%.2f", a.value)
                val nameColor = if (modified) MedicalUiPalette.TEXT_PRIMARY else MedicalUiPalette.TEXT_MUTED
                val valColor = if (modified) 0xFF38BDF8.toInt() else MedicalUiPalette.TEXT_SECONDARY
                guiGraphics.drawString(font, font.plainSubstrByWidth(name, rightColW - 56), rightColX + 8, ay + 2, nameColor, false)
                guiGraphics.drawString(font, valStr, rightColX + rightColW - 12 - font.width(valStr), ay + 2, valColor, false)
            }
            ay += attrRowH
        }
        guiGraphics.disableScissor()
        drawScrollbar(guiGraphics, rightColX + rightColW - 6, attrListY, attrListH, attrScroll, attrMaxScroll)
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button == 0 && mouseX.toInt() in closeBtnX..(closeBtnX + closeBtnW) && mouseY.toInt() in closeBtnY..(closeBtnY + closeBtnH)) {
            onClose()
            return true
        }
        return super.mouseClicked(mouseX, mouseY, button)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        val delta = (-scrollY * 14.0).toFloat()
        if (mouseX >= rightColX && mouseX <= rightColX + rightColW) {
            if (mouseY >= traumaListY && mouseY <= traumaListY + traumaListH) {
                traumaScroll = (traumaScroll + delta).coerceIn(0f, traumaMaxScroll)
                return true
            }
            if (mouseY >= attrListY && mouseY <= attrListY + attrListH) {
                attrScroll = (attrScroll + delta).coerceIn(0f, attrMaxScroll)
                return true
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    private fun drawScrollbar(guiGraphics: GuiGraphics, x: Int, y: Int, h: Int, scroll: Float, maxScroll: Float) {
        if (maxScroll <= 0.5f || h <= 10) return
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, x.toFloat(), y.toFloat(), 3f, h.toFloat(), 1.5f, MedicalUiPalette.SCROLLBAR_TRACK)
        val ratio = h.toFloat() / (h + maxScroll)
        val thumbH = (h * ratio).coerceIn(14f, h.toFloat())
        val thumbY = y + (scroll / maxScroll) * (h - thumbH)
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, x.toFloat(), thumbY, 3f, thumbH, 1.5f, MedicalUiPalette.SCROLLBAR_THUMB)
    }

    private fun stageColor(stage: DownedStage): Int = when (stage) {
        DownedStage.ALIVE -> MedicalUiPalette.ACCENT_HEAL
        DownedStage.LIGHT -> MedicalUiPalette.ACCENT_LIGHT_STAGE
        DownedStage.MEDIUM -> MedicalUiPalette.ACCENT_MEDIUM_STAGE
        DownedStage.SEVERE -> MedicalUiPalette.ACCENT_SEVERE_STAGE
    }

    private fun severityColor(sev: TraumaSeverity): Int = when (sev) {
        TraumaSeverity.SEVERE -> MedicalUiPalette.ACCENT_SEVERE_STAGE
        TraumaSeverity.MEDIUM -> MedicalUiPalette.ACCENT_MEDIUM_STAGE
        TraumaSeverity.LIGHT -> MedicalUiPalette.ACCENT_LIGHT_STAGE
        TraumaSeverity.NONE -> MedicalUiPalette.TEXT_SECONDARY
    }
}
