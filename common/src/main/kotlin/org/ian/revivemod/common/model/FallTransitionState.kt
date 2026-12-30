package org.ian.revivemod.common.model

/**
 * Movement/posture state captured at the exact moment a player suffers lethal knockdown damage,
 * used to drive organic contextual fall animations without ever popping upright first.
 */
enum class PreFallState(val serializedName: String) {
    STANDING("standing"),
    SPRINTING("sprinting"),
    CROUCHING("crouching"),
    SWIMMING("swimming"),
    CRAWLING("crawling"),
    ELYTRA_GLIDING("elytra_gliding");

    val isAlreadyLow: Boolean
        get() = this == SWIMMING || this == CRAWLING

    companion object {
        fun fromName(name: String): PreFallState? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Contextual standing-to-downed fall transition choreography chosen from hit direction,
 * target posture, and [PreFallState].
 */
enum class FallTransitionType(val serializedName: String) {
    /** Classic frontal hit: knocked backward onto back (`SUPINE`). */
    BACKWARD_DROP("backward_drop"),

    /** Classic rear/environmental hit: collapses forward onto chest (`PRONE`). */
    FORWARD_COLLAPSE("forward_collapse"),

    /** Hit from the player's RIGHT side: topples organically to the LEFT with hip roll into settled posture. */
    LATERAL_LEFT_ROLL("lateral_left_roll"),

    /** Hit from the player's LEFT side: topples organically to the RIGHT with hip roll into settled posture. */
    LATERAL_RIGHT_ROLL("lateral_right_roll"),

    /** Knocked down while sprinting: forward momentum slide/tumble along movement direction. */
    SPRINT_SLIDE("sprint_slide"),

    /** Knocked down while crouching: short, close-to-ground crumple without rising to standing height. */
    CROUCH_SLUMP("crouch_slump"),

    /** Knocked down while swimming or crawling: fluid low horizontal settle (never stands up before falling!). */
    LOW_SETTLE("low_settle"),

    /** Knocked down mid-Elytra flight: awkward aerodynamic tumble from flight pitch onto ground. */
    ELYTRA_CRASH("elytra_crash");

    companion object {
        fun fromName(name: String): FallTransitionType? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }

        /**
         * Resolves the most realistic contextual fall animation for the knockdown circumstances.
         */
        fun resolve(
            hitSide: HitSide,
            targetPosture: DownedPosture,
            preFallState: PreFallState = PreFallState.STANDING
        ): FallTransitionType = when {
            preFallState == PreFallState.ELYTRA_GLIDING -> ELYTRA_CRASH
            preFallState.isAlreadyLow -> LOW_SETTLE
            hitSide == HitSide.LEFT -> LATERAL_RIGHT_ROLL
            hitSide == HitSide.RIGHT -> LATERAL_LEFT_ROLL
            preFallState == PreFallState.SPRINTING -> SPRINT_SLIDE
            preFallState == PreFallState.CROUCHING -> CROUCH_SLUMP
            targetPosture == DownedPosture.SUPINE -> BACKWARD_DROP
            else -> FORWARD_COLLAPSE
        }
    }
}

/**
 * Tracks the contextual knockdown fall transition (`progress` from 0.0 to 1.0)
 * when a player first enters the downed state.
 */
data class FallTransitionState(
    val active: Boolean = false,
    val startTick: Long = -1L,
    val elapsedTicks: Int = 0,
    val durationTicks: Int = 0,
    val transitionType: FallTransitionType = FallTransitionType.BACKWARD_DROP,
    val preFallState: PreFallState = PreFallState.STANDING,
    val initialYawDegrees: Double = 0.0
) {
    /** Normalized fall progress in [0.0, 1.0] (1.0 when settled on the ground). */
    val progress: Double
        get() = when {
            !active -> 1.0
            durationTicks <= 0 -> 1.0
            else -> (elapsedTicks.toDouble() / durationTicks.toDouble()).coerceIn(0.0, 1.0)
        }

    companion object {
        val NONE = FallTransitionState()
    }
}
