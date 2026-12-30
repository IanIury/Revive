package org.ian.revivemod.common.model

/**
 * Severity stages of the downed lifecycle.
 */
enum class DownedStage(val serializedName: String, val severityOrder: Int) {
    ALIVE("alive", 0),
    LIGHT("light", 1),
    MEDIUM("medium", 2),
    SEVERE("severe", 3);

    val isDowned: Boolean
        get() = this != ALIVE

    fun nextStage(): DownedStage? = when (this) {
        ALIVE -> LIGHT
        LIGHT -> MEDIUM
        MEDIUM -> SEVERE
        SEVERE -> null
    }

    companion object {
        val DOWNED_STAGES: List<DownedStage> = listOf(LIGHT, MEDIUM, SEVERE)

        fun fromName(name: String): DownedStage? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}
