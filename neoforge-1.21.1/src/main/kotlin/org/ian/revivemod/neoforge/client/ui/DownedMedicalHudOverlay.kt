package org.ian.revivemod.neoforge.client.ui

import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent
import net.neoforged.neoforge.client.gui.VanillaGuiLayers
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.model.ClimbDirection
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.revive.HelperPhase
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.state.QteAttemptOutcome
import org.ian.revivemod.common.state.SelfReviveQteController
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.client.ClientReviveStateCache
import org.ian.revivemod.neoforge.client.ReviveKeyMappings
import org.ian.revivemod.neoforge.config.HudStyle
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import org.ian.revivemod.neoforge.network.SyncReviveSessionPayload
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Minimalist Dark Glass Medical HUD (Phase 4.95):
 * - **Dynamic clearance above Vanilla bars:** uses `maxOf(mc.gui.leftHeight, mc.gui.rightHeight)` so keycaps
 *   and cards NEVER overlap health, armor, absorption, or air bars.
 * - **Icons + Exact Time Deltas (zero confusing abstract `%`):**
 *   - Downed card: compact circular SDF ring (`28px`) + short stage/posture + micro-icons for active timer
 *     slowdown (shield/anchor) and pre-existing trauma max-time reduction (`-Xs`).
 *   - Revive card: circular SDF ring (`36px`) with `50%` checkpoint marker + micro-icons showing exact added
 *     seconds (`+0.6s` hand/tool penalty, `+0.3s` cramped space) ONLY during an active revive.
 * - **Top-priority QTE layer:** registered ABOVE `VanillaGuiLayers.CHAT` in a clean central spot so chat
 *   and hotbar NEVER obscure the Self-Revive skill check.
 * - **Respects `hudStyle`:** `MODERN` renders Dark Glass HUD; `SIMPLE_TEXT` delegates downed/revive text
 *   to the minimal action bar while still rendering the top-layer QTE widget when active.
 */
object DownedMedicalHudOverlay {
    private val LAYER_ID: ResourceLocation = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "downed_medical_hud")
    private val QTE_LAYER_ID: ResourceLocation = ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "self_revive_qte_hud")

    private var lastFrameNanos = 0L
    private var smoothedStageFraction = 1f
    private var smoothedReviveProgress = 0f
    private var smoothedGiveUpProgress = 0f
    private var smoothedClimbProgress = 0f

    fun registerGuiLayers(event: RegisterGuiLayersEvent) {
        event.registerAbove(VanillaGuiLayers.HOTBAR, LAYER_ID, ::renderMainHud)
        // High-priority layer strictly above Chat so Self-Revive QTE is NEVER covered!
        event.registerAbove(VanillaGuiLayers.CHAT, QTE_LAYER_ID, ::renderQteLayer)
    }

    fun reset() {
        lastFrameNanos = 0L
        smoothedStageFraction = 1f
        smoothedReviveProgress = 0f
        smoothedGiveUpProgress = 0f
        smoothedClimbProgress = 0f
    }

    private fun renderQteLayer(guiGraphics: GuiGraphics, deltaTracker: DeltaTracker) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (mc.options.hideGui || player.isSpectator) return

        val nowNanos = System.nanoTime()
        val qte = ClientReviveStateCache.localQteState
        val flashActive = nowNanos < ClientReviveStateCache.localQteFlashUntilNanos &&
            ClientReviveStateCache.localQteFlashOutcome != QteAttemptOutcome.NONE
        if (!qte.active && !flashActive) return

        val renderState = if (qte.active) qte else ClientReviveStateCache.localQteLastSnapshot
        if (renderState.totalStages <= 0) return

        val cursorPos = if (qte.active) {
            ClientReviveStateCache.currentLocalQteCursorPos(nowNanos)
        } else {
            renderState.cursorPos
        }

        val sw = guiGraphics.guiWidth()
        val sh = guiGraphics.guiHeight()
        val qteY = (sh / 2 + 24).coerceAtMost(sh - 108)
        renderSelfReviveQteWidget(
            guiGraphics = guiGraphics,
            font = mc.font,
            centerX = sw / 2,
            y = qteY,
            qte = renderState,
            exactCursorPos = cursorPos,
            flashOutcome = if (flashActive) ClientReviveStateCache.localQteFlashOutcome else QteAttemptOutcome.NONE
        )
    }

    private fun renderMainHud(guiGraphics: GuiGraphics, deltaTracker: DeltaTracker) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (mc.options.hideGui || player.isSpectator) return
        if (ReviveClientConfig.hudStyle.get() == HudStyle.SIMPLE_TEXT) return

        val now = System.nanoTime()
        val dtSec = if (lastFrameNanos == 0L) 0.016f else ((now - lastFrameNanos) / 1_000_000_000.0f).coerceIn(0.0005f, 0.08f)
        lastFrameNanos = now

        val state = player.getReviveState()
        val config = ClientReviveStateCache.syncedConfig
        val font = mc.font
        val sw = guiGraphics.guiWidth()
        val sh = guiGraphics.guiHeight()

        // Dynamic clearance strictly ABOVE health, armor, absorption, air, AND selected-item hotbar name!
        val vanillaBarsHeight = maxOf(mc.gui.leftHeight, mc.gui.rightHeight, 50)
        val downedOffX = ReviveClientConfig.downedHudOffsetX.get()
        val downedOffY = ReviveClientConfig.downedHudOffsetY.get()
        val downedScale = ReviveClientConfig.downedHudScale.get().toFloat().coerceIn(0.6f, 1.5f)
        val centerX = sw / 2 + downedOffX
        val safeTopAboveBars = sh - vanillaBarsHeight - 22 + downedOffY

        val targetSession = ClientReviveStateCache.getSessionByTargetEntityId(player.id)
        val helperSession = ClientReviveStateCache.getSessionForHelperEntityId(player.id)
        val activeSession = targetSession ?: helperSession
        val hasActiveRevive = activeSession != null && !activeSession.removed && activeSession.effectiveHelperCount > 0

        val gameTime = player.level().gameTime
        val partialTick = deltaTracker.getGameTimeDeltaPartialTick(false)

        if (!state.isDowned && !hasActiveRevive) {
            smoothedReviveProgress = 0f
            smoothedGiveUpProgress = 0f
            smoothedClimbProgress = 0f
            if (gameTime < ClientReviveStateCache.reviveSuccessBannerUntilTick) {
                val remaining = (ClientReviveStateCache.reviveSuccessBannerUntilTick - gameTime).toFloat() - partialTick
                val alpha = (remaining / 8f).coerceIn(0f, 1f)
                renderReviveCompleteBadge(guiGraphics, font, centerX, safeTopAboveBars - 26, alpha)
            }
            // Phase 5.8 / 7.5A: Compact Carry widget OR Crosshair Target Prompt with user offset & scale!
            val carryAsCarrier = ClientReviveStateCache.getCarryByCarrierEntityId(player.id)
            if (carryAsCarrier != null && !carryAsCarrier.removed) {
                renderCompactCarrierHud(guiGraphics, font, sw, sh, carryAsCarrier, config)
            } else if (mc.screen == null) {
                renderCrosshairTargetPrompt(guiGraphics, font, mc, player, sw, sh, safeTopAboveBars, config)
            }
            return
        }

        val pose = guiGraphics.pose()
        pose.pushPose()
        if (kotlin.math.abs(downedScale - 1.0f) > 0.005f) {
            pose.translate(centerX.toFloat(), safeTopAboveBars.toFloat(), 0f)
            pose.scale(downedScale, downedScale, 1f)
            pose.translate(-centerX.toFloat(), -safeTopAboveBars.toFloat(), 0f)
        }

        // 1. Brief green `100% Reanimado!` confirmation badge (~1.5s, smooth fade out)
        if (!hasActiveRevive && gameTime < ClientReviveStateCache.reviveSuccessBannerUntilTick) {
            val remaining = (ClientReviveStateCache.reviveSuccessBannerUntilTick - gameTime).toFloat() - partialTick
            val alpha = (remaining / 8f).coerceIn(0f, 1f)
            renderReviveCompleteBadge(guiGraphics, font, centerX, safeTopAboveBars - 26, alpha)
        }

        // 2. Active Revive Ring (with 50% marker + exact +X.Xs penalty icons)
        if (activeSession != null && !activeSession.removed && activeSession.effectiveHelperCount > 0) {
            renderReviveRingHud(
                guiGraphics = guiGraphics,
                font = font,
                centerX = centerX,
                bottomY = safeTopAboveBars,
                session = activeSession,
                isTarget = targetSession != null,
                localPlayerId = player.id,
                dtSec = dtSec
            )
            pose.popPose()
            return
        }

        val carryAsCarried = ClientReviveStateCache.getCarryByCarriedEntityId(player.id)
        // 3. Keycap Pills Row cleanly above vanilla bars & item tooltip (hide ground-only keycaps while being carried)
        val keycapsY = safeTopAboveBars - 16
        val drewKeycaps = if (carryAsCarried == null) {
            renderContextualKeycaps(guiGraphics, font, centerX, keycapsY, state, config)
        } else false

        // 4. Compact Stage Ring Card above keycaps (shows carry mode or inflated life vest badge!)
        val cardBottomY = if (drewKeycaps) keycapsY - 5 else safeTopAboveBars - 2
        val cardTopY = renderStageRingCard(guiGraphics, font, centerX, cardBottomY, state, config, dtSec, carryAsCarried?.mode)

        // 5. Give Up Progress Bar (ONLY visible while holding Give Up key)
        val giveUp = ClientReviveStateCache.localGiveUpState
        if (giveUp.holding) {
            smoothedGiveUpProgress = MedicalSdfRenderer.damp(smoothedGiveUpProgress, giveUp.progress.toFloat(), 18f, dtSec)
            renderGiveUpBar(guiGraphics, font, centerX, cardTopY - 28, smoothedGiveUpProgress, ClientReviveStateCache.localGiveUpNextStage)
        } else {
            smoothedGiveUpProgress = 0f
        }

        // 6. Active Ledge Climb Progress Bar
        val ledge = ClientReviveStateCache.localLedgeClimbState
        if (ledge.active && !ledge.isCancelDropping) {
            smoothedClimbProgress = MedicalSdfRenderer.damp(smoothedClimbProgress, ledge.progress.toFloat(), 18f, dtSec)
            val climbY = if (giveUp.holding) cardTopY - 56 else cardTopY - 28
            renderClimbBar(guiGraphics, font, centerX, climbY, smoothedClimbProgress, ledge.isCommitted, config.climbCommitThreshold.toFloat())
        } else {
            smoothedClimbProgress = 0f
        }
        pose.popPose()
    }

    private fun renderReviveCompleteBadge(
        guiGraphics: GuiGraphics,
        font: Font,
        centerX: Int,
        y: Int,
        alpha: Float
    ) {
        val label = Component.translatable("revivemod.hud.revive_complete").string
        val padX = 9
        val w = 14 + 6 + font.width(label) + padX * 2
        val h = 22
        val x = centerX - w / 2

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 11f,
            MedicalUiPalette.withAlpha(MedicalUiPalette.PANEL_BG, 0.92f * alpha),
            MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_HEAL, 0.90f * alpha), 1f
        )
        MedicalSdfRenderer.drawCheckmarkBadge(
            guiGraphics, x + padX, y + 4, 14,
            MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_HEAL, alpha),
            MedicalUiPalette.withAlpha(MedicalUiPalette.PANEL_BG, alpha)
        )
        guiGraphics.drawString(font, label, x + padX + 19, y + 7, MedicalUiPalette.withAlpha(MedicalUiPalette.TEXT_PRIMARY, alpha), false)
    }

    private fun renderReviveRingHud(
        guiGraphics: GuiGraphics,
        font: Font,
        centerX: Int,
        bottomY: Int,
        session: SyncReviveSessionPayload,
        isTarget: Boolean,
        localPlayerId: Int,
        dtSec: Float
    ) {
        smoothedReviveProgress = MedicalSdfRenderer.damp(smoothedReviveProgress, session.progress.toFloat(), 16f, dtSec)
        val pct = (smoothedReviveProgress * 100f).roundToInt().coerceIn(0, 100)
        val selfSlot = session.slotForEntity(localPlayerId)

        val titleStr = when {
            isTarget -> Component.translatable("revivemod.hud.revive_being_revived").string
            selfSlot?.phase == HelperPhase.APPROACHING -> Component.translatable("revivemod.hud.revive_approaching").string
            else -> Component.translatable("revivemod.hud.revive_helping").string
        }
        val helpers = session.effectiveHelperCount
        val subStr = if (helpers == 1) {
            Component.translatable("revivemod.hud.helper_single").string
        } else {
            Component.translatable("revivemod.hud.helper_multi", helpers).string
        }

        // Exact added seconds penalty pills (ONLY shown during active revive when >= 0.05s!)
        val showHandPen = session.handAddedSeconds >= 0.05 && (session.hasToolPenalty || session.hasNormalItemPenalty)
        val showCrampedPen = session.crampedAddedSeconds >= 0.05 && session.crampedArea
        val handText = if (showHandPen) String.format(Locale.ROOT, "+%.1fs", session.handAddedSeconds) else ""
        val crampedText = if (showCrampedPen) String.format(Locale.ROOT, "+%.1fs", session.crampedAddedSeconds) else ""
        val handPillW = if (showHandPen) 14 + font.width(handText) + 6 else 0
        val crampedPillW = if (showCrampedPen) 14 + font.width(crampedText) + 6 else 0
        val pauseIconW = if (isTarget) 14 else 0
        val row2ExtraW = (if (showHandPen) handPillW + 4 else 0) + (if (showCrampedPen) crampedPillW + 4 else 0)

        val ringDiam = 36f
        val textW = maxOf(font.width(titleStr) + pauseIconW + 4, font.width(subStr) + row2ExtraW)
        val cardW = (ringDiam.toInt() + 18 + textW + 12).coerceAtLeast(144)
        val cardH = 42
        val cardX = centerX - cardW / 2
        val cardY = bottomY - cardH

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, cardX.toFloat(), cardY.toFloat(), cardW.toFloat(), cardH.toFloat(),
            10f, MedicalUiPalette.PANEL_BG, MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_HEAL, 0.55f), 1f
        )

        val ringCx = cardX + 23f
        val ringCy = cardY + cardH * 0.5f
        val showHalfMarker = session.targetStage == DownedStage.LIGHT
        MedicalSdfRenderer.drawRing(
            guiGraphics = guiGraphics,
            centerX = ringCx,
            centerY = ringCy,
            diameter = ringDiam,
            progress = smoothedReviveProgress,
            fillArgb = MedicalUiPalette.ACCENT_HEAL,
            trackArgb = MedicalUiPalette.TRACK_BG,
            bgArgb = MedicalUiPalette.SUBPANEL_BG,
            thicknessRatio = 0.16f,
            markerProgress = if (showHalfMarker) 0.50f else -1f,
            markerArgb = MedicalUiPalette.TEXT_PRIMARY
        )

        val pctStr = "$pct%"
        guiGraphics.drawString(font, pctStr, (ringCx - font.width(pctStr) / 2f).roundToInt(), (ringCy - 4f).roundToInt(), MedicalUiPalette.TEXT_PRIMARY, false)

        val tx = cardX + 47
        guiGraphics.drawString(font, titleStr, tx, cardY + 9, MedicalUiPalette.TEXT_PRIMARY, false)
        if (isTarget) {
            MedicalSdfRenderer.drawPauseIcon(guiGraphics, tx + font.width(titleStr) + 5, cardY + 8, 9, MedicalUiPalette.ACCENT_HEAL)
        }

        guiGraphics.drawString(font, subStr, tx, cardY + 23, MedicalUiPalette.TEXT_SECONDARY, false)

        // Compact icon + exact `+X.Xs` badges on row 2
        var bx = tx + font.width(subStr) + 5
        if (showHandPen) {
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, bx.toFloat(), (cardY + 21).toFloat(), handPillW.toFloat(), 12f,
                4f, MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_WARN, 0.20f),
                MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_WARN, 0.65f), 1f
            )
            MedicalSdfRenderer.drawHandItemIcon(guiGraphics, bx + 3, cardY + 22, 9, session.hasToolPenalty, MedicalUiPalette.ACCENT_WARN)
            guiGraphics.drawString(font, handText, bx + 14, cardY + 23, MedicalUiPalette.ACCENT_WARN, false)
            bx += handPillW + 4
        }
        if (showCrampedPen) {
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, bx.toFloat(), (cardY + 21).toFloat(), crampedPillW.toFloat(), 12f,
                4f, MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_CLINICAL, 0.18f),
                MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_CLINICAL, 0.65f), 1f
            )
            MedicalSdfRenderer.drawCrampedIcon(guiGraphics, bx + 3, cardY + 22, 9, MedicalUiPalette.ACCENT_CLINICAL)
            guiGraphics.drawString(font, crampedText, bx + 14, cardY + 23, MedicalUiPalette.ACCENT_CLINICAL, false)
        }
    }

    /** Renders the compact Stage Ring card and returns its top Y coordinate. */
    private fun renderStageRingCard(
        guiGraphics: GuiGraphics,
        font: Font,
        centerX: Int,
        bottomY: Int,
        state: PlayerReviveState,
        config: ReviveConfigData,
        dtSec: Float,
        carriedMode: org.ian.revivemod.common.carry.CarryMode? = null
    ): Int {
        val maxTicks = state.maxStageTicks.coerceAtLeast(1)
        val rawFraction = (state.remainingStageTicks.toFloat() / maxTicks.toFloat()).coerceIn(0f, 1f)
        smoothedStageFraction = MedicalSdfRenderer.damp(smoothedStageFraction, rawFraction, 12f, dtSec)

        val stageAccent = if (state.timerFrozen) {
            0xFF38BDF8.toInt()
        } else when (state.stage) {
            DownedStage.LIGHT -> MedicalUiPalette.ACCENT_LIGHT_STAGE
            DownedStage.MEDIUM -> MedicalUiPalette.ACCENT_MEDIUM_STAGE
            DownedStage.SEVERE -> MedicalUiPalette.ACCENT_SEVERE_STAGE
            DownedStage.ALIVE -> MedicalUiPalette.ACCENT_HEAL
        }
        val stageLabel = when (state.stage) {
            DownedStage.LIGHT -> Component.translatable("revivemod.hud.stage_light").string
            DownedStage.MEDIUM -> Component.translatable("revivemod.hud.stage_medium").string
            DownedStage.SEVERE -> Component.translatable("revivemod.hud.stage_severe").string
            DownedStage.ALIVE -> ""
        }
        val postureLabel = Component.translatable("revivemod.posture.${state.posture.serializedName}").string
        val subLine = when {
            state.timerFrozen -> "$postureLabel ${Component.translatable("revivemod.command.status.timer_frozen").string}"
            carriedMode != null -> {
                val modeName = Component.translatable("revivemod.carry.mode.${carriedMode.serializedName}").string
                Component.translatable("revivemod.hud.being_carried", modeName).string
            }
            state.lifeVestInflated -> Component.translatable("revivemod.hud.life_vest_inflated").string
            state.isHalfKneeling -> {
                val pct = (state.checkpointProgress * 100.0).roundToInt().coerceIn(50, 100)
                "$postureLabel ($pct%)"
            }
            else -> postureLabel
        }

        // Micro-icons instead of confusing abstract `-30%` text:
        // 1. Emerald shield/anchor icon when survival, carry, or attribute resistance slows down the timer.
        val hasSlowdown = state.activeTimerReduction >= 0.03 ||
            carriedMode == org.ian.revivemod.common.carry.CarryMode.PRINCESS_CARRY
        // 2. Clinical cross icon + exact `-Xs` shaved off max stage duration by pre-existing traumas!
        val traumaPenaltySecs = if (state.traumaDurationReductionApplied >= 0.01) {
            val baseTicks = config.durationTicksFor(state.stage)
            ((baseTicks * state.traumaDurationReductionApplied) / 20.0).roundToInt().coerceAtLeast(1)
        } else 0
        val traumaBadgeText = if (traumaPenaltySecs > 0) "-${traumaPenaltySecs}s" else ""
        val traumaBadgeW = if (traumaPenaltySecs > 0) 11 + font.width(traumaBadgeText) + 5 else 0

        val row1ExtraW = (if (hasSlowdown) 14 else 0) + (if (traumaPenaltySecs > 0) traumaBadgeW + 4 else 0)
        val row1W = font.width(stageLabel) + row1ExtraW
        val row2W = font.width(subLine)

        val ringDiam = 28f
        val cardW = (ringDiam.toInt() + 14 + maxOf(row1W, row2W) + 10).coerceAtLeast(112)
        val cardH = 32
        val cardX = centerX - cardW / 2
        val cardY = bottomY - cardH

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, cardX.toFloat(), cardY.toFloat(), cardW.toFloat(), cardH.toFloat(),
            9f, MedicalUiPalette.PANEL_BG, MedicalUiPalette.withAlpha(stageAccent, 0.50f), 1f
        )

        val ringCx = cardX + 18f
        val ringCy = cardY + cardH * 0.5f
        MedicalSdfRenderer.drawRing(
            guiGraphics = guiGraphics,
            centerX = ringCx,
            centerY = ringCy,
            diameter = ringDiam,
            progress = smoothedStageFraction,
            fillArgb = stageAccent,
            trackArgb = MedicalUiPalette.TRACK_BG,
            bgArgb = MedicalUiPalette.SUBPANEL_BG,
            thicknessRatio = 0.16f
        )

        val secs = ((state.remainingStageTicks + 19) / 20).coerceAtLeast(0)
        val secStr = "${secs}s"
        guiGraphics.drawString(font, secStr, (ringCx - font.width(secStr) / 2f).roundToInt(), (ringCy - 4f).roundToInt(), MedicalUiPalette.TEXT_PRIMARY, false)

        val tx = cardX + 37
        guiGraphics.drawString(font, stageLabel, tx, cardY + 6, stageAccent, false)

        var ix = tx + font.width(stageLabel) + 5
        if (hasSlowdown) {
            MedicalSdfRenderer.drawShieldIcon(guiGraphics, ix, cardY + 5, 9, MedicalUiPalette.ACCENT_HEAL)
            ix += 12
        }
        if (traumaPenaltySecs > 0) {
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, ix.toFloat(), (cardY + 4).toFloat(), traumaBadgeW.toFloat(), 11f,
                3.5f, MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_CLINICAL, 0.20f),
                MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_CLINICAL, 0.65f), 1f
            )
            MedicalSdfRenderer.drawClinicalCross(guiGraphics, ix + 3, cardY + 6, 6, MedicalUiPalette.ACCENT_CLINICAL)
            guiGraphics.drawString(font, traumaBadgeText, ix + 11, cardY + 6, MedicalUiPalette.ACCENT_CLINICAL, false)
        }

        guiGraphics.drawString(font, subLine, tx, cardY + 18, MedicalUiPalette.TEXT_SECONDARY, false)
        return cardY
    }

    private fun renderGiveUpBar(
        guiGraphics: GuiGraphics,
        font: Font,
        centerX: Int,
        y: Int,
        progress: Float,
        nextStage: DownedStage?
    ) {
        val nextLabel = when (nextStage) {
            DownedStage.MEDIUM -> Component.translatable("revivemod.hud.stage_medium").string
            DownedStage.SEVERE -> Component.translatable("revivemod.hud.stage_severe").string
            null -> Component.translatable("revivemod.hud.stage_death").string
            DownedStage.LIGHT, DownedStage.ALIVE -> ""
        }
        val title = Component.translatable("revivemod.hud.give_up_holding", nextLabel).string
        val w = maxOf(148, font.width(title) + 18)
        val h = 22
        val x = centerX - w / 2

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(),
            8f, MedicalUiPalette.PANEL_BG, MedicalUiPalette.ACCENT_CLINICAL, 1f
        )
        guiGraphics.drawString(font, title, x + (w - font.width(title)) / 2, y + 3, MedicalUiPalette.ACCENT_CLINICAL, false)
        MedicalSdfRenderer.drawProgressBar(guiGraphics, (x + 8).toFloat(), (y + 14).toFloat(), (w - 16).toFloat(), 4.5f, progress, MedicalUiPalette.ACCENT_CLINICAL)
    }

    private fun renderClimbBar(
        guiGraphics: GuiGraphics,
        font: Font,
        centerX: Int,
        y: Int,
        progress: Float,
        committed: Boolean,
        commitThreshold: Float
    ) {
        val label = if (committed) {
            Component.translatable("revivemod.hud.climb_committed").string
        } else {
            Component.translatable("revivemod.hud.climb_pulling").string
        }
        val w = 144
        val h = 22
        val x = centerX - w / 2
        val accent = if (committed) MedicalUiPalette.ACCENT_HEAL else MedicalUiPalette.ACCENT_WARN

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(),
            8f, MedicalUiPalette.PANEL_BG, MedicalUiPalette.withAlpha(accent, 0.7f), 1f
        )
        guiGraphics.drawString(font, label, x + (w - font.width(label)) / 2, y + 3, accent, false)
        val barX = (x + 8).toFloat()
        val barW = (w - 16).toFloat()
        MedicalSdfRenderer.drawProgressBar(guiGraphics, barX, (y + 14).toFloat(), barW, 4.5f, progress, accent)
        val notchX = barX + barW * commitThreshold.coerceIn(0.1f, 0.9f)
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, notchX - 0.75f, (y + 13).toFloat(), 1.5f, 6.5f, 0.5f, MedicalUiPalette.TEXT_PRIMARY)
    }

    private fun renderSelfReviveQteWidget(
        guiGraphics: GuiGraphics,
        font: Font,
        centerX: Int,
        y: Int,
        qte: org.ian.revivemod.common.state.SelfReviveQteState,
        exactCursorPos: Double,
        flashOutcome: QteAttemptOutcome
    ) {
        val w = 192
        val h = 40
        val x = centerX - w / 2
        val borderColor = when (flashOutcome) {
            QteAttemptOutcome.HIT_STAGE, QteAttemptOutcome.SUCCESS_REVIVED -> MedicalUiPalette.ACCENT_HEAL
            QteAttemptOutcome.LUCK_SAVED -> MedicalUiPalette.ACCENT_LIGHT_STAGE
            QteAttemptOutcome.FAILED_ESCALATED -> MedicalUiPalette.ACCENT_CLINICAL
            QteAttemptOutcome.NONE -> MedicalUiPalette.ACCENT_WARN
        }
        val panelFill = when (flashOutcome) {
            QteAttemptOutcome.HIT_STAGE, QteAttemptOutcome.SUCCESS_REVIVED ->
                MedicalUiPalette.lerpArgb(MedicalUiPalette.PANEL_BG, MedicalUiPalette.ACCENT_HEAL, 0.16f)
            QteAttemptOutcome.FAILED_ESCALATED ->
                MedicalUiPalette.lerpArgb(MedicalUiPalette.PANEL_BG, MedicalUiPalette.ACCENT_CLINICAL, 0.24f)
            QteAttemptOutcome.LUCK_SAVED ->
                MedicalUiPalette.lerpArgb(MedicalUiPalette.PANEL_BG, MedicalUiPalette.ACCENT_LIGHT_STAGE, 0.16f)
            QteAttemptOutcome.NONE -> MedicalUiPalette.PANEL_BG
        }

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(),
            10f, panelFill, borderColor, 1f
        )

        val keyName = ReviveKeyMappings.REVIVE_KEY.translatedKeyMessage.string
        val title = when (flashOutcome) {
            QteAttemptOutcome.LUCK_SAVED -> Component.translatable("revivemod.hud.qte_luck_saved").string
            QteAttemptOutcome.FAILED_ESCALATED -> Component.translatable("revivemod.hud.qte_failed").string
            else -> Component.translatable("revivemod.hud.qte_title", keyName).string
        }
        val titleColor = when (flashOutcome) {
            QteAttemptOutcome.LUCK_SAVED -> MedicalUiPalette.ACCENT_LIGHT_STAGE
            QteAttemptOutcome.FAILED_ESCALATED -> MedicalUiPalette.ACCENT_CLINICAL
            QteAttemptOutcome.HIT_STAGE, QteAttemptOutcome.SUCCESS_REVIVED -> MedicalUiPalette.ACCENT_HEAL
            QteAttemptOutcome.NONE -> MedicalUiPalette.TEXT_PRIMARY
        }
        guiGraphics.drawString(font, title, x + 10, y + 6, titleColor, false)

        // Stage progress pips on top right
        val pipSize = 6f
        val pipGap = 3f
        val pipsTotalW = qte.totalStages * pipSize + (qte.totalStages - 1) * pipGap
        var px = x + w - 10f - pipsTotalW
        for (i in 0 until qte.totalStages) {
            val done = i < qte.completedStages
            MedicalSdfRenderer.drawRoundedRect(
                guiGraphics, px, (y + 7).toFloat(), pipSize, pipSize, 3f,
                if (done) MedicalUiPalette.ACCENT_HEAL else MedicalUiPalette.TRACK_BG,
                if (done) MedicalUiPalette.ACCENT_HEAL else MedicalUiPalette.CARD_BORDER, 1f
            )
            px += pipSize + pipGap
        }

        // QTE track + emerald target zone + exact monotonic-clock cursor (100% single source of truth!)
        val trackX = (x + 10).toFloat()
        val trackY = (y + 22).toFloat()
        val trackW = (w - 20).toFloat()
        val trackH = 9f
        val trackFill = when (flashOutcome) {
            QteAttemptOutcome.FAILED_ESCALATED -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_CLINICAL, 0.35f)
            QteAttemptOutcome.HIT_STAGE, QteAttemptOutcome.SUCCESS_REVIVED -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_HEAL, 0.28f)
            else -> MedicalUiPalette.TRACK_BG
        }
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, trackX, trackY, trackW, trackH, 4.5f, trackFill, MedicalUiPalette.SUBPANEL_BORDER, 1f)

        val zoneX = trackX + (qte.targetZoneStart.toFloat() * trackW)
        val zoneW = ((qte.targetZoneEnd - qte.targetZoneStart).toFloat() * trackW).coerceAtLeast(6f)
        val zoneFill = when (flashOutcome) {
            QteAttemptOutcome.FAILED_ESCALATED -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_CLINICAL, 0.75f)
            QteAttemptOutcome.HIT_STAGE, QteAttemptOutcome.SUCCESS_REVIVED -> MedicalUiPalette.ACCENT_HEAL
            else -> MedicalUiPalette.withAlpha(MedicalUiPalette.ACCENT_HEAL, 0.85f)
        }
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, zoneX, trackY + 1f, zoneW, trackH - 2f, 3.5f, zoneFill)

        val cursorX = trackX + exactCursorPos.coerceIn(0.0, 1.0).toFloat() * (trackW - 4f)
        val cursorColor = when (flashOutcome) {
            QteAttemptOutcome.FAILED_ESCALATED -> MedicalUiPalette.ACCENT_CLINICAL
            QteAttemptOutcome.HIT_STAGE, QteAttemptOutcome.SUCCESS_REVIVED -> MedicalUiPalette.ACCENT_HEAL
            QteAttemptOutcome.LUCK_SAVED -> MedicalUiPalette.ACCENT_LIGHT_STAGE
            QteAttemptOutcome.NONE -> MedicalUiPalette.TEXT_PRIMARY
        }
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, cursorX, trackY - 2f, 4f, trackH + 4f, 2f, cursorColor)
    }

    private fun renderContextualKeycaps(
        guiGraphics: GuiGraphics,
        font: Font,
        centerX: Int,
        y: Int,
        state: PlayerReviveState,
        config: ReviveConfigData
    ): Boolean {
        data class PillSpec(val key: String, val label: String, val accent: Int)
        val pills = mutableListOf<PillSpec>()

        val rollKey = ReviveKeyMappings.ROLL_KEY.translatedKeyMessage.string
        val reviveKey = ReviveKeyMappings.REVIVE_KEY.translatedKeyMessage.string
        val climbKey = ReviveKeyMappings.CLIMB_KEY.translatedKeyMessage.string
        val giveUpKey = ReviveKeyMappings.GIVE_UP_KEY.translatedKeyMessage.string

        if (state.isHalfKneeling) {
            pills.add(PillSpec(reviveKey, Component.translatable("revivemod.hud.key_stand_up").string, MedicalUiPalette.ACCENT_HEAL))
            pills.add(PillSpec(rollKey, Component.translatable("revivemod.hud.key_lie_down").string, MedicalUiPalette.TEXT_PRIMARY))
        } else {
            // Evaluate Turn Over availability continuously every frame (post-fall preview on initial knockdown,
            // strictly requiring !isRolling && cooldownTicks <= 0 so it reappears immediately after every turn!)
            val previewState = state.copy(fall = org.ian.revivemod.common.model.FallTransitionState.NONE)
            val canRoll = state.isDowned &&
                !state.isRolling &&
                state.roll.cooldownTicks <= 0 &&
                DownedStateMachine.canRoll(previewState, config, hasSpaceToExitCramped = ClientReviveStateCache.canExitCrampedNow)
            if (canRoll) {
                val labelKey = if (state.isCramped) "revivemod.hud.key_exit_cramped" else "revivemod.hud.key_turn_over"
                pills.add(PillSpec(rollKey, Component.translatable(labelKey).string, MedicalUiPalette.TEXT_PRIMARY))
            }

            if (ClientReviveStateCache.canInflateLifeVestNow) {
                pills.add(PillSpec(reviveKey, Component.translatable("revivemod.hud.key_inflate_vest").string, MedicalUiPalette.ACCENT_WARN))
            }

            val availDir = ClientReviveStateCache.availableLedgeDirection
            if (availDir != null && !ClientReviveStateCache.localLedgeClimbState.active) {
                val dirName = when (availDir) {
                    ClimbDirection.FORWARD -> Component.translatable("revivemod.climb.dir.forward").string
                    ClimbDirection.LEFT -> Component.translatable("revivemod.climb.dir.left").string
                    ClimbDirection.RIGHT -> Component.translatable("revivemod.climb.dir.right").string
                }
                pills.add(PillSpec(climbKey, Component.translatable("revivemod.hud.key_climb_dir", dirName).string, MedicalUiPalette.ACCENT_WARN))
            }

            if (!ClientReviveStateCache.canInflateLifeVestNow &&
                !ClientReviveStateCache.localQteState.active &&
                SelfReviveQteController.isEligible(previewState, config, ClientReviveStateCache.localIsSoloWorld)
            ) {
                pills.add(PillSpec(reviveKey, Component.translatable("revivemod.hud.key_self_revive").string, MedicalUiPalette.ACCENT_HEAL))
            }
        }

        if (config.enableGiveUp && !ClientReviveStateCache.localQteState.active) {
            pills.add(PillSpec(giveUpKey, Component.translatable("revivemod.hud.key_give_up").string, MedicalUiPalette.ACCENT_CLINICAL))
        }

        if (pills.isEmpty()) return false

        val gap = 5
        val widths = pills.map { pill ->
            val kw = (font.width(pill.key) + 8).coerceAtLeast(16)
            kw + 5 + font.width(pill.label) + 8
        }
        val totalW = widths.sum() + (pills.size - 1) * gap
        var curX = centerX - totalW / 2
        for (pill in pills) {
            val drawnW = MedicalSdfRenderer.drawKeycapPill(guiGraphics, font, curX, y, pill.key, pill.label, pill.accent)
            curX += drawnW + gap
        }
        return true
    }

    /**
     * Phase 5.8: Compact, unobtrusive Carry widget anchored in the lower-right corner (well outside
     * the center crosshair!), showing short mode label, compact keycap hints, tactical status, and
     * the throw charge bar ONLY while actively holding `Shift + C`.
     */
    private fun renderCompactCarrierHud(
        guiGraphics: GuiGraphics,
        font: Font,
        screenW: Int,
        screenH: Int,
        session: org.ian.revivemod.neoforge.network.SyncCarrySessionPayload,
        config: ReviveConfigData
    ) {
        val dropKey = ReviveKeyMappings.CARRY_KEY.translatedKeyMessage.string
        val swapKey = ReviveKeyMappings.CARRY_SWAP_KEY.translatedKeyMessage.string
        val modeLabel = Component.translatable("revivemod.carry.mode.${session.mode.serializedName}").string
        val canSwap = session.targetKind != org.ian.revivemod.common.carry.CarryTargetKind.CORPSE

        val hasTacticalSub = session.stabilizing || session.stabilizeBonus >= 0.01 || session.coopActive || session.coopAssistProgress >= 0.01
        val subText = when {
            session.coopActive || session.coopAssistProgress >= 0.01 -> {
                val pct = (session.coopAssistProgress * 100.0).roundToInt().coerceIn(0, 100)
                Component.translatable("revivemod.hud.carry_coop_assist", pct).string
            }
            session.stabilizing || session.stabilizeBonus >= 0.01 -> {
                val pct = (session.stabilizeBonus * 100.0).roundToInt().coerceIn(0, 75)
                Component.translatable("revivemod.hud.carry_stabilizing", pct).string
            }
            else -> ""
        }

        val dropHint = "[$dropKey] ${Component.translatable("revivemod.hud.key_carry_drop").string}"
        val throwHint = if (config.enableCarryThrow) "[Shift+$dropKey] ${Component.translatable("revivemod.hud.key_carry_throw").string}" else ""
        val swapHint = if (canSwap) "[$swapKey] ${Component.translatable("revivemod.hud.key_carry_swap").string}" else ""
        val hintsLine = listOf(dropHint, throwHint, swapHint).filter { it.isNotEmpty() }.joinToString("  ")

        val chargingThrow = ClientReviveStateCache.localChargingThrow
        val contentW = maxOf(
            font.width(modeLabel) + 14,
            font.width(hintsLine),
            if (hasTacticalSub) font.width(subText) else 0
        )
        val cardW = (contentW + 14).coerceAtLeast(108)
        var cardH = 26
        if (hasTacticalSub) cardH += 10
        if (chargingThrow) cardH += 10

        val targetOffX = ReviveClientConfig.targetHudOffsetX.get()
        val targetOffY = ReviveClientConfig.targetHudOffsetY.get()
        val targetScale = ReviveClientConfig.targetHudScale.get().toFloat().coerceIn(0.6f, 1.5f)
        val cardX = screenW - cardW - 10 + targetOffX
        val cardY = screenH - cardH - 10 + targetOffY
        val pose = guiGraphics.pose()
        pose.pushPose()
        if (kotlin.math.abs(targetScale - 1.0f) > 0.005f) {
            val ax = (cardX + cardW).toFloat()
            val ay = (cardY + cardH).toFloat()
            pose.translate(ax, ay, 0f)
            pose.scale(targetScale, targetScale, 1f)
            pose.translate(-ax, -ay, 0f)
        }
        val accent = when {
            chargingThrow -> MedicalUiPalette.ACCENT_WARN
            session.stabilizing || session.coopActive -> MedicalUiPalette.ACCENT_HEAL
            session.mode == org.ian.revivemod.common.carry.CarryMode.PRINCESS_CARRY -> MedicalUiPalette.ACCENT_HEAL
            else -> MedicalUiPalette.ACCENT_WARN
        }

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, cardX.toFloat(), cardY.toFloat(), cardW.toFloat(), cardH.toFloat(),
            7f, MedicalUiPalette.PANEL_BG, MedicalUiPalette.withAlpha(accent, 0.55f), 1f
        )

        var cy = cardY + 5
        MedicalSdfRenderer.drawRoundedRect(guiGraphics, (cardX + 7).toFloat(), (cy + 1).toFloat(), 4f, 6f, 2f, accent)
        guiGraphics.drawString(font, modeLabel, cardX + 14, cy, MedicalUiPalette.TEXT_PRIMARY, false)
        cy += 11

        if (hasTacticalSub) {
            guiGraphics.drawString(font, subText, cardX + 7, cy, MedicalUiPalette.ACCENT_HEAL, false)
            cy += 10
        }

        guiGraphics.drawString(font, hintsLine, cardX + 7, cy, MedicalUiPalette.TEXT_SECONDARY, false)
        cy += 10

        if (chargingThrow) {
            MedicalSdfRenderer.drawProgressBar(
                guiGraphics, (cardX + 7).toFloat(), (cy + 1).toFloat(), (cardW - 14).toFloat(), 4f,
                ClientReviveStateCache.localThrowCharge, MedicalUiPalette.ACCENT_WARN
            )
        }
        pose.popPose()
    }

    /**
     * Phase 5.8 / 7.5A: Contextual target prompt anchored cleanly above the hotbar item-name area
     * using unified server-matching reach (`ScaleAwareMetrics.effectiveReviveReach` / `effectiveCarryReach`
     * / `effectiveCorpseInspectReach`, never inflated by Creative block reach!).
     */
    private fun renderCrosshairTargetPrompt(
        guiGraphics: GuiGraphics,
        font: Font,
        mc: Minecraft,
        localPlayer: net.minecraft.world.entity.player.Player,
        screenW: Int,
        screenH: Int,
        safeTopAboveBars: Int,
        config: ReviveConfigData
    ) {
        val hit = mc.hitResult as? net.minecraft.world.phys.EntityHitResult ?: return
        val target = hit.entity
        if (target.id == localPlayer.id || !target.isAlive) return
        val dist = localPlayer.distanceTo(target).toDouble()
        val localScale = org.ian.revivemod.neoforge.physics.DownedPhysicsHelper.entityScaleOf(localPlayer)
        val targetScale = org.ian.revivemod.neoforge.physics.DownedPhysicsHelper.entityScaleOf(target)
        val effReviveRange = org.ian.revivemod.common.math.ScaleAwareMetrics.effectiveReviveReach(
            config, localScale, targetScale, isServerValidation = false
        )
        val effCarryRange = org.ian.revivemod.common.math.ScaleAwareMetrics.effectiveCarryReach(
            localScale, targetScale, config, isServerValidation = false
        )
        val effCorpseRange = org.ian.revivemod.common.math.ScaleAwareMetrics.effectiveCorpseInspectReach(
            localScale, targetScale, config
        )
        if (dist > maxOf(effReviveRange, effCarryRange, effCorpseRange)) return
        if (ClientReviveStateCache.getCarryByCarriedEntityId(target.id) != null) return

        val carryKey = ReviveKeyMappings.CARRY_KEY.translatedKeyMessage.string
        val reviveKey = ReviveKeyMappings.REVIVE_KEY.translatedKeyMessage.string

        val badgeText: String
        val badgeColor: Int
        val nameText: String
        val actions: MutableList<String> = mutableListOf()
        val canCarryScale = org.ian.revivemod.common.math.ScaleAwareMetrics.canCarryByScale(localScale, targetScale, config)

        when (target) {
            is org.ian.revivemod.neoforge.entity.PlayerCorpseEntity -> {
                badgeText = Component.translatable("revivemod.hud.target_dead").string
                badgeColor = MedicalUiPalette.ACCENT_CLINICAL
                nameText = target.ownerName.ifBlank { "Player" }
                if (dist <= effCorpseRange) {
                    actions.add("[RMB] ${Component.translatable("revivemod.hud.key_inspect_corpse").string}")
                }
                if (config.enableCarrySystem && canCarryScale && dist <= effCarryRange) {
                    actions.add("[$carryKey] ${Component.translatable("revivemod.hud.key_carry_short").string}")
                }
            }

            is org.ian.revivemod.neoforge.entity.OfflineDownedEntity -> {
                if (!target.downedStage.isDowned) return
                badgeText = stageLabelFor(target.downedStage)
                badgeColor = stageAccentFor(target.downedStage)
                nameText = target.ownerName.ifBlank { "Offline" }
                if (dist <= effReviveRange) {
                    actions.add("[$reviveKey] ${Component.translatable("revivemod.hud.key_revive_short").string}")
                }
                if (config.enableCarrySystem && canCarryScale && dist <= effCarryRange) {
                    actions.add("[$carryKey] ${Component.translatable("revivemod.hud.key_carry_short").string}")
                }
            }

            is net.minecraft.world.entity.player.Player -> {
                val st = target.getReviveState()
                if (!st.isDowned) return
                badgeText = stageLabelFor(st.stage)
                badgeColor = stageAccentFor(st.stage)
                nameText = target.gameProfile.name
                if (dist <= effReviveRange) {
                    actions.add("[$reviveKey] ${Component.translatable("revivemod.hud.key_revive_short").string}")
                }
                if (config.enableCarrySystem && canCarryScale && dist <= effCarryRange) {
                    actions.add("[$carryKey] ${Component.translatable("revivemod.hud.key_carry_short").string}")
                }
            }

            else -> return
        }

        if (actions.isEmpty()) return
        val actionLine = actions.joinToString("  ·  ")
        val badgeW = font.width(badgeText) + 8
        val headerW = badgeW + 5 + font.width(nameText)
        val boxW = maxOf(headerW, font.width(actionLine)) + 14
        val boxH = 26
        val targetOffX = ReviveClientConfig.targetHudOffsetX.get()
        val targetOffY = ReviveClientConfig.targetHudOffsetY.get()
        val targetScaleVal = ReviveClientConfig.targetHudScale.get().toFloat().coerceIn(0.6f, 1.5f)
        val bx = screenW / 2 - boxW / 2 + targetOffX
        val by = safeTopAboveBars - boxH - 4 + targetOffY

        val pose = guiGraphics.pose()
        pose.pushPose()
        if (kotlin.math.abs(targetScaleVal - 1.0f) > 0.005f) {
            val cx = (bx + boxW * 0.5f)
            val cy = (by + boxH * 0.5f)
            pose.translate(cx, cy, 0f)
            pose.scale(targetScaleVal, targetScaleVal, 1f)
            pose.translate(-cx, -cy, 0f)
        }

        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, bx.toFloat(), by.toFloat(), boxW.toFloat(), boxH.toFloat(),
            7f, MedicalUiPalette.withAlpha(MedicalUiPalette.PANEL_BG, 0.86f),
            MedicalUiPalette.withAlpha(badgeColor, 0.50f), 1f
        )

        val hx = bx + (boxW - headerW) / 2
        MedicalSdfRenderer.drawRoundedRect(
            guiGraphics, hx.toFloat(), (by + 4).toFloat(), badgeW.toFloat(), 10f,
            3f, MedicalUiPalette.withAlpha(badgeColor, 0.22f), MedicalUiPalette.withAlpha(badgeColor, 0.70f), 1f
        )
        guiGraphics.drawString(font, badgeText, hx + 4, by + 5, badgeColor, false)
        guiGraphics.drawString(font, nameText, hx + badgeW + 5, by + 5, MedicalUiPalette.TEXT_PRIMARY, false)
        guiGraphics.drawString(font, actionLine, bx + (boxW - font.width(actionLine)) / 2, by + 16, MedicalUiPalette.TEXT_SECONDARY, false)
        pose.popPose()
    }

    private fun stageLabelFor(stage: DownedStage): String = when (stage) {
        DownedStage.LIGHT -> Component.translatable("revivemod.hud.stage_light").string
        DownedStage.MEDIUM -> Component.translatable("revivemod.hud.stage_medium").string
        DownedStage.SEVERE -> Component.translatable("revivemod.hud.stage_severe").string
        DownedStage.ALIVE -> ""
    }

    private fun stageAccentFor(stage: DownedStage): Int = when (stage) {
        DownedStage.LIGHT -> MedicalUiPalette.ACCENT_LIGHT_STAGE
        DownedStage.MEDIUM -> MedicalUiPalette.ACCENT_MEDIUM_STAGE
        DownedStage.SEVERE -> MedicalUiPalette.ACCENT_SEVERE_STAGE
        DownedStage.ALIVE -> MedicalUiPalette.ACCENT_HEAL
    }
}
