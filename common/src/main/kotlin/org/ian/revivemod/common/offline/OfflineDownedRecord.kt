package org.ian.revivemod.common.offline

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.damage.DamageLedger
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.model.TraumaState
import java.util.UUID

enum class OfflineResolutionStatus(val serializedName: String) {
    ACTIVE("active"),
    REVIVED_OFFLINE("revived_offline"),
    DIED_OFFLINE("died_offline");

    companion object {
        fun fromName(name: String): OfflineResolutionStatus? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Pure Kotlin persistable record representing a player who logged out or crashed while downed.
 * Stored in server `SavedData` so timers continue ticking even when chunks unload.
 */
data class OfflineDownedRecord(
    val playerUuid: UUID,
    val playerName: String,
    val stage: DownedStage,
    val posture: DownedPosture,
    val bodyYaw: Double,
    val remainingTicks: Int,
    val maxTicks: Int,
    val health: Float,
    val incidentLog: DownedIncidentLog = DownedIncidentLog.EMPTY,
    val damageLedger: DamageLedger = DamageLedger.EMPTY,
    val traumaOnRevive: TraumaState = TraumaState.NONE,
    val revivedHealth: Float = 0f,
    val dimensionId: String = "minecraft:overworld",
    val x: Double = 0.0,
    val y: Double = 0.0,
    val z: Double = 0.0,
    val status: OfflineResolutionStatus = OfflineResolutionStatus.ACTIVE,
    val inventoryDroppedOffline: Boolean = false,
    val entityScale: Float = 1.0f
) {
    companion object {
        fun fromPlayerState(
            playerUuid: UUID,
            playerName: String,
            state: PlayerReviveState,
            health: Float,
            dimensionId: String,
            x: Double,
            y: Double,
            z: Double,
            entityScale: Float = 1.0f
        ): OfflineDownedRecord = OfflineDownedRecord(
            playerUuid = playerUuid,
            playerName = playerName,
            stage = state.stage,
            posture = state.posture,
            bodyYaw = state.bodyYaw,
            remainingTicks = state.remainingStageTicks,
            maxTicks = state.maxStageTicks,
            health = health,
            incidentLog = state.incidentLog,
            damageLedger = state.damageLedger,
            traumaOnRevive = TraumaState.NONE,
            revivedHealth = 0f,
            dimensionId = dimensionId,
            x = x,
            y = y,
            z = z,
            status = OfflineResolutionStatus.ACTIVE,
            entityScale = org.ian.revivemod.common.math.ScaleAwareMetrics.clampScaleFloat(entityScale)
        )
    }
}

enum class OfflineTransitionOutcome {
    NONE,
    ESCALATED_STAGE,
    DIED_OFFLINE,
    REVIVED_OFFLINE
}

data class OfflineTransitionResult(
    val record: OfflineDownedRecord,
    val outcome: OfflineTransitionOutcome,
    val byTimeout: Boolean = false
)

/**
 * Pure Kotlin state machine for offline downed bodies (anti-combat-log / anti-crash).
 * Handles chunk-independent ticking, offline lethal damage escalation, offline revive
 * (including SEVERE trauma creation), and reconnect state consumption.
 */
class OfflineDownedManager {
    private val records = LinkedHashMap<UUID, OfflineDownedRecord>()

    fun putRecord(record: OfflineDownedRecord) {
        records[record.playerUuid] = record
    }

    fun getRecord(playerUuid: UUID): OfflineDownedRecord? = records[playerUuid]

    fun allRecords(): Collection<OfflineDownedRecord> = records.values.toList()

    fun activeRecords(): List<OfflineDownedRecord> =
        records.values.filter { it.status == OfflineResolutionStatus.ACTIVE }

    fun removeRecord(playerUuid: UUID): OfflineDownedRecord? = records.remove(playerUuid)

    fun updatePosition(playerUuid: UUID, x: Double, y: Double, z: Double) {
        val existing = records[playerUuid] ?: return
        records[playerUuid] = existing.copy(x = x, y = y, z = z)
    }

    fun updateLocation(playerUuid: UUID, dimensionId: String, x: Double, y: Double, z: Double) {
        val existing = records[playerUuid] ?: return
        records[playerUuid] = existing.copy(dimensionId = dimensionId, x = x, y = y, z = z)
    }

    fun markInventoryDroppedOffline(playerUuid: UUID) {
        val existing = records[playerUuid] ?: return
        records[playerUuid] = existing.copy(inventoryDroppedOffline = true)
    }

    /**
     * Advances an ACTIVE offline record by 1 server tick (paused while being revived).
     */
    fun tickRecord(
        playerUuid: UUID,
        config: ReviveConfigData,
        isBeingRevived: Boolean = false
    ): OfflineTransitionResult? {
        val current = records[playerUuid] ?: return null
        if (current.status != OfflineResolutionStatus.ACTIVE || !current.stage.isDowned) {
            return OfflineTransitionResult(current, OfflineTransitionOutcome.NONE)
        }
        if (isBeingRevived) {
            return OfflineTransitionResult(current, OfflineTransitionOutcome.NONE)
        }

        val nextRemaining = current.remainingTicks - 1
        if (nextRemaining > 0) {
            val updated = current.copy(remainingTicks = nextRemaining)
            records[playerUuid] = updated
            return OfflineTransitionResult(updated, OfflineTransitionOutcome.NONE)
        }

        val nextStage = config.nextStageAfter(current.stage)
        return if (nextStage != null) {
            val nextDuration = config.durationTicksFor(nextStage)
            val updatedLog = when (nextStage) {
                DownedStage.MEDIUM -> current.incidentLog.recordWorsenedToMedium(null, byTimeout = true)
                DownedStage.SEVERE -> current.incidentLog.recordWorsenedToSevere(null, byTimeout = true)
                else -> current.incidentLog
            }
            val nextPosture = if (current.posture == DownedPosture.HALF_KNEELING) DownedPosture.SUPINE else current.posture
            val escalated = current.copy(
                stage = nextStage,
                posture = nextPosture,
                remainingTicks = nextDuration,
                maxTicks = nextDuration,
                health = config.entryHealthFor(nextStage),
                incidentLog = updatedLog
            )
            records[playerUuid] = escalated
            OfflineTransitionResult(escalated, OfflineTransitionOutcome.ESCALATED_STAGE, byTimeout = true)
        } else {
            val died = current.copy(
                remainingTicks = 0,
                health = 0f,
                incidentLog = current.incidentLog.recordKilled(null, byTimeout = true),
                status = OfflineResolutionStatus.DIED_OFFLINE
            )
            records[playerUuid] = died
            OfflineTransitionResult(died, OfflineTransitionOutcome.DIED_OFFLINE, byTimeout = true)
        }
    }

    /**
     * Applies damage to an ACTIVE offline body; escalates stage or marks `DIED_OFFLINE` on lethal blow.
     */
    fun applyDamage(
        playerUuid: UUID,
        damageAmount: Float,
        category: DamageCategory,
        attackerName: String?,
        currentTick: Long,
        config: ReviveConfigData
    ): OfflineTransitionResult? {
        val current = records[playerUuid] ?: return null
        if (current.status != OfflineResolutionStatus.ACTIVE || damageAmount <= 0f) {
            return OfflineTransitionResult(current, OfflineTransitionOutcome.NONE)
        }

        val updatedLedger = current.damageLedger.record(
            category = category,
            amount = damageAmount.toDouble(),
            currentTick = currentTick,
            windowTicks = config.damageLedgerWindowTicks
        )
        val remainingHp = current.health - damageAmount
        if (remainingHp > 0f) {
            val hurt = current.copy(health = remainingHp, damageLedger = updatedLedger)
            records[playerUuid] = hurt
            return OfflineTransitionResult(hurt, OfflineTransitionOutcome.NONE)
        }

        val nextStage = config.nextStageAfter(current.stage)
        return if (nextStage != null) {
            val nextDuration = config.durationTicksFor(nextStage)
            val updatedLog = when (nextStage) {
                DownedStage.MEDIUM -> current.incidentLog.recordWorsenedToMedium(attackerName, byTimeout = false)
                DownedStage.SEVERE -> current.incidentLog.recordWorsenedToSevere(attackerName, byTimeout = false)
                else -> current.incidentLog
            }
            val nextPosture = if (current.posture == DownedPosture.HALF_KNEELING) DownedPosture.SUPINE else current.posture
            val escalated = current.copy(
                stage = nextStage,
                posture = nextPosture,
                remainingTicks = nextDuration,
                maxTicks = nextDuration,
                health = config.entryHealthFor(nextStage),
                incidentLog = updatedLog,
                damageLedger = updatedLedger
            )
            records[playerUuid] = escalated
            OfflineTransitionResult(escalated, OfflineTransitionOutcome.ESCALATED_STAGE, byTimeout = false)
        } else {
            val died = current.copy(
                remainingTicks = 0,
                health = 0f,
                incidentLog = current.incidentLog.recordKilled(attackerName, byTimeout = false),
                damageLedger = updatedLedger,
                status = OfflineResolutionStatus.DIED_OFFLINE
            )
            records[playerUuid] = died
            OfflineTransitionResult(died, OfflineTransitionOutcome.DIED_OFFLINE, byTimeout = false)
        }
    }

    /**
     * Marks an ACTIVE offline body as `REVIVED_OFFLINE` (attaching `TraumaState` if it was `SEVERE`).
     */
    fun completeOfflineRevive(
        playerUuid: UUID,
        currentTick: Long,
        config: ReviveConfigData
    ): OfflineTransitionResult? {
        val current = records[playerUuid] ?: return null
        if (current.status != OfflineResolutionStatus.ACTIVE) {
            return OfflineTransitionResult(current, OfflineTransitionOutcome.NONE)
        }

        val trauma = if (current.stage == DownedStage.SEVERE && config.severePunishmentsEnabled) {
            val dominant = current.damageLedger.dominantCategory(currentTick, config.damageLedgerWindowTicks)
            TraumaState.create(
                dominantCause = dominant,
                severityLevel = 1,
                restTargetTicks = config.severeTraumaDurationTicks
            )
        } else {
            TraumaState.NONE
        }

        val revived = current.copy(
            traumaOnRevive = trauma,
            revivedHealth = config.reviveHealthFor(current.stage),
            incidentLog = DownedIncidentLog.EMPTY,
            damageLedger = DamageLedger.EMPTY,
            status = OfflineResolutionStatus.REVIVED_OFFLINE
        )
        records[playerUuid] = revived
        return OfflineTransitionResult(revived, OfflineTransitionOutcome.REVIVED_OFFLINE)
    }

    fun clear() {
        records.clear()
    }
}
