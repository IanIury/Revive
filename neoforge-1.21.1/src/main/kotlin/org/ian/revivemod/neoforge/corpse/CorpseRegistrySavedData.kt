package org.ian.revivemod.neoforge.corpse

import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.saveddata.SavedData
import org.ian.revivemod.common.corpse.CorpseMetadataRecord
import org.ian.revivemod.common.corpse.CorpseRegistryManager

/**
 * Server-wide Overworld [SavedData] persisting lightweight corpse metadata for lag-free anti-spam
 * tracking across loaded & unloaded chunks (`maxEmptyCorpsesPerPlayer`, `corpseDuplicateItemThreshold`).
 */
class CorpseRegistrySavedData : SavedData() {
    val manager: CorpseRegistryManager = CorpseRegistryManager()

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        val list = ListTag()
        for (r in manager.allRecords()) {
            val t = CompoundTag()
            t.putUUID("CorpseUuid", r.corpseUuid)
            t.putUUID("OwnerUuid", r.ownerUuid)
            t.putLong("CreatedAt", r.createdAtTick)
            t.putString("Dim", r.dimensionId)
            t.putDouble("X", r.x)
            t.putDouble("Y", r.y)
            t.putDouble("Z", r.z)
            t.putBoolean("HasItems", r.hasItems)
            t.putString("DomItem", r.dominantItemSignature)
            t.putBoolean("Marked", r.markedForRemoval)
            t.putBoolean("DropOnRemove", r.dropItemsOnRemoval)
            list.add(t)
        }
        tag.put("Corpses", list)
        return tag
    }

    companion object {
        private const val DATA_NAME = "revivemod_corpse_registry"

        private val FACTORY: Factory<CorpseRegistrySavedData> = Factory(
            { CorpseRegistrySavedData() },
            { tag, _ -> load(tag) }
        )

        fun get(server: MinecraftServer): CorpseRegistrySavedData =
            server.overworld().dataStorage.computeIfAbsent(FACTORY, DATA_NAME)

        private fun load(tag: CompoundTag): CorpseRegistrySavedData {
            val data = CorpseRegistrySavedData()
            val list = tag.getList("Corpses", Tag.TAG_COMPOUND.toInt())
            for (i in 0 until list.size) {
                val t = list.getCompound(i)
                if (!t.hasUUID("CorpseUuid") || !t.hasUUID("OwnerUuid")) continue
                data.manager.putRecord(
                    CorpseMetadataRecord(
                        corpseUuid = t.getUUID("CorpseUuid"),
                        ownerUuid = t.getUUID("OwnerUuid"),
                        createdAtTick = t.getLong("CreatedAt"),
                        dimensionId = t.getString("Dim").ifEmpty { "minecraft:overworld" },
                        x = t.getDouble("X"),
                        y = t.getDouble("Y"),
                        z = t.getDouble("Z"),
                        hasItems = t.getBoolean("HasItems"),
                        dominantItemSignature = t.getString("DomItem"),
                        markedForRemoval = t.getBoolean("Marked"),
                        dropItemsOnRemoval = t.getBoolean("DropOnRemove")
                    )
                )
            }
            return data
        }
    }
}
