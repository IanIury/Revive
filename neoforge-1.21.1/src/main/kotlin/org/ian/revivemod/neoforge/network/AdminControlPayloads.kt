package org.ian.revivemod.neoforge.network

import net.minecraft.ChatFormatting
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.handling.IPayloadContext
import org.ian.revivemod.common.corpse.CorpseLifecycleManager
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.trauma.ActiveTraumaEntry
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.api.ReviveCorpseApi
import org.ian.revivemod.neoforge.attachment.ReviveCodecs
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.attribute.ReviveAttributes
import org.ian.revivemod.neoforge.carry.ServerCarryService
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.event.MobAggroHandler
import org.ian.revivemod.neoforge.offline.OfflineDownedService
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.ian.revivemod.neoforge.revive.ServerReviveService
import org.ian.revivemod.neoforge.trauma.TraumaAttributeHandler

/** Attribute snapshot entry shown in `ReviveStatusScreen`. */
data class StatusAttributeEntry(
    val langKey: String,
    val value: Double,
    val defaultValue: Double
)

/**
 * S2C: Opens `ReviveStatusScreen` for any player (self or OP-inspected target).
 */
data class OpenStatusGuiPayload(
    val targetEntityId: Int,
    val targetName: String,
    val state: PlayerReviveState,
    val attributes: List<StatusAttributeEntry>
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<OpenStatusGuiPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<OpenStatusGuiPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "open_status_gui"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, OpenStatusGuiPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeInt(p.targetEntityId)
                buf.writeUtf(p.targetName, 64)
                ReviveCodecs.PLAYER_REVIVE_STATE_STREAM_CODEC.encode(buf, p.state)
                buf.writeVarInt(p.attributes.size)
                for (a in p.attributes) {
                    buf.writeUtf(a.langKey, 96)
                    buf.writeDouble(a.value)
                    buf.writeDouble(a.defaultValue)
                }
            },
            { buf ->
                val eid = buf.readInt()
                val name = buf.readUtf(64)
                val state = ReviveCodecs.PLAYER_REVIVE_STATE_STREAM_CODEC.decode(buf)
                val count = buf.readVarInt().coerceIn(0, 32)
                val attrs = List(count) {
                    StatusAttributeEntry(buf.readUtf(96), buf.readDouble(), buf.readDouble())
                }
                OpenStatusGuiPayload(eid, name, state, attrs)
            }
        )
    }
}

/**
 * S2C: Opens or refreshes `AdminDownedControlScreen` for an OP inspecting a live player or `OfflineDownedEntity`.
 */
data class OpenAdminDownedControlPayload(
    val targetEntityId: Int,
    val isOfflineEntity: Boolean,
    val targetName: String,
    val stage: DownedStage,
    val posture: DownedPosture,
    val remainingTicks: Int,
    val maxTicks: Int,
    val timerFrozen: Boolean,
    val activeTraumas: ActiveTraumas
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<OpenAdminDownedControlPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<OpenAdminDownedControlPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "open_admin_downed"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, OpenAdminDownedControlPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeInt(p.targetEntityId)
                buf.writeBoolean(p.isOfflineEntity)
                buf.writeUtf(p.targetName, 64)
                buf.writeByte(p.stage.ordinal)
                buf.writeByte(p.posture.ordinal)
                buf.writeInt(p.remainingTicks)
                buf.writeInt(p.maxTicks)
                buf.writeBoolean(p.timerFrozen)
                ReviveCodecs.ACTIVE_TRAUMAS_STREAM_CODEC.encode(buf, p.activeTraumas)
            },
            { buf ->
                val eid = buf.readInt()
                val isOff = buf.readBoolean()
                val name = buf.readUtf(64)
                val stage = DownedStage.entries.getOrElse(buf.readByte().toInt()) { DownedStage.ALIVE }
                val posture = DownedPosture.entries.getOrElse(buf.readByte().toInt()) { DownedPosture.SUPINE }
                val rem = buf.readInt()
                val max = buf.readInt()
                val frozen = buf.readBoolean()
                val traumas = ReviveCodecs.ACTIVE_TRAUMAS_STREAM_CODEC.decode(buf)
                OpenAdminDownedControlPayload(eid, isOff, name, stage, posture, rem, max, frozen, traumas)
            }
        )
    }
}

/**
 * S2C: Opens or refreshes `AdminCorpseControlScreen` for an OP inspecting a `PlayerCorpseEntity`.
 */
data class OpenAdminCorpseControlPayload(
    val corpseEntityId: Int,
    val ownerName: String,
    val ownerOnline: Boolean,
    val ownerIsSpectator: Boolean,
    val decompositionProgress: Double,
    val freezeDecomposition: Boolean,
    val deathCauseSummary: String,
    val incidentDownedBy: String,
    val incidentMediumBy: String,
    val incidentSevereBy: String,
    val incidentKilledBy: String
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<OpenAdminCorpseControlPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<OpenAdminCorpseControlPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "open_admin_corpse"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, OpenAdminCorpseControlPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeInt(p.corpseEntityId)
                buf.writeUtf(p.ownerName, 64)
                buf.writeBoolean(p.ownerOnline)
                buf.writeBoolean(p.ownerIsSpectator)
                buf.writeDouble(p.decompositionProgress)
                buf.writeBoolean(p.freezeDecomposition)
                buf.writeUtf(p.deathCauseSummary, 160)
                buf.writeUtf(p.incidentDownedBy, 96)
                buf.writeUtf(p.incidentMediumBy, 96)
                buf.writeUtf(p.incidentSevereBy, 96)
                buf.writeUtf(p.incidentKilledBy, 96)
            },
            { buf ->
                OpenAdminCorpseControlPayload(
                    corpseEntityId = buf.readInt(),
                    ownerName = buf.readUtf(64),
                    ownerOnline = buf.readBoolean(),
                    ownerIsSpectator = buf.readBoolean(),
                    decompositionProgress = buf.readDouble(),
                    freezeDecomposition = buf.readBoolean(),
                    deathCauseSummary = buf.readUtf(160),
                    incidentDownedBy = buf.readUtf(96),
                    incidentMediumBy = buf.readUtf(96),
                    incidentSevereBy = buf.readUtf(96),
                    incidentKilledBy = buf.readUtf(96)
                )
            }
        )
    }
}

enum class AdminDownedAction {
    SET_STAGE,
    REVIVE_NOW,
    KILL_NOW,
    SET_TIMER_FROZEN,
    SET_TIMER_SECONDS,
    ADD_TRAUMA,
    REMOVE_TRAUMA,
    CYCLE_TRAUMA_SEVERITY
}

/**
 * C2S: OP-validated command payload from `AdminDownedControlScreen`.
 */
data class AdminDownedActionPayload(
    val targetEntityId: Int,
    val isOfflineEntity: Boolean,
    val action: AdminDownedAction,
    val stageOrdinal: Int = 0,
    val remainingSeconds: Int = 0,
    val boolValue: Boolean = false,
    val traumaDefId: String = "",
    val traumaRegionOrdinal: Int = 0,
    val traumaSeverityOrdinal: Int = 1,
    val traumaIndex: Int = -1
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<AdminDownedActionPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<AdminDownedActionPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "admin_downed_action"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, AdminDownedActionPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeInt(p.targetEntityId)
                buf.writeBoolean(p.isOfflineEntity)
                buf.writeByte(p.action.ordinal)
                buf.writeByte(p.stageOrdinal)
                buf.writeInt(p.remainingSeconds)
                buf.writeBoolean(p.boolValue)
                buf.writeUtf(p.traumaDefId, 96)
                buf.writeByte(p.traumaRegionOrdinal)
                buf.writeByte(p.traumaSeverityOrdinal)
                buf.writeInt(p.traumaIndex)
            },
            { buf ->
                AdminDownedActionPayload(
                    targetEntityId = buf.readInt(),
                    isOfflineEntity = buf.readBoolean(),
                    action = AdminDownedAction.entries.getOrElse(buf.readByte().toInt()) { AdminDownedAction.SET_STAGE },
                    stageOrdinal = buf.readByte().toInt(),
                    remainingSeconds = buf.readInt(),
                    boolValue = buf.readBoolean(),
                    traumaDefId = buf.readUtf(96),
                    traumaRegionOrdinal = buf.readByte().toInt(),
                    traumaSeverityOrdinal = buf.readByte().toInt(),
                    traumaIndex = buf.readInt()
                )
            }
        )
    }
}

enum class AdminCorpseAction {
    SET_FREEZE_DECOMP,
    SET_DECOMP_PROGRESS,
    SET_OWNER_SKIN_NAME,
    SET_DEATH_CAUSE,
    CLEAR_INCIDENT_LOG,
    RESURRECT_OWNER,
    REMOVE_DISSOLVE
}

/**
 * C2S: OP-validated command payload from `AdminCorpseControlScreen`.
 */
data class AdminCorpseActionPayload(
    val corpseEntityId: Int,
    val action: AdminCorpseAction,
    val doubleValue: Double = 0.0,
    val boolValue: Boolean = false,
    val stringValue: String = ""
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<AdminCorpseActionPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<AdminCorpseActionPayload> =
            CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "admin_corpse_action"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, AdminCorpseActionPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeInt(p.corpseEntityId)
                buf.writeByte(p.action.ordinal)
                buf.writeDouble(p.doubleValue)
                buf.writeBoolean(p.boolValue)
                buf.writeUtf(p.stringValue, 160)
            },
            { buf ->
                AdminCorpseActionPayload(
                    corpseEntityId = buf.readInt(),
                    action = AdminCorpseAction.entries.getOrElse(buf.readByte().toInt()) { AdminCorpseAction.SET_FREEZE_DECOMP },
                    doubleValue = buf.readDouble(),
                    boolValue = buf.readBoolean(),
                    stringValue = buf.readUtf(160)
                )
            }
        )
    }
}

/**
 * Server-side builders and OP-validated handlers for Status & RP Scene Admin Control GUIs.
 */
object ServerAdminControlHandlers {

    fun sendStatusGuiTo(viewer: ServerPlayer, target: ServerPlayer) {
        val state = target.getReviveState()
        val attrs = listOf(
            attrEntry(target, ReviveAttributes.DOWNED_DURATION_MULTIPLIER, "attribute.revivemod.downed_duration_multiplier", 1.0),
            attrEntry(target, ReviveAttributes.DOWNED_TIMER_RESISTANCE, "attribute.revivemod.downed_timer_resistance", 0.0),
            attrEntry(target, ReviveAttributes.REVIVE_SPEED_MULTIPLIER, "attribute.revivemod.revive_speed_multiplier", 1.0),
            attrEntry(target, ReviveAttributes.REVIVED_SPEED_MULTIPLIER, "attribute.revivemod.revived_speed_multiplier", 1.0),
            attrEntry(target, ReviveAttributes.TRAUMA_DURATION_MULTIPLIER, "attribute.revivemod.trauma_duration_multiplier", 1.0),
            attrEntry(target, ReviveAttributes.DOWNED_CRAWL_SPEED_MULTIPLIER, "attribute.revivemod.downed_crawl_speed_multiplier", 1.0),
            attrEntry(target, ReviveAttributes.DOWNED_CLIMB_SPEED_MULTIPLIER, "attribute.revivemod.downed_climb_speed_multiplier", 1.0),
            attrEntry(target, ReviveAttributes.DOWNED_HEALTH_BONUS, "attribute.revivemod.downed_health_bonus", 0.0),
            attrEntry(target, ReviveAttributes.TRAUMA_RESISTANCE, "attribute.revivemod.trauma_resistance", 0.0),
            attrEntry(target, ReviveAttributes.TREATMENT_EFFICACY_MULTIPLIER, "attribute.revivemod.treatment_efficacy_multiplier", 1.0),
            attrEntry(target, ReviveAttributes.SELF_REVIVE_WINDOW_BONUS, "attribute.revivemod.self_revive_window_bonus", 0.0),
            attrEntry(target, ReviveAttributes.BODY_WEIGHT, "attribute.revivemod.body_weight", 1.0)
        )
        PacketDistributor.sendToPlayer(
            viewer,
            OpenStatusGuiPayload(target.id, target.gameProfile.name, state, attrs)
        )
    }

    private fun attrEntry(
        player: ServerPlayer,
        holder: net.neoforged.neoforge.registries.DeferredHolder<net.minecraft.world.entity.ai.attributes.Attribute, net.minecraft.world.entity.ai.attributes.Attribute>,
        langKey: String,
        defaultVal: Double
    ): StatusAttributeEntry {
        val value = player.getAttributeValue(holder)
        return StatusAttributeEntry(langKey, value, defaultVal)
    }

    fun sendAdminDownedGuiTo(admin: ServerPlayer, target: ServerPlayer) {
        if (!admin.hasPermissions(2)) return
        val s = target.getReviveState()
        PacketDistributor.sendToPlayer(
            admin,
            OpenAdminDownedControlPayload(
                targetEntityId = target.id,
                isOfflineEntity = false,
                targetName = target.gameProfile.name,
                stage = s.stage,
                posture = s.posture,
                remainingTicks = s.remainingStageTicks,
                maxTicks = s.maxStageTicks,
                timerFrozen = s.timerFrozen,
                activeTraumas = s.resolvedActiveTraumas()
            )
        )
    }

    fun sendAdminDownedGuiTo(admin: ServerPlayer, offline: OfflineDownedEntity) {
        if (!admin.hasPermissions(2)) return
        val record = offline.ownerUuid?.let { OfflineDownedService.getRecord(admin.server, it) }
        PacketDistributor.sendToPlayer(
            admin,
            OpenAdminDownedControlPayload(
                targetEntityId = offline.id,
                isOfflineEntity = true,
                targetName = offline.ownerName.ifBlank { "Offline" },
                stage = offline.downedStage,
                posture = offline.downedPosture,
                remainingTicks = record?.remainingTicks ?: 0,
                maxTicks = record?.maxTicks ?: 1200,
                timerFrozen = false,
                activeTraumas = ActiveTraumas.EMPTY
            )
        )
    }

    fun sendAdminCorpseGuiTo(admin: ServerPlayer, corpse: PlayerCorpseEntity) {
        if (!admin.hasPermissions(2)) return
        val config = ReviveServerConfig.toConfigData()
        val owner = corpse.ownerUuid?.let { admin.server.playerList.getPlayer(it) }
        val log = corpse.incidentLog
        val decomp = CorpseLifecycleManager.resolveDecompositionProgress(corpse.corpseAgeTicks, config)
        PacketDistributor.sendToPlayer(
            admin,
            OpenAdminCorpseControlPayload(
                corpseEntityId = corpse.id,
                ownerName = corpse.ownerName.ifBlank { "Player" },
                ownerOnline = owner != null,
                ownerIsSpectator = owner?.gameMode?.gameModeForPlayer == GameType.SPECTATOR,
                decompositionProgress = decomp,
                freezeDecomposition = corpse.freezeDecomposition,
                deathCauseSummary = corpse.deathCauseSummary,
                incidentDownedBy = log.downedBy ?: "",
                incidentMediumBy = log.worsenedToMediumBy ?: "",
                incidentSevereBy = log.worsenedToSevereBy ?: "",
                incidentKilledBy = log.killedBy ?: ""
            )
        )
    }

    fun handleAdminDownedAction(payload: AdminDownedActionPayload, context: IPayloadContext) {
        context.enqueueWork {
            val sender = context.player() as? ServerPlayer ?: return@enqueueWork
            if (!sender.hasPermissions(2)) {
                sender.displayClientMessage(Component.translatable("revivemod.clipboard.op_only").withStyle(ChatFormatting.RED), true)
                return@enqueueWork
            }
            val level = sender.serverLevel()
            val entity = level.getEntity(payload.targetEntityId) ?: return@enqueueWork
            val config = ReviveServerConfig.toConfigData()

            if (payload.isOfflineEntity && entity is OfflineDownedEntity) {
                when (payload.action) {
                    AdminDownedAction.SET_STAGE -> {
                        val st = DownedStage.entries.getOrElse(payload.stageOrdinal) { DownedStage.LIGHT }
                        if (st == DownedStage.ALIVE) {
                            entity.ownerUuid?.let { OfflineDownedService.completeOfflineRevive(sender.server, it) }
                            if (entity.isAlive && !entity.isRemoved) entity.kill()
                            return@enqueueWork
                        } else {
                            entity.downedStage = st
                        }
                    }
                    AdminDownedAction.REVIVE_NOW -> {
                        entity.ownerUuid?.let { OfflineDownedService.completeOfflineRevive(sender.server, it) }
                        if (entity.isAlive && !entity.isRemoved) entity.kill()
                        return@enqueueWork
                    }
                    AdminDownedAction.KILL_NOW -> {
                        entity.kill()
                        return@enqueueWork
                    }
                    else -> {}
                }
                if (entity.isAlive && !entity.isRemoved) {
                    sendAdminDownedGuiTo(sender, entity)
                }
                return@enqueueWork
            }

            val target = entity as? ServerPlayer ?: return@enqueueWork
            val gameTime = target.serverLevel().gameTime
            var state = target.getReviveState()

            when (payload.action) {
                AdminDownedAction.SET_STAGE -> {
                    val targetStage = DownedStage.entries.getOrElse(payload.stageOrdinal) { DownedStage.ALIVE }
                    val res = DownedStateMachine.forceStage(state, targetStage, gameTime, config, target.yRot.toDouble())
                    state = res.state
                    if (state.isDowned) {
                        val fit = DownedPhysicsHelper.resolveFitPostureAndPushOut(target, state.posture, state.bodyYaw)
                        if (fit != state.posture) state = state.copy(posture = fit)
                        target.health = config.entryHealthFor(state.stage).coerceIn(1.0f, target.maxHealth)
                        target.setReviveState(state)
                        DownedPhysicsHelper.syncPoseAndDimensions(target, true)
                        MobAggroHandler.clearNearbyMobAggroIfIgnored(target)
                    } else {
                        target.setReviveState(state)
                        ServerReviveService.onPlayerRemovedOrReset(target)
                        ServerCarryService.onEntityRemovedOrInvalid(target.server, target.uuid)
                        DownedPhysicsHelper.restoreStandingImmediately(target)
                    }
                    ReviveNetwork.syncToTrackingAndSelf(target, state)
                }

                AdminDownedAction.REVIVE_NOW -> {
                    if (state.isDowned) {
                        ServerReviveService.revivePlayerViaApi(target, restoredHealth = null)
                    }
                }

                AdminDownedAction.KILL_NOW -> {
                    ServerReviveService.onPlayerRemovedOrReset(target)
                    ServerCarryService.onEntityRemovedOrInvalid(target.server, target.uuid)
                    val reset = PlayerReviveState.initial()
                    target.setReviveState(reset)
                    TraumaAttributeHandler.clearAll(target)
                    DownedPhysicsHelper.restoreStandingImmediately(target)
                    ReviveNetwork.syncToTrackingAndSelf(target, reset)
                    target.hurt(target.damageSources().genericKill(), Float.MAX_VALUE)
                    return@enqueueWork
                }

                AdminDownedAction.SET_TIMER_FROZEN -> {
                    state = DownedStateMachine.setTimerFrozen(state, payload.boolValue)
                    target.setReviveState(state)
                    ReviveNetwork.syncToTrackingAndSelf(target, state)
                }

                AdminDownedAction.SET_TIMER_SECONDS -> {
                    val ticks = (payload.remainingSeconds.coerceIn(1, 3600)) * 20
                    state = DownedStateMachine.setRemainingStageTicks(state, ticks)
                    target.setReviveState(state)
                    ReviveNetwork.syncToTrackingAndSelf(target, state)
                }

                AdminDownedAction.ADD_TRAUMA -> {
                    val sev = TraumaSeverity.entries.getOrElse(payload.traumaSeverityOrdinal) { TraumaSeverity.LIGHT }
                        .let { if (it == TraumaSeverity.NONE) TraumaSeverity.LIGHT else it }
                    val reg = BodyRegion.entries.getOrElse(payload.traumaRegionOrdinal) { BodyRegion.TORSO }
                    val def = TraumaRegistry.get(payload.traumaDefId) ?: TraumaRegistry.all().first()
                    val dur = when (sev) {
                        TraumaSeverity.LIGHT -> config.lightTraumaDurationTicks
                        TraumaSeverity.MEDIUM -> config.mediumTraumaDurationTicks
                        TraumaSeverity.SEVERE -> config.severeTraumaDurationTicks
                        TraumaSeverity.NONE -> config.lightTraumaDurationTicks
                    }
                    val nextTraumas = state.resolvedActiveTraumas().addOrStack(
                        definitionId = def.id,
                        severity = sev,
                        region = reg,
                        cause = DamageCategory.PHYSICAL,
                        durationTicks = dur,
                        config = config
                    )
                    state = state.copy(activeTraumas = nextTraumas, trauma = nextTraumas.toPrimaryTraumaState())
                    target.setReviveState(state)
                    TraumaAttributeHandler.syncPlayerActiveTraumas(target, nextTraumas, config)
                    ReviveNetwork.syncToTrackingAndSelf(target, state)
                }

                AdminDownedAction.REMOVE_TRAUMA -> {
                    val entries = state.resolvedActiveTraumas().entries.toMutableList()
                    if (payload.traumaIndex in entries.indices) {
                        entries.removeAt(payload.traumaIndex)
                        val nextTraumas = if (entries.isEmpty()) ActiveTraumas.EMPTY else ActiveTraumas(entries)
                        state = state.copy(activeTraumas = nextTraumas, trauma = nextTraumas.toPrimaryTraumaState())
                        target.setReviveState(state)
                        TraumaAttributeHandler.syncPlayerActiveTraumas(target, nextTraumas, config)
                        ReviveNetwork.syncToTrackingAndSelf(target, state)
                    }
                }

                AdminDownedAction.CYCLE_TRAUMA_SEVERITY -> {
                    val entries = state.resolvedActiveTraumas().entries.toMutableList()
                    if (payload.traumaIndex in entries.indices) {
                        val cur = entries[payload.traumaIndex]
                        val nextSev = when (cur.severity) {
                            TraumaSeverity.LIGHT -> TraumaSeverity.MEDIUM
                            TraumaSeverity.MEDIUM -> TraumaSeverity.SEVERE
                            else -> TraumaSeverity.LIGHT
                        }
                        entries[payload.traumaIndex] = cur.copy(severity = nextSev)
                        val nextTraumas = ActiveTraumas(entries)
                        state = state.copy(activeTraumas = nextTraumas, trauma = nextTraumas.toPrimaryTraumaState())
                        target.setReviveState(state)
                        TraumaAttributeHandler.syncPlayerActiveTraumas(target, nextTraumas, config)
                        ReviveNetwork.syncToTrackingAndSelf(target, state)
                    }
                }
            }
            sendAdminDownedGuiTo(sender, target)
        }
    }

    fun handleAdminCorpseAction(payload: AdminCorpseActionPayload, context: IPayloadContext) {
        context.enqueueWork {
            val sender = context.player() as? ServerPlayer ?: return@enqueueWork
            if (!sender.hasPermissions(2)) {
                sender.displayClientMessage(Component.translatable("revivemod.clipboard.op_only").withStyle(ChatFormatting.RED), true)
                return@enqueueWork
            }
            val corpse = sender.serverLevel().getEntity(payload.corpseEntityId) as? PlayerCorpseEntity ?: return@enqueueWork

            when (payload.action) {
                AdminCorpseAction.SET_FREEZE_DECOMP -> {
                    corpse.freezeDecomposition = payload.boolValue
                }

                AdminCorpseAction.SET_DECOMP_PROGRESS -> {
                    corpse.setDecompositionProgressAdmin(payload.doubleValue)
                }

                AdminCorpseAction.SET_OWNER_SKIN_NAME -> {
                    corpse.applyOwnerSkinByNickAsync(sender.server, payload.stringValue)
                }

                AdminCorpseAction.SET_DEATH_CAUSE -> {
                    corpse.deathCauseSummary = payload.stringValue.trim().take(160)
                }

                AdminCorpseAction.CLEAR_INCIDENT_LOG -> {
                    corpse.incidentLog = DownedIncidentLog.EMPTY
                    corpse.forensicEvents = emptyList()
                }

                AdminCorpseAction.RESURRECT_OWNER -> {
                    val owner = corpse.ownerUuid?.let { sender.server.playerList.getPlayer(it) }
                    if (owner != null) {
                        val res = ReviveCorpseApi.resurrectPlayerFromCorpse(
                            corpse = corpse,
                            target = owner,
                            force = payload.boolValue,
                            executor = sender
                        )
                        if (res.isSuccess) {
                            sender.displayClientMessage(
                                Component.translatable("revivemod.command.resurrect.success", owner.displayName, res.stageEntered.name, res.restoredItemsCount, res.relocatedItemsCount)
                                    .withStyle(ChatFormatting.GREEN),
                                false
                            )
                            return@enqueueWork
                        } else {
                            sender.displayClientMessage(
                                Component.literal("[ReviveMod] Resurrection status: ${res.status.name}").withStyle(ChatFormatting.GOLD),
                                true
                            )
                        }
                    }
                }

                AdminCorpseAction.REMOVE_DISSOLVE -> {
                    // Phase 7.9: Normal click (boolValue = false) drops all stored items safely;
                    // Shift + Click (boolValue = true) dissolves & permanently destroys all items!
                    if (payload.boolValue) {
                        corpse.startDissolveAndDiscard(dropItemsFirst = false, reason = "admin_destroy_items")
                    } else {
                        corpse.startDissolveAndDiscard(dropItemsFirst = true, reason = "admin_dissolve_drop")
                    }
                    return@enqueueWork
                }
            }

            if (corpse.isAlive && !corpse.isRemoved && !corpse.isDissolving) {
                sendAdminCorpseGuiTo(sender, corpse)
            }
        }
    }
}
