package org.ian.revivemod.common.model

/**
 * Relative direction of a 1-block ledge climb with respect to the downed player's `bodyYaw`.
 */
enum class ClimbDirection(val serializedName: String) {
    FORWARD("forward"),
    LEFT("left"),
    RIGHT("right");

    companion object {
        fun fromName(name: String): ClimbDirection? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * 3-phase dynamic hitbox stages during a 1-block ledge climb (Phase 4.9):
 * - [PREPARE_LYING] (`0% -> 15%`): full lying box (or CRAMPED box if starting from CRAMPED) on the ground.
 * - [WALL_COMPACT_VERTICAL] (`15% -> 65%`): compact vertical box (`0.6 x 1.25 x 0.6`) hugging the vertical block face.
 * - [TOP_SETTLE_PRONE] (`65% -> 100%`): full lying `PRONE` box settling smoothly onto the top block surface.
 */
enum class ClimbHitboxPhase(val serializedName: String) {
    PREPARE_LYING("prepare_lying"),
    WALL_COMPACT_VERTICAL("wall_compact_vertical"),
    TOP_SETTLE_PRONE("top_settle_prone");

    companion object {
        fun fromName(name: String): ClimbHitboxPhase? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Tracks slow 1-block ledge climbing progress while downed, including directional cone,
 * 3-phase dynamic hitbox, CRAMPED-origin flag, commit-point (55%), and cancel drop-back state.
 */
data class ClimbState(
    val active: Boolean = false,
    val progress: Double = 0.0,
    val startY: Double = 0.0,
    val targetY: Double = 0.0,
    val dirX: Double = 0.0,
    val dirZ: Double = 0.0,
    val graceTicksRemaining: Int = 0,
    val direction: ClimbDirection = ClimbDirection.FORWARD,
    val committed: Boolean = false,
    val cancelDropping: Boolean = false,
    val cancelDropProgress: Double = 0.0,
    val cancelledFromProgress: Double = 0.0,
    val fromCramped: Boolean = false,
    val hitboxPhase: ClimbHitboxPhase = ClimbHitboxPhase.PREPARE_LYING
) {
    companion object {
        val IDLE = ClimbState()
    }
}
