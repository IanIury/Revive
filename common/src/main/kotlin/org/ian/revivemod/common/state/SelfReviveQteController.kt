package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.config.SelfReviveQteMode
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.trauma.LuckTraumaCalculator
import org.ian.revivemod.common.trauma.TraumaSeverity
import kotlin.math.abs

enum class QteAttemptOutcome {
    NONE,
    HIT_STAGE,
    LUCK_SAVED,
    SUCCESS_REVIVED,
    FAILED_ESCALATED
}

/**
 * Pure Kotlin state for the `LIGHT`-stage Self-Revive QTE mini-challenge.
 * Supports BOTH deterministic continuous monotonic clock evaluation (`evaluateCursorPos(state, elapsedSeconds)`)
 * so renderer and input share a single source of truth, AND legacy tick progression for tests.
 */
data class SelfReviveQteState(
    val active: Boolean = false,
    val completedStages: Int = 0,
    val totalStages: Int = 5,
    val cursorPos: Double = 0.0,
    val cursorDirection: Int = 1,
    val cursorSpeedPerTick: Double = 0.036,
    val targetZoneStart: Double = 0.41,
    val targetZoneEnd: Double = 0.58,
    val flashFeedbackTicks: Int = 0,
    val lastHitSucceeded: Boolean = true,
    val lastLuckSaved: Boolean = false,
    val stageAnchorPos: Double = 0.04,
    val stageAnchorDirection: Int = 1
) {
    /** Speed in normalized track units per second (`cursorSpeedPerTick * 20`). */
    val cursorSpeedPerSecond: Double
        get() = cursorSpeedPerTick * 20.0

    val isCursorInZone: Boolean
        get() = cursorPos in targetZoneStart..targetZoneEnd

    companion object {
        val IDLE = SelfReviveQteState()
    }
}

data class QtePressResult(
    val state: SelfReviveQteState,
    val outcome: QteAttemptOutcome,
    val usedClientPosition: Boolean = false
)

/**
 * Pure Kotlin controller for the Self-Revive QTE mini-challenge in `LIGHT` (Phase 4.98):
 * - **Single source of truth monotonic clock:** [evaluateCursorPos] uses a continuous deterministic triangle wave
 *   from `(stageAnchorPos, stageAnchorDirection, cursorSpeedPerSecond, elapsedSeconds)` so 60/144fps rendering
 *   and input hit-testing match identically with zero tick-quantization lag.
 * - **Hitbox forgiveness margin:** logical hit window extends `[zoneStart - margin, zoneEnd + margin]` where
 *   `margin = config.selfReviveHitForgiveness + CURSOR_HALF_WIDTH_NORMALIZED`, so touching the green edge counts cleanly.
 * - **Server latency validation:** [evaluateServerAttempt] verifies `abs(clientCursorPos - expectedServerPos) <= 0.12 + speedPerSec * 0.15`
 *   and evaluates the hit using the exact `clientCursorPos` the player saw on screen when valid.
 * - **Custom attribute support:** `self_revive_window_bonus` (`-0.5..1.0`) scales target zone width cleanly.
 */
object SelfReviveQteController {
    /** Visual cursor is 4px wide on a 172px track -> half-width normalized is ~0.0116. */
    const val CURSOR_HALF_WIDTH_NORMALIZED: Double = 2.0 / 172.0

    fun isEligible(
        state: PlayerReviveState,
        config: ReviveConfigData,
        isSingleplayerOrSolo: Boolean
    ): Boolean {
        if (!config.enabled || state.stage != DownedStage.LIGHT) return false
        if (state.isRolling || state.isFalling || state.isClimbing) return false
        val modeAllowed = when (config.selfReviveQteMode) {
            SelfReviveQteMode.DISABLED -> false
            SelfReviveQteMode.SINGLEPLAYER_ONLY -> isSingleplayerOrSolo
            SelfReviveQteMode.ALWAYS -> true
        }
        if (!modeAllowed) return false
        if (config.selfReviveQteRequiresNoSevereTrauma &&
            state.resolvedActiveTraumas().highestSeverity() == TraumaSeverity.SEVERE
        ) {
            return false
        }
        return true
    }

    fun start(
        config: ReviveConfigData,
        seed: Long = 0L,
        windowBonus: Double = 0.0
    ): SelfReviveQteState {
        val total = config.selfReviveQteStagesCount.coerceIn(1, 10)
        val (zoneStart, zoneEnd) = buildTargetZone(stageIndex = 0, seed = seed, windowBonus = windowBonus)
        return SelfReviveQteState(
            active = true,
            completedStages = 0,
            totalStages = total,
            cursorPos = 0.04,
            cursorDirection = 1,
            cursorSpeedPerTick = speedForStage(0),
            targetZoneStart = zoneStart,
            targetZoneEnd = zoneEnd,
            stageAnchorPos = 0.04,
            stageAnchorDirection = 1
        )
    }

    /**
     * Continuous deterministic ping-pong position & direction at [elapsedSeconds] since the current stage began.
     * Shared identically between high-FPS client rendering, client input capture, and server validation!
     */
    fun evaluateCursorAt(state: SelfReviveQteState, elapsedSeconds: Double): Pair<Double, Int> {
        if (!state.active) return state.cursorPos to state.cursorDirection
        val dt = elapsedSeconds.coerceAtLeast(0.0)
        val travel = state.stageAnchorPos + state.stageAnchorDirection * (state.cursorSpeedPerSecond * dt)
        return pingPongUnit(travel, state.stageAnchorDirection)
    }

    fun evaluateCursorPos(state: SelfReviveQteState, elapsedSeconds: Double): Double =
        evaluateCursorAt(state, elapsedSeconds).first

    /** Pure triangle-wave bounce within `[0.0, 1.0]` returning `(pos, dir)`. */
    fun pingPongUnit(raw: Double, initialDir: Int): Pair<Double, Int> {
        // Period is 2.0 (0 -> 1 -> 0)
        var m = raw % 2.0
        if (m < 0.0) m += 2.0
        return if (m <= 1.0) {
            val dir = if (initialDir >= 0) 1 else -1
            // If raw was negative and folded into [0,1], direction flipped when reflecting at 0
            val flips = kotlin.math.floor(raw).toLong()
            val resolvedDir = if ((flips and 1L) == 0L) dir else -dir
            m.coerceIn(0.0, 1.0) to resolvedDir
        } else {
            val pos = (2.0 - m).coerceIn(0.0, 1.0)
            val flips = kotlin.math.floor(raw).toLong()
            val dir = if (initialDir >= 0) 1 else -1
            val resolvedDir = if ((flips and 1L) == 0L) dir else -dir
            pos to resolvedDir
        }
    }

    /** Total logical hit forgiveness margin added to each side of `[zoneStart, zoneEnd]`. */
    fun effectiveHitMargin(config: ReviveConfigData): Double =
        config.selfReviveHitForgiveness.coerceIn(0.0, 0.15) + CURSOR_HALF_WIDTH_NORMALIZED

    /** Returns true if [cursorPos] hits `[zoneStart, zoneEnd]` including forgiveness + visual cursor half-width. */
    fun isHit(
        cursorPos: Double,
        zoneStart: Double,
        zoneEnd: Double,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): Boolean {
        val margin = effectiveHitMargin(config)
        return cursorPos >= (zoneStart - margin) && cursorPos <= (zoneEnd + margin)
    }

    /** Lightweight server ping/latency anti-cheat tolerance (`0.12 + speedPerSec * 0.15`). */
    fun latencyTolerance(speedPerSecond: Double): Double =
        0.12 + speedPerSecond.coerceAtLeast(0.0) * 0.15

    fun isClientPositionWithinLatencyTolerance(
        clientCursorPos: Double,
        expectedServerCursorPos: Double,
        speedPerSecond: Double
    ): Boolean {
        if (clientCursorPos.isNaN() || clientCursorPos < -0.02 || clientCursorPos > 1.02) return false
        return abs(clientCursorPos - expectedServerCursorPos) <= latencyTolerance(speedPerSecond)
    }

    fun tick(current: SelfReviveQteState): SelfReviveQteState {
        if (!current.active) return current
        var nextPos = current.cursorPos + current.cursorDirection * current.cursorSpeedPerTick
        var nextDir = current.cursorDirection
        if (nextPos >= 1.0) {
            nextPos = 1.0 - (nextPos - 1.0)
            nextDir = -1
        } else if (nextPos <= 0.0) {
            nextPos = -nextPos
            nextDir = 1
        }
        return current.copy(
            cursorPos = nextPos.coerceIn(0.0, 1.0),
            cursorDirection = nextDir,
            flashFeedbackTicks = (current.flashFeedbackTicks - 1).coerceAtLeast(0),
            lastLuckSaved = if (current.flashFeedbackTicks <= 1) false else current.lastLuckSaved
        )
    }

    /**
     * Authoritative server-side evaluation of a client QTE press:
     * validates `clientCursorPos` against the server's monotonic clock within ping tolerance,
     * and when valid judges the hit using the exact `clientCursorPos` the player saw on screen.
     */
    fun evaluateServerAttempt(
        serverState: SelfReviveQteState,
        serverElapsedSeconds: Double,
        clientCursorPos: Double,
        seed: Long = 0L,
        luck: Double = 0.0,
        luckSaveRoll: Double = 1.0,
        windowBonus: Double = 0.0,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): QtePressResult {
        if (!serverState.active) {
            return QtePressResult(serverState, QteAttemptOutcome.NONE, usedClientPosition = false)
        }
        val (expectedPos, expectedDir) = evaluateCursorAt(serverState, serverElapsedSeconds)
        val withinTol = isClientPositionWithinLatencyTolerance(
            clientCursorPos = clientCursorPos,
            expectedServerCursorPos = expectedPos,
            speedPerSecond = serverState.cursorSpeedPerSecond
        )
        val evaluatedPos = if (withinTol) clientCursorPos.coerceIn(0.0, 1.0) else expectedPos
        val snapshot = serverState.copy(cursorPos = evaluatedPos, cursorDirection = expectedDir)
        return submitPress(
            current = snapshot,
            seed = seed,
            luck = luck,
            luckSaveRoll = luckSaveRoll,
            windowBonus = windowBonus,
            config = config
        ).copy(usedClientPosition = withinTol)
    }

    fun submitPress(
        current: SelfReviveQteState,
        seed: Long = 0L,
        luck: Double = 0.0,
        luckSaveRoll: Double = 1.0,
        config: ReviveConfigData = ReviveConfigData.DEFAULT,
        windowBonus: Double = 0.0
    ): QtePressResult {
        if (!current.active) {
            return QtePressResult(current, QteAttemptOutcome.NONE)
        }
        if (isHit(current.cursorPos, current.targetZoneStart, current.targetZoneEnd, config)) {
            val nextCompleted = current.completedStages + 1
            if (nextCompleted >= current.totalStages) {
                return QtePressResult(
                    state = SelfReviveQteState.IDLE,
                    outcome = QteAttemptOutcome.SUCCESS_REVIVED
                )
            }
            val (zoneStart, zoneEnd) = buildTargetZone(
                stageIndex = nextCompleted,
                seed = seed + nextCompleted * 31L,
                windowBonus = windowBonus
            )
            val nextDir = -current.cursorDirection
            return QtePressResult(
                state = current.copy(
                    completedStages = nextCompleted,
                    cursorSpeedPerTick = speedForStage(nextCompleted),
                    targetZoneStart = zoneStart,
                    targetZoneEnd = zoneEnd,
                    cursorDirection = nextDir,
                    stageAnchorPos = current.cursorPos,
                    stageAnchorDirection = nextDir,
                    flashFeedbackTicks = 8,
                    lastHitSucceeded = true,
                    lastLuckSaved = false
                ),
                outcome = QteAttemptOutcome.HIT_STAGE
            )
        }

        // Positive Luck can occasionally forgive a miss without failing the challenge!
        val saveChance = LuckTraumaCalculator.qteMissSaveChance(luck, config)
        if (saveChance > 0.0 && luckSaveRoll.coerceIn(0.0, 0.999999) < saveChance) {
            val nextDir = -current.cursorDirection
            return QtePressResult(
                state = current.copy(
                    cursorDirection = nextDir,
                    stageAnchorPos = current.cursorPos,
                    stageAnchorDirection = nextDir,
                    flashFeedbackTicks = 12,
                    lastHitSucceeded = true,
                    lastLuckSaved = true
                ),
                outcome = QteAttemptOutcome.LUCK_SAVED
            )
        }

        return QtePressResult(
            state = SelfReviveQteState.IDLE,
            outcome = QteAttemptOutcome.FAILED_ESCALATED
        )
    }

    private fun speedForStage(stageIndex: Int): Double =
        (0.036 + stageIndex * 0.0085).coerceAtMost(0.076)

    fun buildTargetZone(
        stageIndex: Int,
        seed: Long,
        windowBonus: Double = 0.0
    ): Pair<Double, Double> {
        val baseWidth = (0.17 - stageIndex * 0.018).coerceAtLeast(0.095)
        val clampedBonus = windowBonus.coerceIn(-0.5, 1.0)
        val width = (baseWidth * (1.0 + clampedBonus)).coerceIn(0.04, 0.50)
        val hash = ((seed * 1103515245L + 12345L + stageIndex * 7919L) ushr 16) and 0x7FFFL
        val frac = (hash.toDouble() / 32767.0).coerceIn(0.0, 1.0)
        val minStart = 0.12
        val maxStart = (0.88 - width).coerceAtLeast(minStart)
        val start = minStart + (maxStart - minStart) * frac
        return start to (start + width)
    }
}
