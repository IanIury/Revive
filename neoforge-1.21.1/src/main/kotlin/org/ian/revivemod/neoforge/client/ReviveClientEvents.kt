package org.ian.revivemod.neoforge.client

import net.minecraft.ChatFormatting
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.PauseScreen
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.EntityHitResult
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.InputEvent
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent
import net.neoforged.neoforge.client.event.ScreenEvent
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent
import net.neoforged.neoforge.event.tick.PlayerTickEvent
import net.neoforged.neoforge.network.PacketDistributor
import org.lwjgl.glfw.GLFW
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.ClimbDirection
import org.ian.revivemod.common.model.ClimbState
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.revive.HelperPhase
import org.ian.revivemod.common.state.BackCrawlController
import org.ian.revivemod.common.state.BackCrawlState
import org.ian.revivemod.common.state.DownedMovementCalculator
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.state.DownedWaterController
import org.ian.revivemod.common.state.GiveUpController
import org.ian.revivemod.common.state.GiveUpState
import org.ian.revivemod.common.state.LedgeClimbController
import org.ian.revivemod.common.state.LedgeClimbState
import org.ian.revivemod.common.state.ProneCrawlController
import org.ian.revivemod.common.state.ProneCrawlState
import org.ian.revivemod.common.state.QteAttemptOutcome
import org.ian.revivemod.common.state.SelfReviveQteController
import org.ian.revivemod.common.state.SelfReviveQteState
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.attribute.getDownedClimbSpeedMultiplier
import org.ian.revivemod.neoforge.attribute.getDownedCrawlSpeedMultiplier
import org.ian.revivemod.neoforge.attribute.getPlayerLuckValue
import org.ian.revivemod.neoforge.attribute.getSelfReviveWindowBonus
import org.ian.revivemod.neoforge.client.rig.ArticulatedPlayerRigRenderer
import org.ian.revivemod.neoforge.client.ui.DownedMedicalHudOverlay
import org.ian.revivemod.neoforge.config.HudStyle
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.network.CancelRevivePayload
import org.ian.revivemod.neoforge.network.CarryActionPayload
import org.ian.revivemod.neoforge.network.CarryClientAction
import org.ian.revivemod.neoforge.network.CarryCoopAssistPayload
import org.ian.revivemod.neoforge.network.CarryStabilizePayload
import org.ian.revivemod.neoforge.network.CarryThrowPayload
import org.ian.revivemod.neoforge.network.DropToGroundPayload
import org.ian.revivemod.neoforge.network.GiveUpHoldPayload
import org.ian.revivemod.neoforge.network.QteClientAction
import org.ian.revivemod.neoforge.network.RequestRollPayload
import org.ian.revivemod.neoforge.network.ReviveInteractPayload
import org.ian.revivemod.neoforge.network.SelfReviveAttemptPayload
import org.ian.revivemod.neoforge.network.SelfReviveQteResultPayload
import org.ian.revivemod.neoforge.network.SelfStandupPayload
import org.ian.revivemod.neoforge.network.SyncLedgeClimbPayload
import org.ian.revivemod.neoforge.network.SyncTightTurnPayload
import org.ian.revivemod.neoforge.network.UpdateProneYawPayload
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.ian.revivemod.neoforge.sound.ReviveSounds
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Client-only event listeners handling:
 * - Downed movement input capture (preserving vanilla Y/Levitation/Slime/Piston/Knockback physics!)
 * - Suppressing Shift crouch pose while downed (and using Shift/R to drop back from HALF_KNEELING)
 * - Smooth `PRONE` mouse-yaw following with safe 45° hitbox check
 * - Locked revive helper movement with 0-delay instant cancel and zero 0% progress flicker
 * - Stabilized 1-block climb prediction + `HALF_KNEELING` slow self-standup
 * - Discrete Action Bar HUD + subtle audio cue for active timer slowdown bonuses
 */
object ReviveClientEvents {
    private var showingActionBar = false
    private var hudTickCounter = 0
    private var activeReviveTargetEntityId: Int? = null
    private var cancelCooldownTicks = 0
    private var lastSentProneYaw: Double = Double.NaN
    private var proneYawSyncTick = 0
    private var selfStandupActive = false
    private var giveUpHoldSent = false
    private var reductionCueTick = 0
    private var climbSyncCounter = 0
    private var lastQtePressSentNanos = 0L
    private var carryStabilizeSent = false
    private var activeCoopAssistTargetId: Int? = null
    private var carryKeyWasDown = false
    private var requireCarryKeyReleaseBeforeThrow = false
    private var carryThrowHoldTicks = 0
    private var localWasCarried = false
    private var lastSafeClientCarrierPos: net.minecraft.world.phys.Vec3? = null

    private val modOwnedKeyMappings: List<KeyMapping> by lazy {
        listOf(
            ReviveKeyMappings.ROLL_KEY,
            ReviveKeyMappings.REVIVE_KEY,
            ReviveKeyMappings.CLIMB_KEY,
            ReviveKeyMappings.INSPECT_TRAUMA_KEY,
            ReviveKeyMappings.GIVE_UP_KEY,
            ReviveKeyMappings.CARRY_KEY,
            ReviveKeyMappings.CARRY_SWAP_KEY
        )
    }

    /**
     * Phase 4.98 priority key consumer (`EventPriority.HIGHEST`):
     * - Consumes/silences conflicting `KeyMapping`s from other mods sharing keys with our active downed actions
     *   (and silences blocked categories such as ParCool, Combat Roll, Better Combat, Crawl, Dodge).
     * - Captures exact monotonic-clock `clientCursorPos` at the instant the Self-Revive QTE key is pressed!
     */
    fun onKeyInput(event: InputEvent.Key) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val state = player.getReviveState()
        if (!state.isDowned || mc.screen != null) return

        val keyCode = event.key
        val scanCode = event.scanCode

        // 1. Silence conflicting mod categories configured in `blockedKeybindCategoriesWhileDowned`
        silenceBlockedModKeyMappings(mc)

        // 2. If active Self-Revive QTE is running, handle exact-frame monotonic keypress immediately!
        // Phase 5.5 definitive fix: compare `event.key` DIRECTLY against REVIVE_KEY's bound GLFW keycode
        // (and `matches(keyCode, scanCode)` + Spacebar) WITHOUT relying on `consumeClick()`!
        val qte = ClientReviveStateCache.localQteState
        val acceptSpace = ClientReviveStateCache.syncedConfig.selfReviveQteAcceptSpace
        val boundReviveKey = ReviveKeyMappings.REVIVE_KEY.key
        val matchesReviveDirect = (boundReviveKey.type == com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM &&
            boundReviveKey.value == keyCode) ||
            (boundReviveKey.type == com.mojang.blaze3d.platform.InputConstants.Type.SCANCODE &&
                boundReviveKey.value == scanCode) ||
            ReviveKeyMappings.REVIVE_KEY.matches(keyCode, scanCode)
        val isQteHitKey = matchesReviveDirect || (acceptSpace && keyCode == GLFW.GLFW_KEY_SPACE)
        if (qte.active && event.action == GLFW.GLFW_PRESS && isQteHitKey) {
            val nowNanos = System.nanoTime()
            if (nowNanos - lastQtePressSentNanos >= 80_000_000L) {
                lastQtePressSentNanos = nowNanos
                val exactCursorPos = ClientReviveStateCache.currentLocalQteCursorPos(nowNanos)
                PacketDistributor.sendToServer(SelfReviveAttemptPayload(QteClientAction.PRESS, exactCursorPos))
            }
            suppressConflictingKeys(mc, keyCode, scanCode, excludeSelf = false)
            while (ReviveKeyMappings.REVIVE_KEY.consumeClick()) { /* consumed */ }
            if (acceptSpace && keyCode == GLFW.GLFW_KEY_SPACE) {
                mc.options.keyJump.isDown = false
                while (mc.options.keyJump.consumeClick()) { /* consumed */ }
                ReviveKeyMappings.CLIMB_KEY.isDown = false
                while (ReviveKeyMappings.CLIMB_KEY.consumeClick()) { /* consumed */ }
            }
            return
        }

        // 3. If pressed key matches any active ReviveMod downed action, suppress any OTHER mod's KeyMapping sharing it!
        // Skip CLIMB_KEY suppression while in water so SPACE (keyJump) continues floating/ascending smoothly!
        val matchesOurAction = ReviveKeyMappings.ROLL_KEY.matches(keyCode, scanCode) ||
            (!player.isInWater && ReviveKeyMappings.CLIMB_KEY.matches(keyCode, scanCode)) ||
            ReviveKeyMappings.GIVE_UP_KEY.matches(keyCode, scanCode) ||
            ReviveKeyMappings.REVIVE_KEY.matches(keyCode, scanCode)

        if (matchesOurAction && (event.action == GLFW.GLFW_PRESS || event.action == GLFW.GLFW_REPEAT)) {
            suppressConflictingKeys(mc, keyCode, scanCode, excludeSelf = true)
        }
    }

    /**
     * Phase 4.98 (`EventPriority.HIGHEST`): During an active Self-Revive QTE, blocks accidental opening of
     * non-essential GUIs (Inventory, modded menus), allowing only Pause (`ESC`) and Chat screens.
     */
    fun onScreenOpening(event: ScreenEvent.Opening) {
        val newScreen = event.newScreen ?: return
        if (!ClientReviveStateCache.localQteState.active) return
        if (newScreen is PauseScreen || newScreen is ChatScreen) return
        event.isCanceled = true
    }

    private fun silenceBlockedModKeyMappings(mc: Minecraft) {
        val blockedPatterns = ReviveClientConfig.blockedKeybindCategoriesWhileDowned.get()
        if (blockedPatterns.isEmpty()) return
        for (km in mc.options.keyMappings) {
            if (km in modOwnedKeyMappings) continue
            val cat = km.category
            if (blockedPatterns.any { pat -> cat.contains(pat, ignoreCase = true) }) {
                km.isDown = false
                while (km.consumeClick()) { /* drain */ }
            }
        }
    }

    private fun suppressConflictingKeys(mc: Minecraft, keyCode: Int, scanCode: Int, excludeSelf: Boolean) {
        for (km in mc.options.keyMappings) {
            if (excludeSelf && km in modOwnedKeyMappings) continue
            if (km.matches(keyCode, scanCode)) {
                km.isDown = false
                while (km.consumeClick()) { /* prevent other mod from firing or opening GUI */ }
            }
        }
    }

    fun onMovementInputUpdate(event: MovementInputUpdateEvent) {
        val player = event.entity
        val state = player.getReviveState()
        val mc = Minecraft.getInstance()

        // 1. Helper locked in active revive session -> instant 0-delay cancel on any movement/combat input
        if (!state.isDowned) {
            ClientReviveStateCache.lastDesiredMoveX = 0.0
            ClientReviveStateCache.lastDesiredMoveZ = 0.0
            ClientReviveStateCache.lastForwardImpulse = 0.0

            // Block sprinting if player suffers from SEVERE LEGS / fracture trauma or carries in PIGGYBACK
            val carryAsCarrier = ClientReviveStateCache.getCarryByCarrierEntityId(player.id)
            val carryBlocksSprint = carryAsCarrier != null &&
                (carryAsCarrier.mode == org.ian.revivemod.common.carry.CarryMode.PIGGYBACK ||
                    !ClientReviveStateCache.syncedConfig.carryPrincessAllowSprint)
            if (state.resolvedActiveTraumas().blocksSprint() || carryBlocksSprint) {
                player.isSprinting = false
                mc.options.keySprint.isDown = false
            }

            val helperSession = ClientReviveStateCache.getSessionForHelperEntityId(player.id)
            if (activeReviveTargetEntityId != null || helperSession != null) {
                val holdingRevive = mc.screen == null && (mc.options.keyUse.isDown || ReviveKeyMappings.REVIVE_KEY.isDown)
                val pressedMove = event.input.forwardImpulse != 0f || event.input.leftImpulse != 0f
                val pressedCancelAction = event.input.jumping || event.input.shiftKeyDown || mc.options.keyAttack.isDown

                if (!holdingRevive || pressedMove || pressedCancelAction) {
                    cancelLocalReviveImmediately(player.id)
                    return
                }

                event.input.forwardImpulse = 0f
                event.input.leftImpulse = 0f
                event.input.jumping = false
                player.isSprinting = false
            }
            return
        }

        // 2. Downed player being carried: suppress local movement drift completely
        if (ClientReviveStateCache.getCarryByCarriedEntityId(player.id) != null) {
            ClientReviveStateCache.lastDesiredMoveX = 0.0
            ClientReviveStateCache.lastDesiredMoveZ = 0.0
            ClientReviveStateCache.lastForwardImpulse = 0.0
            event.input.jumping = false
            event.input.shiftKeyDown = false
            event.input.forwardImpulse = 0f
            event.input.leftImpulse = 0f
            player.isSprinting = false
            player.isShiftKeyDown = false
            return
        }

        // 2b. Downed player: in HALF_KNEELING, pressing Shift drops back to ground (0%)
        if (state.isHalfKneeling && event.input.shiftKeyDown) {
            PacketDistributor.sendToServer(DropToGroundPayload)
        }

        val forward = event.input.forwardImpulse.toDouble()
        val left = event.input.leftImpulse.toDouble()
        val yawRad = Math.toRadians(player.yRot.toDouble())
        val sinYaw = sin(yawRad)
        val cosYaw = cos(yawRad)

        ClientReviveStateCache.lastForwardImpulse = forward
        ClientReviveStateCache.lastDesiredMoveX = left * cosYaw - forward * sinYaw
        ClientReviveStateCache.lastDesiredMoveZ = left * sinYaw + forward * cosYaw
        ClientReviveStateCache.lastWaterHoldingUp = event.input.jumping || mc.options.keyJump.isDown || isClimbKeyHeld(mc)
        ClientReviveStateCache.lastWaterHoldingDown = event.input.shiftKeyDown || mc.options.keyShift.isDown

        // Block jump, sprint, and Shift crouch offset (prevents leg/torso detachment!)
        event.input.jumping = false
        event.input.shiftKeyDown = false
        event.input.forwardImpulse = 0f
        event.input.leftImpulse = 0f
        player.isSprinting = false
        player.isShiftKeyDown = false
    }

    fun onClientPlayerTickPost(event: PlayerTickEvent.Post) {
        val player = event.entity as? LocalPlayer ?: return
        val state = player.getReviveState()

        DownedPhysicsHelper.syncPoseAndDimensions(player, state.isDowned)

        if (!player.isAlive || player.isSpectator) {
            ClientReviveStateCache.localClimbState = ClimbState.IDLE
            ClientReviveStateCache.localLedgeClimbState = LedgeClimbState.IDLE
            ClientReviveStateCache.availableLedgeDirection = null
            ClientReviveStateCache.localBackCrawlState = BackCrawlState.IDLE
            ClientReviveStateCache.localProneCrawlState = ProneCrawlState.IDLE
            return
        }

        // Helper locked in active revive: smoothly glide to server-authoritative slot (or stay locked IN_PLACE_SAFE!)
        if (!state.isDowned) {
            ClientReviveStateCache.localClimbState = ClimbState.IDLE
            ClientReviveStateCache.localLedgeClimbState = LedgeClimbState.IDLE
            ClientReviveStateCache.availableLedgeDirection = null
            ClientReviveStateCache.localBackCrawlState = BackCrawlState.IDLE
            ClientReviveStateCache.localProneCrawlState = ProneCrawlState.IDLE
            val helperSession = ClientReviveStateCache.getSessionForHelperEntityId(player.id)
            if (helperSession != null && !helperSession.removed) {
                val slot = helperSession.slotForEntity(player.id)
                if (slot != null) {
                    if (slot.inPlaceSafe) {
                        DownedPhysicsHelper.lockHelperInPlaceFacing(player, slot.slotYaw)
                    } else {
                        DownedPhysicsHelper.guideHelperTowardCoordinates(player, slot.slotX, slot.slotZ, slot.slotYaw)
                    }
                }
            }

            // Phase 5.8 / 5.9: Immediate post-movement carried hitbox sync + scale-aware PRINCESS_CARRY wide doorway check on client!
            val carryAsCarrier = ClientReviveStateCache.getCarryByCarrierEntityId(player.id)
            if (carryAsCarrier != null && !carryAsCarrier.removed) {
                val cfg = ClientReviveStateCache.syncedConfig
                val carriedEntity = player.level().getEntity(carryAsCarrier.carriedEntityId)
                val carrierScale = DownedPhysicsHelper.entityScaleOf(player)
                val carriedScale = if (carriedEntity != null) DownedPhysicsHelper.entityScaleOf(carriedEntity) else 1.0
                if (cfg.princessCarryWideCollision &&
                    carryAsCarrier.mode == org.ian.revivemod.common.carry.CarryMode.PRINCESS_CARRY &&
                    carryAsCarrier.pickupProgress >= 0.99
                ) {
                    val fwd = Vec3d.fromYawDegrees(player.yRot.toDouble())
                    val rgt = fwd.horizontalRight()
                    val lat = 0.62 * carriedScale
                    val cx = player.x + fwd.x * (0.34 * carrierScale)
                    val cz = player.z + fwd.z * (0.34 * carrierScale)
                    val y0 = player.y + 0.65 * carrierScale
                    val y1 = player.y + 1.50 * carrierScale
                    val lBox = net.minecraft.world.phys.AABB(cx - rgt.x * lat - 0.16, y0, cz - rgt.z * lat - 0.16, cx - rgt.x * lat + 0.16, y1, cz - rgt.z * lat + 0.16)
                    val rBox = net.minecraft.world.phys.AABB(cx + rgt.x * lat - 0.16, y0, cz + rgt.z * lat - 0.16, cx + rgt.x * lat + 0.16, y1, cz + rgt.z * lat + 0.16)
                    if (!player.level().noCollision(player, lBox) && !player.level().noCollision(player, rBox)) {
                        val prev = lastSafeClientCarrierPos
                        if (prev != null) {
                            player.setPos(prev.x, player.y, prev.z)
                            player.setDeltaMovement(0.0, player.deltaMovement.y, 0.0)
                        }
                    } else {
                        lastSafeClientCarrierPos = player.position()
                    }
                } else {
                    lastSafeClientCarrierPos = player.position()
                }
                if (carriedEntity != null && carriedEntity.isAlive) {
                    val prevAnchor = org.ian.revivemod.common.carry.CarryManager.computeCarriedAnchor(
                        carrierX = player.xo,
                        carrierY = player.yo,
                        carrierZ = player.zo,
                        carrierYawDegrees = player.yBodyRotO.toDouble(),
                        mode = carryAsCarrier.mode,
                        previousMode = carryAsCarrier.previousMode,
                        swapProgress = carryAsCarrier.swapProgress,
                        pickupProgress = carryAsCarrier.pickupProgress,
                        carrierScale = carrierScale,
                        carriedScale = carriedScale
                    )
                    val anchor = org.ian.revivemod.common.carry.CarryManager.computeCarriedAnchor(
                        carrierX = player.x,
                        carrierY = player.y,
                        carrierZ = player.z,
                        carrierYawDegrees = player.yBodyRot.toDouble(),
                        mode = carryAsCarrier.mode,
                        previousMode = carryAsCarrier.previousMode,
                        swapProgress = carryAsCarrier.swapProgress,
                        pickupProgress = carryAsCarrier.pickupProgress,
                        carrierScale = carrierScale,
                        carriedScale = carriedScale
                    )
                    carriedEntity.isNoGravity = true
                    carriedEntity.fallDistance = 0f
                    carriedEntity.xo = prevAnchor.x
                    carriedEntity.yo = prevAnchor.y
                    carriedEntity.zo = prevAnchor.z
                    carriedEntity.xOld = prevAnchor.x
                    carriedEntity.yOld = prevAnchor.y
                    carriedEntity.zOld = prevAnchor.z
                    carriedEntity.setPos(anchor.x, anchor.y, anchor.z)
                    carriedEntity.setDeltaMovement(0.0, 0.0, 0.0)
                }
            } else {
                lastSafeClientCarrierPos = null
            }
            return
        }

        val config = ClientReviveStateCache.syncedConfig

        // In SEVERE, bodyYaw & hitbox orientation are 100% frozen
        if (state.stage == DownedStage.SEVERE) {
            val lockedYaw = state.bodyYaw.toFloat()
            player.yBodyRot = lockedYaw
            player.yBodyRotO = lockedYaw
        }

        // Being carried by an ally: track carrier's exact anchor cleanly on client without touching mouse yRot/xRot!
        val carriedSession = ClientReviveStateCache.getCarryByCarriedEntityId(player.id)
        if (carriedSession != null && !carriedSession.removed) {
            localWasCarried = true
            ClientReviveStateCache.localClimbState = ClimbState.IDLE
            ClientReviveStateCache.localLedgeClimbState = LedgeClimbState.IDLE
            ClientReviveStateCache.availableLedgeDirection = null
            ClientReviveStateCache.localBackCrawlState = BackCrawlState.IDLE
            ClientReviveStateCache.localProneCrawlState = ProneCrawlState.IDLE
            player.isNoGravity = true
            player.fallDistance = 0f
            player.setDeltaMovement(0.0, 0.0, 0.0)
            player.bob = 0f
            player.oBob = 0f
            val carrier = player.level().getEntity(carriedSession.carrierEntityId) as? net.minecraft.world.entity.LivingEntity
            if (carrier != null) {
                val cScale = DownedPhysicsHelper.entityScaleOf(carrier)
                val tScale = DownedPhysicsHelper.entityScaleOf(player)
                val prevAnchor = org.ian.revivemod.common.carry.CarryManager.computeCarriedAnchor(
                    carrierX = carrier.xo,
                    carrierY = carrier.yo,
                    carrierZ = carrier.zo,
                    carrierYawDegrees = carrier.yBodyRotO.toDouble(),
                    mode = carriedSession.mode,
                    previousMode = carriedSession.previousMode,
                    swapProgress = carriedSession.swapProgress,
                    pickupProgress = carriedSession.pickupProgress,
                    carrierScale = cScale,
                    carriedScale = tScale
                )
                val anchor = org.ian.revivemod.common.carry.CarryManager.computeCarriedAnchor(
                    carrierX = carrier.x,
                    carrierY = carrier.y,
                    carrierZ = carrier.z,
                    carrierYawDegrees = carrier.yBodyRot.toDouble(),
                    mode = carriedSession.mode,
                    previousMode = carriedSession.previousMode,
                    swapProgress = carriedSession.swapProgress,
                    pickupProgress = carriedSession.pickupProgress,
                    carrierScale = cScale,
                    carriedScale = tScale
                )
                player.xo = prevAnchor.x
                player.yo = prevAnchor.y
                player.zo = prevAnchor.z
                player.xOld = prevAnchor.x
                player.yOld = prevAnchor.y
                player.zOld = prevAnchor.z
                player.setPos(anchor.x, anchor.y, anchor.z)
            }
            return
        } else if (localWasCarried) {
            localWasCarried = false
            player.isNoGravity = false
            player.refreshDimensions()
        }

        // Target locked in active revive: lock horizontal movement on ground ONLY (preserve vertical/external physics!)
        val targetSession = ClientReviveStateCache.getSessionByTargetEntityId(player.id)
        if (targetSession != null && !targetSession.removed && targetSession.effectiveHelperCount > 0) {
            ClientReviveStateCache.localClimbState = ClimbState.IDLE
            ClientReviveStateCache.localLedgeClimbState = LedgeClimbState.IDLE
            ClientReviveStateCache.availableLedgeDirection = null
            if (player.onGround() && !DownedPhysicsHelper.isExternalPhysicsActive(player)) {
                player.setDeltaMovement(0.0, player.deltaMovement.y, 0.0)
            }
            return
        }

        // Smooth PRONE mouse-yaw tracking ONLY outside SEVERE and while not actively climbing
        if (DownedStateMachine.canRotateBodyYaw(state) && !ClientReviveStateCache.localLedgeClimbState.active) {
            updateProneMouseYaw(player, state)
        }

        val desiredX = ClientReviveStateCache.lastDesiredMoveX
        val desiredZ = ClientReviveStateCache.lastDesiredMoveZ
        val refreshedState = player.getReviveState()
        val isTransitionLocked = refreshedState.isRolling || refreshedState.isFalling || refreshedState.isDroppingBack

        // 1. Dedicated-key 3-direction (FORWARD / LEFT / RIGHT) PRONE & CRAMPED 1-block ledge climb with 3-phase dynamic hitbox
        val mc = Minecraft.getInstance()
        val holdingClimbKey = mc.screen == null && !ClientReviveStateCache.localQteState.active && isClimbKeyHeld(mc)
        val currentLedge = ClientReviveStateCache.localLedgeClimbState
        val prevHitboxPhase = currentLedge.hitboxPhase
        val canStartLedge = LedgeClimbController.canStartClimb(refreshedState.stage, refreshedState.posture, config)

        val probe = if (canStartLedge && !isTransitionLocked && !currentLedge.active &&
            player.onGround() && !DownedPhysicsHelper.isExternalPhysicsActive(player)
        ) {
            DownedPhysicsHelper.probeDirectionalLedge(player, refreshedState.bodyYaw, player.yRot.toDouble(), refreshedState.posture)
        } else {
            org.ian.revivemod.neoforge.physics.DirectionalLedgeProbe.NONE
        }
        ClientReviveStateCache.availableLedgeDirection = if (probe.valid) probe.direction else null

        if (currentLedge.active || (holdingClimbKey && probe.valid)) {
            val interrupted = isTransitionLocked || player.hurtTime > 0 || !canStartLedge
            val hasTopHeadroom = if (currentLedge.active) {
                DownedPhysicsHelper.hasDirectionalClimbHeadroom(
                    player, currentLedge.targetX, currentLedge.targetY, currentLedge.targetZ
                )
            } else {
                probe.hasHeadroom
            }
            val ledgeResult = LedgeClimbController.tick(
                current = currentLedge,
                stage = refreshedState.stage,
                posture = refreshedState.posture,
                bodyYawDegrees = refreshedState.bodyYaw,
                lookYawDegrees = player.yRot.toDouble(),
                holdingClimbKey = holdingClimbKey,
                hasValidLedge = probe.valid,
                ledgeHeight = probe.ledgeHeight,
                hasTopHeadroom = hasTopHeadroom,
                currentX = player.x,
                currentY = player.y,
                currentZ = player.z,
                targetTopX = probe.targetTopX,
                targetTopZ = probe.targetTopZ,
                config = config,
                interrupted = interrupted,
                climbSpeedMultiplier = player.getDownedClimbSpeedMultiplier()
            )
            ClientReviveStateCache.localLedgeClimbState = ledgeResult.state
            val phaseChanged = ledgeResult.state.hitboxPhase != prevHitboxPhase || ledgeResult.started || ledgeResult.completed || ledgeResult.cancelled
            if (phaseChanged) {
                DownedPhysicsHelper.syncPoseAndDimensions(player, true)
            }
            DownedPhysicsHelper.applyDirectionalLedgeStep(
                player = player,
                desiredX = ledgeResult.desiredX,
                desiredY = ledgeResult.desiredY,
                desiredZ = ledgeResult.desiredZ,
                completed = ledgeResult.completed
            )

            climbSyncCounter++
            val importantSync = ledgeResult.started || ledgeResult.justCommitted ||
                ledgeResult.cancelDropStarted || ledgeResult.completed || ledgeResult.cancelled || phaseChanged
            if (importantSync || (ledgeResult.state.active && climbSyncCounter % 3 == 0)) {
                val s = if (ledgeResult.completed) currentLedge else ledgeResult.state
                PacketDistributor.sendToServer(
                    SyncLedgeClimbPayload(
                        active = ledgeResult.state.active,
                        direction = s.direction,
                        progress = if (ledgeResult.completed) 1.0 else ledgeResult.state.progress,
                        committed = ledgeResult.state.isCommitted || ledgeResult.completed,
                        cancelDropping = ledgeResult.state.isCancelDropping,
                        cancelDropProgress = ledgeResult.state.cancelDropProgress,
                        cancelledFromProgress = ledgeResult.state.cancelledFromProgress,
                        targetX = s.targetX,
                        targetY = s.targetY,
                        targetZ = s.targetZ,
                        completed = ledgeResult.completed,
                        fromCramped = s.fromCramped,
                        hitboxPhase = ledgeResult.state.hitboxPhase
                    )
                )
            }

            if (ledgeResult.state.active || ledgeResult.completed) {
                ClientReviveStateCache.localBackCrawlState = BackCrawlState.IDLE
                ClientReviveStateCache.localProneCrawlState = ProneCrawlState.IDLE
                return
            }
        } else {
            climbSyncCounter = 0
        }

        // 2. Adaptive tight-turn hitbox check in PRONE around narrow 1-block L-corners
        val wantTightTurn = DownedPhysicsHelper.evaluateTightTurnMode(player, refreshedState, desiredX, desiredZ)
        if (wantTightTurn != refreshedState.tightTurnActive) {
            val updated = refreshedState.copy(tightTurnActive = wantTightTurn)
            player.setReviveState(updated)
            DownedPhysicsHelper.syncPoseAndDimensions(player, true)
            PacketDistributor.sendToServer(SyncTightTurnPayload(wantTightTurn))
        }

        // 3. Downed water swimming & Life Vest buoyancy (Phase 7.5A)
        if (player.isInWater) {
            ClientReviveStateCache.localBackCrawlState = BackCrawlState.IDLE
            ClientReviveStateCache.localProneCrawlState = ProneCrawlState.IDLE
            val hasVest = org.ian.revivemod.neoforge.item.RpEquipmentHelper.hasLifeVestEquipped(player)
            val fluidHeight = player.getFluidTypeHeight(net.neoforged.neoforge.common.NeoForgeMod.WATER_TYPE.value())
            val submerged = player.isUnderWater || fluidHeight > player.bbHeight * 0.72
            val atSurface = !player.isUnderWater && fluidHeight in 0.08..(player.bbHeight * 0.92)
            val waterMove = DownedWaterController.calculate(
                stage = refreshedState.stage,
                posture = refreshedState.posture,
                bodyYaw = refreshedState.bodyYaw,
                desiredMoveX = desiredX,
                desiredMoveZ = desiredZ,
                holdingUp = ClientReviveStateCache.lastWaterHoldingUp,
                holdingDown = ClientReviveStateCache.lastWaterHoldingDown,
                isSubmerged = submerged,
                isAtWaterSurface = atSurface,
                armorPoints = player.armorValue.toDouble(),
                hasLifeVestEquipped = hasVest,
                lifeVestInflated = refreshedState.lifeVestInflated,
                config = config,
                crawlSpeedMultiplier = player.getDownedCrawlSpeedMultiplier()
            )
            ClientReviveStateCache.canInflateLifeVestNow = waterMove.canInflateLifeVest
            val curVel = player.deltaMovement
            val blendX = curVel.x * 0.18 + waterMove.vx * 0.82
            val blendY = curVel.y * 0.15 + waterMove.vy * 0.85
            val blendZ = curVel.z * 0.18 + waterMove.vz * 0.82
            player.setDeltaMovement(blendX, blendY, blendZ)
            player.fallDistance = 0f
            return
        } else {
            ClientReviveStateCache.canInflateLifeVestNow = false
        }

        // 4. Apply downed horizontal movement ONLY on ground without external physics
        // NEVER overwrite deltaMovement.y so Levitation, Slime bounce, Pistons, and Knockback work 100% vanilla!
        val isMovingBlocked = isTransitionLocked
        val crawlSpeedMult = player.getDownedCrawlSpeedMultiplier()
        if (player.onGround() && !DownedPhysicsHelper.isExternalPhysicsActive(player)) {
            if (refreshedState.stage == DownedStage.LIGHT && refreshedState.posture == DownedPosture.SUPINE) {
                ClientReviveStateCache.localProneCrawlState = ProneCrawlState.IDLE
                // Camera-independent Back Crawl: responds ONLY to W/S (`lastForwardImpulse`), ignoring A/D!
                val crawlResult = BackCrawlController.tickFromForwardBackwardInput(
                    current = ClientReviveStateCache.localBackCrawlState,
                    stage = refreshedState.stage,
                    posture = refreshedState.posture,
                    bodyYaw = refreshedState.bodyYaw,
                    forwardBackwardImpulse = ClientReviveStateCache.lastForwardImpulse,
                    config = config,
                    isRollingOrFalling = isMovingBlocked,
                    crawlSpeedMultiplier = crawlSpeedMult
                )
                ClientReviveStateCache.localBackCrawlState = crawlResult.state
                if (crawlResult.pulseStarted) {
                    player.playSound(ReviveSounds.BACK_CRAWL_PUSH.get(), 0.28f, 0.92f + player.random.nextFloat() * 0.14f)
                }
                player.setDeltaMovement(crawlResult.velocity.x, player.deltaMovement.y, crawlResult.velocity.z)
            } else if (refreshedState.posture == DownedPosture.PRONE && refreshedState.stage != DownedStage.SEVERE) {
                ClientReviveStateCache.localBackCrawlState = BackCrawlState.IDLE
                // Military tactical PRONE low-crawl rhythm: crisp pull stroke + short micro-pause
                val proneResult = ProneCrawlController.tick(
                    current = ClientReviveStateCache.localProneCrawlState,
                    stage = refreshedState.stage,
                    posture = refreshedState.posture,
                    bodyYaw = refreshedState.bodyYaw,
                    desiredMoveX = desiredX,
                    desiredMoveZ = desiredZ,
                    config = config,
                    isBlocked = isMovingBlocked,
                    crawlSpeedMultiplier = crawlSpeedMult
                )
                ClientReviveStateCache.localProneCrawlState = proneResult.state
                player.setDeltaMovement(proneResult.velocity.x, player.deltaMovement.y, proneResult.velocity.z)
            } else {
                ClientReviveStateCache.localBackCrawlState = BackCrawlState.IDLE
                ClientReviveStateCache.localProneCrawlState = ProneCrawlState.IDLE
                val move = DownedMovementCalculator.calculate(
                    stage = refreshedState.stage,
                    posture = refreshedState.posture,
                    bodyYaw = refreshedState.bodyYaw,
                    desiredMoveX = desiredX,
                    desiredMoveZ = desiredZ,
                    config = config,
                    isRolling = isMovingBlocked,
                    crawlSpeedMultiplier = crawlSpeedMult
                )
                player.setDeltaMovement(move.x, player.deltaMovement.y, move.z)
            }

            // Phase 4.98: External mod dash/roll impulse clamp (runs at LOWEST priority after parkour/roll mods)
            val maxAllowed = DownedMovementCalculator.maxAllowedSpeed(
                stage = refreshedState.stage,
                posture = refreshedState.posture,
                config = config,
                isRolling = isMovingBlocked,
                crawlSpeedMultiplier = crawlSpeedMult
            )
            val curVel = player.deltaMovement
            val horizSpeed = kotlin.math.sqrt(curVel.x * curVel.x + curVel.z * curVel.z)
            if (horizSpeed > maxAllowed + 0.06) {
                val scale = if (maxAllowed <= 0.0) 0.0 else maxAllowed / horizSpeed
                player.setDeltaMovement(curVel.x * scale, curVel.y, curVel.z * scale)
            }
        } else {
            ClientReviveStateCache.localBackCrawlState = BackCrawlState.IDLE
            ClientReviveStateCache.localProneCrawlState = ProneCrawlState.IDLE
        }
    }

    private fun updateProneMouseYaw(
        player: LocalPlayer,
        state: org.ian.revivemod.common.model.PlayerReviveState
    ) {
        val currentYaw = state.bodyYaw
        val targetYaw = Vec3d.normalizeYawDegrees(player.yRot.toDouble())
        val diff = wrapYawDiff(targetYaw - currentYaw)
        if (abs(diff) < 0.5) return

        val step = diff.coerceIn(-12.0, 12.0)
        val candidateYaw = Vec3d.normalizeYawDegrees(currentYaw + step)
        if (!DownedPhysicsHelper.canRotateProneYawSafely(player, currentYaw, candidateYaw)) {
            return
        }

        val updated = state.copy(bodyYaw = candidateYaw)
        player.setReviveState(updated)
        DownedPhysicsHelper.syncPoseAndDimensions(player, true)

        proneYawSyncTick++
        if (lastSentProneYaw.isNaN() || abs(wrapYawDiff(candidateYaw - lastSentProneYaw)) >= 5.0 || proneYawSyncTick % 4 == 0) {
            lastSentProneYaw = candidateYaw
            PacketDistributor.sendToServer(UpdateProneYawPayload(candidateYaw))
        }
    }

    fun onClientTickPost(event: ClientTickEvent.Post) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val state = player.getReviveState()
        val config = ClientReviveStateCache.syncedConfig

        if (cancelCooldownTicks > 0) cancelCooldownTicks--

        val level = mc.level

        // Keep all visible carried entities locked to carrier's xo/yo/zo & x/y/z with zero hitbox jitter
        if (level != null) {
            for (carry in ClientReviveStateCache.allActiveCarrySessions()) {
                if (carry.removed) continue
                val carrier = level.getEntity(carry.carrierEntityId) as? net.minecraft.world.entity.LivingEntity ?: continue
                val carried = level.getEntity(carry.carriedEntityId) ?: continue
                if (!carrier.isAlive || !carried.isAlive) continue
                val cScale = DownedPhysicsHelper.entityScaleOf(carrier)
                val tScale = DownedPhysicsHelper.entityScaleOf(carried)
                val prevAnchor = org.ian.revivemod.common.carry.CarryManager.computeCarriedAnchor(
                    carrierX = carrier.xo,
                    carrierY = carrier.yo,
                    carrierZ = carrier.zo,
                    carrierYawDegrees = carrier.yBodyRotO.toDouble(),
                    mode = carry.mode,
                    previousMode = carry.previousMode,
                    swapProgress = carry.swapProgress,
                    pickupProgress = carry.pickupProgress,
                    carrierScale = cScale,
                    carriedScale = tScale
                )
                val currAnchor = org.ian.revivemod.common.carry.CarryManager.computeCarriedAnchor(
                    carrierX = carrier.x,
                    carrierY = carrier.y,
                    carrierZ = carrier.z,
                    carrierYawDegrees = carrier.yBodyRot.toDouble(),
                    mode = carry.mode,
                    previousMode = carry.previousMode,
                    swapProgress = carry.swapProgress,
                    pickupProgress = carry.pickupProgress,
                    carrierScale = cScale,
                    carriedScale = tScale
                )
                carried.isNoGravity = true
                carried.fallDistance = 0f
                carried.setDeltaMovement(0.0, 0.0, 0.0)
                carried.xo = prevAnchor.x
                carried.yo = prevAnchor.y
                carried.zo = prevAnchor.z
                carried.xOld = prevAnchor.x
                carried.yOld = prevAnchor.y
                carried.zOld = prevAnchor.z
                carried.setPos(currAnchor.x, currAnchor.y, currAnchor.z)
            }
        }

        // Defensive cleanup: if the target entity of our active helper session disappeared from the level
        // (e.g. OfflineDownedEntity discarded), release helper pose & movement immediately!
        val helperSession = ClientReviveStateCache.getSessionForHelperEntityId(player.id)
        if (helperSession != null && !helperSession.removed && helperSession.targetEntityId >= 0) {
            if (level == null || level.getEntity(helperSession.targetEntityId) == null) {
                ClientReviveStateCache.removeSessionByTargetEntityId(helperSession.targetEntityId)
                if (activeReviveTargetEntityId == helperSession.targetEntityId) {
                    activeReviveTargetEntityId = null
                }
                ArticulatedPlayerRigRenderer.removeEntityCache(player.id)
            }
        }
        val activeTargetId = activeReviveTargetEntityId
        if (activeTargetId != null && (level == null || level.getEntity(activeTargetId) == null)) {
            ClientReviveStateCache.removeSessionByTargetEntityId(activeTargetId)
            activeReviveTargetEntityId = null
            ArticulatedPlayerRigRenderer.removeEntityCache(player.id)
        }

        // Re-evaluate CRAMPED exit & climb availability every 5 ticks (and combine with server-synced flags)
        if (state.isDowned && state.isCramped) {
            if (player.tickCount % 5 == 0 || !ClientReviveStateCache.canExitCrampedNow) {
                ClientReviveStateCache.canExitCrampedNow = state.canExitCramped ||
                    DownedPhysicsHelper.canExitCrampedToProne(player, state.bodyYaw)
            }
        } else {
            ClientReviveStateCache.canExitCrampedNow = false
        }
        ClientReviveStateCache.localIsSoloWorld = mc.isSingleplayer &&
            (mc.connection?.onlinePlayers?.size ?: 1) <= 1

        val targetSession = ClientReviveStateCache.getSessionByTargetEntityId(player.id)
        val isBeingRevived = targetSession != null && !targetSession.removed && targetSession.effectiveHelperCount > 0
        val isBeingCarried = ClientReviveStateCache.getCarryByCarriedEntityId(player.id) != null

        // Advance local roll cooldown & safety-clear expired local fall/roll transitions every tick
        // so the Turn Over prompt & [R] input never lag or stay stuck waiting for a full state packet.
        var liveState = state
        if (liveState.isDowned && level != null) {
            var localStateChanged = false
            val rollClock = ClientReviveStateCache.getRollClock(player.id)
            if (liveState.roll.active && rollClock != null &&
                (level.gameTime - rollClock.clientStartGameTime) >= (rollClock.durationTicks + 2).toLong()
            ) {
                val settledPosture = liveState.roll.targetPosture
                liveState = liveState.copy(
                    posture = settledPosture,
                    roll = org.ian.revivemod.common.model.RollState(
                        active = false,
                        fromPosture = settledPosture,
                        targetPosture = settledPosture,
                        startTick = -1L,
                        elapsedTicks = 0,
                        durationTicks = 0,
                        cooldownTicks = config.rollCooldownTicks.coerceAtLeast(0)
                    )
                )
                localStateChanged = true
            } else if (!liveState.roll.active && liveState.roll.cooldownTicks > 0) {
                liveState = liveState.copy(
                    roll = liveState.roll.copy(cooldownTicks = (liveState.roll.cooldownTicks - 1).coerceAtLeast(0))
                )
                localStateChanged = true
            }
            if (localStateChanged) {
                player.setReviveState(liveState)
                ClientReviveStateCache.put(player.id, liveState, level.gameTime)
            }
        }

        // 1. Roll keybind (blocked while being carried!)
        // Local fall-clock safety: if the short fall animation has finished locally, allow roll/QTE cleanly
        val fallClock = ClientReviveStateCache.getFallClock(player.id)
        val localFallFinished = fallClock == null ||
            (player.level().gameTime - fallClock.clientStartGameTime) >= fallClock.durationTicks
        val effectiveActionState = if (liveState.isFalling && localFallFinished) {
            liveState.copy(fall = org.ian.revivemod.common.model.FallTransitionState.NONE)
        } else {
            liveState
        }

        while (ReviveKeyMappings.ROLL_KEY.consumeClick()) {
            if (isBeingCarried) continue
            if (effectiveActionState.isHalfKneeling) {
                PacketDistributor.sendToServer(DropToGroundPayload)
            } else if (effectiveActionState.isDowned &&
                !effectiveActionState.isRolling &&
                effectiveActionState.roll.cooldownTicks <= 0 &&
                DownedStateMachine.canRoll(effectiveActionState, config, hasSpaceToExitCramped = ClientReviveStateCache.canExitCrampedNow)
            ) {
                PacketDistributor.sendToServer(RequestRollPayload)
            }
        }

        // 1b. Phase 7.5A: Inflate Life Vest prompt in water when pressing REVIVE_KEY (before QTE)
        if (effectiveActionState.isDowned && ClientReviveStateCache.canInflateLifeVestNow && mc.screen == null && !isBeingCarried) {
            if (ReviveKeyMappings.REVIVE_KEY.consumeClick()) {
                PacketDistributor.sendToServer(org.ian.revivemod.neoforge.network.InflateLifeVestPayload)
                player.playSound(SoundEvents.BUBBLE_COLUMN_UPWARDS_AMBIENT, 0.65f, 1.25f)
            }
        }

        // 2. Hold-to-Give-Up keybind (G by default)
        val wantGiveUp = state.isDowned && config.enableGiveUp && mc.screen == null &&
            !isBeingRevived && ReviveKeyMappings.GIVE_UP_KEY.isDown
        if (wantGiveUp != giveUpHoldSent) {
            giveUpHoldSent = wantGiveUp
            PacketDistributor.sendToServer(GiveUpHoldPayload(wantGiveUp))
        }
        if (wantGiveUp) {
            ClientReviveStateCache.localQteState = SelfReviveQteState.IDLE
            val guRes = GiveUpController.tick(
                current = ClientReviveStateCache.localGiveUpState,
                currentStage = state.stage,
                holdingKey = true,
                config = config
            )
            ClientReviveStateCache.localGiveUpState = guRes.state
            ClientReviveStateCache.localGiveUpNextStage = guRes.targetNextStage
        } else {
            ClientReviveStateCache.localGiveUpState = GiveUpState.IDLE
            ClientReviveStateCache.localGiveUpNextStage = null
        }

        // 3. Self-Revive QTE mini-challenge in LIGHT stage (blocked while being carried!)
        handleSelfReviveQteTick(mc, player, effectiveActionState, config, isBeingRevived || isBeingCarried, wantGiveUp)

        // 4. HALF_KNEELING self-standup hold control (blocked while being carried!)
        if (state.isHalfKneeling && !isBeingCarried && mc.screen == null) {
            val holdingStandUp = ReviveKeyMappings.REVIVE_KEY.isDown || mc.options.keyUse.isDown
            if (holdingStandUp != selfStandupActive) {
                selfStandupActive = holdingStandUp
                PacketDistributor.sendToServer(SelfStandupPayload(holdingStandUp))
            }
        } else if (selfStandupActive) {
            selfStandupActive = false
            PacketDistributor.sendToServer(SelfStandupPayload(false))
        }

        // 5. Revive helper hold interaction (skips carried targets — handled by Co-op Carry Assist below!)
        handleReviveHoldInteraction(mc, player, state.isDowned, config.reviveRangeBlocks)

        // 5b. Phase 5/5.5: Dedicated Carry key (`CARRY_KEY`), Swap key (`CARRY_SWAP_KEY`),
        //     Carrier Crouched Stabilization (Shift+RMB in PRINCESS_CARRY), and 2nd-player Co-op Carry Assist!
        handleCarryClientControls(mc, player, state.isDowned, config)

        // 6. Subtle audio feedback when survival timer slowdown bonuses are active while downed
        if (state.isDowned && state.activeTimerReduction >= 0.20) {
            reductionCueTick++
            if (reductionCueTick == 1 || reductionCueTick % 100 == 0) {
                player.playSound(SoundEvents.NOTE_BLOCK_BASEDRUM.value(), 0.08f, 0.55f)
            }
        } else {
            reductionCueTick = 0
        }

        // Legacy SIMPLE_TEXT HUD mode (optional toggle in client config); MODERN renders via DownedMedicalHudOverlay!
        if (ReviveClientConfig.hudStyle.get() == HudStyle.SIMPLE_TEXT) {
            updateSimpleTextActionBar(player, state, config)
        } else if (showingActionBar) {
            player.displayClientMessage(Component.empty(), true)
            showingActionBar = false
            hudTickCounter = 0
        }
    }

    private fun updateSimpleTextActionBar(
        player: LocalPlayer,
        state: org.ian.revivemod.common.model.PlayerReviveState,
        config: org.ian.revivemod.common.config.ReviveConfigData
    ) {
        val targetSession = ClientReviveStateCache.getSessionByTargetEntityId(player.id)
        val helperSession = ClientReviveStateCache.getSessionForHelperEntityId(player.id)
        val activeSession = targetSession ?: helperSession

        val gameTime = player.level().gameTime
        if ((activeSession == null || activeSession.removed || activeSession.effectiveHelperCount <= 0) &&
            gameTime < ClientReviveStateCache.reviveSuccessBannerUntilTick
        ) {
            if (!showingActionBar || hudTickCounter % 4 == 0) {
                player.displayClientMessage(
                    Component.translatable("revivemod.hud.revive_complete").withStyle(ChatFormatting.GREEN),
                    true
                )
                showingActionBar = true
            }
            hudTickCounter++
            return
        }

        if (activeSession != null && !activeSession.removed && activeSession.effectiveHelperCount > 0) {
            hudTickCounter++
            if (!showingActionBar || hudTickCounter % 2 == 0) {
                val pct = (activeSession.progress * 100.0).toInt().coerceIn(0, 100)
                val role = when {
                    targetSession != null -> Component.translatable("revivemod.hud.revive_being_revived").string
                    helperSession?.slotForEntity(player.id)?.phase == HelperPhase.APPROACHING ->
                        Component.translatable("revivemod.hud.revive_approaching").string
                    else -> Component.translatable("revivemod.hud.revive_helping").string
                }
                val totalAdded = activeSession.handAddedSeconds + activeSession.crampedAddedSeconds
                val penTag = if (totalAdded >= 0.05) String.format(Locale.ROOT, " (+%.1fs)", totalAdded) else ""
                player.displayClientMessage(Component.literal("$role: $pct%$penTag"), true)
                showingActionBar = true
            }
            return
        }

        if (state.isDowned) {
            hudTickCounter++
            if (!showingActionBar || hudTickCounter % 4 == 0) {
                val stageStr = when (state.stage) {
                    DownedStage.LIGHT -> Component.translatable("revivemod.hud.stage_light").string
                    DownedStage.MEDIUM -> Component.translatable("revivemod.hud.stage_medium").string
                    DownedStage.SEVERE -> Component.translatable("revivemod.hud.stage_severe").string
                    DownedStage.ALIVE -> ""
                }
                val postureStr = Component.translatable("revivemod.posture.${state.posture.serializedName}").string
                val secs = ((state.remainingStageTicks + 19) / 20).coerceAtLeast(0)
                val hints = mutableListOf<String>()
                val previewState = state.copy(fall = org.ian.revivemod.common.model.FallTransitionState.NONE)
                if (DownedStateMachine.canRoll(previewState, config, ClientReviveStateCache.canExitCrampedNow)) {
                    val key = ReviveKeyMappings.ROLL_KEY.translatedKeyMessage.string
                    val lbl = Component.translatable(if (state.isCramped) "revivemod.hud.key_exit_cramped" else "revivemod.hud.key_turn_over").string
                    hints.add("[$key] $lbl")
                }
                if (ClientReviveStateCache.availableLedgeDirection != null) {
                    val key = ReviveKeyMappings.CLIMB_KEY.translatedKeyMessage.string
                    hints.add("[$key] ${Component.translatable("revivemod.hud.key_climb_short").string}")
                }
                if (config.enableGiveUp) {
                    val key = ReviveKeyMappings.GIVE_UP_KEY.translatedKeyMessage.string
                    hints.add("[$key] ${Component.translatable("revivemod.hud.key_give_up").string}")
                }
                val hintSuffix = if (hints.isNotEmpty()) " | ${hints.joinToString("  ")}" else ""
                player.displayClientMessage(Component.literal("$stageStr ${secs}s | $postureStr$hintSuffix"), true)
                showingActionBar = true
            }
        } else if (showingActionBar) {
            player.displayClientMessage(Component.empty(), true)
            showingActionBar = false
            hudTickCounter = 0
        }
    }

    private fun handleSelfReviveQteTick(
        mc: Minecraft,
        player: LocalPlayer,
        state: org.ian.revivemod.common.model.PlayerReviveState,
        config: org.ian.revivemod.common.config.ReviveConfigData,
        isBeingRevived: Boolean,
        holdingGiveUp: Boolean
    ) {
        val qte = ClientReviveStateCache.localQteState

        // Keep blocked mod keybind categories drained continuously while downed
        if (state.isDowned) {
            silenceBlockedModKeyMappings(mc)
        }

        // Anti-exploit: opening Pause/Chat (allowed screens) voluntarily while QTE is active counts as fail when enabled!
        if (qte.active && mc.screen != null) {
            ClientReviveStateCache.applySyncedQte(SelfReviveQteState.IDLE, if (config.selfReviveCancelCountsAsFail) QteAttemptOutcome.FAILED_ESCALATED else QteAttemptOutcome.NONE)
            PacketDistributor.sendToServer(SelfReviveAttemptPayload(QteClientAction.CANCEL_FAIL, 0.0))
            return
        }

        val eligible = !isBeingRevived && !holdingGiveUp && !state.isHalfKneeling &&
            mc.screen == null &&
            SelfReviveQteController.isEligible(state, config, ClientReviveStateCache.localIsSoloWorld)

        if (!eligible) {
            if (qte.active) {
                ClientReviveStateCache.applySyncedQte(SelfReviveQteState.IDLE, QteAttemptOutcome.NONE)
            }
            return
        }

        val reviveClick = ReviveKeyMappings.REVIVE_KEY.consumeClick()
        if (!qte.active) {
            if (reviveClick) {
                // Start locally immediately for 0-latency feel, and start authoritative server session!
                val predicted = SelfReviveQteController.start(
                    config = config,
                    seed = player.level().gameTime,
                    windowBonus = player.getSelfReviveWindowBonus()
                )
                ClientReviveStateCache.applySyncedQte(predicted, QteAttemptOutcome.NONE)
                player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.35f, 1.15f)
                PacketDistributor.sendToServer(SelfReviveAttemptPayload(QteClientAction.START, 0.0))
            }
            return
        }

        // Active QTE: drain inventory key so accidental E never sneaks through; fallback press handler if key wasn't caught in onKeyInput
        mc.options.keyInventory.isDown = false
        while (mc.options.keyInventory.consumeClick()) { /* blocked during active QTE */ }

        if (reviveClick) {
            val nowNanos = System.nanoTime()
            if (nowNanos - lastQtePressSentNanos >= 80_000_000L) {
                lastQtePressSentNanos = nowNanos
                val exactCursorPos = ClientReviveStateCache.currentLocalQteCursorPos(nowNanos)
                PacketDistributor.sendToServer(SelfReviveAttemptPayload(QteClientAction.PRESS, exactCursorPos))
            }
        }
    }

    private fun cancelLocalReviveImmediately(localEntityId: Int) {
        activeReviveTargetEntityId = null
        cancelCooldownTicks = 6
        ClientReviveStateCache.detachHelperLocally(localEntityId)
        PacketDistributor.sendToServer(CancelRevivePayload)
    }

    private fun handleReviveHoldInteraction(
        mc: Minecraft,
        player: LocalPlayer,
        selfIsDowned: Boolean,
        rangeBlocks: Double
    ) {
        val canHelp = !selfIsDowned && player.isAlive && !player.isSpectator && mc.screen == null
        val holdingRevive = canHelp && (mc.options.keyUse.isDown || ReviveKeyMappings.REVIVE_KEY.isDown)
        val pressingMoveOrCancel = mc.options.keyUp.isDown || mc.options.keyDown.isDown ||
            mc.options.keyLeft.isDown || mc.options.keyRight.isDown ||
            mc.options.keyJump.isDown || mc.options.keyShift.isDown || mc.options.keyAttack.isDown

        if (activeReviveTargetEntityId != null && (!holdingRevive || pressingMoveOrCancel)) {
            cancelLocalReviveImmediately(player.id)
            return
        }

        if (cancelCooldownTicks > 0 || !holdingRevive || pressingMoveOrCancel) {
            return
        }

        var desiredTargetId: Int? = null
        val localScale = DownedPhysicsHelper.entityScaleOf(player)
        val hit = mc.hitResult
        if (hit is EntityHitResult) {
            val hitEntity = hit.entity
            if (ClientReviveStateCache.getCarryByCarriedEntityId(hitEntity.id) == null) {
                val effRange = org.ian.revivemod.common.math.ScaleAwareMetrics.effectiveReviveReach(
                    ClientReviveStateCache.syncedConfig, localScale, DownedPhysicsHelper.entityScaleOf(hitEntity), isServerValidation = false
                )
                if (hitEntity is Player && hitEntity.id != player.id && hitEntity.getReviveState().isDowned &&
                    player.distanceTo(hitEntity) <= effRange
                ) {
                    desiredTargetId = hitEntity.id
                } else if (hitEntity is OfflineDownedEntity && hitEntity.isAlive && hitEntity.downedStage.isDowned &&
                    player.distanceTo(hitEntity) <= effRange
                ) {
                    desiredTargetId = hitEntity.id
                }
            }
        }
        if (desiredTargetId == null) {
            val level = mc.level
            if (level != null) {
                val look = player.lookAngle
                val maxSearch = rangeBlocks * 2.0
                var bestDistSq = maxSearch * maxSearch
                for (candidate in level.players()) {
                    if (candidate.id == player.id || !candidate.isAlive) continue
                    if (!candidate.getReviveState().isDowned) continue
                    if (ClientReviveStateCache.getCarryByCarriedEntityId(candidate.id) != null) continue
                    val effRange = org.ian.revivemod.common.math.ScaleAwareMetrics.effectiveReviveReach(
                        ClientReviveStateCache.syncedConfig, localScale, DownedPhysicsHelper.entityScaleOf(candidate), isServerValidation = false
                    )
                    val distSq = player.distanceToSqr(candidate)
                    if (distSq > effRange * effRange || distSq > bestDistSq) continue
                    val toCandidate = candidate.position().subtract(player.position()).normalize()
                    if (look.dot(toCandidate) >= 0.45) {
                        bestDistSq = distSq
                        desiredTargetId = candidate.id
                    }
                }
                val offlineBodies = level.getEntitiesOfClass(
                    OfflineDownedEntity::class.java,
                    player.boundingBox.inflate(maxSearch)
                )
                for (body in offlineBodies) {
                    if (!body.isAlive || !body.downedStage.isDowned) continue
                    if (ClientReviveStateCache.getCarryByCarriedEntityId(body.id) != null) continue
                    val effRange = org.ian.revivemod.common.math.ScaleAwareMetrics.effectiveReviveReach(
                        ClientReviveStateCache.syncedConfig, localScale, DownedPhysicsHelper.entityScaleOf(body), isServerValidation = false
                    )
                    val distSq = player.distanceToSqr(body)
                    if (distSq > effRange * effRange || distSq > bestDistSq) continue
                    val toBody = body.position().subtract(player.position()).normalize()
                    if (look.dot(toBody) >= 0.45) {
                        bestDistSq = distSq
                        desiredTargetId = body.id
                    }
                }
            }
        }

        val currentTargetId = activeReviveTargetEntityId
        if (desiredTargetId != currentTargetId) {
            if (currentTargetId != null) {
                PacketDistributor.sendToServer(CancelRevivePayload)
            }
            if (desiredTargetId != null) {
                PacketDistributor.sendToServer(ReviveInteractPayload(desiredTargetId, true))
            }
            activeReviveTargetEntityId = desiredTargetId
        }
    }

    private fun wrapYawDiff(diff: Double): Double {
        var wrapped = diff % 360.0
        if (wrapped >= 180.0) wrapped -= 360.0
        if (wrapped < -180.0) wrapped += 360.0
        return wrapped
    }

    /**
     * Checks whether the dedicated climb key is currently held. Also handles default `SPACE` sharing
     * cleanly with vanilla `keyJump` (which is suppressed while downed).
     */
    private fun isClimbKeyHeld(mc: Minecraft): Boolean {
        if (ReviveKeyMappings.CLIMB_KEY.isDown) return true
        if (ReviveKeyMappings.CLIMB_KEY.key == mc.options.keyJump.key && mc.options.keyJump.isDown) return true
        return false
    }

    private fun handleCarryClientControls(
        mc: Minecraft,
        player: LocalPlayer,
        selfIsDowned: Boolean,
        config: org.ian.revivemod.common.config.ReviveConfigData
    ) {
        val aliveFree = config.enableCarrySystem && mc.screen == null && !selfIsDowned && player.isAlive && !player.isSpectator
        val activeCarry = ClientReviveStateCache.getCarryByCarrierEntityId(player.id)

        if (aliveFree) {
            if (activeCarry != null) {
                // Phase 5.8: Short tap [C] = gentle set-down; Shift + Hold [C] = charge & throw on release!
                val carryDown = ReviveKeyMappings.CARRY_KEY.isDown
                val shiftDown = mc.options.keyShift.isDown
                while (ReviveKeyMappings.CARRY_KEY.consumeClick()) { /* handled cleanly via press/hold/release */ }

                if (carryDown) {
                    if (requireCarryKeyReleaseBeforeThrow) {
                        // Phase 7.5A fix: ignore held C from initial Shift+C pickup until C is released first!
                    } else if (config.enableCarryThrow && (shiftDown || carryThrowHoldTicks > 0)) {
                        carryThrowHoldTicks = (carryThrowHoldTicks + 1).coerceAtMost(
                            org.ian.revivemod.common.carry.CarryWeightAndThrowCalculator.THROW_FULL_CHARGE_TICKS
                        )
                        ClientReviveStateCache.localChargingThrow = true
                        ClientReviveStateCache.localThrowCharge =
                            org.ian.revivemod.common.carry.CarryWeightAndThrowCalculator.chargeFraction(carryThrowHoldTicks).toFloat()
                    } else if (!carryKeyWasDown) {
                        PacketDistributor.sendToServer(CarryActionPayload(CarryClientAction.DROP))
                    }
                } else {
                    requireCarryKeyReleaseBeforeThrow = false
                    if (carryThrowHoldTicks > 0) {
                        val charge = org.ian.revivemod.common.carry.CarryWeightAndThrowCalculator.chargeFraction(carryThrowHoldTicks)
                        PacketDistributor.sendToServer(CarryThrowPayload(charge))
                        carryThrowHoldTicks = 0
                        ClientReviveStateCache.localChargingThrow = false
                        ClientReviveStateCache.localThrowCharge = 0f
                    }
                }
                carryKeyWasDown = carryDown
            } else {
                val carryDownNow = ReviveKeyMappings.CARRY_KEY.isDown
                carryKeyWasDown = carryDownNow
                if (!carryDownNow) {
                    requireCarryKeyReleaseBeforeThrow = false
                }
                carryThrowHoldTicks = 0
                ClientReviveStateCache.localChargingThrow = false
                ClientReviveStateCache.localThrowCharge = 0f
                while (ReviveKeyMappings.CARRY_KEY.consumeClick()) {
                    val targetId = findCarryTargetEntityId(mc, player)
                    if (mc.options.keyShift.isDown || carryDownNow) {
                        requireCarryKeyReleaseBeforeThrow = true
                    }
                    PacketDistributor.sendToServer(CarryActionPayload(CarryClientAction.PICKUP, targetId ?: -1))
                }
            }
            while (ReviveKeyMappings.CARRY_SWAP_KEY.consumeClick()) {
                if (activeCarry != null) {
                    PacketDistributor.sendToServer(CarryActionPayload(CarryClientAction.SWAP))
                }
            }
        } else {
            carryKeyWasDown = false
            requireCarryKeyReleaseBeforeThrow = false
            carryThrowHoldTicks = 0
            ClientReviveStateCache.localChargingThrow = false
            ClientReviveStateCache.localThrowCharge = 0f
            while (ReviveKeyMappings.CARRY_KEY.consumeClick()) { /* drain */ }
            while (ReviveKeyMappings.CARRY_SWAP_KEY.consumeClick()) { /* drain */ }
        }

        // 1. Carrier Crouched Stabilization (PRINCESS_CARRY + Shift + Right-Click)
        val wantStabilize = aliveFree && config.enableCarryStabilize && activeCarry != null &&
            activeCarry.mode == org.ian.revivemod.common.carry.CarryMode.PRINCESS_CARRY &&
            activeCarry.targetKind != org.ian.revivemod.common.carry.CarryTargetKind.CORPSE &&
            mc.options.keyShift.isDown && mc.options.keyUse.isDown
        if (wantStabilize != carryStabilizeSent) {
            carryStabilizeSent = wantStabilize
            PacketDistributor.sendToServer(CarryStabilizePayload(wantStabilize))
        }

        // 2. 2nd-Player Cooperative Carry Assist (holding Right-Click near a carried ally!)
        var desiredCoopTargetId: Int? = null
        if (aliveFree && config.enableCoopCarryAssist && activeCarry == null && mc.options.keyUse.isDown) {
            val level = mc.level
            if (level != null) {
                var bestDistSq = 2.60 * 2.60
                for (candidate in level.players()) {
                    if (candidate.id == player.id || !candidate.isAlive) continue
                    val cs = ClientReviveStateCache.getCarryByCarriedEntityId(candidate.id) ?: continue
                    if (cs.removed || cs.carrierEntityId == player.id) continue
                    val dSq = player.distanceToSqr(candidate)
                    if (dSq <= bestDistSq) {
                        bestDistSq = dSq
                        desiredCoopTargetId = candidate.id
                    }
                }
                val offlineBodies = level.getEntitiesOfClass(OfflineDownedEntity::class.java, player.boundingBox.inflate(2.6))
                for (body in offlineBodies) {
                    val cs = ClientReviveStateCache.getCarryByCarriedEntityId(body.id) ?: continue
                    if (cs.removed || cs.carrierEntityId == player.id) continue
                    val dSq = player.distanceToSqr(body)
                    if (dSq <= bestDistSq) {
                        bestDistSq = dSq
                        desiredCoopTargetId = body.id
                    }
                }
            }
        }
        if (desiredCoopTargetId != activeCoopAssistTargetId) {
            val prev = activeCoopAssistTargetId
            if (prev != null) {
                PacketDistributor.sendToServer(CarryCoopAssistPayload(prev, false))
            }
            if (desiredCoopTargetId != null) {
                PacketDistributor.sendToServer(CarryCoopAssistPayload(desiredCoopTargetId, true))
            }
            activeCoopAssistTargetId = desiredCoopTargetId
        }
    }

    private fun findCarryTargetEntityId(mc: Minecraft, player: LocalPlayer): Int? {
        val hit = mc.hitResult
        if (hit is EntityHitResult) {
            val e = hit.entity
            val maxDist = org.ian.revivemod.common.math.ScaleAwareMetrics.effectiveCarryReach(
                DownedPhysicsHelper.entityScaleOf(player),
                DownedPhysicsHelper.entityScaleOf(e),
                ClientReviveStateCache.syncedConfig,
                isServerValidation = false
            )
            if (e.id != player.id && player.distanceTo(e) <= maxDist) {
                if ((e is Player && e.getReviveState().isDowned) ||
                    (e is OfflineDownedEntity && e.isAlive && e.downedStage.isDowned) ||
                    (e is PlayerCorpseEntity && e.isAlive)
                ) {
                    return e.id
                }
            }
        }
        return null
    }

    /** Defensive session cleanup when a target entity (e.g. `OfflineDownedEntity`) is removed from the client level. */
    fun onClientEntityLeaveLevel(event: EntityLeaveLevelEvent) {
        if (!event.level.isClientSide) return
        val removedId = event.entity.id
        ClientReviveStateCache.removeCarryByEntityId(removedId)
        ClientReviveStateCache.removeCorpseDissolve(removedId)
        val wasSessionTarget = ClientReviveStateCache.removeSessionByTargetEntityId(removedId)
        if (wasSessionTarget || activeReviveTargetEntityId == removedId) {
            if (activeReviveTargetEntityId == removedId) {
                activeReviveTargetEntityId = null
            }
            val localPlayer = Minecraft.getInstance().player
            if (localPlayer != null) {
                ArticulatedPlayerRigRenderer.removeEntityCache(localPlayer.id)
            }
        }
    }

    fun onClientLoggingOut(event: ClientPlayerNetworkEvent.LoggingOut) {
        ClientReviveStateCache.clear()
        DownedFirstPersonCamera.reset()
        SevereVisualEffectsOverlay.reset()
        SevereAudioController.reset()
        DownedMedicalHudOverlay.reset()
        org.ian.revivemod.neoforge.client.rig.ArticulatedPlayerRigRenderer.clearCache()
        org.ian.revivemod.neoforge.client.rig.OfflineDownedEntityRenderer.clearSkinCache()
        org.ian.revivemod.neoforge.client.rig.PlayerCorpseEntityRenderer.clearSkinCache()
        org.ian.revivemod.neoforge.client.rig.CorpseSkinCache.clear()
        showingActionBar = false
        hudTickCounter = 0
        activeReviveTargetEntityId = null
        cancelCooldownTicks = 0
        lastSentProneYaw = Double.NaN
        selfStandupActive = false
        giveUpHoldSent = false
        reductionCueTick = 0
        carryStabilizeSent = false
        activeCoopAssistTargetId = null
        carryKeyWasDown = false
        requireCarryKeyReleaseBeforeThrow = false
        carryThrowHoldTicks = 0
        lastSafeClientCarrierPos = null
    }
}
