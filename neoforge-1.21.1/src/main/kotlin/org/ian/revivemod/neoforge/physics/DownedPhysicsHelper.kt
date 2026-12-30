package org.ian.revivemod.neoforge.physics

import net.minecraft.core.BlockPos
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityDimensions
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.MoverType
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.piston.MovingPistonBlock
import net.minecraft.world.level.block.piston.PistonBaseBlock
import net.minecraft.world.level.block.piston.PistonHeadBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.ian.revivemod.common.math.AdaptiveCrawlHitbox
import org.ian.revivemod.common.math.CrawlHitboxMode
import org.ian.revivemod.common.math.DownedBoundingBoxCalculator
import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.ClimbDirection
import org.ian.revivemod.common.model.ClimbHitboxPhase
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.revive.HelperSlot
import org.ian.revivemod.common.state.LedgeClimbController
import org.ian.revivemod.neoforge.attachment.ReviveAttachments
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.bridge.ReviveClientBridge
import org.ian.revivemod.neoforge.carry.ServerCarryService
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.mixin.LivingEntitySwimAccessor
import org.ian.revivemod.neoforge.revive.ServerReviveService
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

data class LedgeProbeResult(
    val blockedAhead: Boolean,
    val ledgeHeight: Double,
    val hasHeadroom: Boolean
) {
    companion object {
        val NONE = LedgeProbeResult(blockedAhead = false, ledgeHeight = 0.0, hasHeadroom = false)
    }
}

data class DirectionalLedgeProbe(
    val valid: Boolean,
    val direction: ClimbDirection? = null,
    val ledgeHeight: Double = 0.0,
    val hasHeadroom: Boolean = false,
    val targetTopX: Double = 0.0,
    val targetTopZ: Double = 0.0
) {
    companion object {
        val NONE = DirectionalLedgeProbe(valid = false)
    }
}

data class CrampedExitSpot(
    val x: Double,
    val z: Double,
    val alignedYaw: Double
)

/**
 * Shared client/server physics helpers for:
 * - Posture-accurate downed AABBs (`SUPINE`/`PRONE` 1.65x0.6x0.5, `CRAMPED` 0.6x0.85x0.6, `HALF_KNEELING` 0.6x1.15x0.6)
 * - Instant `Pose.STANDING` restoration on revive completion (zero swimming pose flash)
 * - 1x1 pit `CRAMPED` auto-detection & horizontal push-out clipping protection
 * - Safe `PRONE` 45° cardinal hitbox rotation check
 * - Preserving vanilla physics (Levitation, Slime blocks, Pistons, Knockback)
 * - Stabilized forward-edge 1-block climb probe (eliminates 3% jitter with rectangular AABB)
 * - Disabling player-to-player push strictly between active revive helper(s) and downed target
 */
object DownedPhysicsHelper {
    val DOWNED_DIMENSIONS: EntityDimensions = EntityDimensions.scalable(0.6f, 0.5f).withEyeHeight(0.38f)
    val CRAMPED_DIMENSIONS: EntityDimensions = EntityDimensions.scalable(0.6f, 0.98f).withEyeHeight(0.94f)
    val HALF_KNEELING_DIMENSIONS: EntityDimensions = EntityDimensions.scalable(0.6f, 1.32f).withEyeHeight(1.22f)
    val CARRIED_PRINCESS_DIMENSIONS: EntityDimensions = EntityDimensions.scalable(0.5f, 0.55f).withEyeHeight(0.24f)
    val CARRIED_PIGGYBACK_DIMENSIONS: EntityDimensions = EntityDimensions.scalable(0.5f, 1.48f).withEyeHeight(1.32f)
    private val STANDING_DIMENSIONS: EntityDimensions = EntityDimensions.scalable(0.6f, 1.8f)
    private val HEADROOM_DIMENSIONS: EntityDimensions = EntityDimensions.scalable(0.58f, 0.95f)

    fun entityScaleOf(entity: Entity): Double {
        val raw = when (entity) {
            is OfflineDownedEntity -> entity.entityScale.toDouble()
            is PlayerCorpseEntity -> entity.entityScale.toDouble()
            is LivingEntity -> entity.scale.toDouble()
            else -> return 1.0
        }
        val cfg = if (entity.level().isClientSide) {
            ReviveClientBridge.INSTANCE.getClientSyncedConfig()
        } else {
            org.ian.revivemod.neoforge.config.ReviveServerConfig.toConfigData()
        }
        return ScaleAwareMetrics.resolveScale(raw, cfg)
    }

    fun dimensionsForCarried(mode: org.ian.revivemod.common.carry.CarryMode): EntityDimensions = when (mode) {
        org.ian.revivemod.common.carry.CarryMode.PIGGYBACK -> CARRIED_PIGGYBACK_DIMENSIONS
        org.ian.revivemod.common.carry.CarryMode.PRINCESS_CARRY -> CARRIED_PRINCESS_DIMENSIONS
    }

    fun getCarriedModeForPlayer(player: Player): org.ian.revivemod.common.carry.CarryMode? =
        if (player.level().isClientSide) {
            ReviveClientBridge.INSTANCE.getClientCarriedMode(player.id)
        } else {
            ServerCarryService.getSessionByCarried(player.uuid)?.mode
        }

    fun dimensionsForPosture(posture: DownedPosture, scale: Float = 1.0f): EntityDimensions {
        val base = when (posture) {
            DownedPosture.CRAMPED -> CRAMPED_DIMENSIONS
            DownedPosture.HALF_KNEELING -> HALF_KNEELING_DIMENSIONS
            DownedPosture.SUPINE, DownedPosture.PRONE -> DOWNED_DIMENSIONS
        }
        val s = ScaleAwareMetrics.clampScaleFloat(scale)
        return if (abs(s - 1.0f) < 1e-4f) base else base.scale(s)
    }

    @JvmStatic
    fun tryMakeDownedBoundingBox(player: Player): AABB? {
        if (player.level() == null) return null
        val attachmentType = ReviveAttachments.PLAYER_REVIVE_STATE
        if (!attachmentType.isBound || !player.hasData(attachmentType.get())) return null
        val state = player.getReviveState()
        if (!state.isDowned) return null
        val scale = entityScaleOf(player)

        // Phase 5 / 7.9: Mode-accurate non-suffocating hitbox while being carried (scaled by player Attributes.SCALE)
        val carriedMode = getCarriedModeForPlayer(player)
        if (carriedMode != null) {
            val half = 0.25 * scale
            val h = if (carriedMode == org.ian.revivemod.common.carry.CarryMode.PIGGYBACK) 1.45 * scale else 0.55 * scale
            return AABB(player.x - half, player.y, player.z - half, player.x + half, player.y + h, player.z + half)
        }

        // Phase 4.9: 3-phase dynamic hitbox during 1-block ledge climb (client & server synchronized!)
        val climbActive: Boolean
        val climbPhase: ClimbHitboxPhase
        val fromCramped: Boolean
        val localLedge = if (player.level().isClientSide && player.isLocalPlayer) {
            ReviveClientBridge.INSTANCE.getClientLocalLedgeClimbState()
        } else {
            null
        }
        if (localLedge != null && localLedge.active) {
            climbActive = true
            climbPhase = localLedge.hitboxPhase
            fromCramped = localLedge.fromCramped
        } else if (state.isClimbing) {
            climbActive = true
            climbPhase = state.climb.hitboxPhase
            fromCramped = state.climb.fromCramped
        } else {
            climbActive = false
            climbPhase = ClimbHitboxPhase.PREPARE_LYING
            fromCramped = false
        }

        if (climbActive) {
            val rawBox = LedgeClimbController.hitboxForPhase(
                centerX = player.x,
                centerY = player.y,
                centerZ = player.z,
                bodyYaw = state.bodyYaw,
                phase = climbPhase,
                fromCramped = fromCramped,
                scale = scale
            )
            val candidate = AABB(rawBox.minX, rawBox.minY, rawBox.minZ, rawBox.maxX, rawBox.maxY, rawBox.maxZ)
            // Phase 3 safety: only expand to full PRONE box on top if it fits without shoving into adjacent walls!
            if (climbPhase == ClimbHitboxPhase.TOP_SETTLE_PRONE && !player.level().noCollision(player, candidate)) {
                val compact = LedgeClimbController.hitboxForPhase(
                    player.x, player.y, player.z, state.bodyYaw, ClimbHitboxPhase.WALL_COMPACT_VERTICAL, fromCramped, scale = scale
                )
                return AABB(compact.minX, compact.minY, compact.minZ, compact.maxX, compact.maxY, compact.maxZ)
            }
            return candidate
        }

        val mode = if (state.tightTurnActive && state.posture == DownedPosture.PRONE && state.stage != DownedStage.SEVERE) {
            CrawlHitboxMode.TIGHT_TURN
        } else {
            CrawlHitboxMode.FULL_LYING
        }
        return makeDownedBoxAt(player.x, player.y, player.z, state.bodyYaw, state.posture, mode, scale = scale)
    }

    /**
     * Returns true if [entity] is currently participating in any active `ReviveSession`
     * (either as downed target, offline downed target, or `APPROACHING`/`LIFTING` helper).
     * Used to cancel passive collision pushing while preserving combat knockback (`LivingEntity#knockback`).
     */
    @JvmStatic
    fun isInActiveReviveSession(entity: Entity): Boolean {
        if (entity.level() == null) return false
        return if (entity.level().isClientSide) {
            ReviveClientBridge.INSTANCE.isClientEntityInActiveReviveSession(entity.id)
        } else {
            when (entity) {
                is Player -> {
                    val asTarget = ServerReviveService.getSessionForTarget(entity.uuid)
                    if (asTarget != null && asTarget.effectiveHelperCount > 0) return true
                    ServerReviveService.getSessionForHelper(entity.uuid) != null
                }
                is OfflineDownedEntity -> {
                    val owner = entity.ownerUuid ?: return false
                    val asTarget = ServerReviveService.getSessionForTarget(owner)
                    asTarget != null && asTarget.effectiveHelperCount > 0
                }
                else -> false
            }
        }
    }

    /**
     * Disables entity-to-entity passive push whenever either entity is participating in an active
     * `ReviveSession` (covering `APPROACHING` and `LIFTING` for both live players and `OfflineDownedEntity`),
     * while preserving external damage knockback (`LivingEntity#knockback`), pistons, and explosions.
     */
    @JvmStatic
    fun shouldIgnoreEntityPush(a: Entity, b: Entity): Boolean {
        if (a.level() == null || a.id == b.id) return false
        if (isInActiveReviveSession(a) || isInActiveReviveSession(b)) return true
        return if (a.level().isClientSide) {
            ReviveClientBridge.INSTANCE.isClientEntityInAnyCarrySession(a.id) &&
                ReviveClientBridge.INSTANCE.isClientEntityInAnyCarrySession(b.id)
        } else {
            val aId = if (a is OfflineDownedEntity) (a.ownerUuid ?: a.uuid) else a.uuid
            val bId = if (b is OfflineDownedEntity) (b.ownerUuid ?: b.uuid) else b.uuid
            ServerCarryService.areInSameCarrySession(aId, bId) ||
                ServerCarryService.isEntityCarried(aId) ||
                ServerCarryService.isEntityCarried(bId)
        }
    }

    fun makeDownedBoxAt(
        x: Double,
        y: Double,
        z: Double,
        bodyYaw: Double,
        posture: DownedPosture = DownedPosture.SUPINE,
        mode: CrawlHitboxMode = CrawlHitboxMode.FULL_LYING,
        scale: Double = 1.0
    ): AABB {
        val box = AdaptiveCrawlHitbox.calculateForMode(x, y, z, bodyYaw, posture, mode, scale = scale)
        return AABB(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)
    }

    /**
     * Evaluates adaptive `TIGHT_TURN` hitbox mode (`0.75 x 0.50 x 0.75`) for tight 1-block L-corners
     * while actively crawling in `PRONE` (`LIGHT`/`MEDIUM`). Always expands back to `FULL_LYING`
     * when clear, stationary in open space, or in `SEVERE`.
     */
    fun evaluateTightTurnMode(
        player: Player,
        state: org.ian.revivemod.common.model.PlayerReviveState,
        desiredMoveX: Double,
        desiredMoveZ: Double
    ): Boolean {
        val isMoving = desiredMoveX * desiredMoveX + desiredMoveZ * desiredMoveZ > 1e-4
        val currentMode = if (state.tightTurnActive) CrawlHitboxMode.TIGHT_TURN else CrawlHitboxMode.FULL_LYING
        if (state.stage == DownedStage.SEVERE || state.posture != DownedPosture.PRONE) {
            return false
        }
        val level = player.level()
        val scale = entityScaleOf(player)
        val fullBox = makeDownedBoxAt(player.x, player.y, player.z, state.bodyYaw, DownedPosture.PRONE, CrawlHitboxMode.FULL_LYING, scale = scale)
        val fullBlocked = !level.noCollision(player, fullBox)
        val tightBox = makeDownedBoxAt(player.x, player.y, player.z, state.bodyYaw, DownedPosture.PRONE, CrawlHitboxMode.TIGHT_TURN, scale = scale)
        val tightClear = level.noCollision(player, tightBox)

        val aheadClear = if (isMoving) {
            val len = sqrt(desiredMoveX * desiredMoveX + desiredMoveZ * desiredMoveZ).coerceAtLeast(1e-4)
            val nx = desiredMoveX / len
            val nz = desiredMoveZ / len
            val aheadBox = makeDownedBoxAt(
                player.x + nx * 0.28 * scale,
                player.y,
                player.z + nz * 0.28 * scale,
                state.bodyYaw,
                DownedPosture.PRONE,
                CrawlHitboxMode.TIGHT_TURN,
                scale = scale
            )
            level.noCollision(player, aheadBox)
        } else {
            false
        }

        val resolved = AdaptiveCrawlHitbox.resolveMode(
            stage = state.stage,
            posture = state.posture,
            isActivelyCrawling = isMoving,
            currentMode = currentMode,
            fullBoxBlocked = fullBlocked,
            tightBoxClear = tightClear,
            tightAheadClear = aheadClear
        )
        return resolved == CrawlHitboxMode.TIGHT_TURN
    }

    /**
     * Immediately zeroes vanilla `swimAmount` and `swimAmountO` so the vanilla renderer
     * never plays a residual crawl/lie-down flash while downed or right after returning to ALIVE.
     */
    fun clearSwimAnimation(entity: LivingEntity) {
        val accessor = entity as? LivingEntitySwimAccessor ?: return
        accessor.`revivemod$setSwimAmount`(0f)
        accessor.`revivemod$setSwimAmountO`(0f)
    }

    /**
     * Synchronizes all entity yaw fields (`yRot`, `yRotO`, `yBodyRot`, `yBodyRotO`, `yHeadRot`, `yHeadRotO`)
     * to [yawDegrees] so returning to `ALIVE` faces the exact direction of the final lift pose (no 180° flip).
     */
    fun applyStandingYaw(player: Player, yawDegrees: Float) {
        val normalized = Vec3d.normalizeYawDegrees(yawDegrees.toDouble()).toFloat()
        player.yRot = normalized
        player.yRotO = normalized
        player.yBodyRot = normalized
        player.yBodyRotO = normalized
        player.yHeadRot = normalized
        player.yHeadRotO = normalized
    }

    /**
     * Immediately restores `Pose.STANDING`, zeroes vanilla swim interpolation, synchronizes standing yaw
     * when provided, and recalculates bounding box on the exact same tick the player returns to `ALIVE`.
     */
    fun restoreStandingImmediately(player: Player, standingYaw: Float? = null) {
        player.forcedPose = null
        player.isSwimming = false
        clearSwimAnimation(player)
        if (standingYaw != null) {
            applyStandingYaw(player, standingYaw)
        }
        val standingScaled = STANDING_DIMENSIONS.scale(player.scale)
        val canStand = player.level().noCollision(player, standingScaled.makeBoundingBox(player.position()))
        if (canStand) {
            player.pose = Pose.STANDING
        }
        player.refreshDimensions()
        if (canStand) {
            player.boundingBox = standingScaled.makeBoundingBox(player.position())
        }
        clearSwimAnimation(player)
    }

    fun syncPoseAndDimensions(player: Player, isDowned: Boolean) {
        if (isDowned) {
            val state = player.getReviveState()
            if (player.isSprinting) player.isSprinting = false
            if (player.isShiftKeyDown) player.isShiftKeyDown = false
            if (player.isFallFlying) player.stopFallFlying()
            if (player.isPassenger) player.stopRiding()
            clearSwimAnimation(player)

            val targetPose = when (state.posture) {
                DownedPosture.CRAMPED, DownedPosture.HALF_KNEELING -> Pose.STANDING
                DownedPosture.SUPINE, DownedPosture.PRONE -> Pose.SWIMMING
            }
            if (player.forcedPose != targetPose) {
                player.forcedPose = targetPose
                player.refreshDimensions()
            } else {
                val expectedHeight = dimensionsForPosture(state.posture, player.scale).height
                if (kotlin.math.abs(player.bbHeight - expectedHeight) > 0.05f) {
                    player.refreshDimensions()
                }
            }
            val expectedBox = tryMakeDownedBoundingBox(player)
            if (expectedBox != null) {
                player.boundingBox = expectedBox
            }
        } else if (player.forcedPose != null) {
            restoreStandingImmediately(player)
        }
    }

    /**
     * Checks if the lying rectangular AABB (`1.65 x 0.6 x 0.5`) fits at the player's position
     * or via a gentle horizontal push-out. If confined inside a deep 1x1 pit (2+ blocks deep
     * with no horizontal exit), automatically returns [DownedPosture.CRAMPED] (`0.6 x 0.85 x 0.6`)
     * to prevent suffocation and wall clipping.
     */
    fun resolveFitPostureAndPushOut(
        player: Player,
        desiredPosture: DownedPosture,
        bodyYaw: Double
    ): DownedPosture {
        if (!desiredPosture.isLyingFlat) return desiredPosture
        val level = player.level()
        val scale = entityScaleOf(player)

        // 1. Check current spot for lying box
        val currentBox = makeDownedBoxAt(player.x, player.y, player.z, bodyYaw, desiredPosture, scale = scale)
        if (level.noCollision(player, currentBox)) {
            player.boundingBox = currentBox
            return desiredPosture
        }

        // 2. Try horizontal push-out rings to clear walls/corners
        val forward = Vec3d.fromYawDegrees(bodyYaw)
        val right = forward.horizontalRight()
        val directions = listOf(
            -forward, forward, right, -right,
            (-forward + right).horizontalNormalized(),
            (-forward - right).horizontalNormalized(),
            (forward + right).horizontalNormalized(),
            (forward - right).horizontalNormalized()
        )
        val radii = doubleArrayOf(0.15, 0.30, 0.45, 0.60, 0.75, 0.90)
        for (radius in radii) {
            for (dir in directions) {
                val candX = player.x + dir.x * radius * scale
                val candZ = player.z + dir.z * radius * scale
                val candBox = makeDownedBoxAt(candX, player.y, candZ, bodyYaw, desiredPosture, scale = scale)
                if (level.noCollision(player, candBox)) {
                    player.setPos(candX, player.y, candZ)
                    player.boundingBox = candBox
                    return desiredPosture
                }
            }
        }

        // 3. Also test perpendicular axis (in case player fell sideways in a 1-block-wide corridor!)
        val perpYaw = Vec3d.normalizeYawDegrees(bodyYaw + 90.0)
        val perpBox = makeDownedBoxAt(player.x, player.y, player.z, perpYaw, desiredPosture, scale = scale)
        if (level.noCollision(player, perpBox)) {
            player.boundingBox = perpBox
            return desiredPosture
        }

        // 4. Confined 1x1 shaft! Center cleanly in the middle of the block (floor+0.5) so compact hitbox never clips walls!
        val (centerX, centerZ) = DownedBoundingBoxCalculator.crampedBlockCenter(player.x, player.z)
        val centeredCrampedBox = makeDownedBoxAt(centerX, player.y, centerZ, bodyYaw, DownedPosture.CRAMPED, scale = scale)
        if (level.noCollision(player, centeredCrampedBox)) {
            player.setPos(centerX, player.y, centerZ)
            player.boundingBox = centeredCrampedBox
        } else {
            player.boundingBox = makeDownedBoxAt(player.x, player.y, player.z, bodyYaw, DownedPosture.CRAMPED, scale = scale)
        }
        return DownedPosture.CRAMPED
    }

    /**
     * Validates whether rotating `PRONE` `bodyYaw` from [oldYaw] to [newYaw] is collision-safe.
     * Always returns `false` in `SEVERE` (100% locked body yaw & hitbox).
     * When crossing a 45° cardinal axis boundary, only allows the rotation if the new rectangular AABB
     * does not collide with solid blocks.
     */
    fun canRotateProneYawSafely(player: Player, oldYaw: Double, newYaw: Double): Boolean {
        if (player.getReviveState().stage == DownedStage.SEVERE) return false
        val oldAxis = DownedBoundingBoxCalculator.axisForYaw(oldYaw)
        val newAxis = DownedBoundingBoxCalculator.axisForYaw(newYaw)
        if (oldAxis == newAxis) return true
        val newBox = makeDownedBoxAt(player.x, player.y, player.z, newYaw, DownedPosture.PRONE, scale = entityScaleOf(player))
        return player.level().noCollision(player, newBox)
    }

    /**
     * Returns true when external vanilla physics (Levitation, airborne flight/bounce, damage knockback,
     * Slime blocks, or active Pistons) should take priority over downed ground crawl clamping.
     * P0 optimized: checks `deltaMovement` fast-path before scanning surrounding blocks for pistons.
     */
    fun isExternalPhysicsActive(player: Player): Boolean {
        if (player.hasEffect(MobEffects.LEVITATION)) return true
        if (player.hurtTime > 0 || !player.onGround() || player.isInWater || player.isInLava || player.abilities.flying) {
            return true
        }
        val level = player.level()
        val belowPos = BlockPos.containing(player.x, player.y - 0.15, player.z)
        val belowState = level.getBlockState(belowPos)
        if (belowState.`is`(Blocks.SLIME_BLOCK) || belowState.block is PistonBaseBlock ||
            belowState.block is PistonHeadBlock || belowState.block is MovingPistonBlock
        ) {
            return true
        }
        // Fast-path: only scan the 3x3 surrounding blocks if entity has notable anomalous velocity
        val vel = player.deltaMovement
        if (abs(vel.y) <= 0.08 && vel.horizontalDistanceSqr() <= 0.04) {
            return false
        }
        val center = player.blockPosition()
        val cursor = BlockPos.MutableBlockPos()
        for (dx in -1..1) {
            for (dz in -1..1) {
                cursor.set(center.x + dx, center.y, center.z + dz)
                val state = level.getBlockState(cursor)
                val block = state.block
                if (block is MovingPistonBlock || block is PistonHeadBlock || state.`is`(Blocks.SLIME_BLOCK)) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Tests all 4 cardinal orientations (`0°`, `90°`, `180°`, `-90°`) with horizontal shifts along each
     * cardinal corridor so breaking even a single adjacent block immediately gives a clean `1.65 x 0.6`
     * `PRONE` exit spot without bouncing back into `CRAMPED`.
     */
    fun findCrampedExitSpot(player: Player, preferredYaw: Double): CrampedExitSpot? {
        val level = player.level()
        val snappedPreferred = when (Math.floorMod(kotlin.math.round(preferredYaw / 90.0).toInt(), 4)) {
            0 -> 0.0
            1 -> 90.0
            2 -> 180.0
            else -> -90.0
        }
        val candidateYaws = doubleArrayOf(
            snappedPreferred,
            Vec3d.normalizeYawDegrees(snappedPreferred + 90.0),
            Vec3d.normalizeYawDegrees(snappedPreferred - 90.0),
            Vec3d.normalizeYawDegrees(snappedPreferred + 180.0)
        )
        val shifts = doubleArrayOf(0.0, 0.25, 0.45, 0.52, 0.60)
        val scale = entityScaleOf(player)
        for (shift in shifts) {
            for (yaw in candidateYaws) {
                val dir = Vec3d.fromYawDegrees(yaw)
                val candX = player.x + dir.x * shift * scale
                val candZ = player.z + dir.z * shift * scale
                val box = makeDownedBoxAt(candX, player.y, candZ, yaw, DownedPosture.PRONE, scale = scale)
                if (level.noCollision(player, box)) {
                    return CrampedExitSpot(candX, candZ, yaw)
                }
            }
        }
        return null
    }

    /**
     * Checks whether a `CRAMPED` player now has enough horizontal room around them in at least one
     * of the 4 cardinal directions to smoothly exit into `PRONE` when pressing `[R]`.
     */
    fun canExitCrampedToProne(player: Player, bodyYaw: Double): Boolean =
        findCrampedExitSpot(player, bodyYaw) != null

    /**
     * Checks whether a `CRAMPED` player has at least one climbable 1-block ledge in any of the 4 cardinal directions.
     */
    fun canClimbAnyDirectionFromCramped(player: Player): Boolean {
        val cardinals = doubleArrayOf(0.0, 90.0, 180.0, -90.0)
        for (yaw in cardinals) {
            if (probeDirectionalLedge(player, yaw, yaw, DownedPosture.CRAMPED).valid) {
                return true
            }
        }
        return false
    }

    /**
     * Probes for a climbable 1-block solid ledge in the look cone (`FORWARD`, `LEFT`, or `RIGHT` for PRONE,
     * or any look direction for CRAMPED pit-exit climbing).
     * Validates that the obstacle is <= 1 block tall and that at least 1 block of vertical headroom
     * is free above the ledge top so the lying body fits cleanly on top.
     */
    fun probeDirectionalLedge(
        player: Player,
        bodyYaw: Double,
        lookYaw: Double,
        posture: DownedPosture = DownedPosture.PRONE
    ): DirectionalLedgeProbe {
        val direction = LedgeClimbController.resolveClimbDirection(bodyYaw, lookYaw, posture)
            ?: return DirectionalLedgeProbe.NONE
        val worldDir = LedgeClimbController.worldDirectionFor(bodyYaw, direction, lookYaw, posture)
        val level = player.level()
        val bb = player.boundingBox

        val halfX = (bb.maxX - bb.minX) * 0.5
        val halfZ = (bb.maxZ - bb.minZ) * 0.5
        val edgeDist = abs(worldDir.x) * halfX + abs(worldDir.z) * halfZ
        val sensorCenterX = player.x + worldDir.x * (edgeDist + 0.24)
        val sensorCenterZ = player.z + worldDir.z * (edgeDist + 0.24)

        val sensorHalf = 0.22
        val probeBox = AABB(
            sensorCenterX - sensorHalf,
            player.y + 0.08,
            sensorCenterZ - sensorHalf,
            sensorCenterX + sensorHalf,
            player.y + 0.55,
            sensorCenterZ + sensorHalf
        )
        if (level.noCollision(player, probeBox)) {
            return DirectionalLedgeProbe.NONE
        }

        val searchBox = AABB(
            probeBox.minX,
            player.y,
            probeBox.minZ,
            probeBox.maxX,
            player.y + LedgeClimbController.MAX_LEDGE_HEIGHT + 0.35,
            probeBox.maxZ
        )

        var maxObstacleTopY = player.y
        val cursor = BlockPos.MutableBlockPos()
        for (bx in floor(searchBox.minX).toInt()..floor(searchBox.maxX).toInt()) {
            for (by in floor(searchBox.minY).toInt()..floor(searchBox.maxY).toInt()) {
                for (bz in floor(searchBox.minZ).toInt()..floor(searchBox.maxZ).toInt()) {
                    cursor.set(bx, by, bz)
                    val state = level.getBlockState(cursor)
                    if (state.isAir) continue
                    val shape = state.getCollisionShape(level, cursor)
                    if (shape.isEmpty) continue
                    val worldBounds = shape.bounds().move(bx.toDouble(), by.toDouble(), bz.toDouble())
                    if (worldBounds.intersects(probeBox.minX, player.y, probeBox.minZ, probeBox.maxX, player.y + 1.35, probeBox.maxZ)) {
                        maxObstacleTopY = max(maxObstacleTopY, worldBounds.maxY)
                    }
                }
            }
        }

        val ledgeHeight = maxObstacleTopY - player.y
        if (ledgeHeight < LedgeClimbController.MIN_LEDGE_HEIGHT || ledgeHeight > LedgeClimbController.MAX_LEDGE_HEIGHT) {
            return DirectionalLedgeProbe(valid = false, direction = direction, ledgeHeight = ledgeHeight, hasHeadroom = false)
        }

        // Compute target landing spot on top of the ledge block so the body settles fully onto the surface
        val targetBlockCenterX = floor(sensorCenterX) + 0.5
        val targetBlockCenterZ = floor(sensorCenterZ) + 0.5
        val targetTopX = if (abs(worldDir.x) > abs(worldDir.z)) {
            targetBlockCenterX + worldDir.x * 0.18
        } else {
            player.x + worldDir.x * (edgeDist + 0.48)
        }
        val targetTopZ = if (abs(worldDir.z) >= abs(worldDir.x)) {
            targetBlockCenterZ + worldDir.z * 0.18
        } else {
            player.z + worldDir.z * (edgeDist + 0.48)
        }

        // Require at least 1 block of free vertical headroom above the ledge top (both rise path & landing spot)
        val destHeadroomBox = HEADROOM_DIMENSIONS.makeBoundingBox(targetTopX, maxObstacleTopY + 0.04, targetTopZ)
        val riseHeadroomBox = DOWNED_DIMENSIONS.makeBoundingBox(player.x, maxObstacleTopY + 0.04, player.z)
        val hasHeadroom = level.noCollision(player, destHeadroomBox) && level.noCollision(player, riseHeadroomBox)

        return DirectionalLedgeProbe(
            valid = hasHeadroom,
            direction = direction,
            ledgeHeight = ledgeHeight,
            hasHeadroom = hasHeadroom,
            targetTopX = targetTopX,
            targetTopZ = targetTopZ
        )
    }

    fun hasDirectionalClimbHeadroom(player: Player, targetX: Double, targetY: Double, targetZ: Double): Boolean {
        val level = player.level()
        val surfaceY = targetY - LedgeClimbController.TOP_SETTLE_CLEARANCE
        val destBox = HEADROOM_DIMENSIONS.makeBoundingBox(targetX, surfaceY + 0.04, targetZ)
        val riseBox = DOWNED_DIMENSIONS.makeBoundingBox(player.x, surfaceY + 0.04, player.z)
        return level.noCollision(player, destBox) && level.noCollision(player, riseBox)
    }

    fun applyDirectionalLedgeStep(
        player: Player,
        desiredX: Double?,
        desiredY: Double?,
        desiredZ: Double?,
        completed: Boolean
    ) {
        if (desiredX == null || desiredY == null || desiredZ == null) return
        player.fallDistance = 0f
        val dx = desiredX - player.x
        val dy = desiredY - player.y
        val dz = desiredZ - player.z
        if (abs(dy) > 1e-5) {
            player.move(MoverType.SELF, Vec3(0.0, dy, 0.0))
        }
        if (abs(dx) > 1e-5 || abs(dz) > 1e-5) {
            player.move(MoverType.SELF, Vec3(dx, 0.0, dz))
        }
        val finalVy = if (dy >= 0.0 || completed) max(0.0, player.deltaMovement.y) else player.deltaMovement.y
        player.setDeltaMovement(0.0, finalVy, 0.0)
        if (completed) {
            player.setOnGround(true)
        }
    }

    fun isSlotBlockedForHelper(helper: Player, slotX: Double, slotZ: Double): Boolean {
        val box = STANDING_DIMENSIONS.scale(helper.scale).makeBoundingBox(slotX, helper.y + 0.05, slotZ)
        return !helper.level().noCollision(helper, box)
    }

    /**
     * Locks helper in `IN_PLACE_SAFE` mode (1x1 pillar / narrow bridge / cliff ledge):
     * NEVER moves `(X, Z)`, only zeroes ground horizontal drift and smoothly turns yaw toward the downed target.
     */
    fun lockHelperInPlaceFacing(helper: Player, facingYaw: Double) {
        if (helper.isSprinting) helper.isSprinting = false
        if (helper.hurtTime > 0 || helper.hasEffect(MobEffects.LEVITATION)) return
        if (helper.onGround()) {
            helper.setDeltaMovement(0.0, helper.deltaMovement.y, 0.0)
        }
        val deltaYaw = wrapAngleDiff(facingYaw.toFloat() - helper.yBodyRot)
        helper.yBodyRot += deltaYaw.coerceIn(-22f, 22f)
    }

    fun guideHelperTowardCoordinates(helper: Player, slotX: Double, slotZ: Double, slotYaw: Double) {
        if (helper.isSprinting) helper.isSprinting = false
        // Preserve knockback/levitation impulses if an external attacker hits the helper
        if (helper.hurtTime > 0 || helper.hasEffect(MobEffects.LEVITATION)) return

        val dx = slotX - helper.x
        val dz = slotZ - helper.z
        val dist = sqrt(dx * dx + dz * dz)
        if (dist > 0.04 && dist < 3.0) {
            val maxStep = 0.16
            val step = (dist * 0.30).coerceAtMost(maxStep)
            helper.move(MoverType.SELF, Vec3((dx / dist) * step, 0.0, (dz / dist) * step))
        }
        // Only zero horizontal velocity on ground; preserve vertical physics (gravity/slime/levitation)
        if (helper.onGround()) {
            helper.setDeltaMovement(0.0, helper.deltaMovement.y, 0.0)
        }

        val deltaYaw = wrapAngleDiff(slotYaw.toFloat() - helper.yBodyRot)
        helper.yBodyRot += deltaYaw.coerceIn(-20f, 20f)
    }

    fun guideHelperTowardSlot(helper: Player, slot: HelperSlot) {
        guideHelperTowardCoordinates(helper, slot.x, slot.z, slot.yawDegrees)
    }

    private fun wrapAngleDiff(diff: Float): Float {
        var wrapped = diff % 360f
        if (wrapped >= 180f) wrapped -= 360f
        if (wrapped < -180f) wrapped += 360f
        return wrapped
    }
}
