package org.ian.revivemod.neoforge.client

import net.minecraft.client.Minecraft
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.ian.revivemod.common.animation.rig.DownedCameraCalculator
import org.ian.revivemod.common.carry.CarryManager
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper

/**
 * Positions the first-person camera at the articulated rig's actual head along `bodyYaw`
 * when the local player is downed (`SUPINE`, `PRONE`, `HALF_KNEELING`, `CRAMPED`), and
 * anchors the carried player's camera directly to the carrier's interpolated `getPosition(partialTick)`
 * and `yBodyRot` + continuous frame-rate-interpolated `pickupProgress`/`swapProgress` for
 * 100% flicker-free stability with solid-block raycast protection.
 */
object DownedFirstPersonCamera {
    private const val WALL_PULLBACK = 0.18
    private var smoothedOffset: Vec3? = null
    private var lastNanos: Long = 0L

    @JvmStatic
    fun computeFirstPersonHeadPosition(entity: Player, partialTick: Float): Vec3? {
        val local = Minecraft.getInstance().player ?: return null
        if (entity.id != local.id) return null

        val state = entity.getReviveState()
        if (!state.isDowned) {
            smoothedOffset = null
            lastNanos = 0L
            return null
        }

        // Phase 7.5B: Flicker-free carried camera — computed strictly from carrier's own interpolated
        // `getPosition(partialTick)` + interpolated `yBodyRot` + continuous pickup/swap clocks,
        // completely ignoring any server-reconciled micro-corrections on the carried entity!
        val carry = ClientReviveStateCache.getCarryByCarriedEntityId(entity.id)
        if (carry != null && !carry.removed) {
            val carrier = entity.level().getEntity(carry.carrierEntityId) as? LivingEntity
            if (carrier != null && carrier.isAlive) {
                val carrierPos = carrier.getPosition(partialTick)
                val cYaw = Mth.rotLerp(partialTick, carrier.yBodyRotO, carrier.yBodyRot).toDouble()
                val carrierScale = DownedPhysicsHelper.entityScaleOf(carrier)
                val carriedScale = DownedPhysicsHelper.entityScaleOf(entity)
                val (smoothPickup, smoothSwap) = ClientReviveStateCache.getSmoothedCarryProgress(carry)
                val headWorld = CarryManager.computeCarriedHeadWorldPosition(
                    carrierX = carrierPos.x,
                    carrierY = carrierPos.y,
                    carrierZ = carrierPos.z,
                    carrierYawDegrees = cYaw,
                    mode = carry.mode,
                    previousMode = carry.previousMode,
                    pickupProgress = smoothPickup,
                    swapProgress = smoothSwap,
                    carrierScale = carrierScale,
                    carriedScale = carriedScale
                )
                smoothedOffset = null
                lastNanos = 0L
                val origin = Vec3(carrierPos.x, carrierPos.y + 1.15 * carrierScale, carrierPos.z)
                val desired = Vec3(headWorld.x, headWorld.y, headWorld.z)
                return clipAgainstBlocks(entity, origin, desired)
            }
        }

        val gameTime = entity.level().gameTime
        val fallClock = ClientReviveStateCache.getFallClock(entity.id)
        val fallProgress = if (fallClock != null && fallClock.durationTicks > 0) {
            (((gameTime - fallClock.clientStartGameTime).toFloat() + partialTick) / fallClock.durationTicks.toFloat()).coerceIn(0f, 1f)
        } else if (state.fall.active && state.fall.durationTicks > 0) {
            ((state.fall.elapsedTicks + partialTick) / state.fall.durationTicks.toFloat()).coerceIn(0f, 1f)
        } else 1f
        val preFallState = fallClock?.preFallState ?: state.fall.preFallState

        val session = ClientReviveStateCache.getSessionByTargetEntityId(entity.id)
        val reviveProgress = if (session != null && !session.removed && session.liftingHelperCount > 0) {
            session.progress.toFloat()
        } else if (state.isHalfKneeling) {
            ((state.checkpointProgress - 0.50) * 2.0).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }

        val rawOffset = DownedCameraCalculator.calculateHeadOffset(
            posture = state.posture,
            bodyYawDegrees = state.bodyYaw,
            fallProgress = fallProgress,
            reviveProgress = reviveProgress,
            scale = DownedPhysicsHelper.entityScaleOf(entity),
            preFallState = preFallState
        )
        val targetOffset = Vec3(rawOffset.x, rawOffset.y, rawOffset.z)

        val now = System.nanoTime()
        val prev = smoothedOffset
        val currentOffset = if (prev != null && lastNanos > 0L) {
            val dt = ((now - lastNanos) / 1_000_000_000.0).coerceIn(0.001, 0.1)
            val alpha = 1.0 - kotlin.math.exp(-16.0 * dt)
            Vec3(
                Mth.lerp(alpha, prev.x, targetOffset.x),
                Mth.lerp(alpha, prev.y, targetOffset.y),
                Mth.lerp(alpha, prev.z, targetOffset.z)
            )
        } else {
            targetOffset
        }
        smoothedOffset = currentOffset
        lastNanos = now

        val basePos = entity.getPosition(partialTick)
        val origin = Vec3(basePos.x, basePos.y + currentOffset.y.coerceAtLeast(0.32), basePos.z)
        val desired = Vec3(basePos.x + currentOffset.x, basePos.y + currentOffset.y, basePos.z + currentOffset.z)
        return clipAgainstBlocks(entity, origin, desired)
    }

    private fun clipAgainstBlocks(entity: Player, origin: Vec3, desired: Vec3): Vec3 {
        val delta = desired.subtract(origin)
        val dist = delta.length()
        if (dist > 1e-4) {
            val hit = entity.level().clip(
                ClipContext(origin, desired, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, entity)
            )
            if (hit.type != HitResult.Type.MISS) {
                val hitDist = hit.location.distanceTo(origin)
                val safeDist = (hitDist - WALL_PULLBACK).coerceAtLeast(0.0)
                return origin.add(delta.scale(safeDist / dist))
            }
        }
        return desired
    }

    fun reset() {
        smoothedOffset = null
        lastNanos = 0L
    }
}
