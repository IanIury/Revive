package org.ian.revivemod.neoforge.offline

import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.saveddata.SavedData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.damage.DamageEntry
import org.ian.revivemod.common.damage.DamageLedger
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.TraumaState
import org.ian.revivemod.common.offline.OfflineDownedManager
import org.ian.revivemod.common.offline.OfflineDownedRecord
import org.ian.revivemod.common.offline.OfflineResolutionStatus
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaSeverity
import java.util.UUID

/**
 * Server-wide Overworld [SavedData] persisting all [OfflineDownedRecord]s and their
 * inventory snapshots across chunk unloads and server restarts so disconnected downed
 * players' timers keep running and items drop accurately on offline death without duplication.
 */
class OfflineDownedSavedData : SavedData() {
    val manager: OfflineDownedManager = OfflineDownedManager()
    private val inventorySnapshots: MutableMap<UUID, ListTag> = LinkedHashMap()

    fun putInventorySnapshot(playerUuid: UUID, itemsTag: ListTag) {
        inventorySnapshots[playerUuid] = itemsTag.copy()
    }

    fun consumeInventorySnapshot(playerUuid: UUID): ListTag? =
        inventorySnapshots.remove(playerUuid)

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        val list = ListTag()
        for (record in manager.allRecords()) {
            list.add(encodeRecord(record))
        }
        tag.put("Records", list)

        val invTag = CompoundTag()
        for ((uuid, items) in inventorySnapshots) {
            invTag.put(uuid.toString(), items.copy())
        }
        tag.put("Inventories", invTag)
        return tag
    }

    companion object {
        private const val DATA_NAME = "revivemod_offline_downed"

        private val FACTORY: Factory<OfflineDownedSavedData> = Factory(
            { OfflineDownedSavedData() },
            { tag, _ -> load(tag) }
        )

        fun get(server: MinecraftServer): OfflineDownedSavedData =
            server.overworld().dataStorage.computeIfAbsent(FACTORY, DATA_NAME)

        private fun load(tag: CompoundTag): OfflineDownedSavedData {
            val data = OfflineDownedSavedData()
            val list = tag.getList("Records", Tag.TAG_COMPOUND.toInt())
            for (i in 0 until list.size) {
                decodeRecord(list.getCompound(i))?.let { data.manager.putRecord(it) }
            }
            if (tag.contains("Inventories", Tag.TAG_COMPOUND.toInt())) {
                val invTag = tag.getCompound("Inventories")
                for (key in invTag.allKeys) {
                    val uuid = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
                    data.inventorySnapshots[uuid] = invTag.getList(key, Tag.TAG_COMPOUND.toInt()).copy()
                }
            }
            return data
        }

        private fun encodeRecord(r: OfflineDownedRecord): CompoundTag {
            val t = CompoundTag()
            t.putUUID("Uuid", r.playerUuid)
            t.putString("Name", r.playerName)
            t.putString("Stage", r.stage.serializedName)
            t.putString("Posture", r.posture.serializedName)
            t.putDouble("BodyYaw", r.bodyYaw)
            t.putInt("RemainingTicks", r.remainingTicks)
            t.putInt("MaxTicks", r.maxTicks)
            t.putFloat("Health", r.health)
            t.putFloat("RevivedHealth", r.revivedHealth)
            t.putString("Dimension", r.dimensionId)
            t.putDouble("X", r.x)
            t.putDouble("Y", r.y)
            t.putDouble("Z", r.z)
            t.putString("Status", r.status.serializedName)
            t.putBoolean("InventoryDroppedOffline", r.inventoryDroppedOffline)
            t.putFloat("EntityScale", r.entityScale)

            val logTag = CompoundTag()
            r.incidentLog.downedBy?.let { logTag.putString("DownedBy", it) }
            r.incidentLog.worsenedToMediumBy?.let { logTag.putString("MediumBy", it) }
            r.incidentLog.worsenedToSevereBy?.let { logTag.putString("SevereBy", it) }
            r.incidentLog.killedBy?.let { logTag.putString("KilledBy", it) }
            t.put("IncidentLog", logTag)

            val ledgerList = ListTag()
            for (entry in r.damageLedger.entries) {
                val eTag = CompoundTag()
                eTag.putString("Cat", entry.category.serializedName)
                eTag.putDouble("Amt", entry.amount)
                eTag.putLong("Tick", entry.timestampTicks)
                ledgerList.add(eTag)
            }
            t.put("DamageLedger", ledgerList)

            val traumaTag = CompoundTag()
            traumaTag.putBoolean("Active", r.traumaOnRevive.active)
            traumaTag.putString("Severity", r.traumaOnRevive.severity.serializedName)
            traumaTag.putString("Region", r.traumaOnRevive.region.serializedName)
            traumaTag.putString("Cause", r.traumaOnRevive.dominantCause.serializedName)
            traumaTag.putInt("Remaining", r.traumaOnRevive.remainingRecoveryTicks)
            traumaTag.putInt("Max", r.traumaOnRevive.maxRecoveryTicks)
            traumaTag.putInt("Treatments", r.traumaOnRevive.treatmentAppliedCount)
            t.put("Trauma", traumaTag)
            return t
        }

        private fun decodeRecord(t: CompoundTag): OfflineDownedRecord? {
            if (!t.hasUUID("Uuid")) return null
            val uuid = t.getUUID("Uuid")
            val name = t.getString("Name")
            val stage = DownedStage.fromName(t.getString("Stage")) ?: DownedStage.LIGHT
            val posture = DownedPosture.fromName(t.getString("Posture")) ?: DownedPosture.SUPINE
            val status = OfflineResolutionStatus.fromName(t.getString("Status")) ?: OfflineResolutionStatus.ACTIVE

            val logTag = t.getCompound("IncidentLog")
            val incidentLog = DownedIncidentLog(
                downedBy = logTag.getString("DownedBy").takeIf { it.isNotEmpty() },
                worsenedToMediumBy = logTag.getString("MediumBy").takeIf { it.isNotEmpty() },
                worsenedToSevereBy = logTag.getString("SevereBy").takeIf { it.isNotEmpty() },
                killedBy = logTag.getString("KilledBy").takeIf { it.isNotEmpty() }
            )

            val ledgerTag = t.getList("DamageLedger", Tag.TAG_COMPOUND.toInt())
            val entries = mutableListOf<DamageEntry>()
            for (i in 0 until ledgerTag.size) {
                val eTag = ledgerTag.getCompound(i)
                val cat = DamageCategory.fromName(eTag.getString("Cat")) ?: DamageCategory.OTHER
                entries += DamageEntry(cat, eTag.getDouble("Amt"), eTag.getLong("Tick"))
            }

            val trTag = t.getCompound("Trauma")
            val trActive = trTag.getBoolean("Active")
            val trauma = if (trActive) {
                TraumaState(
                    active = true,
                    severity = TraumaSeverity.fromName(trTag.getString("Severity")) ?: TraumaSeverity.SEVERE,
                    region = BodyRegion.fromName(trTag.getString("Region")) ?: BodyRegion.TORSO,
                    dominantCause = DamageCategory.fromName(trTag.getString("Cause")) ?: DamageCategory.OTHER,
                    remainingRecoveryTicks = trTag.getInt("Remaining").coerceAtLeast(1),
                    maxRecoveryTicks = trTag.getInt("Max").coerceAtLeast(1),
                    treatmentAppliedCount = trTag.getInt("Treatments")
                )
            } else {
                TraumaState.NONE
            }

            return OfflineDownedRecord(
                playerUuid = uuid,
                playerName = name,
                stage = stage,
                posture = posture,
                bodyYaw = t.getDouble("BodyYaw"),
                remainingTicks = t.getInt("RemainingTicks"),
                maxTicks = t.getInt("MaxTicks"),
                health = t.getFloat("Health"),
                incidentLog = incidentLog,
                damageLedger = DamageLedger(entries),
                traumaOnRevive = trauma,
                revivedHealth = t.getFloat("RevivedHealth"),
                dimensionId = t.getString("Dimension").ifEmpty { "minecraft:overworld" },
                x = t.getDouble("X"),
                y = t.getDouble("Y"),
                z = t.getDouble("Z"),
                status = status,
                inventoryDroppedOffline = t.getBoolean("InventoryDroppedOffline"),
                entityScale = if (t.contains("EntityScale")) org.ian.revivemod.common.math.ScaleAwareMetrics.clampScaleFloat(t.getFloat("EntityScale")) else 1.0f
            )
        }
    }
}
