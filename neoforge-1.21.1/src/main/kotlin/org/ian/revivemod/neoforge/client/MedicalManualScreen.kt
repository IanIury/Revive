package org.ian.revivemod.neoforge.client

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence
import org.ian.revivemod.common.trauma.ActiveTraumaEntry
import org.ian.revivemod.common.trauma.TraumaDefinition
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.common.ui.ManualScreenLayout
import org.ian.revivemod.common.ui.MedicalManualLayoutCalculator
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.client.ui.MedicalSdfRenderer
import org.ian.revivemod.neoforge.client.ui.MedicalUiPalette
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import kotlin.math.roundToInt

/**
 * Dark Glass Medical First Aid Manual GUI (Phase 4.95):
 * - **Zero blur:** overrides [renderBackground] with crisp dark translucent overlay (`0x88080A0F`).
 * - **Zero text overflow at guiScale 1..4+:** every single banner, card, title, and treatment hint wraps
 *   strictly via `font.split(...)` inside card inner width, and ALL scrollable panes (including the right
 *   detail pane in `Traumas`) use `guiGraphics.enableScissor(...)` with slim 3px scrollbars so content
 *   never bleeds over borders or onto the footer.
 * - **6-Part Stylized Front Player Miniature** in `My Status`.
 */
class MedicalManualScreen : Screen(Component.translatable("screen.revivemod.medical_manual.title")) {
    private enum class Tab(val titleKey: String) {
        STATUS("screen.revivemod.manual.tab.status"),
        CATALOG("screen.revivemod.manual.tab.catalog"),
        SURVIVAL("screen.revivemod.manual.tab.survival")
    }

    private data class HitRect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun contains(mx: Double, my: Double): Boolean =
            mx >= x && mx <= x + w && my >= y && my <= y + h
    }

    private var activeTab: Tab = Tab.STATUS
    private var selectedCatalogIndex: Int = 0
    private var catalogDefinitions: List<TraumaDefinition> = emptyList()

    // Smooth real-deltaTime scroll states
    private var statusScrollTarget = 0f
    private var statusScrollCurrent = 0f
    private var catalogListScrollTarget = 0f
    private var catalogListScrollCurrent = 0f
    private var catalogDetailScrollTarget = 0f
    private var catalogDetailScrollCurrent = 0f
    private var survivalScrollTarget = 0f
    private var survivalScrollCurrent = 0f

    private var lastFrameNanos = 0L

    // Static hitboxes computed strictly inside init()
    private lateinit var layout: ManualScreenLayout
    private var tabRects: Map<Tab, HitRect> = emptyMap()
    private var closeRect: HitRect = HitRect(0, 0, 0, 0)
    private val tabHover = FloatArray(3)
    private var closeHover = 0f
    private val catalogItemHover = HashMap<Int, Float>()

    override fun init() {
        clearWidgets()
        catalogDefinitions = TraumaRegistry.all()
        if (selectedCatalogIndex >= catalogDefinitions.size) {
            selectedCatalogIndex = 0
        }

        layout = MedicalManualLayoutCalculator.compute(width, height)
        tabRects = mapOf(
            Tab.STATUS to HitRect(layout.tabsStartX, layout.tabY, layout.tabW, layout.tabH),
            Tab.CATALOG to HitRect(layout.tabsStartX + layout.tabW + layout.tabGap, layout.tabY, layout.tabW, layout.tabH),
            Tab.SURVIVAL to HitRect(layout.tabsStartX + (layout.tabW + layout.tabGap) * 2, layout.tabY, layout.tabW, layout.tabH)
        )
        closeRect = HitRect(layout.panelX + layout.panelW - 68, layout.footerY + 3, 58, 18)
        lastFrameNanos = System.nanoTime()
    }

    override fun renderBackground(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        guiGraphics.fill(0, 0, width, height, MedicalUiPalette.OVERLAY_BG)
    }

    override fun render(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        val now = System.nanoTime()
        val dtSec = if (lastFrameNanos == 0L) 0.016f else ((now - lastFrameNanos) / 1_000_000_000.0f).coerceIn(0.0005f, 0.08f)
        lastFrameNanos = now

        renderBackground(guiGraphics, mouseX, mouseY, partialTick)

        statusScrollCurrent = MedicalSdfRenderer.damp(statusScrollCurrent, statusScrollTarget, 16f, dtSec)
        catalogListScrollCurrent = MedicalSdfRenderer.damp(catalogListScrollCurrent, catalogListScrollTarget, 16f, dtSec)
        catalogDetailScrollCurrent = MedicalSdfRenderer.damp(catalogDetailScrollCurrent, catalogDetailScrollTarget, 16f, dtSec)
        survivalScrollCurrent = MedicalSdfRenderer.damp(survivalScrollCurrent, survivalScrollTarget, 16f, dtSec)

        // 1. Main Dark Glass Panel (radius 12px, 1px border)
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics = guiGraphics,
            x = layout.panelX.toFloat(),
            y = layout.panelY.toFloat(),
            width = layout.panelW.toFloat(),
            height = layout.panelH.toFloat(),
            radius = MedicalUiPalette.PANEL_RADIUS,
            fillArgb = MedicalUiPalette.PANEL_BG,
            borderArgb = MedicalUiPalette.PANEL_BORDER,
            borderWidth = 1f
        )

        // 2. Header bar
        MedicalSdfRenderer.drawClinicalCross(guiGraphics, layout.panelX + 12, layout.panelY + 8, 10, MedicalUiPalette.ACCENT_CLINICAL)
        val clippedTitle = font.plainSubstrByWidth(title.string, (layout.panelW - 44).coerceAtLeast(80))
        guiGraphics.drawString(font, clippedTitle, layout.panelX + 27, layout.panelY + 9, MedicalUiPalette.TEXT_PRIMARY, false)

        // 3. Top Navigation Tabs
        for (tab in Tab.entries) {
            val rect = tabRects[tab] ?: continue
            val isSelected = activeTab == tab
            val hovered = rect.contains(mouseX.toDouble(), mouseY.toDouble())
            tabHover[tab.ordinal] = MedicalSdfRenderer.damp(tabHover[tab.ordinal], if (hovered) 1f else 0f, 14f, dtSec)

            val fillColor = when {
                isSelected && tab == Tab.CATALOG -> MedicalUiPalette.CARD_ACTIVE_HEAL_BG
                isSelected -> MedicalUiPalette.CARD_ACTIVE_BG
                else -> MedicalUiPalette.lerpArgb(MedicalUiPalette.CARD_BG, MedicalUiPalette.CARD_HOVER_BG, tabHover[tab.ordinal])
            }
            val borderColor = when {
                isSelected && tab == Tab.CATALOG -> MedicalUiPalette.ACCENT_HEAL
                isSelected -> MedicalUiPalette.ACCENT_CLINICAL
                else -> MedicalUiPalette.CARD_BORDER
            }
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(),
                MedicalUiPalette.CARD_RADIUS, fillColor, borderColor, 1f
            )
            val label = font.plainSubstrByWidth(Component.translatable(tab.titleKey).string, (rect.w - 8).coerceAtLeast(24))
            val textX = rect.x + (rect.w - font.width(label)) / 2
            val textColor = if (isSelected) MedicalUiPalette.TEXT_PRIMARY else MedicalUiPalette.TEXT_SECONDARY
            guiGraphics.drawString(font, label, textX, rect.y + 6, textColor, false)
        }

        // 4. Inner Sub-Panel (radius 10px)
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, layout.contentX.toFloat(), layout.contentY.toFloat(),
            layout.contentW.toFloat(), layout.contentH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )

        // 5. Active tab content
        when (activeTab) {
            Tab.STATUS -> renderStatusTab(guiGraphics, partialTick)
            Tab.CATALOG -> renderCatalogTab(guiGraphics, mouseX, mouseY, dtSec)
            Tab.SURVIVAL -> renderSurvivalTab(guiGraphics)
        }

        // 6. Footer bar with keycap hints and crisp Close button
        val fx = layout.panelX + 12
        val fy = layout.footerY + 4
        val w1 = MedicalSdfRenderer.drawKeycapPill(
            guiGraphics, font, fx, fy,
            Component.translatable("screen.revivemod.manual.key_scroll").string,
            Component.translatable("screen.revivemod.manual.hint_scroll").string,
            MedicalUiPalette.TEXT_PRIMARY
        )
        if (fx + w1 + 78 < closeRect.x) {
            MedicalSdfRenderer.drawKeycapPill(
                guiGraphics, font, fx + w1 + 6, fy,
                "ESC",
                Component.translatable("screen.revivemod.manual.hint_close").string,
                MedicalUiPalette.TEXT_PRIMARY
            )
        }

        val closeHovered = closeRect.contains(mouseX.toDouble(), mouseY.toDouble())
        closeHover = MedicalSdfRenderer.damp(closeHover, if (closeHovered) 1f else 0f, 14f, dtSec)
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, closeRect.x.toFloat(), closeRect.y.toFloat(), closeRect.w.toFloat(), closeRect.h.toFloat(),
            6f, MedicalUiPalette.lerpArgb(MedicalUiPalette.CARD_BG, MedicalUiPalette.CARD_HOVER_BG, closeHover),
            if (closeHovered) MedicalUiPalette.ACCENT_CLINICAL else MedicalUiPalette.CARD_BORDER, 1f
        )
        val closeLabel = Component.translatable("gui.done")
        guiGraphics.drawString(
            font, closeLabel, closeRect.x + (closeRect.w - font.width(closeLabel)) / 2,
            closeRect.y + 5, MedicalUiPalette.TEXT_PRIMARY, false
        )
    }

    private fun renderStatusTab(guiGraphics: GuiGraphics, partialTick: Float) {
        val player = minecraft?.player ?: return
        val activeTraumas = player.getReviveState().resolvedActiveTraumas()
        val timeSec = (player.tickCount + partialTick) / 20.0f
        val reducedMotion = ReviveClientConfig.reducedMotionEffects.get()

        // Left column: stylized 6-part front player miniature + clean severity legend
        val silScale = ((layout.contentH - 56f) / TraumaSilhouetteOverlay.BASE_HEIGHT.toFloat()).coerceIn(1.35f, 2.35f)
        val silW = (TraumaSilhouetteOverlay.BASE_WIDTH * silScale).roundToInt()
        val silH = (TraumaSilhouetteOverlay.BASE_HEIGHT * silScale).roundToInt()
        val silX = layout.leftColX + (layout.leftColW - silW) / 2
        val silY = layout.contentY + 8

        TraumaSilhouetteOverlay.drawHumanSilhouette(
            guiGraphics = guiGraphics,
            x = silX,
            y = silY,
            scale = silScale,
            activeTraumas = activeTraumas,
            timeSec = timeSec,
            reducedMotion = reducedMotion
        )

        val legY = (silY + silH + 6).coerceAtMost(layout.contentY + layout.contentH - 36)
        drawLegendDotRow(guiGraphics, layout.leftColX + 6, legY, MedicalUiPalette.ACCENT_LIGHT_STAGE, "revivemod.severity.light")
        drawLegendDotRow(guiGraphics, layout.leftColX + 6, legY + 11, MedicalUiPalette.ACCENT_MEDIUM_STAGE, "revivemod.severity.medium")
        drawLegendDotRow(guiGraphics, layout.leftColX + 6, legY + 22, MedicalUiPalette.ACCENT_SEVERE_STAGE, "revivemod.severity.severe")

        // Subtle vertical divider
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, layout.dividerX.toFloat(), (layout.contentY + 8).toFloat(), 1f, (layout.contentH - 16).toFloat(), 0.5f, MedicalUiPalette.SUBPANEL_BORDER
        )

        val listX = layout.rightColX
        val listY = layout.contentY + 6
        val listW = layout.rightColW - 6
        val listH = layout.contentH - 12

        if (activeTraumas.isEmpty) {
            // Strictly wrapped inside card inner width -> ZERO overflow at any guiScale (1..4+)!
            val pad = 8
            val titleMaxW = (listW - pad * 2 - 20).coerceAtLeast(48)
            val tipMaxW = (listW - pad * 2).coerceAtLeast(48)
            val titleLines = font.split(Component.translatable("screen.revivemod.manual.no_traumas"), titleMaxW)
            val tipLines = font.split(Component.translatable("screen.revivemod.manual.healthy_tip"), tipMaxW)

            val titleBlockH = maxOf(14, titleLines.size * 10)
            val cardH = (pad + titleBlockH + 6 + tipLines.size * 10 + pad).coerceAtMost(listH - 4)

            guiGraphics.enableScissor(listX, listY, listX + listW, listY + listH)
            val cardY = listY + 6
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, listX.toFloat(), cardY.toFloat(), listW.toFloat(), cardH.toFloat(),
                MedicalUiPalette.CARD_RADIUS, MedicalUiPalette.CARD_ACTIVE_HEAL_BG, MedicalUiPalette.ACCENT_HEAL, 1f
            )
            MedicalSdfRenderer.drawCheckmarkBadge(guiGraphics, listX + pad, cardY + pad, 14, MedicalUiPalette.ACCENT_HEAL, MedicalUiPalette.PANEL_BG)

            var ty = cardY + pad + if (titleLines.size == 1) 3 else 0
            for (line in titleLines) {
                guiGraphics.drawString(font, line, listX + pad + 20, ty, MedicalUiPalette.TEXT_PRIMARY, false)
                ty += 10
            }
            var tipY = cardY + pad + titleBlockH + 6
            for (line in tipLines) {
                guiGraphics.drawString(font, line, listX + pad, tipY, MedicalUiPalette.TEXT_SECONDARY, false)
                tipY += 10
            }
            guiGraphics.disableScissor()
            return
        }

        // Scrollable list of active trauma cards
        val cardHeights = activeTraumas.entries.map { measureStatusCardHeight(it, listW) }
        val totalContentH = cardHeights.sum() + (cardHeights.size - 1).coerceAtLeast(0) * 6
        val maxScroll = (totalContentH - listH).coerceAtLeast(0).toFloat()
        statusScrollTarget = statusScrollTarget.coerceIn(0f, maxScroll)
        val scrollOffset = statusScrollCurrent.coerceIn(0f, maxScroll)

        guiGraphics.enableScissor(listX, listY, listX + listW, listY + listH)
        var cy = listY - scrollOffset.roundToInt()
        activeTraumas.entries.forEachIndexed { idx, entry ->
            val ch = cardHeights[idx]
            if (cy + ch >= listY && cy <= listY + listH) {
                renderStatusTraumaCard(guiGraphics, entry, listX, cy, listW, ch)
            }
            cy += ch + 6
        }
        guiGraphics.disableScissor()

        if (maxScroll > 1f) {
            drawSlimScrollbar(guiGraphics, listX + listW + 2, listY, listH, scrollOffset, maxScroll, totalContentH.toFloat())
        }
    }

    private fun measureStatusCardHeight(entry: ActiveTraumaEntry, width: Int): Int {
        val hintLines = font.split(Component.translatable(entry.definition.treatmentHintKey), (width - 14).coerceAtLeast(48))
        return 32 + hintLines.size * 10
    }

    private fun renderStatusTraumaCard(
        guiGraphics: GuiGraphics,
        entry: ActiveTraumaEntry,
        x: Int,
        y: Int,
        w: Int,
        h: Int
    ) {
        val sevColor = when (entry.severity) {
            TraumaSeverity.SEVERE -> MedicalUiPalette.ACCENT_SEVERE_STAGE
            TraumaSeverity.MEDIUM -> MedicalUiPalette.ACCENT_MEDIUM_STAGE
            TraumaSeverity.LIGHT -> MedicalUiPalette.ACCENT_LIGHT_STAGE
            TraumaSeverity.NONE -> MedicalUiPalette.TEXT_MUTED
        }
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(),
            MedicalUiPalette.CARD_RADIUS, MedicalUiPalette.CARD_BG, MedicalUiPalette.withAlpha(sevColor, 0.55f), 1f
        )

        val sevText = Component.translatable("revivemod.severity.${entry.severity.serializedName}").string
        val badgeW = font.width(sevText) + 10

        val def = entry.definition
        val rawTitle = buildString {
            append(Component.translatable(def.displayNameKey).string)
            if (entry.stacks > 1) append(" x${entry.stacks}")
        }
        val titleStr = font.plainSubstrByWidth(rawTitle, (w - badgeW - 18).coerceAtLeast(36))
        guiGraphics.drawString(font, titleStr, x + 7, y + 6, MedicalUiPalette.TEXT_PRIMARY, false)

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, (x + w - badgeW - 6).toFloat(), (y + 4).toFloat(), badgeW.toFloat(), 12f,
            4f, MedicalUiPalette.withAlpha(sevColor, 0.22f), MedicalUiPalette.withAlpha(sevColor, 0.70f), 1f
        )
        guiGraphics.drawString(font, sevText, x + w - badgeW - 1, y + 6, sevColor, false)

        val regName = Component.translatable("revivemod.region.${entry.region.serializedName}").string
        val meta = font.plainSubstrByWidth("$regName  |  ${TraumaSilhouetteOverlay.formatDuration(entry.remainingRecoveryTicks)}", (w - 14).coerceAtLeast(36))
        guiGraphics.drawString(font, meta, x + 7, y + 17, MedicalUiPalette.TEXT_SECONDARY, false)

        drawWrappedCrisp(guiGraphics, Component.translatable(def.treatmentHintKey), x + 7, y + 28, (w - 14).coerceAtLeast(48), MedicalUiPalette.ACCENT_HEAL, maxLines = 6)
    }

    private fun renderCatalogTab(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, dtSec: Float) {
        val listX = layout.leftColX
        val listY = layout.contentY + 6
        val listW = layout.leftColW - 4
        val listH = layout.contentH - 12
        val rowH = 20
        val rowGap = 4

        val totalListH = catalogDefinitions.size * (rowH + rowGap) - rowGap
        val maxListScroll = (totalListH - listH).coerceAtLeast(0).toFloat()
        catalogListScrollTarget = catalogListScrollTarget.coerceIn(0f, maxListScroll)
        val listScrollOffset = catalogListScrollCurrent.coerceIn(0f, maxListScroll)

        guiGraphics.enableScissor(listX, listY, listX + listW, listY + listH)
        catalogDefinitions.forEachIndexed { idx, def ->
            val ry = listY + idx * (rowH + rowGap) - listScrollOffset.roundToInt()
            if (ry + rowH >= listY && ry <= listY + listH) {
                val selected = idx == selectedCatalogIndex
                val hovered = mouseX in listX..(listX + listW) && mouseY in maxOf(ry, listY)..minOf(ry + rowH, listY + listH)
                val curH = catalogItemHover[idx] ?: 0f
                val nextH = MedicalSdfRenderer.damp(curH, if (hovered) 1f else 0f, 14f, dtSec)
                catalogItemHover[idx] = nextH

                val fill = if (selected) {
                    MedicalUiPalette.CARD_ACTIVE_HEAL_BG
                } else {
                    MedicalUiPalette.lerpArgb(MedicalUiPalette.CARD_BG, MedicalUiPalette.CARD_HOVER_BG, nextH)
                }
                val border = if (selected) MedicalUiPalette.ACCENT_HEAL else MedicalUiPalette.CARD_BORDER
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, listX.toFloat(), ry.toFloat(), listW.toFloat(), rowH.toFloat(), 6f, fill, border, 1f
                )
                val name = Component.translatable(def.displayNameKey).string
                val clipped = font.plainSubstrByWidth(name, (listW - 12).coerceAtLeast(24))
                guiGraphics.drawString(
                    font, clipped, listX + 6, ry + 6,
                    if (selected) MedicalUiPalette.TEXT_PRIMARY else MedicalUiPalette.TEXT_SECONDARY, false
                )
            }
        }
        guiGraphics.disableScissor()

        if (maxListScroll > 1f) {
            drawSlimScrollbar(guiGraphics, listX + listW + 1, listY, listH, listScrollOffset, maxListScroll, totalListH.toFloat())
        }

        // Divider
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, layout.dividerX.toFloat(), (layout.contentY + 8).toFloat(), 1f, (layout.contentH - 16).toFloat(), 0.5f, MedicalUiPalette.SUBPANEL_BORDER
        )

        // Right detail pane — FULLY SCISSORED AND SCROLLABLE so content NEVER overflows onto the footer!
        val def = catalogDefinitions.getOrNull(selectedCatalogIndex) ?: return
        val detailX = layout.rightColX
        val detailY = layout.contentY + 6
        val detailW = layout.rightColW - 6
        val detailH = layout.contentH - 12

        val descLines = font.split(Component.translatable(def.descriptionKey), (detailW - 4).coerceAtLeast(48))
        val hintLines = font.split(Component.translatable(def.treatmentHintKey), (detailW - 18).coerceAtLeast(48))
        val treatCardH = 22 + hintLines.size * 10

        val totalDetailH = 4 + 14 + 20 + (descLines.size * 10) + 8 + treatCardH + 6
        val maxDetailScroll = (totalDetailH - detailH).coerceAtLeast(0).toFloat()
        catalogDetailScrollTarget = catalogDetailScrollTarget.coerceIn(0f, maxDetailScroll)
        val detailScrollOffset = catalogDetailScrollCurrent.coerceIn(0f, maxDetailScroll)

        guiGraphics.enableScissor(detailX, detailY, detailX + detailW, detailY + detailH)
        var dy = detailY + 4 - detailScrollOffset.roundToInt()

        val nameClipped = font.plainSubstrByWidth(Component.translatable(def.displayNameKey).string, (detailW - 4).coerceAtLeast(48))
        guiGraphics.drawString(font, nameClipped, detailX, dy, MedicalUiPalette.TEXT_PRIMARY, false)
        dy += 14

        // Region & optional specialist badge row
        val regText = Component.translatable("revivemod.region.${def.defaultRegion.serializedName}").string
        val regW = font.width(regText) + 12
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, detailX.toFloat(), dy.toFloat(), regW.toFloat(), 13f, 4f, MedicalUiPalette.CARD_BG, MedicalUiPalette.CARD_BORDER, 1f)
        guiGraphics.drawString(font, regText, detailX + 6, dy + 3, MedicalUiPalette.TEXT_SECONDARY, false)

        if (def.requiresSpecialistTreatment) {
            val specText = Component.translatable("screen.revivemod.manual.specialist_badge").string
            val specW = font.width(specText) + 12
            if (detailX + regW + 5 + specW <= detailX + detailW) {
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, (detailX + regW + 5).toFloat(), dy.toFloat(), specW.toFloat(), 13f,
                    4f, MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_WARN, 0.22f), MedicalUiPalette.ACCENT_WARN, 1f
                )
                guiGraphics.drawString(font, specText, detailX + regW + 11, dy + 3, MedicalUiPalette.ACCENT_WARN, false)
            }
        }
        dy += 20

        for (line in descLines) {
            guiGraphics.drawString(font, line, detailX, dy, MedicalUiPalette.TEXT_SECONDARY, false)
            dy += 10
        }
        dy += 8

        // Dynamic-height Recommended Treatments card (strictly inside detailW & clipped by scissor)
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, detailX.toFloat(), dy.toFloat(), detailW.toFloat(), treatCardH.toFloat(),
            MedicalUiPalette.CARD_RADIUS, MedicalUiPalette.CARD_ACTIVE_HEAL_BG, MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_HEAL, 0.70f), 1f
        )
        val headerStr = font.plainSubstrByWidth(Component.translatable("screen.revivemod.manual.treatments_header").string, (detailW - 14).coerceAtLeast(40))
        guiGraphics.drawString(font, headerStr, detailX + 7, dy + 6, MedicalUiPalette.ACCENT_HEAL, false)
        var hy = dy + 18
        for (line in hintLines) {
            guiGraphics.drawString(font, line, detailX + 7, hy, MedicalUiPalette.TEXT_PRIMARY, false)
            hy += 10
        }
        guiGraphics.disableScissor()

        if (maxDetailScroll > 1f) {
            drawSlimScrollbar(guiGraphics, detailX + detailW + 2, detailY, detailH, detailScrollOffset, maxDetailScroll, totalDetailH.toFloat())
        }
    }

    private fun renderSurvivalTab(guiGraphics: GuiGraphics) {
        val x = layout.contentX + 8
        val y = layout.contentY + 6
        val w = layout.contentW - 20
        val h = layout.contentH - 12

        val sections = listOf(
            Triple("screen.revivemod.manual.survival.stages_title", "screen.revivemod.manual.survival.stages_body", MedicalUiPalette.ACCENT_CLINICAL),
            Triple("screen.revivemod.manual.survival.controls_title", "screen.revivemod.manual.survival.controls_body", MedicalUiPalette.ACCENT_WARN),
            Triple("screen.revivemod.manual.survival.recovery_title", "screen.revivemod.manual.survival.recovery_body", MedicalUiPalette.ACCENT_HEAL)
        )

        val measured = sections.map { (tk, bk, color) ->
            val lines = font.split(Component.translatable(bk), (w - 14).coerceAtLeast(60))
            val ch = 22 + lines.size * 10
            Triple(tk, lines, color to ch)
        }
        val totalH = measured.sumOf { it.third.second } + (measured.size - 1) * 6
        val maxScroll = (totalH - h).coerceAtLeast(0).toFloat()
        survivalScrollTarget = survivalScrollTarget.coerceIn(0f, maxScroll)
        val scrollOffset = survivalScrollCurrent.coerceIn(0f, maxScroll)

        guiGraphics.enableScissor(x, y, x + w, y + h)
        var cy = y - scrollOffset.roundToInt()
        for ((titleKey, bodyLines, meta) in measured) {
            val (accent, cardH) = meta
            if (cy + cardH >= y && cy <= y + h) {
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, x.toFloat(), cy.toFloat(), w.toFloat(), cardH.toFloat(),
                    MedicalUiPalette.CARD_RADIUS, MedicalUiPalette.CARD_BG, MedicalUiPalette.withAlpha(accent, 0.45f), 1f
                )
                val secTitle = font.plainSubstrByWidth(Component.translatable(titleKey).string, (w - 14).coerceAtLeast(48))
                guiGraphics.drawString(font, secTitle, x + 7, cy + 6, accent, false)
                var ly = cy + 18
                for (line in bodyLines) {
                    guiGraphics.drawString(font, line, x + 7, ly, MedicalUiPalette.TEXT_SECONDARY, false)
                    ly += 10
                }
            }
            cy += cardH + 6
        }
        guiGraphics.disableScissor()

        if (maxScroll > 1f) {
            drawSlimScrollbar(guiGraphics, x + w + 3, y, h, scrollOffset, maxScroll, totalH.toFloat())
        }
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button == 0) {
            for ((tab, rect) in tabRects) {
                if (rect.contains(mouseX, mouseY)) {
                    activeTab = tab
                    return true
                }
            }
            if (closeRect.contains(mouseX, mouseY)) {
                onClose()
                return true
            }
            if (activeTab == Tab.CATALOG) {
                val listX = layout.leftColX
                val listY = layout.contentY + 6
                val listW = layout.leftColW - 4
                val listH = layout.contentH - 12
                if (mouseX >= listX && mouseX <= listX + listW && mouseY >= listY && mouseY <= listY + listH) {
                    val localY = (mouseY - listY + catalogListScrollCurrent).toInt()
                    val idx = localY / 24
                    if (idx in catalogDefinitions.indices) {
                        if (selectedCatalogIndex != idx) {
                            selectedCatalogIndex = idx
                            catalogDetailScrollTarget = 0f
                            catalogDetailScrollCurrent = 0f
                        }
                        return true
                    }
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        val delta = (-scrollY * 18.0).toFloat()
        when (activeTab) {
            Tab.STATUS -> statusScrollTarget += delta
            Tab.CATALOG -> {
                if (mouseX >= layout.dividerX) {
                    catalogDetailScrollTarget += delta
                } else {
                    catalogListScrollTarget += delta
                }
            }
            Tab.SURVIVAL -> survivalScrollTarget += delta
        }
        return true
    }

    private fun drawLegendDotRow(guiGraphics: GuiGraphics, x: Int, y: Int, color: Int, labelKey: String) {
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, x.toFloat(), (y + 2).toFloat(), 6f, 6f, 3f, color)
        guiGraphics.drawString(font, Component.translatable(labelKey), x + 10, y + 1, MedicalUiPalette.TEXT_SECONDARY, false)
    }

    private fun drawSlimScrollbar(
        guiGraphics: GuiGraphics,
        x: Int,
        y: Int,
        trackH: Int,
        scrollOffset: Float,
        maxScroll: Float,
        totalContentH: Float
    ) {
        val barW = 3f
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, x.toFloat(), y.toFloat(), barW, trackH.toFloat(), 1.5f, MedicalUiPalette.SCROLLBAR_TRACK)
        val thumbH = ((trackH.toFloat() / totalContentH.coerceAtLeast(1f)) * trackH).coerceIn(18f, trackH.toFloat())
        val thumbY = y + ((scrollOffset / maxScroll.coerceAtLeast(1f)) * (trackH - thumbH))
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, x.toFloat(), thumbY, barW, thumbH, 1.5f, MedicalUiPalette.SCROLLBAR_THUMB)
    }

    private fun drawWrappedCrisp(
        guiGraphics: GuiGraphics,
        text: Component,
        x: Int,
        startY: Int,
        maxWidth: Int,
        color: Int,
        maxLines: Int = 8
    ): Int {
        var y = startY
        val lines: List<FormattedCharSequence> = font.split(text, maxWidth.coerceAtLeast(40)).take(maxLines)
        for (line in lines) {
            guiGraphics.drawString(font, line, x, y, color, false)
            y += 10
        }
        return y
    }

    override fun isPauseScreen(): Boolean = false
}
