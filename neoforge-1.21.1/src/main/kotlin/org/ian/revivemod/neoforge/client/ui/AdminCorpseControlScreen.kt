package org.ian.revivemod.neoforge.client.ui

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.neoforged.neoforge.network.PacketDistributor
import org.ian.revivemod.neoforge.network.AdminCorpseAction
import org.ian.revivemod.neoforge.network.AdminCorpseActionPayload
import org.ian.revivemod.neoforge.network.OpenAdminCorpseControlPayload

private data class CorpseUiRect(val x: Int, val y: Int, val w: Int, val h: Int) {
    fun contains(mx: Double, my: Double): Boolean = mx >= x && mx <= x + w && my >= y && my <= y + h
}

/**
 * Phase 7.8: OP RP Scene Control Screen for `PlayerCorpseEntity`:
 * - Freeze Decomposition toggle + interactive 0%–100% Decomposition slider + quick stage presets
 * - Owner / Skin Nick editor (async profile lookup on server)
 * - Forensic Editor (custom Death Cause + Incident Timeline viewer & Clear Timeline button)
 * - Resurrect Owner on Corpse (with optional Force Non-Spectator toggle) + 2-click Remove/Dissolve
 */
class AdminCorpseControlScreen(
    initialData: OpenAdminCorpseControlPayload
) : Screen(Component.translatable("screen.revivemod.admin_corpse.title", initialData.ownerName)) {

    private var data: OpenAdminCorpseControlPayload = initialData
    private var panelX = 0; private var panelY = 0; private var panelW = 500; private var panelH = 296
    private var leftX = 0; private var leftW = 230
    private var rightX = 0; private var rightW = 236
    private var compact = false
    private var topY = 0; private var decompCardH = 94; private var skinBoxY = 0; private var skinCardH = 42; private var actBoxY = 0

    private var closeBtn = CorpseUiRect(0, 0, 22, 18)
    private var freezeDecompBtn = CorpseUiRect(0, 0, 0, 0)
    private var decompSliderRect = CorpseUiRect(0, 0, 0, 0)
    private val presetBtns = mutableListOf<Pair<Double, CorpseUiRect>>()
    private var applySkinBtn = CorpseUiRect(0, 0, 0, 0)
    private var forceResurrectToggle = CorpseUiRect(0, 0, 0, 0)
    private var resurrectBtn = CorpseUiRect(0, 0, 0, 0)
    private var removeBtn = CorpseUiRect(0, 0, 0, 0)

    private var saveCauseBtn = CorpseUiRect(0, 0, 0, 0)
    private var clearTimelineBtn = CorpseUiRect(0, 0, 0, 0)

    private var skinInput: EditBox? = null
    private var causeInput: EditBox? = null

    private var draftDecomp = initialData.decompositionProgress.coerceIn(0.0, 1.0)
    private var draggingDecomp = false
    private var forceResurrect = false
    private var confirmRemoveUntilNanos = 0L
    private var confirmDestroyItems = false

    fun applyUpdatedState(updated: OpenAdminCorpseControlPayload) {
        if (updated.corpseEntityId == data.corpseEntityId) {
            data = updated
            if (!draggingDecomp) {
                draftDecomp = updated.decompositionProgress.coerceIn(0.0, 1.0)
            }
            if (skinInput?.isFocused != true) {
                skinInput?.value = updated.ownerName
            }
            if (causeInput?.isFocused != true) {
                causeInput?.value = updated.deathCauseSummary
            }
        }
    }

    override fun isPauseScreen(): Boolean = false

    override fun init() {
        clearWidgets()
        compact = width < 520 || height < 290
        val margin = if (compact) 10 else 20
        panelW = (width - margin).coerceIn(310, 512).coerceAtMost((width - 4).coerceAtLeast(280))
        panelH = (height - margin).coerceIn(210, 300).coerceAtMost((height - 4).coerceAtLeast(196))
        panelX = ((width - panelW) / 2).coerceAtLeast(2)
        panelY = ((height - panelH) / 2).coerceAtLeast(2)

        val headerH = if (compact) 28 else 36
        closeBtn = CorpseUiRect(panelX + panelW - 28, panelY + (if (compact) 5 else 9), 20, if (compact) 16 else 18)
        leftX = panelX + 10
        leftW = ((panelW - 28) * 0.49f).toInt().coerceAtLeast(145)
        rightX = leftX + leftW + 8
        rightW = panelX + panelW - 10 - rightX

        topY = panelY + headerH
        val btnH = if (compact) 16 else 18
        decompCardH = if (compact) 76 else 94
        freezeDecompBtn = CorpseUiRect(leftX + 7, topY + (if (compact) 15 else 18), leftW - 14, btnH)
        decompSliderRect = CorpseUiRect(leftX + 7, topY + (if (compact) 37 else 54), leftW - 14, 12)

        presetBtns.clear()
        val presets = listOf(0.0, 0.25, 0.50, 0.75, 1.0)
        val pW = (leftW - 14 - 12) / 5
        presets.forEachIndexed { idx, v ->
            presetBtns += v to CorpseUiRect(leftX + 7 + idx * (pW + 3), topY + (if (compact) 54 else 72), pW, if (compact) 15 else 16)
        }

        skinBoxY = topY + decompCardH + 4
        skinCardH = if (compact) 36 else 42
        val skinInputW = (leftW - 68).coerceAtLeast(60)
        val skinBox = EditBox(font, leftX + 7, skinBoxY + (if (compact) 15 else 18), skinInputW, btnH, Component.literal("Skin"))
        skinBox.setMaxLength(32)
        skinBox.value = data.ownerName
        addRenderableWidget(skinBox)
        skinInput = skinBox
        applySkinBtn = CorpseUiRect(leftX + 10 + skinInputW, skinBoxY + (if (compact) 15 else 18), leftW - 17 - skinInputW, btnH)

        actBoxY = skinBoxY + skinCardH + 4
        forceResurrectToggle = CorpseUiRect(leftX + 7, actBoxY + (if (compact) 15 else 18), leftW - 14, btnH)
        val halfW = (leftW - 18) / 2
        val actionBtnH = if (compact) 18 else 20
        val actionRowY = (actBoxY + (if (compact) 35 else 40)).coerceAtMost(panelY + panelH - 12 - actionBtnH)
        resurrectBtn = CorpseUiRect(leftX + 7, actionRowY, halfW, actionBtnH)
        removeBtn = CorpseUiRect(leftX + 11 + halfW, actionRowY, halfW, actionBtnH)

        // Right column: Forensic Editor
        val causeInputW = (rightW - 68).coerceAtLeast(60)
        val causeBox = EditBox(font, rightX + 7, topY + (if (compact) 15 else 18), causeInputW, btnH, Component.literal("Cause"))
        causeBox.setMaxLength(160)
        causeBox.value = data.deathCauseSummary
        addRenderableWidget(causeBox)
        causeInput = causeBox
        saveCauseBtn = CorpseUiRect(rightX + 10 + causeInputW, topY + (if (compact) 15 else 18), rightW - 17 - causeInputW, btnH)

        clearTimelineBtn = CorpseUiRect(rightX + 7, panelY + panelH - 10 - btnH - 4, rightW - 14, btnH)
    }

    override fun renderBackground(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        guiGraphics.fill(0, 0, width, height, MedicalUiPalette.OVERLAY_BG)
    }

    override fun render(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        renderBackground(guiGraphics, mouseX, mouseY, partialTick)

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, panelX.toFloat(), panelY.toFloat(), panelW.toFloat(), panelH.toFloat(),
            MedicalUiPalette.PANEL_RADIUS, MedicalUiPalette.PANEL_BG, MedicalUiPalette.PANEL_BORDER, 1f
        )
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, (panelX + 10).toFloat(), (panelY + (if (compact) 7 else 12)).toFloat(), 4f, 14f, 2f, MedicalUiPalette.ACCENT_WARN)
        guiGraphics.drawString(font, font.plainSubstrByWidth(title.string, panelW - 58), panelX + 20, panelY + (if (compact) 9 else 15), MedicalUiPalette.TEXT_PRIMARY, false)
        drawButton(guiGraphics, closeBtn, "×", mouseX, mouseY, false, MedicalUiPalette.ACCENT_CLINICAL)

        val top = topY

        // Left 1: Decomposition card
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, leftX.toFloat(), top.toFloat(), leftW.toFloat(), decompCardH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        val pct = (draftDecomp * 100.0).toInt().coerceIn(0, 100)
        guiGraphics.drawString(
            font,
            Component.translatable("screen.revivemod.admin_corpse.decomp_section", pct),
            leftX + 7, top + 4, MedicalUiPalette.TEXT_SECONDARY, false
        )
        val freezeText = Component.translatable(
            if (data.freezeDecomposition) "screen.revivemod.admin_corpse.freeze_on" else "screen.revivemod.admin_corpse.freeze_off"
        ).string
        drawButton(guiGraphics, freezeDecompBtn, freezeText, mouseX, mouseY, data.freezeDecomposition, 0xFF38BDF8.toInt())

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, decompSliderRect.x.toFloat(), (decompSliderRect.y + 3).toFloat(),
            decompSliderRect.w.toFloat(), 6f, 3f, MedicalUiPalette.TRACK_BG
        )
        val fillW = (decompSliderRect.w * draftDecomp.toFloat()).coerceAtLeast(3f)
        val decompColor = if (draftDecomp >= 0.75) MedicalUiPalette.ACCENT_CLINICAL else MedicalUiPalette.ACCENT_WARN
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, decompSliderRect.x.toFloat(), (decompSliderRect.y + 3).toFloat(),
            fillW, 6f, 3f, decompColor
        )
        val thumbX = decompSliderRect.x + (decompSliderRect.w - 8) * draftDecomp.toFloat()
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, thumbX, decompSliderRect.y.toFloat(), 8f, 12f, 4f, MedicalUiPalette.TEXT_PRIMARY)

        for ((valPreset, rect) in presetBtns) {
            drawButton(guiGraphics, rect, "${(valPreset * 100).toInt()}%", mouseX, mouseY, kotlin.math.abs(draftDecomp - valPreset) < 0.04, decompColor)
        }

        // Left 2: Skin / Owner card
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, leftX.toFloat(), skinBoxY.toFloat(), leftW.toFloat(), skinCardH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        guiGraphics.drawString(font, Component.translatable("screen.revivemod.admin_corpse.skin_section"), leftX + 7, skinBoxY + 4, MedicalUiPalette.TEXT_SECONDARY, false)
        drawButton(guiGraphics, applySkinBtn, Component.translatable("screen.revivemod.common.apply").string, mouseX, mouseY, false, MedicalUiPalette.ACCENT_HEAL)

        // Left 3: Resurrect & Remove card
        val actBoxH = (panelY + panelH - 10) - actBoxY
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, leftX.toFloat(), actBoxY.toFloat(), leftW.toFloat(), actBoxH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        guiGraphics.drawString(font, Component.translatable("screen.revivemod.admin_corpse.actions_section"), leftX + 7, actBoxY + 4, MedicalUiPalette.TEXT_SECONDARY, false)
        val forceLabel = Component.translatable(
            if (forceResurrect) "screen.revivemod.admin_corpse.force_res_on" else "screen.revivemod.admin_corpse.force_res_off"
        ).string
        drawButton(guiGraphics, forceResurrectToggle, forceLabel, mouseX, mouseY, forceResurrect, MedicalUiPalette.ACCENT_WARN)
        val resAccent = if (data.ownerOnline) MedicalUiPalette.ACCENT_HEAL else MedicalUiPalette.TEXT_MUTED
        drawButton(guiGraphics, resurrectBtn, Component.translatable("screen.revivemod.admin_corpse.resurrect").string, mouseX, mouseY, data.ownerOnline, resAccent)

        val confirmingRemove = System.nanoTime() < confirmRemoveUntilNanos
        val shiftHeld = hasShiftDown()
        val remText = when {
            confirmingRemove && confirmDestroyItems -> Component.translatable("screen.revivemod.admin_corpse.confirm_destroy").string
            confirmingRemove -> Component.translatable("screen.revivemod.admin_corpse.confirm_drop").string
            shiftHeld -> Component.translatable("screen.revivemod.admin_corpse.remove_destroy").string
            else -> Component.translatable("screen.revivemod.admin_corpse.remove").string
        }
        val remAccent = if ((confirmingRemove && confirmDestroyItems) || (!confirmingRemove && shiftHeld)) {
            MedicalUiPalette.ACCENT_SEVERE_STAGE
        } else if (confirmingRemove) {
            MedicalUiPalette.ACCENT_WARN
        } else {
            MedicalUiPalette.ACCENT_CLINICAL
        }
        drawButton(guiGraphics, removeBtn, remText, mouseX, mouseY, confirmingRemove || shiftHeld, remAccent)

        // Prominent red warning banner when Shift-Destroy confirmation is armed or hovered with Shift
        if ((confirmingRemove && confirmDestroyItems) || (shiftHeld && removeBtn.contains(mouseX.toDouble(), mouseY.toDouble()))) {
            val warnText = Component.translatable("screen.revivemod.admin_corpse.shift_destroy_warning").string
            val warnW = (font.width(warnText) + 16).coerceAtMost(panelW - 24)
            val warnX = panelX + (panelW - warnW) / 2
            val warnY = (panelY + panelH - 20).coerceAtMost(height - 20)
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, warnX.toFloat(), warnY.toFloat(), warnW.toFloat(), 16f,
                5f, MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_SEVERE_STAGE, 0.92f),
                MedicalUiPalette.ACCENT_SEVERE_STAGE, 1.2f
            )
            guiGraphics.drawCenteredString(
                font, font.plainSubstrByWidth(warnText, warnW - 8),
                warnX + warnW / 2, warnY + 4, MedicalUiPalette.TEXT_PRIMARY
            )
        }

        // Right Column: Forensic Editor
        val rightH = (panelY + panelH - 10) - top
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, rightX.toFloat(), top.toFloat(), rightW.toFloat(), rightH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        guiGraphics.drawString(font, Component.translatable("screen.revivemod.admin_corpse.forensics_section"), rightX + 7, top + 4, MedicalUiPalette.TEXT_SECONDARY, false)
        drawButton(guiGraphics, saveCauseBtn, Component.translatable("screen.revivemod.common.save").string, mouseX, mouseY, false, MedicalUiPalette.ACCENT_HEAL)

        // Timeline preview card
        val tlY = top + (if (compact) 36 else 44)
        val tlH = ((clearTimelineBtn.y - 5) - tlY).coerceAtLeast(32)
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, (rightX + 8).toFloat(), tlY.toFloat(), (rightW - 16).toFloat(), tlH.toFloat(),
            6f, MedicalUiPalette.CARD_BG, MedicalUiPalette.CARD_BORDER, 1f
        )
        guiGraphics.enableScissor(rightX + 10, tlY + 4, rightX + rightW - 10, tlY + tlH - 4)
        var ty = tlY + 8
        guiGraphics.drawString(font, Component.translatable("screen.revivemod.admin_corpse.timeline_header"), rightX + 14, ty, MedicalUiPalette.TEXT_PRIMARY, false)
        ty += 14
        val lines = listOf(
            "Downed" to data.incidentDownedBy,
            "Medium" to data.incidentMediumBy,
            "Severe" to data.incidentSevereBy,
            "Fatal" to data.incidentKilledBy
        ).filter { it.second.isNotBlank() }
        if (lines.isEmpty()) {
            guiGraphics.drawString(font, Component.translatable("screen.revivemod.admin_corpse.timeline_empty"), rightX + 14, ty, MedicalUiPalette.TEXT_MUTED, false)
        } else {
            for ((lbl, actor) in lines) {
                guiGraphics.drawString(font, "$lbl: $actor", rightX + 14, ty, MedicalUiPalette.TEXT_SECONDARY, false)
                ty += 13
            }
        }
        guiGraphics.disableScissor()

        drawButton(guiGraphics, clearTimelineBtn, Component.translatable("screen.revivemod.admin_corpse.clear_timeline").string, mouseX, mouseY, false, MedicalUiPalette.ACCENT_WARN)

        // Render EditBoxes on top of cards
        super.render(guiGraphics, mouseX, mouseY, partialTick)
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (super.mouseClicked(mouseX, mouseY, button)) return true
        if (button != 0) return false

        if (closeBtn.contains(mouseX, mouseY)) {
            onClose(); return true
        }
        if (freezeDecompBtn.contains(mouseX, mouseY)) {
            sendAction(AdminCorpseAction.SET_FREEZE_DECOMP, boolValue = !data.freezeDecomposition)
            return true
        }
        if (decompSliderRect.contains(mouseX, mouseY)) {
            draggingDecomp = true
            updateDecompFromMouse(mouseX)
            return true
        }
        for ((v, rect) in presetBtns) {
            if (rect.contains(mouseX, mouseY)) {
                draftDecomp = v
                sendAction(AdminCorpseAction.SET_DECOMP_PROGRESS, doubleValue = v)
                return true
            }
        }
        if (applySkinBtn.contains(mouseX, mouseY)) {
            val nick = skinInput?.value?.trim().orEmpty()
            if (nick.isNotBlank()) {
                sendAction(AdminCorpseAction.SET_OWNER_SKIN_NAME, stringValue = nick)
            }
            return true
        }
        if (forceResurrectToggle.contains(mouseX, mouseY)) {
            forceResurrect = !forceResurrect
            return true
        }
        if (resurrectBtn.contains(mouseX, mouseY) && data.ownerOnline) {
            sendAction(AdminCorpseAction.RESURRECT_OWNER, boolValue = forceResurrect)
            onClose()
            return true
        }
        if (removeBtn.contains(mouseX, mouseY)) {
            val now = System.nanoTime()
            if (now < confirmRemoveUntilNanos) {
                val destroy = confirmDestroyItems
                confirmRemoveUntilNanos = 0L
                confirmDestroyItems = false
                sendAction(AdminCorpseAction.REMOVE_DISSOLVE, boolValue = destroy)
                onClose()
            } else {
                confirmDestroyItems = hasShiftDown()
                confirmRemoveUntilNanos = now + 4_000_000_000L
            }
            return true
        }
        if (saveCauseBtn.contains(mouseX, mouseY)) {
            sendAction(AdminCorpseAction.SET_DEATH_CAUSE, stringValue = causeInput?.value.orEmpty())
            return true
        }
        if (clearTimelineBtn.contains(mouseX, mouseY)) {
            sendAction(AdminCorpseAction.CLEAR_INCIDENT_LOG)
            return true
        }
        return false
    }

    override fun mouseDragged(mouseX: Double, mouseY: Double, button: Int, dragX: Double, dragY: Double): Boolean {
        if (draggingDecomp && button == 0) {
            updateDecompFromMouse(mouseX)
            return true
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY)
    }

    override fun mouseReleased(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (draggingDecomp && button == 0) {
            draggingDecomp = false
            sendAction(AdminCorpseAction.SET_DECOMP_PROGRESS, doubleValue = draftDecomp)
            return true
        }
        return super.mouseReleased(mouseX, mouseY, button)
    }

    private fun updateDecompFromMouse(mouseX: Double) {
        draftDecomp = ((mouseX - decompSliderRect.x) / decompSliderRect.w.toDouble()).coerceIn(0.0, 1.0)
    }

    private fun sendAction(
        action: AdminCorpseAction,
        doubleValue: Double = 0.0,
        boolValue: Boolean = false,
        stringValue: String = ""
    ) {
        PacketDistributor.sendToServer(
            AdminCorpseActionPayload(
                corpseEntityId = data.corpseEntityId,
                action = action,
                doubleValue = doubleValue,
                boolValue = boolValue,
                stringValue = stringValue
            )
        )
    }

    private fun drawButton(guiGraphics: GuiGraphics, rect: CorpseUiRect, text: String, mx: Int, my: Int, active: Boolean, accent: Int) {
        val hover = rect.contains(mx.toDouble(), my.toDouble())
        val bg = when {
            active -> MedicalUiPalette.withAlpha(accent, 0.28f)
            hover -> MedicalUiPalette.CARD_HOVER_BG
            else -> MedicalUiPalette.CARD_BG
        }
        val border = if (active || hover) MedicalUiPalette.withAlpha(accent, 0.85f) else MedicalUiPalette.CARD_BORDER
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 5f, bg, border, 1f)
        val txtColor = if (active) accent else MedicalUiPalette.TEXT_PRIMARY
        guiGraphics.drawCenteredString(font, font.plainSubstrByWidth(text, rect.w - 4), rect.x + rect.w / 2, rect.y + (rect.h - 8) / 2, txtColor)
    }
}
