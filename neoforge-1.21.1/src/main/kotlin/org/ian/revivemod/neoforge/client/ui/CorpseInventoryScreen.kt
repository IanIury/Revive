package org.ian.revivemod.neoforge.client.ui

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.InventoryMenu
import net.neoforged.neoforge.network.PacketDistributor
import org.ian.revivemod.common.corpse.CorpseStructuredLayout
import org.ian.revivemod.common.corpse.DecompositionStage
import org.ian.revivemod.common.forensics.AutopsyDegradationTier
import org.ian.revivemod.common.forensics.AutopsyReportBuilder
import org.ian.revivemod.common.forensics.ForensicDetailLevel
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.neoforge.api.ReviveForensicsApi
import org.ian.revivemod.neoforge.client.ClientReviveStateCache
import org.ian.revivemod.neoforge.compat.CuriosCorpseCompat
import org.ian.revivemod.neoforge.menu.CorpseContainerMenu
import org.ian.revivemod.neoforge.network.CorpseTransferAllPayload
import org.ian.revivemod.neoforge.network.CorpseViewModePayload
import kotlin.math.roundToInt

/**
 * Structured Dark Glass Medical corpse loot & forensic autopsy screen (Phase 5.95):
 * - Blur-free `renderBackground` (`MedicalUiPalette.OVERLAY_BG` only)
 * - Left: Armor (4) + Offhand (1) + Progressive Autopsy Report Card (`AutopsyReportBuilder`)
 * - Center: Corpse Main (3x9) + Hotbar (1x9) [or Extras tab when overflow exists] + Player Inventory + `"Pegar Tudo"`
 * - Right expandable drawer: Curios (2x6) — button visible ONLY when Curios is loaded AND corpse holds Curios items
 */
class CorpseInventoryScreen(
    menu: CorpseContainerMenu,
    playerInv: Inventory,
    title: Component
) : AbstractContainerScreen<CorpseContainerMenu>(menu, playerInv, title) {

    private var transferBtnX = 0
    private var transferBtnY = 0
    private var transferBtnW = 72
    private var transferBtnH = 14

    private var curiosBtnX = 0
    private var curiosBtnY = 0
    private var curiosBtnW = 42
    private var curiosBtnH = 17

    private var extrasBtnX = 0
    private var extrasBtnY = 0
    private var extrasBtnW = 44
    private var extrasBtnH = 13

    init {
        this.imageWidth = 348
        this.imageHeight = 214
    }

    override fun init() {
        super.init()
        val extraDrawerW = if (menu.curiosDrawerOpen && canShowCuriosToggle()) 54 else 0
        val desiredLeft = if (extraDrawerW > 0 && (this.width - this.imageWidth) / 2 + this.imageWidth + extraDrawerW > this.width - 2) {
            ((this.width - (this.imageWidth + extraDrawerW)) / 2).coerceAtLeast(2)
        } else {
            ((this.width - this.imageWidth) / 2).coerceAtLeast(2)
        }
        this.leftPos = desiredLeft
        this.topPos = ((this.height - this.imageHeight) / 2).coerceAtLeast(2)

        transferBtnW = 72
        transferBtnH = 14
        transferBtnX = leftPos + 262
        transferBtnY = topPos + 111

        curiosBtnW = 42
        curiosBtnH = 17
        curiosBtnX = leftPos + 114
        curiosBtnY = topPos + 29

        extrasBtnW = 44
        extrasBtnH = 13
        extrasBtnX = leftPos + 244
        extrasBtnY = topPos + 9
    }

    private fun canShowCuriosToggle(): Boolean =
        CuriosCorpseCompat.isCuriosLoaded() && (menu.corpseEntity?.hasCuriosStored == true)

    private fun canShowExtrasToggle(): Boolean =
        menu.corpseEntity?.hasExtraDropsStored == true

    override fun renderBackground(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        guiGraphics.fill(0, 0, this.width, this.height, MedicalUiPalette.OVERLAY_BG)
        renderBg(guiGraphics, partialTick, mouseX, mouseY)
    }

    override fun renderBg(guiGraphics: GuiGraphics, partialTick: Float, mouseX: Int, mouseY: Int) {
        val x = leftPos
        val y = topPos
        val corpse = menu.corpseEntity

        // 1. Main Dark Glass Panel
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, x.toFloat(), y.toFloat(), imageWidth.toFloat(), imageHeight.toFloat(),
            MedicalUiPalette.PANEL_RADIUS, MedicalUiPalette.PANEL_BG, MedicalUiPalette.PANEL_BORDER, 1f
        )

        // 2. Top Header: Clinical cross + Corpse owner name + Item count badge
        val ownerName = corpse?.ownerName?.ifBlank { "Player" } ?: "Player"
        val headerTitle = Component.translatable("screen.revivemod.corpse.title", ownerName).string
        MedicalSdfRenderer.drawClinicalCross(guiGraphics, x + 12, y + 11, 8, MedicalUiPalette.ACCENT_CLINICAL)
        guiGraphics.drawString(font, headerTitle, x + 24, y + 11, MedicalUiPalette.TEXT_PRIMARY, false)

        val itemCount = corpse?.storedItemCount ?: 0
        val countLabel = Component.translatable("screen.revivemod.corpse.items_count", itemCount).string
        val countW = font.width(countLabel) + 10
        val countX = x + imageWidth - 12 - countW
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, countX.toFloat(), (y + 9).toFloat(), countW.toFloat(), 13f,
            4f, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        guiGraphics.drawString(font, countLabel, countX + 5, y + 12, MedicalUiPalette.TEXT_SECONDARY, false)

        // Optional Extras tab toggle button (ONLY when corpse actually holds extra drops!)
        if (canShowExtrasToggle()) {
            extrasBtnX = countX - extrasBtnW - 6
            extrasBtnY = y + 9
            val hover = mouseX in extrasBtnX..(extrasBtnX + extrasBtnW) && mouseY in extrasBtnY..(extrasBtnY + extrasBtnH)
            val active = menu.showExtrasTab
            val fill = when {
                active -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_MEDIUM_STAGE, 0.32f)
                hover -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_MEDIUM_STAGE, 0.20f)
                else -> MedicalUiPalette.SUBPANEL_BG
            }
            val border = if (active) MedicalUiPalette.ACCENT_MEDIUM_STAGE else MedicalUiPalette.SUBPANEL_BORDER
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, extrasBtnX.toFloat(), extrasBtnY.toFloat(), extrasBtnW.toFloat(), extrasBtnH.toFloat(),
                4f, fill, border, 1f
            )
            val label = Component.translatable("screen.revivemod.corpse.tab_extras").string
            guiGraphics.drawString(
                font, label,
                extrasBtnX + (extrasBtnW - font.width(label)) / 2,
                extrasBtnY + 3,
                MedicalUiPalette.TEXT_PRIMARY,
                false
            )
        }

        // 3. Left Top Equipment Strip: Armor (4) + Offhand (1) + Optional Curios Toggle
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, (x + 10).toFloat(), (y + 26).toFloat(), 150f, 24f,
            6f, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        val armorSprites = listOf(
            InventoryMenu.EMPTY_ARMOR_SLOT_HELMET,
            InventoryMenu.EMPTY_ARMOR_SLOT_CHESTPLATE,
            InventoryMenu.EMPTY_ARMOR_SLOT_LEGGINGS,
            InventoryMenu.EMPTY_ARMOR_SLOT_BOOTS
        )
        for (i in 0 until CorpseStructuredLayout.ARMOR_COUNT) {
            val sx = x + CorpseContainerMenu.ARMOR_X + i * 18 - 1
            val sy = y + CorpseContainerMenu.ARMOR_Y - 1
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, sx.toFloat(), sy.toFloat(), 18f, 18f,
                3f, MedicalUiPalette.CARD_BG, MedicalUiPalette.CARD_BORDER, 1f
            )
            if (!menu.slots[i].hasItem()) {
                drawBlockAtlasIcon(guiGraphics, armorSprites[i], sx + 1, sy + 1)
            }
        }
        // Offhand well (official Minecraft shield slot icon, exact 1px centering inside 18x18 well)
        val ox = x + CorpseContainerMenu.OFFHAND_X - 1
        val oy = y + CorpseContainerMenu.ARMOR_Y - 1
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, ox.toFloat(), oy.toFloat(), 18f, 18f,
            3f, MedicalUiPalette.CARD_BG, MedicalUiPalette.CARD_BORDER, 1f
        )
        if (!menu.slots[4].hasItem()) {
            drawBlockAtlasIcon(guiGraphics, InventoryMenu.EMPTY_ARMOR_SLOT_SHIELD, ox + 1, oy + 1)
        }

        // Optional Curios Drawer Toggle button (ONLY when Curios is loaded AND corpse has Curios items!)
        if (canShowCuriosToggle()) {
            val hover = mouseX in curiosBtnX..(curiosBtnX + curiosBtnW) && mouseY in curiosBtnY..(curiosBtnY + curiosBtnH)
            val open = menu.curiosDrawerOpen
            val fill = when {
                open -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_LIGHT_STAGE, 0.30f)
                hover -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_LIGHT_STAGE, 0.18f)
                else -> MedicalUiPalette.CARD_BG
            }
            val border = if (open) MedicalUiPalette.ACCENT_LIGHT_STAGE else MedicalUiPalette.CARD_BORDER
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, curiosBtnX.toFloat(), curiosBtnY.toFloat(), curiosBtnW.toFloat(), curiosBtnH.toFloat(),
                4f, fill, border, 1f
            )
            val label = Component.translatable("screen.revivemod.corpse.curios_btn").string
            guiGraphics.drawString(
                font, label,
                curiosBtnX + (curiosBtnW - font.width(label)) / 2,
                curiosBtnY + 5,
                MedicalUiPalette.TEXT_PRIMARY,
                false
            )
        }

        // 4. Left Autopsy & Forensic Report Card
        renderAutopsyPanel(guiGraphics, x + 10, y + 54, 150, 150)

        // 5. Center Corpse Grid (Main 3x9 + Hotbar 1x9, OR Extras 19 slots)
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, (x + 167).toFloat(), (y + 26).toFloat(), 171f, 82f,
            7f, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )
        if (!menu.showExtrasTab) {
            for (row in 0 until 3) {
                for (col in 0 until 9) {
                    drawSlotWell(guiGraphics, x + CorpseContainerMenu.CORPSE_GRID_X + col * 18 - 1, y + CorpseContainerMenu.CORPSE_MAIN_Y + row * 18 - 1)
                }
            }
            val selectedHotbar = corpse?.selectedHotbarSlot ?: -1
            for (col in 0 until 9) {
                val sx = x + CorpseContainerMenu.CORPSE_GRID_X + col * 18 - 1
                val sy = y + CorpseContainerMenu.CORPSE_HOTBAR_Y - 1
                if (col == selectedHotbar) {
                    MedicalSdfRenderer.drawRoundedRect(
                        guiGraphics, sx.toFloat(), sy.toFloat(), 18f, 18f,
                        3f,
                        MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_CLINICAL, 0.16f),
                        MedicalUiPalette.ACCENT_CLINICAL,
                        1.8f
                    )
                } else {
                    drawSlotWell(guiGraphics, sx, sy)
                }
            }
        } else {
            for (i in 0 until CorpseStructuredLayout.EXTRA_COUNT) {
                val row = i / 9
                val col = i % 9
                drawSlotWell(guiGraphics, x + CorpseContainerMenu.CORPSE_GRID_X + col * 18 - 1, y + CorpseContainerMenu.CORPSE_MAIN_Y + row * 18 - 1)
            }
        }

        // 6. Player Inventory Header + `"Pegar Tudo"` Button
        val invLabel = Component.translatable("container.inventory").string
        guiGraphics.drawString(font, invLabel, x + 172, y + 114, MedicalUiPalette.TEXT_SECONDARY, false)

        val btnHover = mouseX in transferBtnX..(transferBtnX + transferBtnW) && mouseY in transferBtnY..(transferBtnY + transferBtnH)
        val btnFill = if (btnHover) MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_HEAL, 0.35f)
        else MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_HEAL, 0.20f)
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, transferBtnX.toFloat(), transferBtnY.toFloat(), transferBtnW.toFloat(), transferBtnH.toFloat(),
            5f, btnFill, MedicalUiPalette.ACCENT_HEAL, 1f
        )
        val transferLabel = Component.translatable("screen.revivemod.corpse.transfer_all").string
        guiGraphics.drawString(
            font, transferLabel,
            transferBtnX + (transferBtnW - font.width(transferLabel)) / 2,
            transferBtnY + 3,
            MedicalUiPalette.TEXT_PRIMARY,
            false
        )

        // 7. Player 3x9 + 1x9 Hotbar Wells
        for (row in 0 until 3) {
            for (col in 0 until 9) {
                drawSlotWell(guiGraphics, x + CorpseContainerMenu.PLAYER_INV_X + col * 18 - 1, y + CorpseContainerMenu.PLAYER_INV_Y + row * 18 - 1)
            }
        }
        for (col in 0 until 9) {
            drawSlotWell(guiGraphics, x + CorpseContainerMenu.PLAYER_INV_X + col * 18 - 1, y + CorpseContainerMenu.PLAYER_HOTBAR_Y - 1)
        }

        // 8. Expandable Curios Side Drawer (right wing)
        if (menu.curiosDrawerOpen && canShowCuriosToggle()) {
            val dx = x + imageWidth + 2
            val dy = y + 26
            val dw = 50
            val dh = 132
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, dx.toFloat(), dy.toFloat(), dw.toFloat(), dh.toFloat(),
                MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.PANEL_BG, MedicalUiPalette.PANEL_BORDER, 1f
            )
            val drawerTitle = Component.translatable("screen.revivemod.corpse.curios_btn").string
            guiGraphics.drawString(font, drawerTitle, dx + (dw - font.width(drawerTitle)) / 2, dy + 5, MedicalUiPalette.ACCENT_LIGHT_STAGE, false)
            for (i in 0 until CorpseStructuredLayout.CURIOS_COUNT) {
                val row = i / 2
                val col = i % 2
                val sx = x + CorpseContainerMenu.CURIOS_DRAWER_X + col * 18 - 1
                val sy = y + CorpseContainerMenu.CURIOS_DRAWER_Y + row * 18 - 1
                drawSlotWell(guiGraphics, sx, sy)
                val menuIdx = 60 + i
                if (menuIdx < menu.slots.size && !menu.slots[menuIdx].hasItem()) {
                    val slotId = corpse?.getSyncedCuriosSlotId(i)
                    val curioSprite = if (slotId != null) CuriosCorpseCompat.getCuriosSlotIcon(slotId) else null
                    if (curioSprite != null) {
                        drawBlockAtlasIcon(guiGraphics, curioSprite, sx + 1, sy + 1)
                    }
                }
            }
        }
    }

    private fun drawBlockAtlasIcon(guiGraphics: GuiGraphics, spriteId: ResourceLocation, sx: Int, sy: Int) {
        val atlas = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS)
        val sprite = atlas.apply(spriteId)
        if (sprite.contents().name().path != "missingno") {
            guiGraphics.blit(sx, sy, 0, 16, 16, sprite)
        }
    }

    private fun drawSlotWell(guiGraphics: GuiGraphics, sx: Int, sy: Int) {
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, sx.toFloat(), sy.toFloat(), 18f, 18f,
            3f, MedicalUiPalette.CARD_BG, MedicalUiPalette.CARD_BORDER, 1f
        )
    }

    private fun renderAutopsyPanel(guiGraphics: GuiGraphics, px: Int, py: Int, pw: Int, ph: Int) {
        val corpse = menu.corpseEntity

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, px.toFloat(), py.toFloat(), pw.toFloat(), ph.toFloat(),
            MedicalUiPalette.SUBPANEL_RADIUS, MedicalUiPalette.SUBPANEL_BG, MedicalUiPalette.SUBPANEL_BORDER, 1f
        )

        guiGraphics.enableScissor(px + 5, py + 5, px + pw - 5, py + ph - 5)
        var cy = py + 8
        val innerX = px + 8
        val innerW = pw - 16

        // 1. Report Header
        val reportTitle = Component.translatable("screen.revivemod.corpse.report_title").string
        guiGraphics.drawString(font, reportTitle, innerX, cy, MedicalUiPalette.TEXT_PRIMARY, false)
        cy += 12

        // 2. Decomposition Stage Progress
        val syncedCfg = ClientReviveStateCache.syncedConfig
        val stage = corpse?.decompositionStage ?: DecompositionStage.FRESH
        val decompProgress = if (corpse != null) {
            org.ian.revivemod.common.corpse.CorpseLifecycleManager.resolveDecompositionProgress(corpse.corpseAgeTicks, syncedCfg)
        } else {
            0.0
        }
        val stageColor = when (stage) {
            DecompositionStage.FRESH -> MedicalUiPalette.ACCENT_HEAL
            DecompositionStage.EARLY -> MedicalUiPalette.ACCENT_LIGHT_STAGE
            DecompositionStage.ADVANCED -> MedicalUiPalette.ACCENT_MEDIUM_STAGE
            DecompositionStage.DECAYED -> MedicalUiPalette.ACCENT_CLINICAL
            DecompositionStage.SKELETON -> MedicalUiPalette.TEXT_SECONDARY
        }
        val pct = (decompProgress * 100.0).roundToInt().coerceIn(0, 100)
        val stageText = font.plainSubstrByWidth(
            "${Component.translatable("revivemod.corpse.decomp.${stage.name.lowercase()}").string} ($pct%)",
            innerW
        )
        guiGraphics.drawString(font, stageText, innerX, cy, stageColor, false)
        cy += 10
        MedicalSdfRenderer.drawProgressBar(
            guiGraphics, innerX.toFloat(), cy.toFloat(), innerW.toFloat(), 4f,
            decompProgress.toFloat().coerceIn(0f, 1f), stageColor
        )
        cy += 9

        // 3. Build progressive Forensic Autopsy Report (respecting corpseAutopsyDetailLevel + decomposition!)
        val detailLevel = syncedCfg.corpseAutopsyDetailLevel
        if (detailLevel == ForensicDetailLevel.NONE) {
            val hidden = Component.translatable("revivemod.autopsy.hidden").string
            for (line in font.split(Component.literal(hidden), innerW)) {
                if (cy + 9 > py + ph - 6) break
                guiGraphics.drawString(font, line, innerX, cy, MedicalUiPalette.TEXT_MUTED, false)
                cy += 10
            }
            guiGraphics.disableScissor()
            return
        }

        val syncedForensics = corpse?.let { ClientReviveStateCache.getCorpseForensics(it.id) }
        val apiExtras = buildList {
            if (corpse != null) {
                addAll(ReviveForensicsApi.get().collectExtraEvidence(corpse, detailLevel))
            }
            if (syncedForensics != null) {
                addAll(syncedForensics.contextualLines)
            }
        }.distinct()

        val report = AutopsyReportBuilder.build(
            events = corpse?.forensicEvents ?: emptyList(),
            fallbackPrimaryWeapon = corpse?.primaryWeaponClass ?: org.ian.revivemod.common.forensics.ForensicWeaponClass.UNKNOWN,
            fallbackIncidentLog = corpse?.incidentLog ?: DownedIncidentLog.EMPTY,
            decompositionProgress = decompProgress,
            detailLevel = detailLevel,
            embeddedArrows = corpse?.embeddedProjectiles ?: emptyList(),
            externalExtraEvidence = apiExtras,
            hasDogTag = corpse?.hasDogTag == true
        )

        // Phase 7.5A: Dog Tag identity preservation even at >= 75% skeletal decomposition
        if (report.dogTagPreservedIdentity && corpse != null && cy + 10 <= py + ph - 6) {
            val tagLine = Component.translatable("revivemod.autopsy.dog_tag_id", corpse.ownerName.ifBlank { "Player" }).string
            for (line in font.split(Component.literal(tagLine), innerW)) {
                if (cy + 9 > py + ph - 6) break
                guiGraphics.drawString(font, line, innerX, cy, MedicalUiPalette.ACCENT_HEAL, false)
                cy += 10
            }
        }

        // Degradation status notice when >= 50%
        if (report.degradationTier == AutopsyDegradationTier.MODERATELY_DEGRADED) {
            val note = Component.translatable("revivemod.autopsy.degraded_moderate").string
            guiGraphics.drawString(font, note, innerX, cy, MedicalUiPalette.ACCENT_MEDIUM_STAGE, false)
            cy += 10
        } else if (report.degradationTier == AutopsyDegradationTier.SKELETAL_ONLY) {
            val note = Component.translatable("revivemod.autopsy.degraded_skeletal").string
            guiGraphics.drawString(font, note, innerX, cy, MedicalUiPalette.TEXT_SECONDARY, false)
            cy += 10
        }

        // Primary Forensic Cause
        val causeHeader = Component.translatable("screen.revivemod.corpse.death_cause").string
        guiGraphics.drawString(font, causeHeader, innerX, cy, MedicalUiPalette.TEXT_MUTED, false)
        cy += 10

        val causeDisplay = when {
            report.primaryInconclusive -> Component.translatable("revivemod.autopsy.inconclusive").string
            !report.primaryCustomCauseLangKey.isNullOrBlank() -> {
                val customText = Component.translatable(report.primaryCustomCauseLangKey!!).string
                val actorText = report.killerDisplay
                if (!actorText.isNullOrBlank()) "$customText ($actorText)" else customText
            }
            report.primaryWeaponClass != org.ian.revivemod.common.forensics.ForensicWeaponClass.UNKNOWN -> {
                val weaponText = Component.translatable(report.primaryWeaponClass.langKey).string
                val actorText = report.killerDisplay
                if (!actorText.isNullOrBlank()) "$weaponText ($actorText)" else weaponText
            }
            else -> corpse?.deathCauseSummary?.ifBlank { null }
                ?: Component.translatable("revivemod.corpse.cause_unknown").string
        }
        val causeColor = if (report.primaryInconclusive) MedicalUiPalette.TEXT_MUTED else MedicalUiPalette.TEXT_PRIMARY
        for (line in font.split(Component.literal(causeDisplay), innerW)) {
            if (cy + 9 > py + ph - 6) break
            guiGraphics.drawString(font, line, innerX, cy, causeColor, false)
            cy += 10
        }

        // Embedded projectile evidence
        if (report.embeddedArrowCount > 0 && cy + 10 <= py + ph - 6) {
            val arrowLine = Component.translatable("revivemod.autopsy.embedded_arrows", report.embeddedArrowCount).string
            guiGraphics.drawString(font, arrowLine, innerX, cy, MedicalUiPalette.ACCENT_LIGHT_STAGE, false)
            cy += 10
        }
        // Body moved clue (comparing current corpse position vs persisted originalDeathPos from on-demand payload)
        if (corpse != null && syncedForensics != null && report.degradationTier != AutopsyDegradationTier.SKELETAL_ONLY && cy + 10 <= py + ph - 6) {
            val currentDim = corpse.level().dimension().location().toString()
            val dx = corpse.x - syncedForensics.originalDeathX
            val dy = corpse.y - syncedForensics.originalDeathY
            val dz = corpse.z - syncedForensics.originalDeathZ
            val distSq = dx * dx + dy * dy + dz * dz
            val movedAcrossDim = syncedForensics.originalDeathDim.isNotBlank() && syncedForensics.originalDeathDim != currentDim
            if (movedAcrossDim || distSq >= 4.0) {
                val movedLine = Component.translatable("revivemod.autopsy.body_moved").string
                for (line in font.split(Component.literal(movedLine), innerW)) {
                    if (cy + 9 > py + ph - 6) break
                    guiGraphics.drawString(font, line, innerX, cy, MedicalUiPalette.ACCENT_MEDIUM_STAGE, false)
                    cy += 10
                }
            }
        }
        cy += 3

        // Forensic Timeline Entries
        if (report.timeline.isNotEmpty() && cy + 14 <= py + ph - 6) {
            val timelineHeader = Component.translatable("screen.revivemod.corpse.timeline").string
            guiGraphics.drawString(font, timelineHeader, innerX, cy, MedicalUiPalette.TEXT_MUTED, false)
            cy += 10

            for (entry in report.timeline) {
                val stagePrefix = when (entry.stageKey.lowercase()) {
                    "downed" -> Component.translatable("revivemod.autopsy.stage_downed").string
                    "medium" -> Component.translatable("revivemod.autopsy.stage_medium").string
                    "severe" -> Component.translatable("revivemod.autopsy.stage_severe").string
                    else -> Component.translatable("revivemod.autopsy.stage_killed").string
                }
                val body = when {
                    entry.inconclusive -> Component.translatable("revivemod.autopsy.inconclusive").string
                    entry.specialMarker == DownedIncidentLog.TIME_EXPIRED_MARKER -> Component.translatable("revivemod.chat.hover.time_expired").string
                    entry.specialMarker == DownedIncidentLog.GIVE_UP_MARKER -> Component.translatable("revivemod.chat.hover.give_up").string
                    entry.specialMarker == DownedIncidentLog.QTE_FAILED_MARKER -> Component.translatable("revivemod.chat.hover.qte_failed").string
                    !entry.customCauseLangKey.isNullOrBlank() -> {
                        val c = Component.translatable(entry.customCauseLangKey!!).string
                        if (!entry.actorDisplay.isNullOrBlank()) "$c (${entry.actorDisplay})" else c
                    }
                    entry.weaponClass != org.ian.revivemod.common.forensics.ForensicWeaponClass.UNKNOWN -> {
                        val w = Component.translatable(entry.weaponClass.langKey).string
                        if (!entry.actorDisplay.isNullOrBlank()) "$w (${entry.actorDisplay})" else w
                    }
                    !entry.actorDisplay.isNullOrBlank() -> entry.actorDisplay!!
                    else -> Component.translatable("revivemod.corpse.cause_unknown").string
                }
                val color = if (entry.inconclusive) MedicalUiPalette.TEXT_MUTED else when (entry.stageKey.lowercase()) {
                    "downed" -> MedicalUiPalette.ACCENT_LIGHT_STAGE
                    "medium" -> MedicalUiPalette.ACCENT_MEDIUM_STAGE
                    "severe" -> MedicalUiPalette.ACCENT_CLINICAL
                    else -> MedicalUiPalette.TEXT_PRIMARY
                }
                for (line in font.split(Component.literal("$stagePrefix: $body"), innerW)) {
                    if (cy + 9 > py + ph - 6) break
                    guiGraphics.drawString(font, line, innerX, cy, color, false)
                    cy += 10
                }
            }
        }

        // External Investigation mod extra evidence (API hook!)
        if (report.extraEvidence.isNotEmpty() && cy + 10 <= py + ph - 6) {
            for (extra in report.extraEvidence) {
                for (line in font.split(Component.literal(extra), innerW)) {
                    if (cy + 9 > py + ph - 6) break
                    guiGraphics.drawString(font, line, innerX, cy, MedicalUiPalette.ACCENT_HEAL, false)
                    cy += 10
                }
            }
        }

        guiGraphics.disableScissor()
    }

    override fun renderLabels(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int) {
        // Rendered inside renderBg with pixel-snapped Dark Glass styling
    }

    override fun render(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        super.render(guiGraphics, mouseX, mouseY, partialTick)
        renderTooltip(guiGraphics, mouseX, mouseY)
    }

    override fun hasClickedOutside(mouseX: Double, mouseY: Double, guiLeft: Int, guiTop: Int, mouseButton: Int): Boolean {
        if (menu.curiosDrawerOpen && canShowCuriosToggle()) {
            val dx = guiLeft + imageWidth + 2
            val dy = guiTop + 26
            if (mouseX >= dx && mouseX <= dx + 50 && mouseY >= dy && mouseY <= dy + 132) {
                return false
            }
        }
        return super.hasClickedOutside(mouseX, mouseY, guiLeft, guiTop, mouseButton)
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button == 0) {
            if (mouseX >= transferBtnX && mouseX <= transferBtnX + transferBtnW &&
                mouseY >= transferBtnY && mouseY <= transferBtnY + transferBtnH
            ) {
                PacketDistributor.sendToServer(CorpseTransferAllPayload(menu.containerId))
                return true
            }
            if (canShowCuriosToggle() &&
                mouseX >= curiosBtnX && mouseX <= curiosBtnX + curiosBtnW &&
                mouseY >= curiosBtnY && mouseY <= curiosBtnY + curiosBtnH
            ) {
                val nextOpen = !menu.curiosDrawerOpen
                menu.applyViewMode(nextOpen, menu.showExtrasTab)
                PacketDistributor.sendToServer(CorpseViewModePayload(menu.containerId, nextOpen, menu.showExtrasTab))
                return true
            }
            if (canShowExtrasToggle() &&
                mouseX >= extrasBtnX && mouseX <= extrasBtnX + extrasBtnW &&
                mouseY >= extrasBtnY && mouseY <= extrasBtnY + extrasBtnH
            ) {
                val nextExtras = !menu.showExtrasTab
                menu.applyViewMode(menu.curiosDrawerOpen, nextExtras)
                PacketDistributor.sendToServer(CorpseViewModePayload(menu.containerId, menu.curiosDrawerOpen, nextExtras))
                return true
            }
        }
        return super.mouseClicked(mouseX, mouseY, button)
    }
}
