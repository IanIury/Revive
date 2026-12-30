package org.ian.revivemod.neoforge.entity

import com.mojang.authlib.GameProfile
import com.mojang.datafixers.util.Pair
import net.minecraft.ChatFormatting
import net.minecraft.core.NonNullList
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.Tag
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.SimpleContainer
import net.minecraft.world.SimpleMenuProvider
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.EntityDimensions
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.AttributeSupplier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ArmorItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.network.PacketDistributor
import org.ian.revivemod.common.corpse.CorpseLifecycleManager
import org.ian.revivemod.common.corpse.CorpseSlotCategory
import org.ian.revivemod.common.corpse.CorpseStructuredLayout
import org.ian.revivemod.common.corpse.DecompositionStage
import org.ian.revivemod.common.corpse.StoredCorpseItem
import org.ian.revivemod.common.forensics.EmbeddedProjectile
import org.ian.revivemod.common.forensics.ForensicEventRecord
import org.ian.revivemod.common.forensics.ForensicWeaponClass
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.neoforge.api.ReviveCorpseApi
import org.ian.revivemod.neoforge.api.ReviveForensicsApi
import org.ian.revivemod.neoforge.api.event.CorpseDissolvingEvent
import org.ian.revivemod.neoforge.carry.ServerCarryService
import org.ian.revivemod.neoforge.compat.CuriosSnapshotEntry
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.corpse.ServerCorpseService
import org.ian.revivemod.neoforge.menu.CorpseContainerMenu
import org.ian.revivemod.neoforge.network.CorpseDissolvePayload
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import java.util.Optional
import java.util.UUID

data class CuriosSlotMeta(
    val slotIdentifier: String,
    val slotIndex: Int
)

/**
 * Native ReviveMod corpse entity spawned upon definitive player death (including empty-inventory deaths).
 *
 * Phase 5.95 Features:
 * - Structured 72-slot container preserving exact original positions:
 *   `0..3` Armor, `4` Offhand, `5..13` Hotbar, `14..40` Main Inventory, `41..52` Curios, `53..71` Extra drops
 * - Forensic metadata (`forensicEvents`, `primaryWeaponClass`, `embeddedProjectiles` rendered on rig bones)
 * - Smooth ~25-tick dust dissolution (`isDissolving`) on expiration/anti-spam/empty cap (skipped on resurrection!)
 * - Full `Attributes.SCALE` (`0.5..2.0`) preservation across hitbox and rendering
 */
class PlayerCorpseEntity(
    entityType: EntityType<out PlayerCorpseEntity>,
    level: Level
) : LivingEntity(entityType, level) {

    /** Single shared server-authoritative structured container (72 slots) with live visual equipment sync. */
    val inventory: SimpleContainer = object : SimpleContainer(CORPSE_SLOT_COUNT) {
        override fun setItem(slot: Int, stack: ItemStack) {
            super.setItem(slot, stack)
            onInventoryMutated()
        }

        override fun removeItem(slot: Int, amount: Int): ItemStack {
            val removed = super.removeItem(slot, amount)
            if (!removed.isEmpty) {
                onInventoryMutated()
            }
            return removed
        }

        override fun removeItemNoUpdate(slot: Int): ItemStack {
            val removed = super.removeItemNoUpdate(slot)
            if (!removed.isEmpty) {
                onInventoryMutated()
            }
            return removed
        }

        override fun clearContent() {
            super.clearContent()
            onInventoryMutated()
        }

        override fun setChanged() {
            super.setChanged()
            onInventoryMutated()
        }
    }

    private fun onInventoryMutated() {
        if (!suppressInventoryListener && !level().isClientSide) {
            syncVisualEquipment()
        }
    }

    /** Curios metadata aligned to corpse slots `41..52` (index `0..11`). */
    private val curiosMetaByOffset: Array<CuriosSlotMeta?> = arrayOfNulls(CorpseStructuredLayout.CURIOS_COUNT)

    private val handItems: NonNullList<ItemStack> = NonNullList.withSize(2, ItemStack.EMPTY)
    private val armorItems: NonNullList<ItemStack> = NonNullList.withSize(4, ItemStack.EMPTY)
    private var suppressInventoryListener = false
    var bodyWeight: Double = 1.0
    var isDiscarding: Boolean = false
        private set
    var isDissolving: Boolean = false
        private set
    private var dissolveTicksRemaining: Int = 0

    @Volatile
    private var cachedProfileTagHash: Int = 0
    @Volatile
    private var cachedResolvableProfile: ResolvableProfile? = null
    @Volatile
    private var cachedForensicTagHash: Int = 0
    @Volatile
    private var cachedForensicEvents: List<ForensicEventRecord>? = null
    @Volatile
    private var cachedArrowsTagHash: Int = 0
    @Volatile
    private var cachedEmbeddedProjectiles: List<EmbeddedProjectile>? = null

    /**
     * Phase 7 Forensic & Medical RP NBT-only metadata (NOT synced via SynchedEntityData;
     * delivered on-demand to inspectors via `SyncCorpseForensicsPayload`).
     */
    var hasOriginalDeathPos: Boolean = false
        private set
    var originalDeathX: Double = 0.0
        private set
    var originalDeathY: Double = 0.0
        private set
    var originalDeathZ: Double = 0.0
        private set
    var originalDeathDim: String = ""
    var deathWorldTime: Long = -1L
    var customEvidence: CompoundTag = CompoundTag()
    var freezeDecomposition: Boolean
        get() = entityData.get(DATA_FREEZE_DECOMP)
        set(value) {
            entityData.set(DATA_FREEZE_DECOMP, value)
        }
    var preventDespawn: Boolean = false
    var procedureLockOwner: UUID? = null
        private set
    private var decompositionAgeAccumulator: Double = 0.0

    val isLockedForProcedure: Boolean
        get() = procedureLockOwner != null

    fun setOriginalDeathLocation(pos: Vec3, dimensionId: String) {
        hasOriginalDeathPos = true
        originalDeathX = pos.x
        originalDeathY = pos.y
        originalDeathZ = pos.z
        originalDeathDim = dimensionId
    }

    fun getOriginalDeathVec3(): Vec3? =
        if (hasOriginalDeathPos) Vec3(originalDeathX, originalDeathY, originalDeathZ) else null

    fun lockForProcedure(ownerId: UUID): Boolean {
        val current = procedureLockOwner
        if (current != null && current != ownerId) return false
        procedureLockOwner = ownerId
        return true
    }

    fun unlockForProcedure(ownerId: UUID? = null): Boolean {
        val current = procedureLockOwner ?: return true
        if (ownerId != null && current != ownerId) return false
        procedureLockOwner = null
        return true
    }

    init {
        noCulling = true
    }

    var ownerUuid: UUID?
        get() = entityData.get(DATA_OWNER_UUID).orElse(null)
        set(value) {
            entityData.set(DATA_OWNER_UUID, Optional.ofNullable(value))
        }

    var ownerName: String
        get() = entityData.get(DATA_OWNER_NAME)
        set(value) {
            entityData.set(DATA_OWNER_NAME, value)
            customName = Component.translatable("entity.revivemod.player_corpse.named", value)
        }

    var ownerProfileTag: CompoundTag
        get() = entityData.get(DATA_OWNER_PROFILE)
        set(value) {
            entityData.set(DATA_OWNER_PROFILE, value)
            cachedResolvableProfile = null
            cachedProfileTagHash = 0
        }

    var deathPosture: DownedPosture
        get() = DownedPosture.entries.getOrElse(entityData.get(DATA_POSTURE)) { DownedPosture.SUPINE }
        set(value) {
            entityData.set(DATA_POSTURE, value.ordinal)
            refreshDimensions()
        }

    var bodyYaw: Double
        get() = entityData.get(DATA_BODY_YAW).toDouble()
        set(value) {
            entityData.set(DATA_BODY_YAW, value.toFloat())
            yRot = value.toFloat()
            yBodyRot = value.toFloat()
            yHeadRot = value.toFloat()
            boundingBox = makeBoundingBox()
        }

    var entityScale: Float
        get() = org.ian.revivemod.common.math.ScaleAwareMetrics.clampScaleFloat(entityData.get(DATA_ENTITY_SCALE))
        set(value) {
            val safe = org.ian.revivemod.common.math.ScaleAwareMetrics.clampScaleFloat(value)
            entityData.set(DATA_ENTITY_SCALE, safe)
            getAttribute(Attributes.SCALE)?.baseValue = safe.toDouble()
            refreshDimensions()
            boundingBox = makeBoundingBox()
        }

    var corpseAgeTicks: Long
        get() = entityData.get(DATA_AGE_TICKS).toLong().coerceAtLeast(0L)
        set(value) {
            entityData.set(DATA_AGE_TICKS, value.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
        }

    var decompositionStage: DecompositionStage
        get() = DecompositionStage.entries.getOrElse(entityData.get(DATA_DECOMP_STAGE)) { DecompositionStage.FRESH }
        set(value) {
            entityData.set(DATA_DECOMP_STAGE, value.ordinal)
        }

    var deathCauseSummary: String
        get() = entityData.get(DATA_DEATH_CAUSE)
        set(value) {
            entityData.set(DATA_DEATH_CAUSE, value)
        }

    var storedItemCount: Int
        get() = entityData.get(DATA_ITEM_COUNT)
        private set(value) {
            entityData.set(DATA_ITEM_COUNT, value)
        }

    var hasCuriosStored: Boolean
        get() = entityData.get(DATA_HAS_CURIOS)
        private set(value) {
            entityData.set(DATA_HAS_CURIOS, value)
        }

    var hasExtraDropsStored: Boolean
        get() = entityData.get(DATA_HAS_EXTRAS)
        private set(value) {
            entityData.set(DATA_HAS_EXTRAS, value)
        }

    var hasDogTag: Boolean
        get() = entityData.get(DATA_HAS_DOG_TAG)
        set(value) {
            entityData.set(DATA_HAS_DOG_TAG, value)
        }

    var selectedHotbarSlot: Int
        get() = entityData.get(DATA_SELECTED_HOTBAR).coerceIn(0, 8)
        set(value) {
            entityData.set(DATA_SELECTED_HOTBAR, value.coerceIn(0, 8))
            if (!level().isClientSide && !suppressInventoryListener) {
                syncVisualEquipment()
            }
        }

    var curiosSlotIdsCsv: String
        get() = entityData.get(DATA_CURIOS_SLOTS)
        private set(value) {
            entityData.set(DATA_CURIOS_SLOTS, value)
        }

    fun getSyncedCuriosSlotId(offset0To11: Int): String? {
        if (offset0To11 !in 0 until CorpseStructuredLayout.CURIOS_COUNT) return null
        val localMeta = curiosMetaByOffset[offset0To11]?.slotIdentifier
        if (!localMeta.isNullOrBlank()) return localMeta
        val csv = curiosSlotIdsCsv
        if (csv.isBlank()) return null
        val parts = csv.split(',')
        return parts.getOrNull(offset0To11)?.takeIf { it.isNotBlank() }
    }

    var primaryWeaponClass: ForensicWeaponClass
        get() = ForensicWeaponClass.entries.getOrElse(entityData.get(DATA_PRIMARY_WEAPON)) { ForensicWeaponClass.UNKNOWN }
        set(value) {
            entityData.set(DATA_PRIMARY_WEAPON, value.ordinal)
        }

    var incidentLog: DownedIncidentLog
        get() {
            val tag = entityData.get(DATA_INCIDENT_LOG)
            if (tag.isEmpty) return DownedIncidentLog.EMPTY
            return DownedIncidentLog(
                downedBy = tag.getString("downed").ifBlank { null },
                worsenedToMediumBy = tag.getString("medium").ifBlank { null },
                worsenedToSevereBy = tag.getString("severe").ifBlank { null },
                killedBy = tag.getString("killed").ifBlank { null }
            )
        }
        set(value) {
            val tag = CompoundTag()
            value.downedBy?.let { tag.putString("downed", it) }
            value.worsenedToMediumBy?.let { tag.putString("medium", it) }
            value.worsenedToSevereBy?.let { tag.putString("severe", it) }
            value.killedBy?.let { tag.putString("killed", it) }
            entityData.set(DATA_INCIDENT_LOG, tag)
        }

    var forensicEvents: List<ForensicEventRecord>
        get() {
            val tag = entityData.get(DATA_FORENSIC_TAG)
            val hash = tag.hashCode()
            val cached = cachedForensicEvents
            if (cached != null && hash == cachedForensicTagHash) return cached
            val decoded = decodeForensicEvents(tag)
            cachedForensicEvents = decoded
            cachedForensicTagHash = hash
            return decoded
        }
        set(value) {
            val encoded = encodeForensicEvents(value)
            entityData.set(DATA_FORENSIC_TAG, encoded)
            cachedForensicEvents = value
            cachedForensicTagHash = encoded.hashCode()
        }

    var embeddedProjectiles: List<EmbeddedProjectile>
        get() {
            val tag = entityData.get(DATA_EMBEDDED_ARROWS)
            val hash = tag.hashCode()
            val cached = cachedEmbeddedProjectiles
            if (cached != null && hash == cachedArrowsTagHash) return cached
            val decoded = decodeEmbeddedProjectiles(tag)
            cachedEmbeddedProjectiles = decoded
            cachedArrowsTagHash = hash
            return decoded
        }
        set(value) {
            val encoded = encodeEmbeddedProjectiles(value)
            entityData.set(DATA_EMBEDDED_ARROWS, encoded)
            cachedEmbeddedProjectiles = value
            cachedArrowsTagHash = encoded.hashCode()
        }

    fun getCuriosSlotMeta(offset0To11: Int): CuriosSlotMeta? =
        if (offset0To11 in curiosMetaByOffset.indices) curiosMetaByOffset[offset0To11] else null

    fun setOwnerGameProfile(profile: GameProfile) {
        ownerUuid = profile.id
        ownerName = profile.name
        val resolvable = ResolvableProfile(profile)
        val encoded = ResolvableProfile.CODEC.encodeStart(NbtOps.INSTANCE, resolvable).result().orElse(null)
        if (encoded is CompoundTag) {
            ownerProfileTag = encoded
        }
    }

    fun getOwnerResolvableProfile(): ResolvableProfile? {
        val tag = ownerProfileTag
        if (tag.isEmpty) {
            val uuid = ownerUuid ?: return null
            return ResolvableProfile(GameProfile(uuid, ownerName.ifBlank { "Player" }))
        }
        val hash = tag.hashCode()
        val cached = cachedResolvableProfile
        if (cached != null && hash == cachedProfileTagHash) return cached
        val parsed = ResolvableProfile.CODEC.parse(NbtOps.INSTANCE, tag).result().orElse(null)
        if (parsed != null) {
            cachedResolvableProfile = parsed
            cachedProfileTagHash = hash
            return parsed
        }
        val uuid = ownerUuid ?: return null
        return ResolvableProfile(GameProfile(uuid, ownerName.ifBlank { "Player" }))
    }

    /**
     * Populates the structured 72-slot corpse container preserving exact original slot positions:
     * - `0..3`: Armor (HEAD, CHEST, LEGS, FEET)
     * - `4`: Offhand
     * - `5..13`: Hotbar (`0..8`)
     * - `14..40`: Main inventory (`9..35`)
     * - `41..52`: Curios slots (with `CuriosSlotMeta`)
     * - `53..71`: Extra modded drops / overflow
     * Returns any overflow stacks that could not fit in all 72 slots so ZERO items are ever lost!
     */
    fun populateStructured(
        drops: List<ItemStack>,
        equippedArmorBySlot: Map<EquipmentSlot, ItemStack> = emptyMap(),
        offhandSnapshot: ItemStack = ItemStack.EMPTY,
        hotbarSnapshot: List<ItemStack> = emptyList(),
        mainInvSnapshot: List<ItemStack> = emptyList(),
        curiosSnapshot: List<CuriosSnapshotEntry> = emptyList()
    ): List<ItemStack> {
        suppressInventoryListener = true
        val overflow = mutableListOf<ItemStack>()
        try {
            inventory.clearContent()
            curiosMetaByOffset.fill(null)
            val remaining = drops.filter { !it.isEmpty }.map { it.copy() }.toMutableList()

            fun claimMatching(expected: ItemStack): ItemStack? {
                if (expected.isEmpty) return null
                val exactIdx = remaining.indexOfFirst { ItemStack.matches(it, expected) }
                if (exactIdx >= 0) return remaining.removeAt(exactIdx)
                val sameIdx = remaining.indexOfFirst { ItemStack.isSameItemSameComponents(it, expected) }
                if (sameIdx >= 0) return remaining.removeAt(sameIdx)
                return null
            }

            // 1. Armor (0..3: HEAD, CHEST, LEGS, FEET)
            val armorOrder = listOf(
                EquipmentSlot.HEAD to 0,
                EquipmentSlot.CHEST to 1,
                EquipmentSlot.LEGS to 2,
                EquipmentSlot.FEET to 3
            )
            for ((eqSlot, idx) in armorOrder) {
                val expected = equippedArmorBySlot[eqSlot]
                val claimed = if (expected != null && !expected.isEmpty) {
                    claimMatching(expected)
                } else {
                    val m = remaining.indexOfFirst { (it.item as? ArmorItem)?.equipmentSlot == eqSlot }
                    if (m >= 0) remaining.removeAt(m) else null
                }
                if (claimed != null) inventory.setItem(idx, claimed)
            }

            // 2. Offhand (slot 4)
            claimMatching(offhandSnapshot)?.let { inventory.setItem(CorpseStructuredLayout.OFFHAND_SLOT, it) }

            // 3. Hotbar (slots 5..13 -> player inv 0..8)
            for (i in 0 until minOf(CorpseStructuredLayout.HOTBAR_COUNT, hotbarSnapshot.size)) {
                claimMatching(hotbarSnapshot[i])?.let {
                    inventory.setItem(CorpseStructuredLayout.HOTBAR_START + i, it)
                }
            }

            // 4. Main inventory (slots 14..40 -> player inv 9..35)
            for (i in 0 until minOf(CorpseStructuredLayout.MAIN_COUNT, mainInvSnapshot.size)) {
                claimMatching(mainInvSnapshot[i])?.let {
                    inventory.setItem(CorpseStructuredLayout.MAIN_START + i, it)
                }
            }

            // 5. Curios (slots 41..52)
            var curiosCursor = 0
            for (entry in curiosSnapshot) {
                if (curiosCursor >= CorpseStructuredLayout.CURIOS_COUNT) break
                val claimed = claimMatching(entry.stack) ?: continue
                inventory.setItem(CorpseStructuredLayout.CURIOS_START + curiosCursor, claimed)
                curiosMetaByOffset[curiosCursor] = CuriosSlotMeta(entry.slotIdentifier, entry.slotIndex)
                curiosCursor++
            }

            // 6. Any remaining drops (e.g. offline death without slot map, backpacks, extra modded drops)
            // First try filling empty main/hotbar slots if no snapshot was supplied, else route to EXTRA (53..71)!
            val hadVanillaSnapshot = hotbarSnapshot.isNotEmpty() || mainInvSnapshot.isNotEmpty()
            val fallbackRanges = if (hadVanillaSnapshot) {
                listOf(
                    CorpseStructuredLayout.EXTRA_START until CorpseStructuredLayout.TOTAL_SLOTS,
                    CorpseStructuredLayout.MAIN_START until (CorpseStructuredLayout.MAIN_START + CorpseStructuredLayout.MAIN_COUNT),
                    CorpseStructuredLayout.HOTBAR_START until (CorpseStructuredLayout.HOTBAR_START + CorpseStructuredLayout.HOTBAR_COUNT)
                )
            } else {
                listOf(
                    CorpseStructuredLayout.HOTBAR_START until (CorpseStructuredLayout.HOTBAR_START + CorpseStructuredLayout.HOTBAR_COUNT),
                    CorpseStructuredLayout.MAIN_START until (CorpseStructuredLayout.MAIN_START + CorpseStructuredLayout.MAIN_COUNT),
                    CorpseStructuredLayout.EXTRA_START until CorpseStructuredLayout.TOTAL_SLOTS
                )
            }

            for (stack in remaining) {
                var placed = false
                for (range in fallbackRanges) {
                    for (idx in range) {
                        if (inventory.getItem(idx).isEmpty) {
                            inventory.setItem(idx, stack)
                            placed = true
                            break
                        }
                    }
                    if (placed) break
                }
                if (!placed) overflow.add(stack)
            }
        } finally {
            suppressInventoryListener = false
        }
        syncVisualEquipment()
        return overflow
    }

    /** Backwards-compatible wrapper for offline deaths. */
    fun populateFromDrops(
        drops: List<ItemStack>,
        equippedArmorBySlot: Map<EquipmentSlot, ItemStack> = emptyMap()
    ): List<ItemStack> = populateStructured(drops = drops, equippedArmorBySlot = equippedArmorBySlot)

    /**
     * Extracts all non-empty items mapped to their exact [CorpseSlotCategory] and original index
     * for safe GM3 -> Corpse resurrection via `ResurrectionInventoryMerger`.
     */
    fun extractStructuredItems(): List<StoredCorpseItem<ItemStack>> {
        val out = mutableListOf<StoredCorpseItem<ItemStack>>()
        for (i in 0 until inventory.containerSize) {
            val stack = inventory.getItem(i)
            if (stack.isEmpty) continue
            val cat = CorpseStructuredLayout.categoryOf(i)
            when (cat) {
                CorpseSlotCategory.ARMOR ->
                    out += StoredCorpseItem(cat, i - CorpseStructuredLayout.ARMOR_START, stack.copy())
                CorpseSlotCategory.OFFHAND ->
                    out += StoredCorpseItem(cat, 0, stack.copy())
                CorpseSlotCategory.HOTBAR ->
                    out += StoredCorpseItem(cat, i - CorpseStructuredLayout.HOTBAR_START, stack.copy())
                CorpseSlotCategory.MAIN_INVENTORY ->
                    out += StoredCorpseItem(cat, i - CorpseStructuredLayout.MAIN_START, stack.copy())
                CorpseSlotCategory.CURIOS -> {
                    val offset = i - CorpseStructuredLayout.CURIOS_START
                    val meta = getCuriosSlotMeta(offset)
                    out += StoredCorpseItem(
                        category = CorpseSlotCategory.CURIOS,
                        originalIndex = meta?.slotIndex ?: offset,
                        item = stack.copy(),
                        curiosSlotId = meta?.slotIdentifier ?: ""
                    )
                }
                CorpseSlotCategory.EXTRA ->
                    out += StoredCorpseItem(cat, i - CorpseStructuredLayout.EXTRA_START, stack.copy())
            }
        }
        return out
    }

    fun isContainerEmpty(): Boolean {
        for (i in 0 until inventory.containerSize) {
            if (!inventory.getItem(i).isEmpty) return false
        }
        return true
    }

    /** Backwards-compatible alias delegating to [syncVisualEquipment]. */
    fun syncVisualArmorAndCountFromInventory() {
        syncVisualEquipment()
    }

    /**
     * Centralized real-time synchronization of corpse counts, armor slots (`0..3`),
     * active hotbar main-hand (`hotbarSlots[selectedHotbarSlot]`), and offhand (`slot 4`)
     * to BOTH `SynchedEntityData` and tracking clients via `ClientboundSetEquipmentPacket`.
     */
    fun syncVisualEquipment() {
        var nonEmpty = 0
        var curiosNonEmpty = false
        var extrasNonEmpty = false
        for (i in 0 until inventory.containerSize) {
            if (!inventory.getItem(i).isEmpty) {
                nonEmpty++
                if (i in CorpseStructuredLayout.CURIOS_START until (CorpseStructuredLayout.CURIOS_START + CorpseStructuredLayout.CURIOS_COUNT)) {
                    curiosNonEmpty = true
                } else if (i >= CorpseStructuredLayout.EXTRA_START) {
                    extrasNonEmpty = true
                }
            }
        }
        storedItemCount = nonEmpty
        hasCuriosStored = curiosNonEmpty
        hasExtraDropsStored = extrasNonEmpty
        curiosSlotIdsCsv = curiosMetaByOffset.joinToString(",") { it?.slotIdentifier ?: "" }

        val dogTagItem = org.ian.revivemod.neoforge.item.ReviveItems.DOG_TAG.get()
        var foundDogTag = false
        for (i in 0 until inventory.containerSize) {
            if (inventory.getItem(i).`is`(dogTagItem)) {
                foundDogTag = true
                break
            }
        }
        if (foundDogTag && !hasDogTag) {
            hasDogTag = true
        }

        val changedPairs = ArrayList<Pair<EquipmentSlot, ItemStack>>(6)

        fun updateVisualSlot(eqSlot: EquipmentSlot, visual: ItemStack) {
            val currentLocal = when (eqSlot.type) {
                EquipmentSlot.Type.HAND -> handItems[eqSlot.index]
                EquipmentSlot.Type.HUMANOID_ARMOR -> armorItems[eqSlot.index]
                else -> ItemStack.EMPTY
            }
            var changed = false
            if (!ItemStack.matches(currentLocal, visual)) {
                setItemSlot(eqSlot, visual)
                changed = true
            }
            visualAccessorFor(eqSlot)?.let { accessor ->
                if (!ItemStack.matches(entityData.get(accessor), visual)) {
                    entityData.set(accessor, visual.copy())
                    changed = true
                }
            }
            if (changed) {
                changedPairs.add(Pair.of(eqSlot, visual.copy()))
            }
        }

        val armorMapping = listOf(
            0 to EquipmentSlot.HEAD,
            1 to EquipmentSlot.CHEST,
            2 to EquipmentSlot.LEGS,
            3 to EquipmentSlot.FEET
        )
        for ((idx, eqSlot) in armorMapping) {
            val stack = inventory.getItem(idx)
            val armor = stack.item as? ArmorItem
            val equipable = net.minecraft.world.item.Equipable.get(stack)
            val validForSlot = (armor != null && armor.equipmentSlot == eqSlot) ||
                (equipable != null && equipable.equipmentSlot == eqSlot)
            val visual = if (validForSlot) stack.copy() else ItemStack.EMPTY
            updateVisualSlot(eqSlot, visual)
        }

        val mainHandStack = inventory.getItem(CorpseStructuredLayout.HOTBAR_START + selectedHotbarSlot.coerceIn(0, 8))
        updateVisualSlot(EquipmentSlot.MAINHAND, mainHandStack.copy())

        val offhandStack = inventory.getItem(CorpseStructuredLayout.OFFHAND_SLOT)
        updateVisualSlot(EquipmentSlot.OFFHAND, offhandStack.copy())

        val srvLevel = level() as? ServerLevel
        if (srvLevel != null && changedPairs.isNotEmpty() && !isRemoved) {
            srvLevel.chunkSource.broadcast(this, ClientboundSetEquipmentPacket(this.id, changedPairs))
        }
    }

    private fun visualAccessorFor(slot: EquipmentSlot): EntityDataAccessor<ItemStack>? = when (slot) {
        EquipmentSlot.HEAD -> DATA_VISUAL_HEAD
        EquipmentSlot.CHEST -> DATA_VISUAL_CHEST
        EquipmentSlot.LEGS -> DATA_VISUAL_LEGS
        EquipmentSlot.FEET -> DATA_VISUAL_FEET
        EquipmentSlot.MAINHAND -> DATA_VISUAL_MAINHAND
        EquipmentSlot.OFFHAND -> DATA_VISUAL_OFFHAND
        else -> null
    }

    fun computeDominantItemSignature(): String {
        val counts = HashMap<String, Int>()
        for (i in 0 until inventory.containerSize) {
            val stack = inventory.getItem(i)
            if (stack.isEmpty) continue
            val key = BuiltInRegistries.ITEM.getKey(stack.item).toString()
            counts[key] = (counts[key] ?: 0) + stack.count
        }
        return CorpseLifecycleManager.computeDominantItemSignature(counts)
    }

    fun dropAllStoredItemsToWorld() {
        val serverLevel = level() as? ServerLevel ?: return
        suppressInventoryListener = true
        try {
            for (i in 0 until inventory.containerSize) {
                val stack = inventory.getItem(i)
                if (stack.isEmpty) continue
                inventory.setItem(i, ItemStack.EMPTY)
                val drop = ItemEntity(serverLevel, x, y + 0.25, z, stack.copy())
                drop.setDefaultPickUpDelay()
                serverLevel.addFreshEntity(drop)
            }
        } finally {
            suppressInventoryListener = false
        }
        syncVisualEquipment()
    }

    fun checkEmptyDespawn() {
        if (level().isClientSide || isDiscarding || isDissolving || isRemoved || !isAlive || preventDespawn) return
        val empty = isContainerEmpty()
        if (empty) {
            ServerCorpseService.onCorpseEmptied(this)
        }
        val config = ReviveServerConfig.toConfigData()
        if (CorpseLifecycleManager.shouldDespawn(corpseAgeTicks, hasItems = !empty, config = config)) {
            startDissolveAndDiscard(dropItemsFirst = false, reason = "empty_expired")
        }
    }

    /**
     * Phase 5.95: Starts the ~25-tick dust dissolution animation for expiring / capped / anti-spam corpses:
     * fires [CorpseDissolvingEvent], closes viewer menus, drops items immediately if requested, removes from
     * Carry & Registry, disables interaction/collision, broadcasts [CorpseDissolvePayload] to nearby clients,
     * and discards cleanly!
     */
    fun startDissolveAndDiscard(dropItemsFirst: Boolean = false, reason: String = "dissolved") {
        if (isDiscarding || isDissolving || isRemoved) return
        if (!level().isClientSide) {
            NeoForge.EVENT_BUS.post(CorpseDissolvingEvent(this, reason))
        }
        isDissolving = true
        val config = ReviveServerConfig.toConfigData()
        dissolveTicksRemaining = config.corpseDissolveDurationTicks.coerceIn(5, 100)

        if (dropItemsFirst) {
            dropAllStoredItemsToWorld()
        }
        closeAllViewerMenusAndCleanupRegistries()

        if (!level().isClientSide) {
            PacketDistributor.sendToPlayersTrackingEntity(
                this,
                CorpseDissolvePayload(this.id, dissolveTicksRemaining, decompositionStage.ordinal)
            )
        }
    }

    /**
     * Immediate removal WITHOUT dust dissolution — used strictly for GM3 -> Corpse resurrection so
     * the player transitions seamlessly into the corpse's exact spot on the very same tick!
     */
    fun discardImmediatelyForResurrection() {
        if (isDiscarding || isRemoved) return
        isDiscarding = true
        isDissolving = false
        suppressInventoryListener = true
        try {
            inventory.clearContent()
        } finally {
            suppressInventoryListener = false
        }
        closeAllViewerMenusAndCleanupRegistries()
        discard()
    }

    /** Backwards-compatible cleanup entry point — delegates to smooth dust dissolution. */
    fun closeOpenMenusAndDiscard(dropItemsFirst: Boolean = false) {
        startDissolveAndDiscard(dropItemsFirst = dropItemsFirst)
    }

    private fun closeAllViewerMenusAndCleanupRegistries() {
        val srv = level().server ?: return
        val viewers = srv.playerList.players.filter { p ->
            val menu = p.containerMenu as? CorpseContainerMenu
            menu != null && menu.corpseEntityId == this.id
        }
        for (player in viewers) {
            player.closeContainer()
        }
        ServerCarryService.onEntityRemovedOrInvalid(srv, this.uuid)
        ServerCorpseService.onCorpseDiscarded(srv, this.uuid)
    }

    override fun defineSynchedData(builder: SynchedEntityData.Builder) {
        super.defineSynchedData(builder)
        builder.define(DATA_OWNER_UUID, Optional.empty())
        builder.define(DATA_OWNER_NAME, "")
        builder.define(DATA_OWNER_PROFILE, CompoundTag())
        builder.define(DATA_POSTURE, DownedPosture.SUPINE.ordinal)
        builder.define(DATA_BODY_YAW, 0f)
        builder.define(DATA_AGE_TICKS, 0)
        builder.define(DATA_DECOMP_STAGE, DecompositionStage.FRESH.ordinal)
        builder.define(DATA_DEATH_CAUSE, "")
        builder.define(DATA_INCIDENT_LOG, CompoundTag())
        builder.define(DATA_ITEM_COUNT, 0)
        builder.define(DATA_ENTITY_SCALE, 1.0f)
        builder.define(DATA_PRIMARY_WEAPON, ForensicWeaponClass.UNKNOWN.ordinal)
        builder.define(DATA_FORENSIC_TAG, CompoundTag())
        builder.define(DATA_EMBEDDED_ARROWS, CompoundTag())
        builder.define(DATA_HAS_CURIOS, false)
        builder.define(DATA_HAS_EXTRAS, false)
        builder.define(DATA_HAS_DOG_TAG, false)
        builder.define(DATA_CURIOS_SLOTS, "")
        builder.define(DATA_FREEZE_DECOMP, false)
        builder.define(DATA_SELECTED_HOTBAR, 0)
        builder.define(DATA_VISUAL_HEAD, ItemStack.EMPTY)
        builder.define(DATA_VISUAL_CHEST, ItemStack.EMPTY)
        builder.define(DATA_VISUAL_LEGS, ItemStack.EMPTY)
        builder.define(DATA_VISUAL_FEET, ItemStack.EMPTY)
        builder.define(DATA_VISUAL_MAINHAND, ItemStack.EMPTY)
        builder.define(DATA_VISUAL_OFFHAND, ItemStack.EMPTY)
    }

    override fun getDefaultDimensions(pose: Pose): EntityDimensions =
        DownedPhysicsHelper.dimensionsForPosture(deathPosture, entityScale)

    override fun makeBoundingBox(): AABB =
        DownedPhysicsHelper.makeDownedBoxAt(x, y, z, bodyYaw, deathPosture, scale = entityScale.toDouble())

    override fun isPickable(): Boolean = !isDissolving && !isDiscarding && super.isPickable()

    override fun interact(player: Player, hand: InteractionHand): InteractionResult {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS
        if (isDissolving || isDiscarding || !isAlive || isRemoved) return InteractionResult.PASS
        if (level().isClientSide) return InteractionResult.SUCCESS
        val serverPlayer = player as? ServerPlayer ?: return InteractionResult.PASS

        // Phase 7.8: RP Scene Clipboard opens AdminCorpseControlScreen instead of loot inventory
        if (serverPlayer.mainHandItem.`is`(org.ian.revivemod.neoforge.item.ReviveItems.RP_SCENE_CLIPBOARD.get())) {
            if (!serverPlayer.hasPermissions(2)) {
                serverPlayer.displayClientMessage(
                    Component.translatable("revivemod.clipboard.op_only").withStyle(ChatFormatting.RED),
                    true
                )
                return InteractionResult.FAIL
            }
            org.ian.revivemod.neoforge.network.ServerAdminControlHandlers.sendAdminCorpseGuiTo(serverPlayer, this)
            return InteractionResult.CONSUME
        }

        if (isLockedForProcedure) {
            serverPlayer.displayClientMessage(
                Component.translatable("revivemod.corpse.locked_procedure").withStyle(ChatFormatting.GOLD),
                true
            )
            return InteractionResult.CONSUME
        }

        // Send on-demand forensic metadata + contextual evidence from Investigation mods before opening UI
        ReviveForensicsApi.get().inspectCorpse(serverPlayer, this, serverPlayer.mainHandItem)

        val title = Component.translatable("screen.revivemod.corpse.title", ownerName.ifBlank { "Player" })
        serverPlayer.openMenu(
            SimpleMenuProvider({ containerId, playerInv, _ ->
                CorpseContainerMenu(containerId, playerInv, this)
            }, title)
        ) { buf ->
            buf.writeInt(this.id)
        }
        return InteractionResult.CONSUME
    }

    override fun tick() {
        super.tick()
        DownedPhysicsHelper.clearSwimAnimation(this)
        if (!level().isClientSide) {
            if (isDissolving) {
                dissolveTicksRemaining--
                if (dissolveTicksRemaining <= 0) {
                    isDiscarding = true
                    discard()
                }
                return
            }
            if (health < maxHealth) {
                health = maxHealth
            }
            val decompRate = ReviveCorpseApi.resolveDecompositionRate(this)
            var nextAge = corpseAgeTicks
            if (decompRate > 0.0) {
                decompositionAgeAccumulator += decompRate
                val whole = decompositionAgeAccumulator.toLong()
                if (whole > 0L) {
                    decompositionAgeAccumulator -= whole.toDouble()
                    nextAge = corpseAgeTicks + whole
                    corpseAgeTicks = nextAge
                }
            }
            if (xo != x || yo != y || zo != z) {
                ServerCorpseService.onCorpseMoved(this)
            }
            if (tickCount > 0 && tickCount % 20 == 0) {
                val config = ReviveServerConfig.toConfigData()
                val stage = CorpseLifecycleManager.resolveDecompositionStage(nextAge, config)
                if (stage != decompositionStage) {
                    decompositionStage = stage
                }
                if (!preventDespawn && CorpseLifecycleManager.shouldDespawn(nextAge, hasItems = !isContainerEmpty(), config = config)) {
                    startDissolveAndDiscard(dropItemsFirst = false, reason = "expired")
                }
            }
        }
    }

    override fun shouldBeSaved(): Boolean = !isDiscarding && !isDissolving && !isRemoved

    override fun checkDespawn() {}

    override fun tickDeath() {}

    /**
     * Phase 7.8: Guarantees `/kill` (including `/summon`ed corpses) immediately terminates any
     * linked viewer menus, CarrySession, and CorpseRegistrySavedData entry and discards cleanly!
     */
    override fun kill() {
        if (!level().isClientSide) {
            isDiscarding = true
            isDissolving = false
            closeAllViewerMenusAndCleanupRegistries()
        }
        discard()
    }

    override fun isInvulnerableTo(source: DamageSource): Boolean =
        !source.`is`(DamageTypeTags.BYPASSES_INVULNERABILITY)

    override fun hurt(source: DamageSource, amount: Float): Boolean {
        if (!level().isClientSide && source.`is`(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            kill()
            return true
        }
        if (isDissolving || isInvulnerableTo(source)) return false
        return super.hurt(source, amount)
    }

    /**
     * Phase 7.8: Admin RP helper to jump a corpse directly to any decomposition percentage (`0.0..1.0`)
     * with immediate visual stage & age sync.
     */
    fun setDecompositionProgressAdmin(progress01: Double) {
        val clamped = progress01.coerceIn(0.0, 1.0)
        val config = ReviveServerConfig.toConfigData()
        val configFull = CorpseLifecycleManager.fullDecompositionTicks(config)
        val fullTicks = if (configFull > 0L) {
            configFull
        } else {
            (config.corpseFullDecompositionDays.coerceAtLeast(0.05) * 24000.0).toLong().coerceAtLeast(1L)
        }
        corpseAgeTicks = (clamped * fullTicks.toDouble()).toLong().coerceAtLeast(0L)
        decompositionStage = CorpseLifecycleManager.resolveDecompositionStage(corpseAgeTicks, config)
    }

    /**
     * Phase 7.8: Admin RP helper to update the corpse's displayed name & skin asynchronously from any player nick.
     */
    fun applyOwnerSkinByNickAsync(server: net.minecraft.server.MinecraftServer, nick: String) {
        val cleanNick = nick.trim().take(32)
        if (cleanNick.isBlank()) return
        ownerName = cleanNick

        // 1. Online player fast path (immediate full texture properties!)
        val online = server.playerList.getPlayerByName(cleanNick)
        if (online != null) {
            setOwnerGameProfile(online.gameProfile)
            return
        }

        // 2. Async server profile cache / Mojang session service resolution without blocking server tick
        val fallbackUuid = java.util.UUID.nameUUIDFromBytes("OfflinePlayer:$cleanNick".toByteArray(Charsets.UTF_8))
        val initialProfile = GameProfile(fallbackUuid, cleanNick)
        setOwnerGameProfile(initialProfile)
        net.minecraft.Util.backgroundExecutor().execute {
            val cached = try {
                server.profileCache?.get(cleanNick)?.orElse(null)
            } catch (_: Throwable) {
                null
            }
            val profile = cached ?: initialProfile
            val filled = try {
                val fetched = server.sessionService.fetchProfile(profile.id, true)
                fetched?.profile() ?: profile
            } catch (_: Throwable) {
                profile
            }
            server.execute {
                if (this.isAlive && !this.isRemoved) {
                    setOwnerGameProfile(filled)
                }
            }
        }
    }

    override fun dropAllDeathLoot(level: ServerLevel, damageSource: DamageSource) {}

    override fun isPushable(): Boolean = false

    override fun getArmorSlots(): Iterable<ItemStack> =
        if (level().isClientSide) {
            listOf(
                entityData.get(DATA_VISUAL_FEET),
                entityData.get(DATA_VISUAL_LEGS),
                entityData.get(DATA_VISUAL_CHEST),
                entityData.get(DATA_VISUAL_HEAD)
            )
        } else {
            armorItems
        }

    override fun getHandSlots(): Iterable<ItemStack> =
        if (level().isClientSide) {
            listOf(
                entityData.get(DATA_VISUAL_MAINHAND),
                entityData.get(DATA_VISUAL_OFFHAND)
            )
        } else {
            handItems
        }

    override fun getItemBySlot(slot: EquipmentSlot): ItemStack =
        if (level().isClientSide) {
            visualAccessorFor(slot)?.let { entityData.get(it) } ?: ItemStack.EMPTY
        } else {
            when (slot.type) {
                EquipmentSlot.Type.HAND -> handItems[slot.index]
                EquipmentSlot.Type.HUMANOID_ARMOR -> armorItems[slot.index]
                else -> ItemStack.EMPTY
            }
        }

    override fun setItemSlot(slot: EquipmentSlot, stack: ItemStack) {
        val copy = stack.copy()
        when (slot.type) {
            EquipmentSlot.Type.HAND -> handItems[slot.index] = copy
            EquipmentSlot.Type.HUMANOID_ARMOR -> armorItems[slot.index] = copy
            else -> {}
        }
        if (level().isClientSide) {
            visualAccessorFor(slot)?.let { accessor ->
                if (!ItemStack.matches(entityData.get(accessor), copy)) {
                    entityData.set(accessor, copy)
                }
            }
        }
    }

    override fun getMainArm(): HumanoidArm = HumanoidArm.RIGHT

    override fun addAdditionalSaveData(tag: CompoundTag) {
        super.addAdditionalSaveData(tag)
        ownerUuid?.let { tag.putUUID("OwnerUuid", it) }
        tag.putString("OwnerName", ownerName)
        if (!ownerProfileTag.isEmpty) tag.put("OwnerProfile", ownerProfileTag.copy())
        tag.putString("Posture", deathPosture.serializedName)
        tag.putDouble("BodyYaw", bodyYaw)
        tag.putDouble("BodyWeight", bodyWeight)
        tag.putFloat("EntityScale", entityScale)
        tag.putLong("CorpseAgeTicks", corpseAgeTicks)
        tag.putInt("DecompStage", decompositionStage.ordinal)
        tag.putString("DeathCause", deathCauseSummary)
        tag.put("IncidentLog", entityData.get(DATA_INCIDENT_LOG).copy())
        tag.putString("PrimaryWeapon", primaryWeaponClass.serializedName)
        tag.put("ForensicEvents", entityData.get(DATA_FORENSIC_TAG).copy())
        tag.put("EmbeddedArrows", entityData.get(DATA_EMBEDDED_ARROWS).copy())
        if (hasOriginalDeathPos) {
            tag.putDouble("OrigDeathX", originalDeathX)
            tag.putDouble("OrigDeathY", originalDeathY)
            tag.putDouble("OrigDeathZ", originalDeathZ)
        }
        if (originalDeathDim.isNotBlank()) tag.putString("OrigDeathDim", originalDeathDim)
        if (deathWorldTime >= 0L) tag.putLong("DeathWorldTime", deathWorldTime)
        if (!customEvidence.isEmpty) tag.put("CustomEvidence", customEvidence.copy())
        if (freezeDecomposition) tag.putBoolean("FreezeDecomp", true)
        if (preventDespawn) tag.putBoolean("PreventDespawn", true)
        if (hasDogTag) tag.putBoolean("HasDogTag", true)
        tag.putInt("SelectedHotbarSlot", selectedHotbarSlot)
        procedureLockOwner?.let { tag.putUUID("ProcedureLockOwner", it) }

        val curiosMetaList = ListTag()
        for (i in curiosMetaByOffset.indices) {
            val meta = curiosMetaByOffset[i] ?: continue
            val mt = CompoundTag()
            mt.putInt("Offset", i)
            mt.putString("Id", meta.slotIdentifier)
            mt.putInt("Idx", meta.slotIndex)
            curiosMetaList.add(mt)
        }
        tag.put("CuriosMeta", curiosMetaList)

        val itemsTag = ListTag()
        for (i in 0 until inventory.containerSize) {
            val stack = inventory.getItem(i)
            if (!stack.isEmpty) {
                val entry = CompoundTag()
                entry.putInt("Slot", i)
                entry.put("Item", stack.save(registryAccess()))
                itemsTag.add(entry)
            }
        }
        tag.put("CorpseItems", itemsTag)
    }

    override fun readAdditionalSaveData(tag: CompoundTag) {
        super.readAdditionalSaveData(tag)
        if (health <= 0f) health = maxHealth
        if (tag.hasUUID("OwnerUuid")) ownerUuid = tag.getUUID("OwnerUuid")
        if (tag.contains("OwnerName")) ownerName = tag.getString("OwnerName")
        if (tag.contains("OwnerProfile", Tag.TAG_COMPOUND.toInt())) {
            ownerProfileTag = tag.getCompound("OwnerProfile").copy()
        }
        if (tag.contains("Posture")) {
            deathPosture = DownedPosture.fromName(tag.getString("Posture")) ?: DownedPosture.SUPINE
        }
        if (tag.contains("BodyYaw")) bodyYaw = tag.getDouble("BodyYaw")
        if (tag.contains("BodyWeight")) bodyWeight = tag.getDouble("BodyWeight").coerceIn(0.3, 3.0)
        if (tag.contains("EntityScale")) entityScale = tag.getFloat("EntityScale")
        if (tag.contains("CorpseAgeTicks")) corpseAgeTicks = tag.getLong("CorpseAgeTicks")
        if (tag.contains("DecompStage")) {
            decompositionStage = DecompositionStage.entries.getOrElse(tag.getInt("DecompStage")) { DecompositionStage.FRESH }
        }
        if (tag.contains("DeathCause")) deathCauseSummary = tag.getString("DeathCause")
        if (tag.contains("IncidentLog", Tag.TAG_COMPOUND.toInt())) {
            entityData.set(DATA_INCIDENT_LOG, tag.getCompound("IncidentLog").copy())
        }
        if (tag.contains("PrimaryWeapon")) {
            primaryWeaponClass = ForensicWeaponClass.fromName(tag.getString("PrimaryWeapon")) ?: ForensicWeaponClass.UNKNOWN
        }
        if (tag.contains("ForensicEvents", Tag.TAG_COMPOUND.toInt())) {
            val fTag = tag.getCompound("ForensicEvents").copy()
            entityData.set(DATA_FORENSIC_TAG, fTag)
            cachedForensicEvents = null
            cachedForensicTagHash = 0
        }
        if (tag.contains("EmbeddedArrows", Tag.TAG_COMPOUND.toInt())) {
            val aTag = tag.getCompound("EmbeddedArrows").copy()
            entityData.set(DATA_EMBEDDED_ARROWS, aTag)
            cachedEmbeddedProjectiles = null
            cachedArrowsTagHash = 0
        }
        if (tag.contains("OrigDeathX") && tag.contains("OrigDeathY") && tag.contains("OrigDeathZ")) {
            hasOriginalDeathPos = true
            originalDeathX = tag.getDouble("OrigDeathX")
            originalDeathY = tag.getDouble("OrigDeathY")
            originalDeathZ = tag.getDouble("OrigDeathZ")
        }
        if (tag.contains("OrigDeathDim")) originalDeathDim = tag.getString("OrigDeathDim")
        if (tag.contains("DeathWorldTime")) deathWorldTime = tag.getLong("DeathWorldTime")
        customEvidence = if (tag.contains("CustomEvidence", Tag.TAG_COMPOUND.toInt())) {
            tag.getCompound("CustomEvidence").copy()
        } else {
            CompoundTag()
        }
        freezeDecomposition = tag.getBoolean("FreezeDecomp")
        preventDespawn = tag.getBoolean("PreventDespawn")
        if (tag.contains("HasDogTag")) hasDogTag = tag.getBoolean("HasDogTag")
        if (tag.contains("SelectedHotbarSlot")) {
            entityData.set(DATA_SELECTED_HOTBAR, tag.getInt("SelectedHotbarSlot").coerceIn(0, 8))
        }
        procedureLockOwner = if (tag.hasUUID("ProcedureLockOwner")) tag.getUUID("ProcedureLockOwner") else null

        curiosMetaByOffset.fill(null)
        if (tag.contains("CuriosMeta", Tag.TAG_LIST.toInt())) {
            val mList = tag.getList("CuriosMeta", Tag.TAG_COMPOUND.toInt())
            for (i in 0 until mList.size) {
                val mt = mList.getCompound(i)
                val offset = mt.getInt("Offset")
                if (offset in curiosMetaByOffset.indices) {
                    curiosMetaByOffset[offset] = CuriosSlotMeta(mt.getString("Id"), mt.getInt("Idx"))
                }
            }
        }

        suppressInventoryListener = true
        try {
            inventory.clearContent()
            if (tag.contains("CorpseItems", Tag.TAG_LIST.toInt())) {
                val list = tag.getList("CorpseItems", Tag.TAG_COMPOUND.toInt())
                for (i in 0 until list.size) {
                    val entry = list.getCompound(i)
                    val slot = entry.getInt("Slot")
                    if (slot in 0 until inventory.containerSize) {
                        val stackTag = if (entry.contains("Item", Tag.TAG_COMPOUND.toInt())) {
                            entry.getCompound("Item")
                        } else {
                            entry
                        }
                        inventory.setItem(slot, ItemStack.parseOptional(registryAccess(), stackTag))
                    }
                }
            }
        } finally {
            suppressInventoryListener = false
        }
        syncVisualEquipment()
    }

    companion object {
        const val CORPSE_SLOT_COUNT = CorpseStructuredLayout.TOTAL_SLOTS

        private val DATA_OWNER_UUID: EntityDataAccessor<Optional<UUID>> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.OPTIONAL_UUID)
        private val DATA_OWNER_NAME: EntityDataAccessor<String> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.STRING)
        private val DATA_OWNER_PROFILE: EntityDataAccessor<CompoundTag> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.COMPOUND_TAG)
        private val DATA_POSTURE: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.INT)
        private val DATA_BODY_YAW: EntityDataAccessor<Float> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.FLOAT)
        private val DATA_AGE_TICKS: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.INT)
        private val DATA_DECOMP_STAGE: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.INT)
        private val DATA_DEATH_CAUSE: EntityDataAccessor<String> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.STRING)
        private val DATA_INCIDENT_LOG: EntityDataAccessor<CompoundTag> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.COMPOUND_TAG)
        private val DATA_ITEM_COUNT: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.INT)
        private val DATA_ENTITY_SCALE: EntityDataAccessor<Float> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.FLOAT)
        private val DATA_PRIMARY_WEAPON: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.INT)
        private val DATA_FORENSIC_TAG: EntityDataAccessor<CompoundTag> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.COMPOUND_TAG)
        private val DATA_EMBEDDED_ARROWS: EntityDataAccessor<CompoundTag> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.COMPOUND_TAG)
        private val DATA_HAS_CURIOS: EntityDataAccessor<Boolean> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.BOOLEAN)
        private val DATA_HAS_EXTRAS: EntityDataAccessor<Boolean> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.BOOLEAN)
        private val DATA_HAS_DOG_TAG: EntityDataAccessor<Boolean> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.BOOLEAN)
        private val DATA_CURIOS_SLOTS: EntityDataAccessor<String> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.STRING)
        private val DATA_FREEZE_DECOMP: EntityDataAccessor<Boolean> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.BOOLEAN)
        private val DATA_SELECTED_HOTBAR: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.INT)
        private val DATA_VISUAL_HEAD: EntityDataAccessor<ItemStack> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.ITEM_STACK)
        private val DATA_VISUAL_CHEST: EntityDataAccessor<ItemStack> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.ITEM_STACK)
        private val DATA_VISUAL_LEGS: EntityDataAccessor<ItemStack> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.ITEM_STACK)
        private val DATA_VISUAL_FEET: EntityDataAccessor<ItemStack> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.ITEM_STACK)
        private val DATA_VISUAL_MAINHAND: EntityDataAccessor<ItemStack> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.ITEM_STACK)
        private val DATA_VISUAL_OFFHAND: EntityDataAccessor<ItemStack> =
            SynchedEntityData.defineId(PlayerCorpseEntity::class.java, EntityDataSerializers.ITEM_STACK)

        fun createAttributes(): AttributeSupplier.Builder =
            LivingEntity.createLivingAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
                .add(Attributes.SCALE, 1.0)

        private fun encodeForensicEvents(events: List<ForensicEventRecord>): CompoundTag {
            val root = CompoundTag()
            val list = ListTag()
            for (ev in events.takeLast(12)) {
                val t = CompoundTag()
                t.putString("s", ev.stageKey)
                ev.actorName?.let { t.putString("a", it) }
                t.putBoolean("p", ev.actorIsPlayer)
                t.putString("w", ev.weaponClass.serializedName)
                t.putString("r", ev.bodyRegion.serializedName)
                ev.specialMarker?.let { t.putString("m", it) }
                ev.customCauseId?.let { if (it.isNotBlank()) t.putString("ci", it) }
                ev.customCauseLangKey?.let { if (it.isNotBlank()) t.putString("ck", it) }
                list.add(t)
            }
            root.put("list", list)
            return root
        }

        private fun decodeForensicEvents(root: CompoundTag): List<ForensicEventRecord> {
            if (root.isEmpty || !root.contains("list", Tag.TAG_LIST.toInt())) return emptyList()
            val list = root.getList("list", Tag.TAG_COMPOUND.toInt())
            val out = ArrayList<ForensicEventRecord>(list.size)
            for (i in 0 until list.size) {
                val t = list.getCompound(i)
                out += ForensicEventRecord(
                    stageKey = t.getString("s"),
                    actorName = t.getString("a").ifBlank { null },
                    actorIsPlayer = t.getBoolean("p"),
                    weaponClass = ForensicWeaponClass.fromName(t.getString("w")) ?: ForensicWeaponClass.UNKNOWN,
                    bodyRegion = BodyRegion.fromName(t.getString("r")) ?: BodyRegion.TORSO,
                    specialMarker = t.getString("m").ifBlank { null },
                    customCauseId = t.getString("ci").ifBlank { null },
                    customCauseLangKey = t.getString("ck").ifBlank { null }
                )
            }
            return out
        }

        private fun encodeEmbeddedProjectiles(arrows: List<EmbeddedProjectile>): CompoundTag {
            val root = CompoundTag()
            val list = ListTag()
            for (a in arrows.takeLast(EmbeddedProjectile.MAX_EMBEDDED_PER_BODY)) {
                val t = CompoundTag()
                t.putString("r", a.region.serializedName)
                t.putFloat("ox", a.offsetX)
                t.putFloat("oy", a.offsetY)
                t.putFloat("oz", a.offsetZ)
                t.putFloat("p", a.pitchDeg)
                t.putFloat("y", a.yawDeg)
                list.add(t)
            }
            root.put("list", list)
            return root
        }

        private fun decodeEmbeddedProjectiles(root: CompoundTag): List<EmbeddedProjectile> {
            if (root.isEmpty || !root.contains("list", Tag.TAG_LIST.toInt())) return emptyList()
            val list = root.getList("list", Tag.TAG_COMPOUND.toInt())
            val out = ArrayList<EmbeddedProjectile>(list.size)
            for (i in 0 until list.size) {
                val t = list.getCompound(i)
                out += EmbeddedProjectile(
                    region = BodyRegion.fromName(t.getString("r")) ?: BodyRegion.TORSO,
                    offsetX = t.getFloat("ox"),
                    offsetY = t.getFloat("oy"),
                    offsetZ = t.getFloat("oz"),
                    pitchDeg = t.getFloat("p"),
                    yawDeg = t.getFloat("y")
                )
            }
            return out
        }
    }
}
