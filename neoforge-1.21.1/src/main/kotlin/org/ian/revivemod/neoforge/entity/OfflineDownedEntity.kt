package org.ian.revivemod.neoforge.entity

import com.mojang.authlib.GameProfile
import net.minecraft.core.NonNullList
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.Tag
import net.minecraft.network.chat.Component
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.EntityDimensions
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.AttributeSupplier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.neoforge.offline.OfflineDownedService
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import java.util.Optional
import java.util.UUID

/**
 * Persistent world body spawned when a player disconnects or crashes while downed.
 *
 * Synchronizes the full [ResolvableProfile] (including skin texture properties for Classic/Slim),
 * visual armor/hands, full `LivingEntity#hurt` feedback (red flash `hurtTime`, hurt sound,
 * crit/damage particles, and real knockback), and delegates stage escalation/death/drops to
 * [OfflineDownedService] without duplicating items.
 */
class OfflineDownedEntity(
    entityType: EntityType<out OfflineDownedEntity>,
    level: Level
) : LivingEntity(entityType, level) {

    private val handItems: NonNullList<ItemStack> = NonNullList.withSize(2, ItemStack.EMPTY)
    private val armorItems: NonNullList<ItemStack> = NonNullList.withSize(4, ItemStack.EMPTY)

    @Volatile
    private var cachedProfileTagHash: Int = 0
    @Volatile
    private var cachedResolvableProfile: ResolvableProfile? = null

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
            customName = Component.literal("$value (Offline)")
        }

    var ownerProfileTag: CompoundTag
        get() = entityData.get(DATA_OWNER_PROFILE)
        set(value) {
            entityData.set(DATA_OWNER_PROFILE, value)
            cachedResolvableProfile = null
            cachedProfileTagHash = 0
        }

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
        if (cached != null && hash == cachedProfileTagHash) {
            return cached
        }
        val parsed = ResolvableProfile.CODEC.parse(NbtOps.INSTANCE, tag).result().orElse(null)
        if (parsed != null) {
            cachedResolvableProfile = parsed
            cachedProfileTagHash = hash
            return parsed
        }
        val uuid = ownerUuid ?: return null
        return ResolvableProfile(GameProfile(uuid, ownerName.ifBlank { "Player" }))
    }

    var downedStage: DownedStage
        get() = DownedStage.entries.getOrElse(entityData.get(DATA_STAGE)) { DownedStage.LIGHT }
        set(value) {
            entityData.set(DATA_STAGE, value.ordinal)
        }

    var downedPosture: DownedPosture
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

    override fun defineSynchedData(builder: SynchedEntityData.Builder) {
        super.defineSynchedData(builder)
        builder.define(DATA_OWNER_UUID, Optional.empty())
        builder.define(DATA_OWNER_NAME, "")
        builder.define(DATA_OWNER_PROFILE, CompoundTag())
        builder.define(DATA_STAGE, DownedStage.LIGHT.ordinal)
        builder.define(DATA_POSTURE, DownedPosture.SUPINE.ordinal)
        builder.define(DATA_BODY_YAW, 0f)
        builder.define(DATA_ENTITY_SCALE, 1.0f)
    }

    override fun getDefaultDimensions(pose: Pose): EntityDimensions =
        DownedPhysicsHelper.dimensionsForPosture(downedPosture, entityScale)

    override fun makeBoundingBox(): AABB =
        DownedPhysicsHelper.makeDownedBoxAt(x, y, z, bodyYaw, downedPosture, scale = entityScale.toDouble())

    override fun tick() {
        super.tick()
        DownedPhysicsHelper.clearSwimAnimation(this)
        if (!level().isClientSide) {
            val owner = ownerUuid
            if (owner != null) {
                val server = level().server
                if (server != null) {
                    if (tickCount % 10 == 0 && !OfflineDownedService.isRecordActive(server, owner)) {
                        discard()
                        return
                    }
                    // Keep SavedData dimension & coordinates synced continuously (carried, dropped, or knocked back!)
                    if (xo != x || yo != y || zo != z) {
                        OfflineDownedService.syncEntityLocation(
                            server, owner, level().dimension().location().toString(), x, y, z
                        )
                    }
                }
            }
        }
    }

    /**
     * Phase 7.8: Guarantees `/kill` (including `/summon`ed orphan bodies with no SavedData record)
     * immediately cleans up any linked revive/carry sessions, SavedData record, and discards the entity.
     */
    override fun kill() {
        if (!level().isClientSide) {
            val srv = level().server
            if (srv != null) {
                val owner = ownerUuid
                if (owner != null) {
                    org.ian.revivemod.neoforge.revive.ServerReviveService.cancelSessionByTargetUuid(srv, owner)
                    org.ian.revivemod.neoforge.carry.ServerCarryService.onEntityRemovedOrInvalid(srv, owner)
                }
                org.ian.revivemod.neoforge.revive.ServerReviveService.cancelSessionByTargetUuid(srv, this.uuid)
                org.ian.revivemod.neoforge.carry.ServerCarryService.onEntityRemovedOrInvalid(srv, this.uuid)
                OfflineDownedService.forceRemoveRecordAndEntity(srv, this)
            }
        }
        discard()
    }

    override fun hurt(source: DamageSource, amount: Float): Boolean {
        if (!level().isClientSide && source.`is`(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            kill()
            return true
        }
        return super.hurt(source, amount)
    }

    /**
     * Runs full vanilla `LivingEntity#hurt` pipeline (i-frames, `hurtTime` red flash broadcast,
     * hurt sound, knockback impulse, critical hit particles) and intercepts actual health deduction
     * inside [actuallyHurt] so `OfflineDownedManager` controls stage escalation and offline drops.
     */
    override fun actuallyHurt(damageSource: DamageSource, damageAmount: Float) {
        if (level().isClientSide || !isAlive || isInvulnerableTo(damageSource)) return
        if (damageSource.`is`(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            kill()
            return
        }
        val afterArmor = getDamageAfterArmorAbsorb(damageSource, damageAmount)
        val finalDamage = getDamageAfterMagicAbsorb(damageSource, afterArmor)
        if (finalDamage <= 0f) return

        OfflineDownedService.onOfflineBodyDamaged(this, damageSource, finalDamage)
    }

    override fun getHurtSound(damageSource: DamageSource): SoundEvent = SoundEvents.PLAYER_HURT

    override fun getDeathSound(): SoundEvent = SoundEvents.PLAYER_DEATH

    override fun dropAllDeathLoot(level: ServerLevel, damageSource: DamageSource) {
        // Drops are explicitly spawned from the SavedData inventory snapshot in OfflineDownedService!
    }

    override fun isPushable(): Boolean = false

    override fun getArmorSlots(): Iterable<ItemStack> = armorItems

    override fun getHandSlots(): Iterable<ItemStack> = handItems

    override fun getItemBySlot(slot: EquipmentSlot): ItemStack = when (slot.type) {
        EquipmentSlot.Type.HAND -> handItems[slot.index]
        EquipmentSlot.Type.HUMANOID_ARMOR -> armorItems[slot.index]
        else -> ItemStack.EMPTY
    }

    override fun setItemSlot(slot: EquipmentSlot, stack: ItemStack) {
        when (slot.type) {
            EquipmentSlot.Type.HAND -> handItems[slot.index] = stack.copy()
            EquipmentSlot.Type.HUMANOID_ARMOR -> armorItems[slot.index] = stack.copy()
            else -> {}
        }
    }

    override fun getMainArm(): HumanoidArm = HumanoidArm.RIGHT

    override fun addAdditionalSaveData(tag: CompoundTag) {
        super.addAdditionalSaveData(tag)
        ownerUuid?.let { tag.putUUID("OwnerUuid", it) }
        tag.putString("OwnerName", ownerName)
        if (!ownerProfileTag.isEmpty) {
            tag.put("OwnerProfile", ownerProfileTag.copy())
        }
        tag.putString("Stage", downedStage.serializedName)
        tag.putString("Posture", downedPosture.serializedName)
        tag.putDouble("BodyYaw", bodyYaw)
        tag.putFloat("EntityScale", entityScale)

        val armorList = ListTag()
        for (stack in armorItems) {
            val itemTag = CompoundTag()
            if (!stack.isEmpty) {
                stack.save(registryAccess(), itemTag)
            }
            armorList.add(itemTag)
        }
        tag.put("VisualArmor", armorList)

        val handList = ListTag()
        for (stack in handItems) {
            val itemTag = CompoundTag()
            if (!stack.isEmpty) {
                stack.save(registryAccess(), itemTag)
            }
            handList.add(itemTag)
        }
        tag.put("VisualHands", handList)
    }

    override fun readAdditionalSaveData(tag: CompoundTag) {
        super.readAdditionalSaveData(tag)
        if (tag.hasUUID("OwnerUuid")) ownerUuid = tag.getUUID("OwnerUuid")
        if (tag.contains("OwnerName")) ownerName = tag.getString("OwnerName")
        if (tag.contains("OwnerProfile", Tag.TAG_COMPOUND.toInt())) {
            ownerProfileTag = tag.getCompound("OwnerProfile").copy()
        }
        if (tag.contains("Stage")) {
            downedStage = DownedStage.fromName(tag.getString("Stage")) ?: DownedStage.LIGHT
        }
        if (tag.contains("Posture")) {
            downedPosture = DownedPosture.fromName(tag.getString("Posture")) ?: DownedPosture.SUPINE
        }
        if (tag.contains("BodyYaw")) bodyYaw = tag.getDouble("BodyYaw")
        if (tag.contains("EntityScale")) entityScale = tag.getFloat("EntityScale")

        if (tag.contains("VisualArmor", Tag.TAG_LIST.toInt())) {
            val list = tag.getList("VisualArmor", Tag.TAG_COMPOUND.toInt())
            for (i in 0 until minOf(armorItems.size, list.size)) {
                val itemTag = list.getCompound(i)
                armorItems[i] = if (itemTag.isEmpty) ItemStack.EMPTY else ItemStack.parseOptional(registryAccess(), itemTag)
            }
        }
        if (tag.contains("VisualHands", Tag.TAG_LIST.toInt())) {
            val list = tag.getList("VisualHands", Tag.TAG_COMPOUND.toInt())
            for (i in 0 until minOf(handItems.size, list.size)) {
                val itemTag = list.getCompound(i)
                handItems[i] = if (itemTag.isEmpty) ItemStack.EMPTY else ItemStack.parseOptional(registryAccess(), itemTag)
            }
        }
    }

    companion object {
        private val DATA_OWNER_UUID: EntityDataAccessor<Optional<UUID>> =
            SynchedEntityData.defineId(OfflineDownedEntity::class.java, EntityDataSerializers.OPTIONAL_UUID)
        private val DATA_OWNER_NAME: EntityDataAccessor<String> =
            SynchedEntityData.defineId(OfflineDownedEntity::class.java, EntityDataSerializers.STRING)
        private val DATA_OWNER_PROFILE: EntityDataAccessor<CompoundTag> =
            SynchedEntityData.defineId(OfflineDownedEntity::class.java, EntityDataSerializers.COMPOUND_TAG)
        private val DATA_STAGE: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(OfflineDownedEntity::class.java, EntityDataSerializers.INT)
        private val DATA_POSTURE: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(OfflineDownedEntity::class.java, EntityDataSerializers.INT)
        private val DATA_BODY_YAW: EntityDataAccessor<Float> =
            SynchedEntityData.defineId(OfflineDownedEntity::class.java, EntityDataSerializers.FLOAT)
        private val DATA_ENTITY_SCALE: EntityDataAccessor<Float> =
            SynchedEntityData.defineId(OfflineDownedEntity::class.java, EntityDataSerializers.FLOAT)

        fun createAttributes(): AttributeSupplier.Builder =
            LivingEntity.createLivingAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.0)
                .add(Attributes.SCALE, 1.0)
    }
}
