package org.ian.revivemod.neoforge.client.ui

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.neoforged.neoforge.network.PacketDistributor
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.config.ui.ConfigCatalog
import org.ian.revivemod.common.config.ui.ConfigCategory
import org.ian.revivemod.common.config.ui.ConfigDescriptor
import org.ian.revivemod.common.config.ui.ConfigDraft
import org.ian.revivemod.common.config.ui.ConfigScope
import org.ian.revivemod.common.config.ui.ConfigScreenLayout
import org.ian.revivemod.common.config.ui.ConfigScreenLayoutCalculator
import org.ian.revivemod.common.config.ui.ConfigValueType
import org.ian.revivemod.common.config.ui.ReviveConfigPreset
import org.ian.revivemod.neoforge.client.ClientReviveStateCache
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.network.UpdateServerConfigPayload
import org.lwjgl.glfw.GLFW
import kotlin.math.roundToInt

/**
 * Full Dark Glass Medical Configuration Screen for ReviveMod (Phase 6A):
 * - Accessible via NeoForge Mods -> ReviveMod -> Config (`IConfigScreenFactory`) and `/revive config gui`.
 * - Zero background blur, SDF anti-aliased rounded rects, real `deltaTime` damping, zero flick.
 * - 100% responsive across `guiScale` 1..4+ with `enableScissor` clipping and 3px scrollbars.
 * - Safe Client vs Server editing: Client options always editable; Server options editable in Singleplayer
 *   or by OP admins (level >= 2) with live sync to all players; Read-Only for non-OP multiplayer & Main Menu.
 */
class ReviveConfigScreen(
    private val parent: Screen? = null,
    private val serverAdminOverride: Boolean? = null
) : Screen(Component.translatable("config.revivemod.title")) {

    private data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun contains(mx: Double, my: Double): Boolean =
            mx >= x && mx <= x + w && my >= y && my <= y + h
    }

    private data class RenderedRowBounds(
        val descriptor: ConfigDescriptor,
        val cardRect: Rect,
        val controlRect: Rect,
        val sliderTrackRect: Rect?,
        val numberBoxRect: Rect?,
        val resetRect: Rect?,
        val editable: Boolean
    )

    private var inWorld: Boolean = false
    private var canEditServer: Boolean = false
    private var activeCategory: ConfigCategory = ConfigCategory.OVERVIEW

    private var baseline: ConfigDraft = ConfigDraft.DEFAULT
    private var draft: ConfigDraft = ConfigDraft.DEFAULT
    private var activePresetLabelKey: String = ReviveConfigPreset.BALANCED_DEFAULT.titleKey

    // Interactive state
    private var searchQuery: String = ""
    private var searchFocused: Boolean = false
    private var presetDropdownOpen: Boolean = false
    private var draggingSliderKey: String? = null
    private var draggingSliderTrack: Rect? = null
    private var editingNumberKey: String? = null
    private var editingNumberBuffer: String = ""
    private var resetConfirmUntilNanos: Long = 0L
    private var savedBannerUntilNanos: Long = 0L

    // Smooth real-deltaTime scrolling & animation maps
    private var scrollTarget: Float = 0f
    private var scrollCurrent: Float = 0f
    private var maxScroll: Float = 0f
    private var lastFrameNanos: Long = 0L
    private val switchKnobAnim = HashMap<String, Float>()
    private val rowHoverAnim = HashMap<String, Float>()
    private val catHoverAnim = FloatArray(ConfigCategory.entries.size)

    // Layout & hit rects computed strictly in init() / per-frame list
    private lateinit var layout: ConfigScreenLayout
    private var searchRect = Rect(0, 0, 0, 0)
    private var searchClearRect = Rect(0, 0, 0, 0)
    private var presetBtnRect = Rect(0, 0, 0, 0)
    private var discardBtnRect = Rect(0, 0, 0, 0)
    private var resetDefaultsBtnRect = Rect(0, 0, 0, 0)
    private var saveBtnRect = Rect(0, 0, 0, 0)
    private val categoryRects = HashMap<ConfigCategory, Rect>()
    private val presetItemRects = ArrayList<Pair<ReviveConfigPreset, Rect>>()
    private val renderedRows = ArrayList<RenderedRowBounds>()

    override fun init() {
        super.init()
        val mc = Minecraft.getInstance()
        inWorld = mc.level != null && mc.player != null
        canEditServer = if (!inWorld) {
            false
        } else {
            serverAdminOverride ?: (mc.hasSingleplayerServer() || (mc.player?.hasPermissions(2) == true))
        }

        // Load initial baseline/draft only once (preserve unsaved draft across window resizes!)
        if (lastFrameNanos == 0L) {
            val initialServer = when {
                !inWorld -> ReviveConfigData.DEFAULT
                mc.hasSingleplayerServer() && ReviveServerConfig.SPEC.isLoaded -> ReviveServerConfig.toConfigData()
                else -> ClientReviveStateCache.syncedConfig
            }
            val initialClient = ReviveClientConfig.toClientConfigData()
            baseline = ConfigDraft(initialServer, initialClient)
            draft = baseline
            activeCategory = if (canEditServer) ConfigCategory.OVERVIEW else ConfigCategory.CLIENT
        }

        layout = ConfigScreenLayoutCalculator.compute(width, height)
        searchRect = Rect(layout.searchX, layout.searchY, layout.searchW, 17)
        searchClearRect = Rect(searchRect.x + searchRect.w - 14, searchRect.y + 2, 12, 13)
        presetBtnRect = Rect(layout.presetX, layout.presetY, layout.presetW, 17)

        // Category sidebar rects — dynamically sized so ALL 7 categories ALWAYS fit inside sidebarH (guiScale 1..4+!)
        categoryRects.clear()
        val orderedCats = ConfigCategory.orderedForPermission(canEditServer)
        val catCount = orderedCats.size.coerceAtLeast(1)
        val catGap = if (layout.sidebarH < 180) 2 else 3
        val maxFitH = ((layout.sidebarH - 10 - (catCount - 1) * catGap) / catCount).coerceIn(14, 25)
        val catItemH = minOf(maxFitH, if (layout.compactMode) 21 else 25)
        var cy = layout.sidebarY + 5
        for (cat in orderedCats) {
            categoryRects[cat] = Rect(layout.sidebarX + 4, cy, layout.sidebarW - 8, catItemH)
            cy += catItemH + catGap
        }

        // Footer buttons — compact-safe so nothing clips or overlaps at guiScale=4
        val btnH = if (layout.footerH <= 26) 16 else 18
        val footerY = layout.panelY + layout.panelH - layout.footerH + (layout.footerH - btnH) / 2
        val saveW = if (layout.compactMode) 74 else 96
        val resetW = if (layout.compactMode) 76 else 102
        val discardW = if (layout.compactMode) 52 else 64
        val saveX = layout.panelX + layout.panelW - 10 - saveW
        val resetX = saveX - 5 - resetW
        val discardX = resetX - 5 - discardW
        saveBtnRect = Rect(saveX, footerY, saveW, btnH)
        resetDefaultsBtnRect = Rect(resetX, footerY, resetW, btnH)
        discardBtnRect = Rect(discardX, footerY, discardW, btnH)

        // Preset dropdown item rects
        presetItemRects.clear()
        val dropW = maxOf(presetBtnRect.w, 172)
        val dropX = (presetBtnRect.x + presetBtnRect.w - dropW).coerceAtLeast(layout.panelX + 8)
        var py = presetBtnRect.y + presetBtnRect.h + 4
        for (preset in ReviveConfigPreset.entries) {
            presetItemRects += preset to Rect(dropX + 4, py, dropW - 8, 28)
            py += 30
        }

        lastFrameNanos = System.nanoTime()
    }

    /** Crisp Dark Glass overlay without Minecraft's blur shader over our UI. */
    override fun renderBackground(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        guiGraphics.fill(0, 0, width, height, MedicalUiPalette.OVERLAY_BG)
    }

    override fun render(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        val now = System.nanoTime()
        val dtSec = ((now - lastFrameNanos) / 1_000_000_000.0f).coerceIn(0.0005f, 0.08f)
        lastFrameNanos = now

        renderBackground(guiGraphics, mouseX, mouseY, partialTick)
        scrollCurrent = MedicalSdfRenderer.damp(scrollCurrent, scrollTarget, 16f, dtSec)

        // 1. Main Dark Glass Panel
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics,
            layout.panelX.toFloat(), layout.panelY.toFloat(),
            layout.panelW.toFloat(), layout.panelH.toFloat(),
            MedicalUiPalette.PANEL_RADIUS, MedicalUiPalette.PANEL_BG, MedicalUiPalette.PANEL_BORDER, 1f
        )

        // 2. Header: Clinical Icon + Title + Mode Badge + Search + Preset Selector
        renderHeader(guiGraphics, mouseX, mouseY, now)

        // 3. Left Sidebar: 7 Categories
        renderSidebar(guiGraphics, mouseX, mouseY, dtSec)

        // 4. Right Scrollable Content Pane
        val hoveredDesc = renderContentArea(guiGraphics, mouseX, mouseY, dtSec)

        // 5. Footer: Pending Counter + Keycaps + Discard / Reset Defaults / Save & Apply
        renderFooter(guiGraphics, mouseX, mouseY, now)

        // 6. Floating Preset Dropdown Overlay (above content, below nothing)
        if (presetDropdownOpen) {
            renderPresetDropdown(guiGraphics, mouseX, mouseY)
        } else if (hoveredDesc != null) {
            renderRichTooltip(guiGraphics, hoveredDesc, mouseX, mouseY)
        }
    }

    private fun renderHeader(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, nowNanos: Long) {
        val px = layout.panelX
        val py = layout.panelY

        MedicalSdfRenderer.drawClinicalCross(guiGraphics, px + 11, py + 10, 10, MedicalUiPalette.ACCENT_CLINICAL)
        val titleMaxW = if (layout.compactMode) (layout.panelW - 140).coerceAtLeast(80) else (searchRect.x - (px + 28) - 8).coerceAtLeast(70)
        val titleText = font.plainSubstrByWidth(title.string, titleMaxW)
        guiGraphics.drawString(font, titleText, px + 26, py + 11, MedicalUiPalette.TEXT_PRIMARY, false)

        // Scope / permission mode badge
        val (badgeKey, badgeColor) = when {
            nowNanos < savedBannerUntilNanos -> "config.revivemod.badge.saved" to MedicalUiPalette.ACCENT_HEAL
            !inWorld -> "config.revivemod.badge.main_menu" to MedicalUiPalette.TEXT_SECONDARY
            canEditServer -> "config.revivemod.badge.admin_live" to MedicalUiPalette.ACCENT_HEAL
            else -> "config.revivemod.badge.read_only" to MedicalUiPalette.ACCENT_WARN
        }
        val badgeText = Component.translatable(badgeKey).string
        val badgeW = font.width(badgeText) + 10
        val badgeX = if (layout.compactMode) {
            px + layout.panelW - 10 - badgeW
        } else {
            val candidate = px + 28 + font.width(titleText) + 8
            if (candidate + badgeW + 6 <= searchRect.x) candidate else -1
        }
        if (badgeX >= 0) {
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, badgeX.toFloat(), (py + 9).toFloat(), badgeW.toFloat(), 13f,
                4f, MedicalUiPalette.withAlpha(badgeColor, 0.18f), MedicalUiPalette.withAlpha(badgeColor, 0.55f), 1f
            )
            guiGraphics.drawString(font, badgeText, badgeX + 5, py + 12, badgeColor, false)
        }

        // Search input box
        val searchBorder = when {
            searchFocused -> MedicalUiPalette.ACCENT_HEAL
            searchRect.contains(mouseX.toDouble(), mouseY.toDouble()) -> MedicalUiPalette.withAlpha(MedicalUiPalette.TEXT_PRIMARY, 0.45f)
            else -> MedicalUiPalette.SUBPANEL_BORDER
        }
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, searchRect.x.toFloat(), searchRect.y.toFloat(), searchRect.w.toFloat(), searchRect.h.toFloat(),
            5f, MedicalUiPalette.SUBPANEL_BG, searchBorder, 1f
        )
        val innerSearchW = searchRect.w - (if (searchQuery.isNotEmpty()) 20 else 10)
        if (searchQuery.isEmpty() && !searchFocused) {
            val placeholder = font.plainSubstrByWidth(Component.translatable("config.revivemod.search_placeholder").string, innerSearchW)
            guiGraphics.drawString(font, placeholder, searchRect.x + 6, searchRect.y + 5, MedicalUiPalette.TEXT_MUTED, false)
        } else {
            val blink = searchFocused && ((nowNanos / 450_000_000L) % 2L == 0L)
            val shown = font.plainSubstrByWidth(searchQuery, innerSearchW - 4) + if (blink) "|" else ""
            guiGraphics.drawString(font, shown, searchRect.x + 6, searchRect.y + 5, MedicalUiPalette.TEXT_PRIMARY, false)
        }
        if (searchQuery.isNotEmpty()) {
            val ch = searchClearRect.contains(mouseX.toDouble(), mouseY.toDouble())
            guiGraphics.drawString(
                font, "x", searchClearRect.x + 3, searchClearRect.y + 2,
                if (ch) MedicalUiPalette.ACCENT_CLINICAL else MedicalUiPalette.TEXT_SECONDARY, false
            )
        }

        // Preset selector pill
        val presetHover = canEditServer && presetBtnRect.contains(mouseX.toDouble(), mouseY.toDouble())
        val presetFill = when {
            !canEditServer -> MedicalUiPalette.withAlpha(MedicalUiPalette.SUBPANEL_BG, 0.55f)
            presetDropdownOpen -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_CLINICAL, 0.25f)
            presetHover -> MedicalUiPalette.CARD_HOVER_BG
            else -> MedicalUiPalette.SUBPANEL_BG
        }
        val presetBorder = if (presetDropdownOpen) MedicalUiPalette.ACCENT_CLINICAL else MedicalUiPalette.SUBPANEL_BORDER
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, presetBtnRect.x.toFloat(), presetBtnRect.y.toFloat(), presetBtnRect.w.toFloat(), presetBtnRect.h.toFloat(),
            5f, presetFill, presetBorder, 1f
        )
        val presetPrefix = Component.translatable("config.revivemod.preset_btn", Component.translatable(activePresetLabelKey).string).string
        val clippedPreset = font.plainSubstrByWidth(presetPrefix, presetBtnRect.w - 16)
        guiGraphics.drawString(
            font, clippedPreset, presetBtnRect.x + 6, presetBtnRect.y + 5,
            if (canEditServer) MedicalUiPalette.TEXT_PRIMARY else MedicalUiPalette.TEXT_MUTED, false
        )
        guiGraphics.drawString(
            font, if (presetDropdownOpen) "^" else "v",
            presetBtnRect.x + presetBtnRect.w - 9, presetBtnRect.y + 5,
            if (canEditServer) MedicalUiPalette.TEXT_SECONDARY else MedicalUiPalette.TEXT_MUTED, false
        )
    }

    private fun renderSidebar(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, dtSec: Float) {
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics,
            layout.sidebarX.toFloat(), layout.sidebarY.toFloat(),
            layout.sidebarW.toFloat(), layout.sidebarH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )

        guiGraphics.enableScissor(
            layout.sidebarX + 2, layout.sidebarY + 2,
            layout.sidebarX + layout.sidebarW - 2, layout.sidebarY + layout.sidebarH - 2
        )

        val orderedCats = ConfigCategory.orderedForPermission(canEditServer)
        for (cat in orderedCats) {
            val rect = categoryRects[cat] ?: continue
            val isReadOnlyServerCat = !canEditServer && cat.scope == ConfigScope.SERVER
            val selected = activeCategory == cat && searchQuery.isBlank()
            val hovered = !presetDropdownOpen && rect.contains(mouseX.toDouble(), mouseY.toDouble())
            catHoverAnim[cat.ordinal] = MedicalSdfRenderer.damp(catHoverAnim[cat.ordinal], if (hovered) 1f else 0f, 14f, dtSec)
            val accent = when {
                cat.scope == ConfigScope.CLIENT -> MedicalUiPalette.ACCENT_HEAL
                isReadOnlyServerCat -> MedicalUiPalette.TEXT_MUTED
                else -> MedicalUiPalette.ACCENT_CLINICAL
            }

            val fill = when {
                selected -> MedicalUiPalette.withAlpha(accent, if (isReadOnlyServerCat) 0.16f else 0.22f)
                catHoverAnim[cat.ordinal] > 0.02f -> MedicalUiPalette.lerpArgb(0x00000000, MedicalUiPalette.CARD_HOVER_BG, catHoverAnim[cat.ordinal] * 0.55f)
                else -> 0x00000000
            }
            if ((fill ushr 24) > 0) {
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(),
                    6f, fill, if (selected) MedicalUiPalette.withAlpha(accent, 0.50f) else 0, 1f
                )
            }
            if (selected) {
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, (rect.x + 1).toFloat(), (rect.y + 4).toFloat(), 2.5f, (rect.h - 8).toFloat(),
                    1.2f, accent
                )
            }

            val pendingInCat = ConfigCatalog.countPendingInCategory(cat, draft, baseline)
            val rightReserve = when {
                pendingInCat > 0 -> 24
                isReadOnlyServerCat -> 26
                else -> 12
            }
            val textMaxW = rect.w - rightReserve
            val label = font.plainSubstrByWidth(Component.translatable(cat.titleKey).string, textMaxW.coerceAtLeast(30))
            val textColor = when {
                isReadOnlyServerCat && selected -> MedicalUiPalette.TEXT_SECONDARY
                isReadOnlyServerCat -> MedicalUiPalette.TEXT_MUTED
                selected -> MedicalUiPalette.TEXT_PRIMARY
                hovered -> MedicalUiPalette.TEXT_PRIMARY
                else -> MedicalUiPalette.TEXT_SECONDARY
            }
            guiGraphics.drawString(font, label, rect.x + 8, rect.y + (rect.h - 8) / 2, textColor, false)

            if (pendingInCat > 0) {
                val badgeStr = pendingInCat.toString()
                val bw = (font.width(badgeStr) + 6).coerceAtLeast(12)
                val bx = rect.x + rect.w - bw - 4
                val by = rect.y + (rect.h - 11) / 2
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, bx.toFloat(), by.toFloat(), bw.toFloat(), 11f,
                    5.5f, MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_WARN, 0.25f),
                    MedicalUiPalette.ACCENT_WARN, 1f
                )
                guiGraphics.drawString(font, badgeStr, bx + (bw - font.width(badgeStr)) / 2, by + 2, MedicalUiPalette.ACCENT_WARN, false)
            } else if (isReadOnlyServerCat) {
                val opTag = "OP"
                val bw = font.width(opTag) + 6
                val bx = rect.x + rect.w - bw - 4
                val by = rect.y + (rect.h - 11) / 2
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, bx.toFloat(), by.toFloat(), bw.toFloat(), 11f,
                    3.5f, MedicalUiPalette.withAlpha(MedicalUiPalette.TEXT_MUTED, 0.14f),
                    MedicalUiPalette.withAlpha(MedicalUiPalette.TEXT_MUTED, 0.35f), 1f
                )
                guiGraphics.drawString(font, opTag, bx + 3, by + 2, MedicalUiPalette.TEXT_MUTED, false)
            }
        }

        guiGraphics.disableScissor()
    }

    private fun renderContentArea(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, dtSec: Float): ConfigDescriptor? {
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics,
            layout.contentX.toFloat(), layout.contentY.toFloat(),
            layout.contentW.toFloat(), layout.contentH.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )

        renderedRows.clear()
        val innerX = layout.contentX + 8
        val innerW = layout.contentW - 20 // reserve space for 3px scrollbar
        val clipTop = layout.contentY + 4
        val clipBottom = layout.contentY + layout.contentH - 4
        val viewportH = (clipBottom - clipTop).coerceAtLeast(20)

        guiGraphics.enableScissor(layout.contentX + 3, clipTop, layout.contentX + layout.contentW - 3, clipBottom)

        var y = (clipTop + 4 - scrollCurrent.roundToInt())
        val contentStartY = y
        var hoveredDescriptor: ConfigDescriptor? = null

        val searching = searchQuery.isNotBlank()
        if (searching) {
            val matches = ConfigCatalog.filterBySearch(
                searchQuery,
                titleResolver = { Component.translatable(it.titleKey).string },
                descResolver = { Component.translatable(it.descKey).string }
            )
            val headerStr = Component.translatable("config.revivemod.search_results", matches.size).string
            guiGraphics.drawString(font, headerStr, innerX, y + 2, MedicalUiPalette.TEXT_SECONDARY, false)
            y += 16

            if (matches.isEmpty()) {
                val emptyMsg = Component.translatable("config.revivemod.search_empty").string
                guiGraphics.drawString(font, emptyMsg, innerX, y + 6, MedicalUiPalette.TEXT_MUTED, false)
                y += 24
            } else {
                for (desc in matches) {
                    val rowH = 28
                    val h = renderOptionRow(guiGraphics, desc, innerX, y, innerW, rowH, featuredStyle = false, showScopeTag = true, mouseX, mouseY, clipTop, clipBottom, dtSec)
                    if (h) hoveredDescriptor = desc
                    y += rowH + 4
                }
            }
        } else {
            // Optional read-only / main-menu informational banner on SERVER categories
            if (activeCategory.scope == ConfigScope.SERVER && !canEditServer) {
                val bannerKey = if (!inWorld) "config.revivemod.notice.main_menu_server" else "config.revivemod.notice.read_only_op"
                val bannerText = Component.translatable(bannerKey).string
                val lines = font.split(Component.literal(bannerText), innerW - 16)
                val bannerH = 10 + lines.size * 10
                val bannerAccent = if (!inWorld) MedicalUiPalette.TEXT_SECONDARY else MedicalUiPalette.ACCENT_WARN
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, innerX.toFloat(), y.toFloat(), innerW.toFloat(), bannerH.toFloat(),
                    6f, MedicalUiPalette.withAlpha(bannerAccent, 0.14f), MedicalUiPalette.withAlpha(bannerAccent, 0.45f), 1f
                )
                var ly = y + 5
                for (line in lines) {
                    guiGraphics.drawString(font, line, innerX + 8, ly, bannerAccent, false)
                    ly += 10
                }
                y += bannerH + 8
            }

            // Section 1: Featured Highlights
            val featured = ConfigCatalog.featuredIn(activeCategory)
            if (featured.isNotEmpty()) {
                val secTitle = Component.translatable(
                    if (activeCategory == ConfigCategory.OVERVIEW) "config.revivemod.section.overview_modules"
                    else "config.revivemod.section.featured"
                ).string
                guiGraphics.drawString(font, secTitle, innerX + 2, y + 1, MedicalUiPalette.ACCENT_HEAL, false)
                y += 14

                for (desc in featured) {
                    val rowH = 31
                    val h = renderOptionRow(guiGraphics, desc, innerX, y, innerW, rowH, featuredStyle = true, showScopeTag = false, mouseX, mouseY, clipTop, clipBottom, dtSec)
                    if (h) hoveredDescriptor = desc
                    y += rowH + 5
                }
                y += 4
            }

            // Section 2: Detailed Settings
            val detailed = ConfigCatalog.detailedIn(activeCategory)
            if (detailed.isNotEmpty()) {
                val secTitle = Component.translatable("config.revivemod.section.detailed").string
                guiGraphics.drawString(font, secTitle, innerX + 2, y + 1, MedicalUiPalette.TEXT_SECONDARY, false)
                y += 14

                for (desc in detailed) {
                    val rowH = 26
                    val h = renderOptionRow(guiGraphics, desc, innerX, y, innerW, rowH, featuredStyle = false, showScopeTag = false, mouseX, mouseY, clipTop, clipBottom, dtSec)
                    if (h) hoveredDescriptor = desc
                    y += rowH + 4
                }
            }
        }

        val totalContentH = (y - contentStartY + 8).coerceAtLeast(0)
        maxScroll = (totalContentH - viewportH).coerceAtLeast(0).toFloat()
        scrollTarget = scrollTarget.coerceIn(0f, maxScroll)

        guiGraphics.disableScissor()

        // Slim 3px Scrollbar
        if (maxScroll > 1f) {
            val trackX = layout.contentX + layout.contentW - 7
            val trackY = clipTop + 4
            val trackH = (viewportH - 8).coerceAtLeast(20)
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, trackX.toFloat(), trackY.toFloat(), 3f, trackH.toFloat(),
                1.5f, MedicalUiPalette.SCROLLBAR_TRACK
            )
            val visibleRatio = (viewportH.toFloat() / totalContentH.toFloat()).coerceIn(0.12f, 1f)
            val thumbH = (trackH * visibleRatio).roundToInt().coerceAtLeast(16)
            val scrollRatio = (scrollCurrent / maxScroll).coerceIn(0f, 1f)
            val thumbY = trackY + ((trackH - thumbH) * scrollRatio).roundToInt()
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, trackX.toFloat(), thumbY.toFloat(), 3f, thumbH.toFloat(),
                1.5f, MedicalUiPalette.SCROLLBAR_THUMB
            )
        }

        return hoveredDescriptor
    }

    private fun renderOptionRow(
        guiGraphics: GuiGraphics,
        desc: ConfigDescriptor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        featuredStyle: Boolean,
        showScopeTag: Boolean,
        mouseX: Int,
        mouseY: Int,
        clipTop: Int,
        clipBottom: Int,
        dtSec: Float
    ): Boolean {
        // Cull rows completely outside scissor viewport
        if (y + h < clipTop - 4 || y > clipBottom + 4) return false

        val editable = desc.scope == ConfigScope.CLIENT || canEditServer
        val value = desc.read(draft)
        val modified = desc.isModified(draft, baseline)
        val diffFromDefault = desc.isDifferentFromDefault(draft)
        val cardRect = Rect(x, y, w, h)
        val insideClip = mouseY in clipTop..clipBottom
        val hovered = !presetDropdownOpen && insideClip && cardRect.contains(mouseX.toDouble(), mouseY.toDouble())

        val prevHover = rowHoverAnim[desc.key] ?: 0f
        val smoothHover = MedicalSdfRenderer.damp(prevHover, if (hovered) 1f else 0f, 14f, dtSec)
        rowHoverAnim[desc.key] = smoothHover

        val boolActive = (desc.valueType is ConfigValueType.BoolType) && (value == true)
        val baseBg = when {
            featuredStyle && boolActive -> MedicalUiPalette.lerpArgb(MedicalUiPalette.CARD_BG, MedicalUiPalette.CARD_ACTIVE_HEAL_BG, 0.35f)
            else -> MedicalUiPalette.CARD_BG
        }
        val fill = MedicalUiPalette.lerpArgb(baseBg, MedicalUiPalette.CARD_HOVER_BG, smoothHover * 0.85f)
        val border = when {
            modified -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_WARN, 0.65f)
            featuredStyle && boolActive -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_HEAL, 0.45f)
            featuredStyle -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_CLINICAL, 0.35f)
            else -> MedicalUiPalette.CARD_BORDER
        }

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(),
            MedicalUiPalette.CARD_RADIUS, fill, border, 1f
        )

        // Modified dot indicator on far left
        if (modified) {
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, (x + 3).toFloat(), (y + (h - 6) / 2f), 2.5f, 6f,
                1.2f, MedicalUiPalette.ACCENT_WARN
            )
        }

        // Right-side layout: optional Reset icon + Widget control
        val resetSize = 14
        val resetRect = if (editable && diffFromDefault) {
            Rect(x + w - resetSize - 6, y + (h - resetSize) / 2, resetSize, resetSize)
        } else {
            null
        }
        val controlRightEdge = (resetRect?.x ?: (x + w - 4)) - 5

        val controlW = when (desc.valueType) {
            is ConfigValueType.BoolType -> 34
            is ConfigValueType.IntType, is ConfigValueType.DoubleType -> if (layout.compactMode) 88 else 124
            is ConfigValueType.EnumType -> if (layout.compactMode) 76 else 108
        }
        val controlH = 15
        val controlRect = Rect(controlRightEdge - controlW, y + (h - controlH) / 2, controlW, controlH)

        // Left-side label (+ optional SRV/CLI badge in search mode)
        var textX = x + 9
        if (showScopeTag) {
            val scopeStr = if (desc.scope == ConfigScope.CLIENT) "CLI" else "SRV"
            val scopeCol = if (desc.scope == ConfigScope.CLIENT) MedicalUiPalette.ACCENT_HEAL else MedicalUiPalette.ACCENT_CLINICAL
            val sw = font.width(scopeStr) + 6
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, textX.toFloat(), (y + (h - 11) / 2).toFloat(), sw.toFloat(), 11f,
                3f, MedicalUiPalette.withAlpha(scopeCol, 0.20f), MedicalUiPalette.withAlpha(scopeCol, 0.50f), 1f
            )
            guiGraphics.drawString(font, scopeStr, textX + 3, y + (h - 7) / 2, scopeCol, false)
            textX += sw + 5
        }

        val labelMaxW = (controlRect.x - textX - 8).coerceAtLeast(32)
        val rawTitle = Component.translatable(desc.titleKey).string
        val clippedTitle = font.plainSubstrByWidth(rawTitle, labelMaxW)
        val titleY = if (featuredStyle && h >= 30) y + 6 else y + (h - 8) / 2
        guiGraphics.drawString(
            font, clippedTitle, textX, titleY,
            if (editable) MedicalUiPalette.TEXT_PRIMARY else MedicalUiPalette.TEXT_SECONDARY, false
        )
        if (featuredStyle && h >= 30) {
            val shortDesc = font.plainSubstrByWidth(Component.translatable(desc.descKey).string, labelMaxW)
            guiGraphics.drawString(font, shortDesc, textX, y + 17, MedicalUiPalette.TEXT_MUTED, false)
        }

        // Render control widget
        var sliderTrackRect: Rect? = null
        var numberBoxRect: Rect? = null

        when (val type = desc.valueType) {
            is ConfigValueType.BoolType -> {
                val on = value == true
                val curKnob = switchKnobAnim[desc.key] ?: if (on) 1f else 0f
                val smoothKnob = MedicalSdfRenderer.damp(curKnob, if (on) 1f else 0f, 18f, dtSec)
                switchKnobAnim[desc.key] = smoothKnob

                val trackOff = MedicalUiPalette.TRACK_BG
                val trackOn = if (editable) MedicalUiPalette.ACCENT_HEAL else MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_HEAL, 0.45f)
                val trackFill = MedicalUiPalette.lerpArgb(trackOff, trackOn, smoothKnob)
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, controlRect.x.toFloat(), controlRect.y.toFloat(),
                    controlRect.w.toFloat(), controlRect.h.toFloat(),
                    controlRect.h * 0.5f, trackFill, MedicalUiPalette.SUBPANEL_BORDER, 1f
                )
                val knobSize = controlRect.h - 4f
                val knobTravel = controlRect.w - knobSize - 4f
                val knobX = controlRect.x + 2f + knobTravel * smoothKnob
                val knobY = controlRect.y + 2f
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, knobX, knobY, knobSize, knobSize,
                    knobSize * 0.5f, if (editable) MedicalUiPalette.TEXT_PRIMARY else MedicalUiPalette.TEXT_SECONDARY
                )
            }

            is ConfigValueType.IntType, is ConfigValueType.DoubleType -> {
                val boxW = if (layout.compactMode) 38 else 46
                val trackW = (controlRect.w - boxW - 5).coerceAtLeast(28)
                val trackY = controlRect.y + (controlRect.h - 4) / 2
                sliderTrackRect = Rect(controlRect.x, controlRect.y, trackW, controlRect.h)
                numberBoxRect = Rect(controlRect.x + trackW + 5, controlRect.y, boxW, controlRect.h)

                val ratio = when (type) {
                    is ConfigValueType.IntType -> {
                        val v = (value as Number).toDouble()
                        ((v - type.min) / (type.max - type.min).coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
                    }
                    is ConfigValueType.DoubleType -> {
                        val v = (value as Number).toDouble()
                        val span = (type.max - type.min).coerceAtLeast(1e-6)
                        ((v - type.min) / span).toFloat().coerceIn(0f, 1f)
                    }
                    else -> 0f
                }

                val fillAccent = if (editable) MedicalUiPalette.ACCENT_HEAL else MedicalUiPalette.TEXT_MUTED
                MedicalSdfRenderer.drawProgressBar(
                    guiGraphics, sliderTrackRect.x.toFloat(), trackY.toFloat(), trackW.toFloat(), 4f,
                    ratio, fillAccent
                )
                val thumbSize = 9f
                val thumbX = sliderTrackRect.x + (trackW - thumbSize) * ratio
                val thumbY = controlRect.y + (controlRect.h - thumbSize) * 0.5f
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, thumbX, thumbY, thumbSize, thumbSize,
                    thumbSize * 0.5f, if (editable) MedicalUiPalette.TEXT_PRIMARY else MedicalUiPalette.TEXT_SECONDARY,
                    MedicalUiPalette.PANEL_BG, 1f
                )

                val isEditing = editingNumberKey == desc.key
                val boxBorder = when {
                    isEditing -> MedicalUiPalette.ACCENT_HEAL
                    editable && numberBoxRect.contains(mouseX.toDouble(), mouseY.toDouble()) -> MedicalUiPalette.withAlpha(MedicalUiPalette.TEXT_PRIMARY, 0.5f)
                    else -> MedicalUiPalette.SUBPANEL_BORDER
                }
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, numberBoxRect.x.toFloat(), numberBoxRect.y.toFloat(),
                    numberBoxRect.w.toFloat(), numberBoxRect.h.toFloat(),
                    4f, MedicalUiPalette.SUBPANEL_BG, boxBorder, 1f
                )
                val boxText = if (isEditing) "${editingNumberBuffer}_" else desc.formatValue(value)
                val clippedNum = font.plainSubstrByWidth(boxText, numberBoxRect.w - 6)
                guiGraphics.drawString(
                    font, clippedNum,
                    numberBoxRect.x + (numberBoxRect.w - font.width(clippedNum)) / 2,
                    numberBoxRect.y + 4,
                    if (isEditing) MedicalUiPalette.ACCENT_HEAL else if (editable) MedicalUiPalette.TEXT_PRIMARY else MedicalUiPalette.TEXT_MUTED,
                    false
                )
            }

            is ConfigValueType.EnumType -> {
                val hoverCtrl = editable && insideClip && controlRect.contains(mouseX.toDouble(), mouseY.toDouble())
                val cFill = if (hoverCtrl) MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_CLINICAL, 0.24f) else MedicalUiPalette.SUBPANEL_BG
                val cBorder = if (hoverCtrl) MedicalUiPalette.ACCENT_CLINICAL else MedicalUiPalette.SUBPANEL_BORDER
                MedicalSdfRenderer.drawRoundedRect(
                    guiGraphics, controlRect.x.toFloat(), controlRect.y.toFloat(),
                    controlRect.w.toFloat(), controlRect.h.toFloat(),
                    4.5f, cFill, cBorder, 1f
                )
                val enumLabelKey = "${type.optionLangPrefix}${value.toString().lowercase()}"
                val enumLabel = Component.translatable(enumLabelKey).string
                val clippedEnum = font.plainSubstrByWidth(enumLabel, controlRect.w - 14)
                guiGraphics.drawString(
                    font, clippedEnum,
                    controlRect.x + (controlRect.w - font.width(clippedEnum)) / 2,
                    controlRect.y + 4,
                    if (editable) MedicalUiPalette.TEXT_PRIMARY else MedicalUiPalette.TEXT_MUTED,
                    false
                )
            }
        }

        // Individual Reset Button (visible only when differing from default)
        if (resetRect != null) {
            val rHover = insideClip && !presetDropdownOpen && resetRect.contains(mouseX.toDouble(), mouseY.toDouble())
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, resetRect.x.toFloat(), resetRect.y.toFloat(), resetRect.w.toFloat(), resetRect.h.toFloat(),
                4f,
                if (rHover) MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_WARN, 0.25f) else MedicalUiPalette.SUBPANEL_BG,
                if (rHover) MedicalUiPalette.ACCENT_WARN else MedicalUiPalette.SUBPANEL_BORDER,
                1f
            )
            guiGraphics.drawString(
                font, "R",
                resetRect.x + (resetRect.w - font.width("R")) / 2,
                resetRect.y + 3,
                if (rHover) MedicalUiPalette.ACCENT_WARN else MedicalUiPalette.TEXT_SECONDARY,
                false
            )
        }

        renderedRows += RenderedRowBounds(desc, cardRect, controlRect, sliderTrackRect, numberBoxRect, resetRect, editable)
        return hovered
    }

    private fun renderFooter(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, nowNanos: Long) {
        val footerTop = layout.panelY + layout.panelH - layout.footerH
        val pendingCount = ConfigCatalog.countPendingChanges(draft, baseline)

        // Subtle separator bar
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, (layout.panelX + 10).toFloat(), footerTop.toFloat(),
            (layout.panelW - 20).toFloat(), 1f, 0.5f, MedicalUiPalette.SUBPANEL_BORDER
        )

        // Left: Pending counter + Keycap hints
        var lx = layout.panelX + 12
        val textY = footerTop + 11
        val pendingText = if (pendingCount > 0) {
            Component.translatable("config.revivemod.pending_changes", pendingCount).string
        } else {
            Component.translatable("config.revivemod.no_pending_changes").string
        }
        val pendingColor = if (pendingCount > 0) MedicalUiPalette.ACCENT_WARN else MedicalUiPalette.TEXT_MUTED
        guiGraphics.drawString(font, pendingText, lx, textY, pendingColor, false)
        lx += font.width(pendingText) + 10

        if (!layout.compactMode && lx + 74 < discardBtnRect.x) {
            MedicalSdfRenderer.drawKeycapPill(
                guiGraphics, font, lx, footerTop + 7,
                "ESC", Component.translatable("config.revivemod.key_back").string, MedicalUiPalette.TEXT_SECONDARY
            )
        }

        // Right Buttons: Discard, Restore Defaults (2-click confirm), Save & Apply
        renderFooterButton(
            guiGraphics, discardBtnRect,
            Component.translatable("config.revivemod.btn.discard").string,
            enabled = pendingCount > 0,
            accent = MedicalUiPalette.TEXT_SECONDARY,
            mouseX = mouseX, mouseY = mouseY
        )

        val confirmingReset = nowNanos < resetConfirmUntilNanos
        renderFooterButton(
            guiGraphics, resetDefaultsBtnRect,
            Component.translatable(
                if (confirmingReset) "config.revivemod.btn.confirm_defaults" else "config.revivemod.btn.restore_defaults"
            ).string,
            enabled = true,
            accent = if (confirmingReset) MedicalUiPalette.ACCENT_CLINICAL else MedicalUiPalette.ACCENT_WARN,
            highlighted = confirmingReset,
            mouseX = mouseX, mouseY = mouseY
        )

        renderFooterButton(
            guiGraphics, saveBtnRect,
            Component.translatable("config.revivemod.btn.save_apply").string,
            enabled = pendingCount > 0,
            accent = MedicalUiPalette.ACCENT_HEAL,
            highlighted = pendingCount > 0,
            mouseX = mouseX, mouseY = mouseY
        )
    }

    private fun renderFooterButton(
        guiGraphics: GuiGraphics,
        rect: Rect,
        label: String,
        enabled: Boolean,
        accent: Int,
        highlighted: Boolean = false,
        mouseX: Int,
        mouseY: Int
    ) {
        val hover = enabled && !presetDropdownOpen && rect.contains(mouseX.toDouble(), mouseY.toDouble())
        val fill = when {
            !enabled -> MedicalUiPalette.withAlpha(MedicalUiPalette.SUBPANEL_BG, 0.55f)
            highlighted && hover -> MedicalUiPalette.withAlpha(accent, 0.42f)
            highlighted -> MedicalUiPalette.withAlpha(accent, 0.28f)
            hover -> MedicalUiPalette.CARD_HOVER_BG
            else -> MedicalUiPalette.SUBPANEL_BG
        }
        val border = when {
            !enabled -> MedicalUiPalette.SUBPANEL_BORDER
            highlighted || hover -> accent
            else -> MedicalUiPalette.CARD_BORDER
        }
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(),
            5f, fill, border, 1f
        )
        val clipped = font.plainSubstrByWidth(label, rect.w - 8)
        guiGraphics.drawString(
            font, clipped,
            rect.x + (rect.w - font.width(clipped)) / 2,
            rect.y + 5,
            if (enabled) MedicalUiPalette.TEXT_PRIMARY else MedicalUiPalette.TEXT_MUTED,
            false
        )
    }

    private fun renderPresetDropdown(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int) {
        if (presetItemRects.isEmpty()) return
        val first = presetItemRects.first().second
        val last = presetItemRects.last().second
        val boxX = first.x - 4
        val boxY = first.y - 4
        val boxW = first.w + 8
        val boxH = (last.y + last.h - first.y) + 8

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, boxX.toFloat(), boxY.toFloat(), boxW.toFloat(), boxH.toFloat(),
            8f, MedicalUiPalette.PANEL_BG, MedicalUiPalette.ACCENT_CLINICAL, 1f
        )

        for ((preset, rect) in presetItemRects) {
            val hover = rect.contains(mouseX.toDouble(), mouseY.toDouble())
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(),
                5f,
                if (hover) MedicalUiPalette.CARD_HOVER_BG else MedicalUiPalette.SUBPANEL_BG,
                if (hover) MedicalUiPalette.ACCENT_HEAL else MedicalUiPalette.SUBPANEL_BORDER,
                1f
            )
            val titleStr = font.plainSubstrByWidth(Component.translatable(preset.titleKey).string, rect.w - 10)
            val descStr = font.plainSubstrByWidth(Component.translatable(preset.descKey).string, rect.w - 10)
            guiGraphics.drawString(font, titleStr, rect.x + 5, rect.y + 4, MedicalUiPalette.TEXT_PRIMARY, false)
            guiGraphics.drawString(font, descStr, rect.x + 5, rect.y + 15, MedicalUiPalette.TEXT_MUTED, false)
        }
    }

    private fun renderRichTooltip(guiGraphics: GuiGraphics, desc: ConfigDescriptor, mouseX: Int, mouseY: Int) {
        val maxTooltipW = minOf(228, (width - 18).coerceAtLeast(130))
        val innerW = maxTooltipW - 14
        val titleLines = font.split(Component.translatable(desc.titleKey), innerW)
        val descLines = font.split(Component.translatable(desc.descKey), innerW)

        val defaultStr = when (val t = desc.valueType) {
            is ConfigValueType.EnumType -> Component.translatable("${t.optionLangPrefix}${desc.defaultValue.toString().lowercase()}").string
            else -> desc.formatValue(desc.defaultValue)
        }
        val rangeStr = desc.formatRange()
        val metaLine = if (rangeStr != null) {
            Component.translatable("config.revivemod.tooltip.meta_range", defaultStr, rangeStr).string
        } else {
            Component.translatable("config.revivemod.tooltip.meta_default", defaultStr).string
        }
        val metaLines = font.split(Component.literal(metaLine), innerW)
        val scopeBadge = Component.translatable(
            if (desc.scope == ConfigScope.CLIENT) "config.revivemod.tooltip.scope_client"
            else "config.revivemod.tooltip.scope_server"
        ).string

        val boxH = 12 + titleLines.size * 10 + 3 + descLines.size * 10 + 5 + metaLines.size * 10 + 13
        var tx = mouseX + 12
        var ty = mouseY + 12
        if (tx + maxTooltipW > width - 6) tx = (mouseX - maxTooltipW - 10).coerceAtLeast(6)
        if (ty + boxH > height - 6) ty = (height - boxH - 6).coerceAtLeast(6)

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, tx.toFloat(), ty.toFloat(), maxTooltipW.toFloat(), boxH.toFloat(),
            7f, 0xF50C1018.toInt(), MedicalUiPalette.PANEL_BORDER, 1f
        )

        var cy = ty + 6
        for (line in titleLines) {
            guiGraphics.drawString(font, line, tx + 7, cy, MedicalUiPalette.TEXT_PRIMARY, false)
            cy += 10
        }
        cy += 3
        for (line in descLines) {
            guiGraphics.drawString(font, line, tx + 7, cy, MedicalUiPalette.TEXT_SECONDARY, false)
            cy += 10
        }
        cy += 4
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, (tx + 7).toFloat(), cy.toFloat(), innerW.toFloat(), 1f, 0.5f, MedicalUiPalette.SUBPANEL_BORDER
        )
        cy += 4
        for (line in metaLines) {
            guiGraphics.drawString(font, line, tx + 7, cy, MedicalUiPalette.TEXT_MUTED, false)
            cy += 10
        }
        val scopeColor = if (desc.scope == ConfigScope.CLIENT) MedicalUiPalette.ACCENT_HEAL else MedicalUiPalette.ACCENT_CLINICAL
        guiGraphics.drawString(font, scopeBadge, tx + 7, cy + 1, scopeColor, false)
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        // 1. Preset dropdown overlay intercepts clicks first
        if (presetDropdownOpen) {
            for ((preset, rect) in presetItemRects) {
                if (rect.contains(mouseX, mouseY)) {
                    commitPendingNumberEdit()
                    draft = preset.applyToDraft(draft)
                    activePresetLabelKey = preset.titleKey
                    presetDropdownOpen = false
                    return true
                }
            }
            presetDropdownOpen = false
            return true
        }

        // 2. Search bar & clear icon
        if (searchQuery.isNotEmpty() && searchClearRect.contains(mouseX, mouseY)) {
            searchQuery = ""
            searchFocused = true
            scrollTarget = 0f
            return true
        }
        if (searchRect.contains(mouseX, mouseY)) {
            commitPendingNumberEdit()
            searchFocused = true
            return true
        }
        searchFocused = false

        // 3. Preset button
        if (canEditServer && presetBtnRect.contains(mouseX, mouseY)) {
            commitPendingNumberEdit()
            presetDropdownOpen = !presetDropdownOpen
            return true
        }

        // 4. Sidebar category clicks
        for ((cat, rect) in categoryRects) {
            if (rect.contains(mouseX, mouseY)) {
                commitPendingNumberEdit()
                activeCategory = cat
                searchQuery = ""
                scrollTarget = 0f
                scrollCurrent = 0f
                return true
            }
        }

        // 5. Footer buttons
        val pendingCount = ConfigCatalog.countPendingChanges(draft, baseline)
        if (pendingCount > 0 && discardBtnRect.contains(mouseX, mouseY)) {
            cancelNumberEdit()
            draft = baseline
            resetConfirmUntilNanos = 0L
            return true
        }
        if (resetDefaultsBtnRect.contains(mouseX, mouseY)) {
            commitPendingNumberEdit()
            val now = System.nanoTime()
            if (now < resetConfirmUntilNanos) {
                resetConfirmUntilNanos = 0L
                draft = if (canEditServer) {
                    ConfigDraft.DEFAULT
                } else {
                    draft.copy(client = ConfigDraft.DEFAULT.client)
                }
                if (canEditServer) {
                    activePresetLabelKey = ReviveConfigPreset.BALANCED_DEFAULT.titleKey
                }
            } else {
                resetConfirmUntilNanos = now + 4_000_000_000L
            }
            return true
        }
        if (pendingCount > 0 && saveBtnRect.contains(mouseX, mouseY)) {
            commitPendingNumberEdit()
            applyAndSaveChanges()
            return true
        }

        // 6. Content rows (inside scissor bounds)
        val clipTop = layout.contentY + 4
        val clipBottom = layout.contentY + layout.contentH - 4
        if (mouseY >= clipTop && mouseY <= clipBottom) {
            for (row in renderedRows) {
                if (!row.editable) continue

                if (row.resetRect != null && row.resetRect.contains(mouseX, mouseY)) {
                    cancelNumberEdit()
                    draft = row.descriptor.write(draft, row.descriptor.defaultValue)
                    return true
                }

                if (row.numberBoxRect != null && row.numberBoxRect.contains(mouseX, mouseY)) {
                    commitPendingNumberEdit()
                    editingNumberKey = row.descriptor.key
                    editingNumberBuffer = formatRawNumberForEdit(row.descriptor, row.descriptor.read(draft))
                    return true
                }

                if (row.sliderTrackRect != null && row.sliderTrackRect.contains(mouseX, mouseY)) {
                    commitPendingNumberEdit()
                    draggingSliderKey = row.descriptor.key
                    draggingSliderTrack = row.sliderTrackRect
                    updateSliderFromMouse(row.descriptor, row.sliderTrackRect, mouseX)
                    return true
                }

                if (row.controlRect.contains(mouseX, mouseY)) {
                    commitPendingNumberEdit()
                    when (val type = row.descriptor.valueType) {
                        is ConfigValueType.BoolType -> {
                            val current = row.descriptor.read(draft) == true
                            draft = row.descriptor.write(draft, !current)
                            return true
                        }
                        is ConfigValueType.EnumType -> {
                            val current = row.descriptor.read(draft).toString()
                            val idx = type.options.indexOf(current).coerceAtLeast(0)
                            val delta = if (button == 1) -1 else 1
                            val nextIdx = (idx + delta + type.options.size) % type.options.size
                            draft = row.descriptor.write(draft, type.options[nextIdx])
                            return true
                        }
                        else -> {}
                    }
                }
            }
        }

        commitPendingNumberEdit()
        return super.mouseClicked(mouseX, mouseY, button)
    }

    override fun mouseDragged(mouseX: Double, mouseY: Double, button: Int, dragX: Double, dragY: Double): Boolean {
        val key = draggingSliderKey
        val track = draggingSliderTrack
        if (key != null && track != null) {
            val desc = ConfigCatalog.byKey[key]
            if (desc != null) {
                updateSliderFromMouse(desc, track, mouseX)
                return true
            }
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY)
    }

    override fun mouseReleased(mouseX: Double, mouseY: Double, button: Int): Boolean {
        draggingSliderKey = null
        draggingSliderTrack = null
        return super.mouseReleased(mouseX, mouseY, button)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (presetDropdownOpen) return true
        if (scrollY != 0.0 && maxScroll > 0f) {
            scrollTarget = (scrollTarget - (scrollY * 26.0).toFloat()).coerceIn(0f, maxScroll)
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    override fun charTyped(codePoint: Char, modifiers: Int): Boolean {
        if (searchFocused) {
            if (!Character.isISOControl(codePoint) && searchQuery.length < 40) {
                searchQuery += codePoint
                scrollTarget = 0f
                return true
            }
        }
        if (editingNumberKey != null) {
            if (codePoint in '0'..'9' || codePoint == '.' || codePoint == ',' || codePoint == '-') {
                if (editingNumberBuffer.length < 12) {
                    editingNumberBuffer += codePoint
                }
                return true
            }
        }
        return super.charTyped(codePoint, modifiers)
    }

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (presetDropdownOpen) {
                presetDropdownOpen = false
                return true
            }
            if (editingNumberKey != null) {
                cancelNumberEdit()
                return true
            }
            if (searchFocused && searchQuery.isNotEmpty()) {
                searchQuery = ""
                scrollTarget = 0f
                return true
            }
            onClose()
            return true
        }

        if (searchFocused) {
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && searchQuery.isNotEmpty()) {
                searchQuery = searchQuery.dropLast(1)
                scrollTarget = 0f
                return true
            }
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                searchFocused = false
                return true
            }
        }

        if (editingNumberKey != null) {
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && editingNumberBuffer.isNotEmpty()) {
                editingNumberBuffer = editingNumberBuffer.dropLast(1)
                return true
            }
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                commitPendingNumberEdit()
                return true
            }
        }

        return super.keyPressed(keyCode, scanCode, modifiers)
    }

    override fun onClose() {
        Minecraft.getInstance().setScreen(parent)
    }

    private fun updateSliderFromMouse(desc: ConfigDescriptor, track: Rect, mouseX: Double) {
        val ratio = ((mouseX - track.x) / track.w.coerceAtLeast(1)).coerceIn(0.0, 1.0)
        when (val type = desc.valueType) {
            is ConfigValueType.IntType -> {
                val raw = type.min + ratio * (type.max - type.min)
                val snapped = ((raw / type.step).roundToInt() * type.step).coerceIn(type.min, type.max)
                draft = desc.write(draft, snapped)
            }
            is ConfigValueType.DoubleType -> {
                val raw = type.min + ratio * (type.max - type.min)
                val snapped = ((raw / type.step).roundToInt() * type.step).coerceIn(type.min, type.max)
                draft = desc.write(draft, snapped)
            }
            else -> {}
        }
    }

    private fun formatRawNumberForEdit(desc: ConfigDescriptor, value: Any): String = when (val t = desc.valueType) {
        is ConfigValueType.IntType -> (value as Number).toInt().toString()
        is ConfigValueType.DoubleType -> "%.${t.decimals}f".format(java.util.Locale.ROOT, (value as Number).toDouble())
        else -> value.toString()
    }

    private fun commitPendingNumberEdit() {
        val key = editingNumberKey ?: return
        val desc = ConfigCatalog.byKey[key]
        if (desc != null && editingNumberBuffer.isNotBlank()) {
            draft = desc.write(draft, editingNumberBuffer)
        }
        editingNumberKey = null
        editingNumberBuffer = ""
    }

    private fun cancelNumberEdit() {
        editingNumberKey = null
        editingNumberBuffer = ""
    }

    private fun applyAndSaveChanges() {
        val clientChanges = ConfigCatalog.countPendingClientChanges(draft, baseline)
        val serverChanges = ConfigCatalog.countPendingServerChanges(draft, baseline)

        if (clientChanges > 0) {
            ReviveClientConfig.applyFromClientConfigData(draft.client)
        }
        if (serverChanges > 0 && canEditServer && inWorld) {
            ClientReviveStateCache.syncedConfig = draft.server
            PacketDistributor.sendToServer(UpdateServerConfigPayload(draft.server))
        }

        baseline = ConfigDraft(
            server = if (canEditServer && inWorld) draft.server else baseline.server,
            client = draft.client
        )
        draft = baseline
        savedBannerUntilNanos = System.nanoTime() + 2_500_000_000L
    }
}
