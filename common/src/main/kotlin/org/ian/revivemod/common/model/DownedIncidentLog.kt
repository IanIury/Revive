package org.ian.revivemod.common.model

/**
 * Records the complete timeline of causes during a single downed lifecycle
 * (initial knockdown -> MEDIUM worsening -> SEVERE worsening -> final death).
 * Cleared completely when the player is revived back to [DownedStage.ALIVE].
 */
data class DownedIncidentLog(
    val downedBy: String? = null,
    val worsenedToMediumBy: String? = null,
    val worsenedToSevereBy: String? = null,
    val killedBy: String? = null
) {
    val isEmpty: Boolean
        get() = downedBy == null && worsenedToMediumBy == null && worsenedToSevereBy == null && killedBy == null

    fun recordDowned(cause: String?): DownedIncidentLog =
        copy(downedBy = sanitize(cause))

    fun recordWorsenedToMedium(cause: String?, byTimeout: Boolean = false): DownedIncidentLog =
        copy(worsenedToMediumBy = if (byTimeout) TIME_EXPIRED_MARKER else sanitize(cause))

    fun recordWorsenedToSevere(cause: String?, byTimeout: Boolean = false): DownedIncidentLog =
        copy(worsenedToSevereBy = if (byTimeout) TIME_EXPIRED_MARKER else sanitize(cause))

    fun recordKilled(cause: String?, byTimeout: Boolean = false): DownedIncidentLog =
        copy(killedBy = if (byTimeout) TIME_EXPIRED_MARKER else sanitize(cause))

    fun recordGiveUpStep(targetStage: DownedStage?): DownedIncidentLog = when (targetStage) {
        DownedStage.MEDIUM -> copy(worsenedToMediumBy = GIVE_UP_MARKER)
        DownedStage.SEVERE -> copy(worsenedToSevereBy = GIVE_UP_MARKER)
        null -> copy(killedBy = GIVE_UP_MARKER)
        else -> this
    }

    fun recordQteFailed(): DownedIncidentLog = copy(worsenedToMediumBy = QTE_FAILED_MARKER)

    /**
     * Resolves the real culprit behind final death using the fallback chain:
     * `killedBy` -> `worsenedToSevereBy` -> `worsenedToMediumBy` -> `downedBy` -> `null` (vanilla death).
     * Non-attacker markers (`TIME_EXPIRED`, `GIVE_UP`, `QTE_FAILED`) are skipped so original kill credit is preserved!
     */
    fun resolveFinalCulprit(): String? =
        listOf(killedBy, worsenedToSevereBy, worsenedToMediumBy, downedBy)
            .firstOrNull { !it.isNullOrBlank() && it !in NON_CULPRIT_MARKERS }

    companion object {
        const val TIME_EXPIRED_MARKER = "TIME_EXPIRED"
        const val GIVE_UP_MARKER = "GIVE_UP"
        const val QTE_FAILED_MARKER = "QTE_FAILED"
        private val NON_CULPRIT_MARKERS = setOf(TIME_EXPIRED_MARKER, GIVE_UP_MARKER, QTE_FAILED_MARKER)
        val EMPTY = DownedIncidentLog()

        private fun sanitize(cause: String?): String? =
            cause?.trim()?.takeIf { it.isNotEmpty() }
    }
}
