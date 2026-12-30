package org.ian.revivemod.common.rescue

import org.ian.revivemod.common.math.Vec3d
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Lifecycle state machine for the `/revivemod sendhelp` RP Guardian Rescuer NPC.
 */
enum class GuardianState(val serializedName: String) {
    /** Sprinting toward the downed player; teleports with Ender Pearl effect if unreachable after 5s (100 ticks). */
    APPROACHING("approaching"),

    /** Participating in a real ReviveSession on the downed player until 100% revived. */
    REVIVING("reviving"),

    /** Running away out of the rescued player's field of view after completion or abort. */
    FLEEING("fleeing"),

    /** Ready to vanish in a clean portal + poof particle burst. */
    DESPAWNING("despawning");

    companion object {
        fun fromName(name: String): GuardianState? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * One-shot action emitted by [GuardianRescueLogic.tick] for the platform entity to execute.
 */
enum class GuardianAction {
    NONE,
    TELEPORT_TO_TARGET,
    START_REVIVE,
    BEGIN_FLEE,
    DESPAWN_PARTICLES
}

/**
 * Pure runtime state tracked per Guardian Rescuer instance.
 */
data class GuardianRuntimeState(
    val state: GuardianState = GuardianState.APPROACHING,
    val stateTicks: Int = 0,
    val teleportCount: Int = 0
)

/**
 * Result of advancing [GuardianRescueLogic.tick] by one server tick.
 */
data class GuardianTickResult(
    val nextState: GuardianRuntimeState,
    val action: GuardianAction
)

/**
 * Pure Kotlin domain logic for `/revivemod sendhelp` ("Guardian Angel" RP rescuer):
 * - Selects spawn points in `[8, 16]` block radius prioritizing locations strictly outside the
 *   downed player's camera FOV (`dot(lookDir, toSpawnDir) < -0.25`, i.e., behind/off-screen).
 * - Runs the 4-state rescue FSM (`APPROACHING` -> `REVIVING` -> `FLEEING` -> `DESPAWNING`) with:
 *   - 5-second (`100` ticks) safety teleport fallback if blocked by terrain/walls/pits.
 *   - Immediate abort to `FLEEING` if the target dies, disconnects, or is revived by someone else.
 *   - Automatic despawn as soon as out of target's line of sight / FOV (after brief run-away) OR after 5s (`100` ticks).
 */
object GuardianRescueLogic {
    const val MIN_SPAWN_RADIUS: Double = 8.0
    const val MAX_SPAWN_RADIUS: Double = 16.0
    const val PREFERRED_SPAWN_RADIUS: Double = 11.5
    const val OUT_OF_FOV_DOT_THRESHOLD: Double = -0.25
    const val APPROACH_TELEPORT_TIMEOUT_TICKS: Int = 100
    const val FLEE_DESPAWN_TIMEOUT_TICKS: Int = 100
    const val MIN_FLEE_TICKS_BEFORE_LOS_DESPAWN: Int = 14
    const val REVIVE_REACH_DISTANCE: Double = 2.05

    /**
     * Returns the horizontal dot product between [playerLook] and the direction from [playerPos] to [point].
     * Negative values mean [point] is behind the player's camera.
     */
    fun horizontalLookDot(playerPos: Vec3d, playerLook: Vec3d, point: Vec3d): Double {
        val lookHoriz = playerLook.horizontalNormalized()
        if (lookHoriz.isHorizontalNearZero()) return -1.0
        val toPoint = Vec3d(point.x - playerPos.x, 0.0, point.z - playerPos.z).horizontalNormalized()
        if (toPoint.isHorizontalNearZero()) return 1.0
        return lookHoriz.dot(toPoint)
    }

    /**
     * Returns `true` when [point] sits cleanly outside the player's camera cone (`dot < -0.25`).
     */
    fun isOutsidePlayerFov(playerPos: Vec3d, playerLook: Vec3d, point: Vec3d): Boolean =
        horizontalLookDot(playerPos, playerLook, point) < OUT_OF_FOV_DOT_THRESHOLD

    /**
     * Picks the best valid spawn location from pre-validated ground [candidates] within `[8, 16]` blocks:
     * 1. Strongly prefers candidates strictly behind the camera (`dot < -0.25`), scoring by most-behind
     *    alignment and proximity to [PREFERRED_SPAWN_RADIUS].
     * 2. Falls back to the most off-axis valid candidate within `[8, 16]` blocks if all behind-camera spots are blocked.
     */
    fun selectBestSpawnPoint(
        playerPos: Vec3d,
        playerLook: Vec3d,
        candidates: List<Vec3d>,
        minRadius: Double = MIN_SPAWN_RADIUS,
        maxRadius: Double = MAX_SPAWN_RADIUS
    ): Vec3d? {
        val inRange = candidates.filter { c ->
            val dx = c.x - playerPos.x
            val dz = c.z - playerPos.z
            val dist = sqrt(dx * dx + dz * dz)
            dist in minRadius..maxRadius
        }
        if (inRange.isEmpty()) return null

        val behindCamera = inRange.filter { isOutsidePlayerFov(playerPos, playerLook, it) }
        val pool = if (behindCamera.isNotEmpty()) behindCamera else inRange

        return pool.minByOrNull { c ->
            val dot = horizontalLookDot(playerPos, playerLook, c)
            val dx = c.x - playerPos.x
            val dz = c.z - playerPos.z
            val dist = sqrt(dx * dx + dz * dz)
            val distPenalty = abs(dist - PREFERRED_SPAWN_RADIUS) * 0.06
            // Lower score = further behind player (dot near -1.0) and close to ideal ~11.5 block distance
            dot + distPenalty
        }
    }

    /**
     * Computes a clean horizontal escape direction pointing away from the player (preferring behind the player's FOV).
     */
    fun computeFleeDirection(playerPos: Vec3d, playerLook: Vec3d, guardianPos: Vec3d): Vec3d {
        val awayFromPlayer = Vec3d(guardianPos.x - playerPos.x, 0.0, guardianPos.z - playerPos.z).horizontalNormalized()
        val behindLook = (-playerLook).horizontalNormalized()
        val combined = when {
            awayFromPlayer.isHorizontalNearZero() && behindLook.isHorizontalNearZero() -> Vec3d(0.0, 0.0, 1.0)
            awayFromPlayer.isHorizontalNearZero() -> behindLook
            behindLook.isHorizontalNearZero() -> awayFromPlayer
            else -> Vec3d(
                awayFromPlayer.x * 0.65 + behindLook.x * 0.35,
                0.0,
                awayFromPlayer.z * 0.65 + behindLook.z * 0.35
            ).horizontalNormalized()
        }
        return if (combined.isHorizontalNearZero()) behindLook else combined
    }

    /**
     * Advances the Guardian Rescuer FSM by 1 server tick.
     */
    fun tick(
        current: GuardianRuntimeState,
        targetPresentAndAlive: Boolean,
        targetStillDowned: Boolean,
        distanceToTarget: Double,
        isCurrentlyRevivingTarget: Boolean,
        isVisibleToTarget: Boolean
    ): GuardianTickResult {
        return when (current.state) {
            GuardianState.APPROACHING -> {
                if (!targetPresentAndAlive || !targetStillDowned) {
                    return GuardianTickResult(
                        nextState = current.copy(state = GuardianState.FLEEING, stateTicks = 0),
                        action = GuardianAction.BEGIN_FLEE
                    )
                }
                if (distanceToTarget <= REVIVE_REACH_DISTANCE) {
                    return GuardianTickResult(
                        nextState = current.copy(state = GuardianState.REVIVING, stateTicks = 0),
                        action = GuardianAction.START_REVIVE
                    )
                }
                val nextTicks = current.stateTicks + 1
                if (nextTicks >= APPROACH_TELEPORT_TIMEOUT_TICKS) {
                    return GuardianTickResult(
                        nextState = current.copy(
                            state = GuardianState.REVIVING,
                            stateTicks = 0,
                            teleportCount = current.teleportCount + 1
                        ),
                        action = GuardianAction.TELEPORT_TO_TARGET
                    )
                }
                GuardianTickResult(
                    nextState = current.copy(stateTicks = nextTicks),
                    action = GuardianAction.NONE
                )
            }

            GuardianState.REVIVING -> {
                if (!targetPresentAndAlive || !targetStillDowned) {
                    return GuardianTickResult(
                        nextState = current.copy(state = GuardianState.FLEEING, stateTicks = 0),
                        action = GuardianAction.BEGIN_FLEE
                    )
                }
                val nextTicks = current.stateTicks + 1
                val action = if (!isCurrentlyRevivingTarget) GuardianAction.START_REVIVE else GuardianAction.NONE
                GuardianTickResult(
                    nextState = current.copy(stateTicks = nextTicks),
                    action = action
                )
            }

            GuardianState.FLEEING -> {
                val nextTicks = current.stateTicks + 1
                val escapedView = !isVisibleToTarget && nextTicks >= MIN_FLEE_TICKS_BEFORE_LOS_DESPAWN
                val timedOut = nextTicks >= FLEE_DESPAWN_TIMEOUT_TICKS
                if (escapedView || timedOut) {
                    return GuardianTickResult(
                        nextState = current.copy(state = GuardianState.DESPAWNING, stateTicks = 0),
                        action = GuardianAction.DESPAWN_PARTICLES
                    )
                }
                GuardianTickResult(
                    nextState = current.copy(stateTicks = nextTicks),
                    action = GuardianAction.NONE
                )
            }

            GuardianState.DESPAWNING -> GuardianTickResult(
                nextState = current,
                action = GuardianAction.DESPAWN_PARTICLES
            )
        }
    }
}
