package org.ian.revivemod.neoforge.client.ui

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.neoforged.neoforge.network.PacketDistributor
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.neoforge.client.TraumaSilhouetteOverlay
import org.ian.revivemod.neoforge.network.AdminDownedAction
import org.ian.revivemod.neoforge.network.AdminDownedActionPayload
import org.ian.revivemod.neoforge.network.OpenAdminDownedControlPayload

private data class UiRect(val x: Int, val y: Int, val w: Int, val h: Int) {
    fun contains(mx: Double, my: Double): Boolean = mx >= x && mx <= x + w && my >= y && my <= y + h
}

/**
 * Phase 7.8: OP RP Scene Control Screen for live players & `OfflineDownedEntity`
 * opened via `rp_scene_clipboard` or `/revivemod admin inspect [player]`:
 * - Quick Stage switcher (`ALIVE`, `LIGHT`, `MEDIUM`, `SEVERE`) + Revive Now + 2-click Confirm Kill
 * - Freeze Timer toggle (`timerFrozen`) + interactive Remaining Time slider & ±10s/±30s buttons
 * - Active Traumas scrollable manager (cycle severity / remove) + Add Trauma builder (any `TraumaRegistry` def, 6 regions, 3 severities)
 */
class AdminDownedControlScreen(
    initialData: OpenAdminDownedControlPayload
) : Screen(Component.translatable("screen.revivemod.admin_downed.title", initialData.targetName)) {

    private var data: OpenAdminDownedControlPayload = initialData
    private var panelX = 0; private var panelY = 0; private var panelW = 500; private var panelH = 304
    private var leftX = 0; private var leftW = 228
    private var rightX = 0; private var rightW = 240
    private var compact = false
    private var topY = 0; private var stageCardH = 72; private var timerBoxY = 0; private var builderH = 82

    private var closeBtn = UiRect(0, 0, 22, 18)
    private val stageBtns = LinkedHashMap<DownedStage, UiRect>()
    private var reviveNowBtn = UiRect(0, 0, 0, 0)
    private var killNowBtn = UiRect(0, 0, 0, 0)
    private var freezeBtn = UiRect(0, 0, 0, 0)
    private var timerSliderRect = UiRect(0, 0, 0, 0)
    private var timerMinusBtn = UiRect(0, 0, 0, 0)
    private var timerPlusBtn = UiRect(0, 0, 0, 0)
    private var timerPlus30Btn = UiRect(0, 0, 0, 0)
    private var timerApplyBtn = UiRect(0, 0, 0, 0)

    private var traumaListY = 0; private var traumaListH = 128
    private var traumaScroll = 0f; private var traumaMaxScroll = 0f

    // Add Trauma builder controls
    private var defPrevBtn = UiRect(0, 0, 0, 0); private var defNextBtn = UiRect(0, 0, 0, 0)
    private var regPrevBtn = UiRect(0, 0, 0, 0); private var regNextBtn = UiRect(0, 0, 0, 0)
    private var sevBtn = UiRect(0, 0, 0, 0); private var addTraumaBtn = UiRect(0, 0, 0, 0)

    private var selectedDefIdx = 0
    private var selectedRegIdx = 1 // TORSO
    private var selectedSev = TraumaSeverity.MEDIUM
    private var draftTimerSeconds = (initialData.remainingTicks / 20).coerceIn(5, 600)
    private var draggingTimer = false
    private var confirmKillUntilNanos = 0L

    fun applyUpdatedState(updated: OpenAdminDownedControlPayload) {
        if (updated.targetEntityId == data.targetEntityId) {
            data = updated
            if (!draggingTimer) {
                draftTimerSeconds = (updated.remainingTicks / 20).coerceIn(5, 600)
            }
        }
    }

    override fun isPauseScreen(): Boolean = false

    override fun init() {
        compact = width < 520 || height < 290
        val margin = if (compact) 10 else 20
        panelW = (width - margin).coerceIn(310, 520).coerceAtMost((width - 4).coerceAtLeast(280))
        panelH = (height - margin).coerceIn(210, 312).coerceAtMost((height - 4).coerceAtLeast(196))
        panelX = ((width - panelW) / 2).coerceAtLeast(2)
        panelY = ((height - panelH) / 2).coerceAtLeast(2)

        val headerH = if (compact) 28 else 36
        closeBtn = UiRect(panelX + panelW - 28, panelY + (if (compact) 5 else 9), 20, if (compact) 16 else 18)
        leftX = panelX + 10
        leftW = ((panelW - 28) * 0.48f).toInt().coerceAtLeast(145)
        rightX = leftX + leftW + 8
        rightW = panelX + panelW - 10 - rightX

        topY = panelY + headerH
        val btnH = if (compact) 17 else 20
        val actBtnH = if (compact) 18 else 22
        stageCardH = if (compact) 58 else 72
        stageBtns.clear()
        val sGap = 3
        val sBtnW = (leftW - 14 - sGap * 3) / 4
        DownedStage.entries.forEachIndexed { idx, st ->
            stageBtns[st] = UiRect(leftX + 7 + idx * (sBtnW + sGap), topY + (if (compact) 15 else 18), sBtnW, btnH)
        }

        val actY = topY + (if (compact) 35 else 44)
        val halfW = (leftW - 18) / 2
        reviveNowBtn = UiRect(leftX + 7, actY, halfW, actBtnH)
        killNowBtn = UiRect(leftX + 11 + halfW, actY, halfW, actBtnH)

        timerBoxY = topY + stageCardH + 4
        freezeBtn = UiRect(leftX + 7, timerBoxY + (if (compact) 15 else 18), leftW - 14, btnH)
        timerSliderRect = UiRect(leftX + 7, timerBoxY + (if (compact) 46 else 56), leftW - 14, 12)
        val qY = (timerBoxY + (if (compact) 64 else 76)).coerceAtMost(panelY + panelH - 10 - btnH)
        val qW = (leftW - 14 - 9) / 4
        timerMinusBtn = UiRect(leftX + 7, qY, qW, if (compact) 16 else 18)
        timerPlusBtn = UiRect(leftX + 7 + (qW + 3), qY, qW, if (compact) 16 else 18)
        timerPlus30Btn = UiRect(leftX + 7 + (qW + 3) * 2, qY, qW, if (compact) 16 else 18)
        timerApplyBtn = UiRect(leftX + 7 + (qW + 3) * 3, qY, qW, if (compact) 16 else 18)

        builderH = if (compact) 70 else 82
        traumaListY = topY + (if (compact) 15 else 18)
        traumaListH = ((panelY + panelH - 10 - builderH - 6) - traumaListY).coerceAtLeast(36)

        val bY = panelY + panelH - 10 - builderH
        val rowStep = if (compact) 16 else 20
        val smallH = if (compact) 14 else 16
        defPrevBtn = UiRect(rightX + 7, bY + (if (compact) 14 else 18), 16, smallH)
        defNextBtn = UiRect(rightX + rightW - 23, bY + (if (compact) 14 else 18), 16, smallH)
        regPrevBtn = UiRect(rightX + 7, bY + (if (compact) 14 else 18) + rowStep, 16, smallH)
        regNextBtn = UiRect(rightX + rightW - 23, bY + (if (compact) 14 else 18) + rowStep, 16, smallH)
        val sevW = (rightW - 18) / 2
        val addBtnY = bY + builderH - (if (compact) 20 else 24)
        sevBtn = UiRect(rightX + 7, addBtnY, sevW, if (compact) 16 else 18)
        addTraumaBtn = UiRect(rightX + 11 + sevW, addBtnY, sevW, if (compact) 16 else 18)
    }

    override fun renderBackground(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        guiGraphics.fill(0, 0, width, height, MedicalUiPalette.OVERLAY_BG)
    }

    override fun render(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        renderBackground(guiGraphics, mouseX, mouseY, partialTick)
        val defs = TraumaRegistry.all()
        val regions = BodyRegion.entries
        if (defs.isNotEmpty()) selectedDefIdx = selectedDefIdx.coerceIn(0, defs.lastIndex)
        selectedRegIdx = selectedRegIdx.coerceIn(0, regions.lastIndex)

        // Main panel
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, panelX.toFloat(), panelY.toFloat(), panelW.toFloat(), panelH.toFloat(),
            MedicalUiPalette.PANEL_RADIUS, MedicalUiPalette.PANEL_BG, MedicalUiPalette.PANEL_BORDER, 1f
        )
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, (panelX + 10).toFloat(), (panelY + (if (compact) 7 else 12)).toFloat(), 4f, 14f, 2f, MedicalUiPalette.ACCENT_CLINICAL)
        guiGraphics.drawString(font, font.plainSubstrByWidth(title.string, panelW - 60), panelX + 20, panelY + (if (compact) 9 else 15), MedicalUiPalette.TEXT_PRIMARY, false)
        drawButton(guiGraphics, closeBtn, "×", mouseX, mouseY, false, MedicalUiPalette.ACCENT_CLINICAL)

        val top = topY

        // Left Top: Stage + Quick Actions
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, leftX.toFloat(), top.toFloat(), leftW.toFloat(), stageCardH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        guiGraphics.drawString(font, Component.translatable("screen.revivemod.admin_downed.stage_section"), leftX + 7, top + 4, MedicalUiPalette.TEXT_SECONDARY, false)
        for ((st, rect) in stageBtns) {
            val active = data.stage == st
            val accent = when (st) {
                DownedStage.ALIVE -> MedicalUiPalette.ACCENT_HEAL
                DownedStage.LIGHT -> MedicalUiPalette.ACCENT_LIGHT_STAGE
                DownedStage.MEDIUM -> MedicalUiPalette.ACCENT_MEDIUM_STAGE
                DownedStage.SEVERE -> MedicalUiPalette.ACCENT_SEVERE_STAGE
            }
            val label = st.name.take(5)
            drawButton(guiGraphics, rect, label, mouseX, mouseY, active, accent)
        }
        drawButton(guiGraphics, reviveNowBtn, Component.translatable("screen.revivemod.admin_downed.revive_now").string, mouseX, mouseY, false, MedicalUiPalette.ACCENT_HEAL)
        val confirmingKill = System.nanoTime() < confirmKillUntilNanos
        val killLabel = if (confirmingKill) {
            Component.translatable("screen.revivemod.admin_downed.confirm_kill").string
        } else {
            Component.translatable("screen.revivemod.admin_downed.kill_now").string
        }
        drawButton(guiGraphics, killNowBtn, killLabel, mouseX, mouseY, confirmingKill, MedicalUiPalette.ACCENT_CLINICAL)

        // Left Bottom: Timer Freeze & Remaining Seconds
        val timerBoxH = (panelY + panelH - 10) - timerBoxY
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, leftX.toFloat(), timerBoxY.toFloat(), leftW.toFloat(), timerBoxH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        guiGraphics.drawString(font, Component.translatable("screen.revivemod.admin_downed.timer_section"), leftX + 7, timerBoxY + 4, MedicalUiPalette.TEXT_SECONDARY, false)

        val freezeLabel = Component.translatable(
            if (data.timerFrozen) "screen.revivemod.admin_downed.freeze_on" else "screen.revivemod.admin_downed.freeze_off"
        ).string
        drawButton(guiGraphics, freezeBtn, freezeLabel, mouseX, mouseY, data.timerFrozen, 0xFF38BDF8.toInt())

        val curTimerText = Component.translatable("screen.revivemod.admin_downed.timer_value", draftTimerSeconds).string
        guiGraphics.drawString(font, curTimerText, leftX + 7, timerBoxY + (if (compact) 35 else 43), MedicalUiPalette.TEXT_PRIMARY, false)

        // Slider track + thumb
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, timerSliderRect.x.toFloat(), (timerSliderRect.y + 3).toFloat(),
            timerSliderRect.w.toFloat(), 6f, 3f, MedicalUiPalette.TRACK_BG
        )
        val frac = ((draftTimerSeconds - 5).toFloat() / 595f).coerceIn(0f, 1f)
        val fillW = (timerSliderRect.w * frac).coerceAtLeast(4f)
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, timerSliderRect.x.toFloat(), (timerSliderRect.y + 3).toFloat(),
            fillW, 6f, 3f, MedicalUiPalette.ACCENT_WARN
        )
        val thumbX = timerSliderRect.x + (timerSliderRect.w - 8) * frac
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, thumbX, timerSliderRect.y.toFloat(), 8f, 12f, 4f, MedicalUiPalette.TEXT_PRIMARY
        )

        drawButton(guiGraphics, timerMinusBtn, "-10s", mouseX, mouseY, false, MedicalUiPalette.TEXT_SECONDARY)
        drawButton(guiGraphics, timerPlusBtn, "+10s", mouseX, mouseY, false, MedicalUiPalette.TEXT_SECONDARY)
        drawButton(guiGraphics, timerPlus30Btn, "+30s", mouseX, mouseY, false, MedicalUiPalette.TEXT_SECONDARY)
        drawButton(guiGraphics, timerApplyBtn, Component.translatable("screen.revivemod.common.apply").string, mouseX, mouseY, false, MedicalUiPalette.ACCENT_HEAL)

        // Right Top: Active Traumas scrollable list
        val traumaBoxH = traumaListH + 22
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, rightX.toFloat(), top.toFloat(), rightW.toFloat(), traumaBoxH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        guiGraphics.drawString(
            font,
            Component.translatable("screen.revivemod.status.traumas_section", data.activeTraumas.size),
            rightX + 8, top + 5, MedicalUiPalette.TEXT_SECONDARY, false
        )

        val rowH = 24
        traumaMaxScroll = (data.activeTraumas.size * rowH - traumaListH).coerceAtLeast(0).toFloat()
        traumaScroll = traumaScroll.coerceIn(0f, traumaMaxScroll)
        guiGraphics.enableScissor(rightX + 4, traumaListY, rightX + rightW - 4, traumaListY + traumaListH)
        if (data.activeTraumas.isEmpty) {
            guiGraphics.drawString(font, Component.translatable("revivemod.command.status.traumas_none"), rightX + 10, traumaListY + 8, MedicalUiPalette.ACCENT_HEAL, false)
        } else {
            var ry = traumaListY - traumaScroll.toInt()
            data.activeTraumas.entries.forEachIndexed { idx, entry ->
                if (ry + rowH >= traumaListY && ry <= traumaListY + traumaListH) {
                    val c = severityColor(entry.severity)
                    MedicalSdfRenderer.drawRoundedRect(
                        guiGraphics, (rightX + 6).toFloat(), ry.toFloat(), (rightW - 16).toFloat(), (rowH - 2).toFloat(),
                        5f, MedicalUiPalette.CARD_BG, MedicalUiPalette.withAlpha(c, 0.35f), 1f
                    )
                    val label = Component.translatable(entry.definition.displayNameKey).string
                    val regShort = Component.translatable("revivemod.region.${entry.region.serializedName}").string
                    guiGraphics.drawString(font, font.plainSubstrByWidth(label, rightW - 86), rightX + 10, ry + 3, MedicalUiPalette.TEXT_PRIMARY, false)
                    guiGraphics.drawString(font, "$regShort • ${TraumaSilhouetteOverlay.formatDuration(entry.remainingRecoveryTicks)}", rightX + 10, ry + 12, MedicalUiPalette.TEXT_SECONDARY, false)

                    val sevRect = UiRect(rightX + rightW - 62, ry + 3, 34, 16)
                    val delRect = UiRect(rightX + rightW - 26, ry + 3, 16, 16)
                    drawButton(guiGraphics, sevRect, entry.severity.name.take(3), mouseX, mouseY, false, c)
                    drawButton(guiGraphics, delRect, "×", mouseX, mouseY, false, MedicalUiPalette.ACCENT_CLINICAL)
                }
                ry += rowH
            }
        }
        guiGraphics.disableScissor()
        drawScrollbar(guiGraphics, rightX + rightW - 6, traumaListY, traumaListH, traumaScroll, traumaMaxScroll)

        // Right Bottom: Add Trauma Builder
        val bY = panelY + panelH - 10 - builderH
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, rightX.toFloat(), bY.toFloat(), rightW.toFloat(), builderH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        guiGraphics.drawString(font, Component.translatable("screen.revivemod.admin_downed.add_trauma"), rightX + 7, bY + 4, MedicalUiPalette.TEXT_SECONDARY, false)
        drawButton(guiGraphics, defPrevBtn, "<", mouseX, mouseY, false, MedicalUiPalette.TEXT_SECONDARY)
        drawButton(guiGraphics, defNextBtn, ">", mouseX, mouseY, false, MedicalUiPalette.TEXT_SECONDARY)
        val defLabel = if (defs.isNotEmpty()) Component.translatable(defs[selectedDefIdx].displayNameKey).string else "-"
        guiGraphics.drawCenteredString(font, font.plainSubstrByWidth(defLabel, rightW - 56), rightX + rightW / 2, defPrevBtn.y + (defPrevBtn.h - 8) / 2, MedicalUiPalette.TEXT_PRIMARY)

        drawButton(guiGraphics, regPrevBtn, "<", mouseX, mouseY, false, MedicalUiPalette.TEXT_SECONDARY)
        drawButton(guiGraphics, regNextBtn, ">", mouseX, mouseY, false, MedicalUiPalette.TEXT_SECONDARY)
        val regLabel = Component.translatable("revivemod.region.${regions[selectedRegIdx].serializedName}").string
        guiGraphics.drawCenteredString(font, font.plainSubstrByWidth(regLabel, rightW - 56), rightX + rightW / 2, regPrevBtn.y + (regPrevBtn.h - 8) / 2, MedicalUiPalette.TEXT_PRIMARY)

        drawButton(guiGraphics, sevBtn, selectedSev.name, mouseX, mouseY, true, severityColor(selectedSev))
        drawButton(guiGraphics, addTraumaBtn, "+ ${Component.translatable("screen.revivemod.common.add").string}", mouseX, mouseY, false, MedicalUiPalette.ACCENT_HEAL)
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button)

        if (closeBtn.contains(mouseX, mouseY)) {
            onClose(); return true
        }
        for ((st, rect) in stageBtns) {
            if (rect.contains(mouseX, mouseY)) {
                sendAction(AdminDownedAction.SET_STAGE, stageOrdinal = st.ordinal)
                return true
            }
        }
        if (reviveNowBtn.contains(mouseX, mouseY)) {
            sendAction(AdminDownedAction.REVIVE_NOW)
            return true
        }
        if (killNowBtn.contains(mouseX, mouseY)) {
            val now = System.nanoTime()
            if (now < confirmKillUntilNanos) {
                confirmKillUntilNanos = 0L
                sendAction(AdminDownedAction.KILL_NOW)
                onClose()
            } else {
                confirmKillUntilNanos = now + 3_000_000_000L
            }
            return true
        }
        if (freezeBtn.contains(mouseX, mouseY)) {
            sendAction(AdminDownedAction.SET_TIMER_FROZEN, boolValue = !data.timerFrozen)
            return true
        }
        if (timerSliderRect.contains(mouseX, mouseY)) {
            draggingTimer = true
            updateTimerFromMouse(mouseX)
            return true
        }
        if (timerMinusBtn.contains(mouseX, mouseY)) {
            draftTimerSeconds = (draftTimerSeconds - 10).coerceIn(5, 600)
            sendAction(AdminDownedAction.SET_TIMER_SECONDS, remainingSeconds = draftTimerSeconds)
            return true
        }
        if (timerPlusBtn.contains(mouseX, mouseY)) {
            draftTimerSeconds = (draftTimerSeconds + 10).coerceIn(5, 600)
            sendAction(AdminDownedAction.SET_TIMER_SECONDS, remainingSeconds = draftTimerSeconds)
            return true
        }
        if (timerPlus30Btn.contains(mouseX, mouseY)) {
            draftTimerSeconds = (draftTimerSeconds + 30).coerceIn(5, 600)
            sendAction(AdminDownedAction.SET_TIMER_SECONDS, remainingSeconds = draftTimerSeconds)
            return true
        }
        if (timerApplyBtn.contains(mouseX, mouseY)) {
            sendAction(AdminDownedAction.SET_TIMER_SECONDS, remainingSeconds = draftTimerSeconds)
            return true
        }

        // Trauma list item clicks (cycle severity / delete)
        if (mouseX >= rightX + 4 && mouseX <= rightX + rightW - 4 && mouseY >= traumaListY && mouseY <= traumaListY + traumaListH) {
            val rowH = 24
            var ry = traumaListY - traumaScroll.toInt()
            data.activeTraumas.entries.forEachIndexed { idx, _ ->
                val sevRect = UiRect(rightX + rightW - 62, ry + 3, 34, 16)
                val delRect = UiRect(rightX + rightW - 26, ry + 3, 16, 16)
                if (sevRect.contains(mouseX, mouseY)) {
                    sendAction(AdminDownedAction.CYCLE_TRAUMA_SEVERITY, traumaIndex = idx)
                    return true
                }
                if (delRect.contains(mouseX, mouseY)) {
                    sendAction(AdminDownedAction.REMOVE_TRAUMA, traumaIndex = idx)
                    return true
                }
                ry += rowH
            }
        }

        // Add Trauma builder clicks
        val defs = TraumaRegistry.all()
        val regions = BodyRegion.entries
        if (defPrevBtn.contains(mouseX, mouseY) && defs.isNotEmpty()) {
            selectedDefIdx = (selectedDefIdx - 1 + defs.size) % defs.size; return true
        }
        if (defNextBtn.contains(mouseX, mouseY) && defs.isNotEmpty()) {
            selectedDefIdx = (selectedDefIdx + 1) % defs.size; return true
        }
        if (regPrevBtn.contains(mouseX, mouseY)) {
            selectedRegIdx = (selectedRegIdx - 1 + regions.size) % regions.size; return true
        }
        if (regNextBtn.contains(mouseX, mouseY)) {
            selectedRegIdx = (selectedRegIdx + 1) % regions.size; return true
        }
        if (sevBtn.contains(mouseX, mouseY)) {
            selectedSev = when (selectedSev) {
                TraumaSeverity.LIGHT -> TraumaSeverity.MEDIUM
                TraumaSeverity.MEDIUM -> TraumaSeverity.SEVERE
                else -> TraumaSeverity.LIGHT
            }
            return true
        }
        if (addTraumaBtn.contains(mouseX, mouseY) && defs.isNotEmpty()) {
            sendAction(
                AdminDownedAction.ADD_TRAUMA,
                traumaDefId = defs[selectedDefIdx].id,
                traumaRegionOrdinal = regions[selectedRegIdx].ordinal,
                traumaSeverityOrdinal = selectedSev.ordinal
            )
            return true
        }

        return super.mouseClicked(mouseX, mouseY, button)
    }

    override fun mouseDragged(mouseX: Double, mouseY: Double, button: Int, dragX: Double, dragY: Double): Boolean {
        if (draggingTimer && button == 0) {
            updateTimerFromMouse(mouseX)
            return true
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY)
    }

    override fun mouseReleased(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (draggingTimer && button == 0) {
            draggingTimer = false
            sendAction(AdminDownedAction.SET_TIMER_SECONDS, remainingSeconds = draftTimerSeconds)
            return true
        }
        return super.mouseReleased(mouseX, mouseY, button)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (mouseX >= rightX && mouseX <= rightX + rightW && mouseY >= traumaListY && mouseY <= traumaListY + traumaListH) {
            traumaScroll = (traumaScroll - (scrollY * 14.0).toFloat()).coerceIn(0f, traumaMaxScroll)
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    private fun updateTimerFromMouse(mouseX: Double) {
        val frac = ((mouseX - timerSliderRect.x) / timerSliderRect.w.toDouble()).coerceIn(0.0, 1.0)
        draftTimerSeconds = (5 + (frac * 595.0).toInt()).coerceIn(5, 600)
    }

    private fun sendAction(
        action: AdminDownedAction,
        stageOrdinal: Int = 0,
        remainingSeconds: Int = 0,
        boolValue: Boolean = false,
        traumaDefId: String = "",
        traumaRegionOrdinal: Int = 0,
        traumaSeverityOrdinal: Int = 1,
        traumaIndex: Int = -1
    ) {
        PacketDistributor.sendToServer(
            AdminDownedActionPayload(
                targetEntityId = data.targetEntityId,
                isOfflineEntity = data.isOfflineEntity,
                action = action,
                stageOrdinal = stageOrdinal,
                remainingSeconds = remainingSeconds,
                boolValue = boolValue,
                traumaDefId = traumaDefId,
                traumaRegionOrdinal = traumaRegionOrdinal,
                traumaSeverityOrdinal = traumaSeverityOrdinal,
                traumaIndex = traumaIndex
            )
        )
    }

    private fun drawButton(guiGraphics: GuiGraphics, rect: UiRect, text: String, mx: Int, my: Int, active: Boolean, accent: Int) {
        val hover = rect.contains(mx.toDouble(), my.toDouble())
        val bg = when {
            active -> MedicalUiPalette.withAlpha(accent, 0.30f)
            hover -> MedicalUiPalette.CARD_HOVER_BG
            else -> MedicalUiPalette.CARD_BG
        }
        val border = if (active || hover) MedicalUiPalette.withAlpha(accent, 0.85f) else MedicalUiPalette.CARD_BORDER
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 5f, bg, border, 1f)
        val txtColor = if (active) accent else MedicalUiPalette.TEXT_PRIMARY
        guiGraphics.drawCenteredString(font, font.plainSubstrByWidth(text, rect.w - 4), rect.x + rect.w / 2, rect.y + (rect.h - 8) / 2, txtColor)
    }

    private fun drawScrollbar(guiGraphics: GuiGraphics, x: Int, y: Int, h: Int, scroll: Float, maxScroll: Float) {
        if (maxScroll <= 0.5f || h <= 10) return
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, x.toFloat(), y.toFloat(), 3f, h.toFloat(), 1.5f, MedicalUiPalette.SCROLLBAR_TRACK)
        val ratio = h.toFloat() / (h + maxScroll)
        val thumbH = (h * ratio).coerceIn(14f, h.toFloat())
        val thumbY = y + (scroll / maxScroll) * (h - thumbH)
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, x.toFloat(), thumbY, 3f, thumbH, 1.5f, MedicalUiPalette.SCROLLBAR_THUMB)
    }

    private fun severityColor(sev: TraumaSeverity): Int = when (sev) {
        TraumaSeverity.SEVERE -> MedicalUiPalette.ACCENT_SEVERE_STAGE
        TraumaSeverity.MEDIUM -> MedicalUiPalette.ACCENT_MEDIUM_STAGE
        TraumaSeverity.LIGHT -> MedicalUiPalette.ACCENT_LIGHT_STAGE
        TraumaSeverity.NONE -> MedicalUiPalette.TEXT_SECONDARY
    }
}
