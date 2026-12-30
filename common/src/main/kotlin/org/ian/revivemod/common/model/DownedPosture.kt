package org.ian.revivemod.common.model

/**
 * Physical posture of a downed player.
 */
enum class DownedPosture(val serializedName: String) {
    /** Lying on the back (de costas). */
    SUPINE("supine"),

    /** Lying face-down / crawling (de bruços / engatinhando). */
    PRONE("prone"),

    /** Compact hunched/sitting posture inside a confined 1x1 pit to avoid wall clipping/suffocation. */
    CRAMPED("cramped"),

    /** 50% revive checkpoint posture exclusive to LIGHT stage: one knee down, fatigued forward lean. */
    HALF_KNEELING("half_kneeling");

    fun opposite(): DownedPosture = when (this) {
        SUPINE -> PRONE
        PRONE -> SUPINE
        CRAMPED -> SUPINE
        HALF_KNEELING -> SUPINE
    }

    val isLyingFlat: Boolean
        get() = this == SUPINE || this == PRONE

    companion object {
        fun fromName(name: String): DownedPosture? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}
