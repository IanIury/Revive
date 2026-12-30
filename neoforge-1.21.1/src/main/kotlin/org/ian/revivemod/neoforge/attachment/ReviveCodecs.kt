package org.ian.revivemod.neoforge.attachment

import com.mojang.serialization.Codec
import com.mojang.serialization.DataResult
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.netty.buffer.ByteBuf
import net.minecraft.network.codec.StreamCodec
import org.ian.revivemod.common.config.ArtifactsMode
import org.ian.revivemod.common.config.ChatVisibilityMode
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.config.SelfReviveQteMode
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.damage.DamageEntry
import org.ian.revivemod.common.damage.DamageLedger
import org.ian.revivemod.common.forensics.ChatAudience
import org.ian.revivemod.common.forensics.EmbeddedProjectile
import org.ian.revivemod.common.forensics.ForensicDetailLevel
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.ClimbDirection
import org.ian.revivemod.common.model.ClimbHitboxPhase
import org.ian.revivemod.common.model.ClimbState
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.DropBackState
import org.ian.revivemod.common.model.FallTransitionState
import org.ian.revivemod.common.model.FallTransitionType
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.model.PreFallState
import org.ian.revivemod.common.model.RelapseState
import org.ian.revivemod.common.model.RollState
import org.ian.revivemod.common.model.TraumaState
import org.ian.revivemod.common.trauma.ActiveTraumaEntry
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity
import java.util.Optional

/**
 * Mojang Codec & StreamCodec definitions bridging pure Kotlin `:common` domain types
 * to NeoForge Data Attachments and network payloads.
 */
object ReviveCodecs {

    val DOWNED_STAGE_CODEC: Codec<DownedStage> = Codec.STRING.comapFlatMap(
        { name -> DownedStage.fromName(name)?.let { DataResult.success(it) } ?: DataResult.error { "Unknown DownedStage: $name" } },
        DownedStage::serializedName
    )

    val DOWNED_POSTURE_CODEC: Codec<DownedPosture> = Codec.STRING.comapFlatMap(
        { name -> DownedPosture.fromName(name)?.let { DataResult.success(it) } ?: DataResult.error { "Unknown DownedPosture: $name" } },
        DownedPosture::serializedName
    )

    val DAMAGE_CATEGORY_CODEC: Codec<DamageCategory> = Codec.STRING.comapFlatMap(
        { name -> DamageCategory.fromName(name)?.let { DataResult.success(it) } ?: DataResult.error { "Unknown DamageCategory: $name" } },
        DamageCategory::serializedName
    )

    val VEC3D_CODEC: Codec<Vec3d> = RecordCodecBuilder.create { instance ->
        instance.group(
            Codec.DOUBLE.fieldOf("x").forGetter(Vec3d::x),
            Codec.DOUBLE.fieldOf("y").forGetter(Vec3d::y),
            Codec.DOUBLE.fieldOf("z").forGetter(Vec3d::z)
        ).apply(instance, ::Vec3d)
    }

    val FALL_TRANSITION_TYPE_CODEC: Codec<FallTransitionType> = Codec.STRING.comapFlatMap(
        { name -> FallTransitionType.fromName(name)?.let { DataResult.success(it) } ?: DataResult.error { "Unknown FallTransitionType: $name" } },
        FallTransitionType::serializedName
    )

    val PRE_FALL_STATE_CODEC: Codec<PreFallState> = Codec.STRING.comapFlatMap(
        { name -> PreFallState.fromName(name)?.let { DataResult.success(it) } ?: DataResult.error { "Unknown PreFallState: $name" } },
        PreFallState::serializedName
    )

    val FALL_TRANSITION_STATE_CODEC: Codec<FallTransitionState> = RecordCodecBuilder.create { instance ->
        instance.group(
            Codec.BOOL.optionalFieldOf("active", false).forGetter(FallTransitionState::active),
            Codec.LONG.optionalFieldOf("startTick", -1L).forGetter(FallTransitionState::startTick),
            Codec.INT.optionalFieldOf("elapsedTicks", 0).forGetter(FallTransitionState::elapsedTicks),
            Codec.INT.optionalFieldOf("durationTicks", 0).forGetter(FallTransitionState::durationTicks),
            FALL_TRANSITION_TYPE_CODEC.optionalFieldOf("transitionType", FallTransitionType.BACKWARD_DROP).forGetter(FallTransitionState::transitionType),
            PRE_FALL_STATE_CODEC.optionalFieldOf("preFallState", PreFallState.STANDING).forGetter(FallTransitionState::preFallState),
            Codec.DOUBLE.optionalFieldOf("initialYawDegrees", 0.0).forGetter(FallTransitionState::initialYawDegrees)
        ).apply(instance, ::FallTransitionState)
    }

    val DROP_BACK_STATE_CODEC: Codec<DropBackState> = RecordCodecBuilder.create { instance ->
        instance.group(
            Codec.BOOL.optionalFieldOf("active", false).forGetter(DropBackState::active),
            Codec.DOUBLE.optionalFieldOf("fromProgress", 0.0).forGetter(DropBackState::fromProgress),
            Codec.LONG.optionalFieldOf("startTick", -1L).forGetter(DropBackState::startTick),
            Codec.INT.optionalFieldOf("elapsedTicks", 0).forGetter(DropBackState::elapsedTicks),
            Codec.INT.optionalFieldOf("durationTicks", 0).forGetter(DropBackState::durationTicks)
        ).apply(instance, ::DropBackState)
    }

    val ROLL_STATE_CODEC: Codec<RollState> = RecordCodecBuilder.create { instance ->
        instance.group(
            Codec.BOOL.optionalFieldOf("active", false).forGetter(RollState::active),
            DOWNED_POSTURE_CODEC.optionalFieldOf("fromPosture", DownedPosture.SUPINE).forGetter(RollState::fromPosture),
            DOWNED_POSTURE_CODEC.optionalFieldOf("targetPosture", DownedPosture.SUPINE).forGetter(RollState::targetPosture),
            Codec.LONG.optionalFieldOf("startTick", -1L).forGetter(RollState::startTick),
            Codec.INT.optionalFieldOf("elapsedTicks", 0).forGetter(RollState::elapsedTicks),
            Codec.INT.optionalFieldOf("durationTicks", 0).forGetter(RollState::durationTicks),
            Codec.INT.optionalFieldOf("cooldownTicks", 0).forGetter(RollState::cooldownTicks)
        ).apply(instance, ::RollState)
    }

    val CLIMB_DIRECTION_CODEC: Codec<ClimbDirection> = Codec.STRING.comapFlatMap(
        { name -> ClimbDirection.fromName(name)?.let { DataResult.success(it) } ?: DataResult.error { "Unknown ClimbDirection: $name" } },
        ClimbDirection::serializedName
    )

    val CLIMB_HITBOX_PHASE_CODEC: Codec<ClimbHitboxPhase> = Codec.STRING.comapFlatMap(
        { name -> ClimbHitboxPhase.fromName(name)?.let { DataResult.success(it) } ?: DataResult.error { "Unknown ClimbHitboxPhase: $name" } },
        ClimbHitboxPhase::serializedName
    )

    val CLIMB_STATE_CODEC: Codec<ClimbState> = RecordCodecBuilder.create { instance ->
        instance.group(
            Codec.BOOL.optionalFieldOf("active", false).forGetter(ClimbState::active),
            Codec.DOUBLE.optionalFieldOf("progress", 0.0).forGetter(ClimbState::progress),
            Codec.DOUBLE.optionalFieldOf("startY", 0.0).forGetter(ClimbState::startY),
            Codec.DOUBLE.optionalFieldOf("targetY", 0.0).forGetter(ClimbState::targetY),
            Codec.DOUBLE.optionalFieldOf("dirX", 0.0).forGetter(ClimbState::dirX),
            Codec.DOUBLE.optionalFieldOf("dirZ", 0.0).forGetter(ClimbState::dirZ),
            Codec.INT.optionalFieldOf("graceTicksRemaining", 0).forGetter(ClimbState::graceTicksRemaining),
            CLIMB_DIRECTION_CODEC.optionalFieldOf("direction", ClimbDirection.FORWARD).forGetter(ClimbState::direction),
            Codec.BOOL.optionalFieldOf("committed", false).forGetter(ClimbState::committed),
            Codec.BOOL.optionalFieldOf("cancelDropping", false).forGetter(ClimbState::cancelDropping),
            Codec.DOUBLE.optionalFieldOf("cancelDropProgress", 0.0).forGetter(ClimbState::cancelDropProgress),
            Codec.DOUBLE.optionalFieldOf("cancelledFromProgress", 0.0).forGetter(ClimbState::cancelledFromProgress),
            Codec.BOOL.optionalFieldOf("fromCramped", false).forGetter(ClimbState::fromCramped),
            CLIMB_HITBOX_PHASE_CODEC.optionalFieldOf("hitboxPhase", ClimbHitboxPhase.PREPARE_LYING).forGetter(ClimbState::hitboxPhase)
        ).apply(instance, ::ClimbState)
    }

    val BODY_REGION_CODEC: Codec<BodyRegion> = Codec.STRING.comapFlatMap(
        { name -> BodyRegion.fromName(name)?.let { DataResult.success(it) } ?: DataResult.error { "Unknown BodyRegion: $name" } },
        BodyRegion::serializedName
    )

    val TRAUMA_SEVERITY_CODEC: Codec<TraumaSeverity> = Codec.STRING.comapFlatMap(
        { name -> TraumaSeverity.fromName(name)?.let { DataResult.success(it) } ?: DataResult.error { "Unknown TraumaSeverity: $name" } },
        TraumaSeverity::serializedName
    )

    val TRAUMA_STATE_CODEC: Codec<TraumaState> = RecordCodecBuilder.create { instance ->
        instance.group(
            Codec.BOOL.optionalFieldOf("active", false).forGetter(TraumaState::active),
            TRAUMA_SEVERITY_CODEC.optionalFieldOf("severity", TraumaSeverity.NONE).forGetter(TraumaState::severity),
            BODY_REGION_CODEC.optionalFieldOf("region", BodyRegion.TORSO).forGetter(TraumaState::region),
            DAMAGE_CATEGORY_CODEC.optionalFieldOf("dominantCause", DamageCategory.OTHER).forGetter(TraumaState::dominantCause),
            Codec.INT.optionalFieldOf("remainingRecoveryTicks", 0).forGetter(TraumaState::remainingRecoveryTicks),
            Codec.INT.optionalFieldOf("maxRecoveryTicks", 0).forGetter(TraumaState::maxRecoveryTicks),
            Codec.INT.optionalFieldOf("treatmentAppliedCount", 0).forGetter(TraumaState::treatmentAppliedCount),
            Codec.DOUBLE.optionalFieldOf("recoveryAccumulator", 0.0).forGetter(TraumaState::recoveryAccumulator)
        ).apply(instance, ::TraumaState)
    }

    val ACTIVE_TRAUMA_ENTRY_CODEC: Codec<ActiveTraumaEntry> = RecordCodecBuilder.create { instance ->
        instance.group(
            Codec.STRING.optionalFieldOf("definitionId", TraumaRegistry.ID_LACERATION).forGetter(ActiveTraumaEntry::definitionId),
            TRAUMA_SEVERITY_CODEC.optionalFieldOf("severity", TraumaSeverity.LIGHT).forGetter(ActiveTraumaEntry::severity),
            BODY_REGION_CODEC.optionalFieldOf("region", BodyRegion.TORSO).forGetter(ActiveTraumaEntry::region),
            DAMAGE_CATEGORY_CODEC.optionalFieldOf("dominantCause", DamageCategory.OTHER).forGetter(ActiveTraumaEntry::dominantCause),
            Codec.INT.optionalFieldOf("stacks", 1).forGetter(ActiveTraumaEntry::stacks),
            Codec.INT.optionalFieldOf("remainingRecoveryTicks", 0).forGetter(ActiveTraumaEntry::remainingRecoveryTicks),
            Codec.INT.optionalFieldOf("maxRecoveryTicks", 0).forGetter(ActiveTraumaEntry::maxRecoveryTicks),
            Codec.INT.optionalFieldOf("treatmentAppliedCount", 0).forGetter(ActiveTraumaEntry::treatmentAppliedCount),
            Codec.DOUBLE.optionalFieldOf("recoveryAccumulator", 0.0).forGetter(ActiveTraumaEntry::recoveryAccumulator)
        ).apply(instance, ::ActiveTraumaEntry)
    }

    val ACTIVE_TRAUMAS_CODEC: Codec<ActiveTraumas> = ACTIVE_TRAUMA_ENTRY_CODEC.listOf()
        .xmap(::ActiveTraumas, ActiveTraumas::entries)

    val RELAPSE_STATE_CODEC: Codec<RelapseState> = RecordCodecBuilder.create { instance ->
        instance.group(
            DOWNED_STAGE_CODEC.optionalFieldOf("lastRevivedStage", DownedStage.ALIVE).forGetter(RelapseState::lastRevivedStage),
            Codec.LONG.optionalFieldOf("lastReviveTick", -1L).forGetter(RelapseState::lastReviveTick),
            Codec.INT.optionalFieldOf("lightFallCount", 0).forGetter(RelapseState::lightFallCount),
            Codec.BOOL.optionalFieldOf("reachedFullHealthSinceRevive", true).forGetter(RelapseState::reachedFullHealthSinceRevive)
        ).apply(instance, ::RelapseState)
    }

    val INCIDENT_LOG_CODEC: Codec<DownedIncidentLog> = RecordCodecBuilder.create { instance ->
        instance.group(
            Codec.STRING.optionalFieldOf("downedBy").forGetter { Optional.ofNullable(it.downedBy) },
            Codec.STRING.optionalFieldOf("worsenedToMediumBy").forGetter { Optional.ofNullable(it.worsenedToMediumBy) },
            Codec.STRING.optionalFieldOf("worsenedToSevereBy").forGetter { Optional.ofNullable(it.worsenedToSevereBy) },
            Codec.STRING.optionalFieldOf("killedBy").forGetter { Optional.ofNullable(it.killedBy) }
        ).apply(instance) { d, m, s, k ->
            DownedIncidentLog(d.orElse(null), m.orElse(null), s.orElse(null), k.orElse(null))
        }
    }

    val DAMAGE_ENTRY_CODEC: Codec<DamageEntry> = RecordCodecBuilder.create { instance ->
        instance.group(
            DAMAGE_CATEGORY_CODEC.fieldOf("category").forGetter(DamageEntry::category),
            Codec.DOUBLE.fieldOf("amount").forGetter(DamageEntry::amount),
            Codec.LONG.fieldOf("timestampTicks").forGetter(DamageEntry::timestampTicks)
        ).apply(instance, ::DamageEntry)
    }

    val DAMAGE_LEDGER_CODEC: Codec<DamageLedger> = DAMAGE_ENTRY_CODEC.listOf()
        .xmap(::DamageLedger, DamageLedger::entries)

    // Grouped sub-codecs keep RecordCodecBuilder well within Mojang's 16-field limit
    private data class CorePersisted(
        val stage: DownedStage,
        val posture: DownedPosture,
        val remainingStageTicks: Int,
        val maxStageTicks: Int,
        val stageTimerAccumulator: Double,
        val activeTimerReduction: Double,
        val fallDirection: Vec3d,
        val bodyYaw: Double,
        val lastTransitionTick: Long,
        val timerFrozen: Boolean = false
    )

    private val CORE_CODEC: Codec<CorePersisted> = RecordCodecBuilder.create { instance ->
        instance.group(
            DOWNED_STAGE_CODEC.optionalFieldOf("stage", DownedStage.ALIVE).forGetter(CorePersisted::stage),
            DOWNED_POSTURE_CODEC.optionalFieldOf("posture", DownedPosture.SUPINE).forGetter(CorePersisted::posture),
            Codec.INT.optionalFieldOf("remainingStageTicks", 0).forGetter(CorePersisted::remainingStageTicks),
            Codec.INT.optionalFieldOf("maxStageTicks", 0).forGetter(CorePersisted::maxStageTicks),
            Codec.DOUBLE.optionalFieldOf("stageTimerAccumulator", 0.0).forGetter(CorePersisted::stageTimerAccumulator),
            Codec.DOUBLE.optionalFieldOf("activeTimerReduction", 0.0).forGetter(CorePersisted::activeTimerReduction),
            VEC3D_CODEC.optionalFieldOf("fallDirection", Vec3d.ZERO).forGetter(CorePersisted::fallDirection),
            Codec.DOUBLE.optionalFieldOf("bodyYaw", 0.0).forGetter(CorePersisted::bodyYaw),
            Codec.LONG.optionalFieldOf("lastTransitionTick", -1L).forGetter(CorePersisted::lastTransitionTick),
            Codec.BOOL.optionalFieldOf("timerFrozen", false).forGetter(CorePersisted::timerFrozen)
        ).apply(instance, ::CorePersisted)
    }

    val PLAYER_REVIVE_STATE_CODEC: Codec<PlayerReviveState> = RecordCodecBuilder.create { instance ->
        instance.group(
            CORE_CODEC.optionalFieldOf("core", CorePersisted(DownedStage.ALIVE, DownedPosture.SUPINE, 0, 0, 0.0, 0.0, Vec3d.ZERO, 0.0, -1L, false))
                .forGetter {
                    CorePersisted(
                        it.stage, it.posture, it.remainingStageTicks, it.maxStageTicks,
                        it.stageTimerAccumulator, it.activeTimerReduction, it.fallDirection, it.bodyYaw, it.lastTransitionTick,
                        it.timerFrozen
                    )
                },
            FALL_TRANSITION_STATE_CODEC.optionalFieldOf("fall", FallTransitionState.NONE).forGetter(PlayerReviveState::fall),
            DROP_BACK_STATE_CODEC.optionalFieldOf("dropBack", DropBackState.NONE).forGetter(PlayerReviveState::dropBack),
            ROLL_STATE_CODEC.optionalFieldOf("roll", RollState.IDLE).forGetter(PlayerReviveState::roll),
            CLIMB_STATE_CODEC.optionalFieldOf("climb", ClimbState.IDLE).forGetter(PlayerReviveState::climb),
            Codec.DOUBLE.optionalFieldOf("checkpointProgress", 0.0).forGetter(PlayerReviveState::checkpointProgress),
            Codec.BOOL.optionalFieldOf("checkpointReached", false).forGetter(PlayerReviveState::checkpointReached),
            Codec.BOOL.optionalFieldOf("selfStandingUp", false).forGetter(PlayerReviveState::selfStandingUp),
            TRAUMA_STATE_CODEC.optionalFieldOf("trauma", TraumaState.NONE).forGetter(PlayerReviveState::trauma),
            ACTIVE_TRAUMAS_CODEC.optionalFieldOf("activeTraumas", ActiveTraumas.EMPTY).forGetter(PlayerReviveState::activeTraumas),
            RELAPSE_STATE_CODEC.optionalFieldOf("relapse", RelapseState.NONE).forGetter(PlayerReviveState::relapse),
            INCIDENT_LOG_CODEC.optionalFieldOf("incidentLog", DownedIncidentLog.EMPTY).forGetter(PlayerReviveState::incidentLog),
            DAMAGE_LEDGER_CODEC.optionalFieldOf("damageLedger", DamageLedger.EMPTY).forGetter(PlayerReviveState::damageLedger)
        ).apply(instance) { core, fall, dropBack, roll, climb, cpProg, cpReached, selfUp, trauma, activeTraumas, relapse, log, ledger ->
            val resolvedTraumas = if (activeTraumas.hasAny) activeTraumas else ActiveTraumas.fromLegacyTraumaState(trauma)
            PlayerReviveState(
                stage = core.stage,
                posture = core.posture,
                remainingStageTicks = core.remainingStageTicks,
                maxStageTicks = core.maxStageTicks,
                stageTimerAccumulator = core.stageTimerAccumulator,
                activeTimerReduction = core.activeTimerReduction,
                fallDirection = core.fallDirection,
                bodyYaw = core.bodyYaw,
                fall = fall,
                dropBack = dropBack,
                roll = roll,
                climb = climb,
                checkpointProgress = cpProg,
                checkpointReached = cpReached,
                selfStandingUp = selfUp,
                lastTransitionTick = core.lastTransitionTick,
                trauma = resolvedTraumas.toPrimaryTraumaState(),
                activeTraumas = resolvedTraumas,
                relapse = relapse,
                incidentLog = log,
                damageLedger = ledger,
                timerFrozen = core.timerFrozen
            )
        }
    }

    val VEC3D_STREAM_CODEC: StreamCodec<ByteBuf, Vec3d> = StreamCodec.of(
        { buf, vec ->
            buf.writeDouble(vec.x)
            buf.writeDouble(vec.y)
            buf.writeDouble(vec.z)
        },
        { buf -> Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble()) }
    )

    val FALL_TRANSITION_STREAM_CODEC: StreamCodec<ByteBuf, FallTransitionState> = StreamCodec.of(
        { buf, fall ->
            buf.writeBoolean(fall.active)
            buf.writeLong(fall.startTick)
            buf.writeInt(fall.elapsedTicks)
            buf.writeInt(fall.durationTicks)
            buf.writeByte(fall.transitionType.ordinal)
            buf.writeByte(fall.preFallState.ordinal)
            buf.writeDouble(fall.initialYawDegrees)
        },
        { buf ->
            val active = buf.readBoolean()
            val startTick = buf.readLong()
            val elapsed = buf.readInt()
            val dur = buf.readInt()
            val transType = FallTransitionType.entries.getOrElse(buf.readByte().toInt()) { FallTransitionType.BACKWARD_DROP }
            val preState = PreFallState.entries.getOrElse(buf.readByte().toInt()) { PreFallState.STANDING }
            val initYaw = buf.readDouble()
            FallTransitionState(active, startTick, elapsed, dur, transType, preState, initYaw)
        }
    )

    val DROP_BACK_STREAM_CODEC: StreamCodec<ByteBuf, DropBackState> = StreamCodec.of(
        { buf, db ->
            buf.writeBoolean(db.active)
            buf.writeDouble(db.fromProgress)
            buf.writeLong(db.startTick)
            buf.writeInt(db.elapsedTicks)
            buf.writeInt(db.durationTicks)
        },
        { buf -> DropBackState(buf.readBoolean(), buf.readDouble(), buf.readLong(), buf.readInt(), buf.readInt()) }
    )

    val ROLL_STATE_STREAM_CODEC: StreamCodec<ByteBuf, RollState> = StreamCodec.of(
        { buf, roll ->
            buf.writeBoolean(roll.active)
            buf.writeByte(roll.fromPosture.ordinal)
            buf.writeByte(roll.targetPosture.ordinal)
            buf.writeLong(roll.startTick)
            buf.writeInt(roll.elapsedTicks)
            buf.writeInt(roll.durationTicks)
            buf.writeInt(roll.cooldownTicks)
        },
        { buf ->
            val active = buf.readBoolean()
            val from = DownedPosture.entries.getOrElse(buf.readByte().toInt()) { DownedPosture.SUPINE }
            val target = DownedPosture.entries.getOrElse(buf.readByte().toInt()) { DownedPosture.SUPINE }
            RollState(active, from, target, buf.readLong(), buf.readInt(), buf.readInt(), buf.readInt())
        }
    )

    val CLIMB_STATE_STREAM_CODEC: StreamCodec<ByteBuf, ClimbState> = StreamCodec.of(
        { buf, climb ->
            buf.writeBoolean(climb.active)
            buf.writeDouble(climb.progress)
            buf.writeDouble(climb.startY)
            buf.writeDouble(climb.targetY)
            buf.writeDouble(climb.dirX)
            buf.writeDouble(climb.dirZ)
            buf.writeInt(climb.graceTicksRemaining)
            buf.writeByte(climb.direction.ordinal)
            buf.writeBoolean(climb.committed)
            buf.writeBoolean(climb.cancelDropping)
            buf.writeDouble(climb.cancelDropProgress)
            buf.writeDouble(climb.cancelledFromProgress)
            buf.writeBoolean(climb.fromCramped)
            buf.writeByte(climb.hitboxPhase.ordinal)
        },
        { buf ->
            val active = buf.readBoolean()
            val progress = buf.readDouble()
            val startY = buf.readDouble()
            val targetY = buf.readDouble()
            val dirX = buf.readDouble()
            val dirZ = buf.readDouble()
            val grace = buf.readInt()
            val dir = ClimbDirection.entries.getOrElse(buf.readByte().toInt()) { ClimbDirection.FORWARD }
            val committed = buf.readBoolean()
            val cancelDropping = buf.readBoolean()
            val cancelDropProg = buf.readDouble()
            val cancelledFrom = buf.readDouble()
            val fromCramped = buf.readBoolean()
            val hbPhase = ClimbHitboxPhase.entries.getOrElse(buf.readByte().toInt()) { ClimbHitboxPhase.PREPARE_LYING }
            ClimbState(
                active, progress, startY, targetY, dirX, dirZ, grace,
                dir, committed, cancelDropping, cancelDropProg, cancelledFrom, fromCramped, hbPhase
            )
        }
    )

    val TRAUMA_STATE_STREAM_CODEC: StreamCodec<ByteBuf, TraumaState> = StreamCodec.of(
        { buf, trauma ->
            buf.writeBoolean(trauma.active)
            buf.writeByte(trauma.severity.ordinal)
            buf.writeByte(trauma.region.ordinal)
            buf.writeByte(trauma.dominantCause.ordinal)
            buf.writeInt(trauma.remainingRecoveryTicks)
            buf.writeInt(trauma.maxRecoveryTicks)
            buf.writeInt(trauma.treatmentAppliedCount)
        },
        { buf ->
            val active = buf.readBoolean()
            val sev = TraumaSeverity.entries.getOrElse(buf.readByte().toInt()) { TraumaSeverity.NONE }
            val reg = BodyRegion.entries.getOrElse(buf.readByte().toInt()) { BodyRegion.TORSO }
            val cause = DamageCategory.entries.getOrElse(buf.readByte().toInt()) { DamageCategory.OTHER }
            TraumaState(active, sev, reg, cause, buf.readInt(), buf.readInt(), buf.readInt(), 0.0)
        }
    )

    val ACTIVE_TRAUMAS_STREAM_CODEC: StreamCodec<ByteBuf, ActiveTraumas> = StreamCodec.of(
        { buf, traumas ->
            buf.writeInt(traumas.entries.size)
            for (e in traumas.entries) {
                val idBytes = e.definitionId.toByteArray(Charsets.UTF_8)
                buf.writeShort(idBytes.size)
                buf.writeBytes(idBytes)
                buf.writeByte(e.severity.ordinal)
                buf.writeByte(e.region.ordinal)
                buf.writeByte(e.dominantCause.ordinal)
                buf.writeByte(e.stacks.coerceIn(1, 127))
                buf.writeInt(e.remainingRecoveryTicks)
                buf.writeInt(e.maxRecoveryTicks)
                buf.writeInt(e.treatmentAppliedCount)
            }
        },
        { buf ->
            val count = buf.readInt().coerceIn(0, 64)
            val list = List(count) {
                val len = buf.readUnsignedShort().coerceIn(0, 256)
                val bytes = ByteArray(len)
                buf.readBytes(bytes)
                val id = String(bytes, Charsets.UTF_8)
                val sev = TraumaSeverity.entries.getOrElse(buf.readByte().toInt()) { TraumaSeverity.LIGHT }
                val reg = BodyRegion.entries.getOrElse(buf.readByte().toInt()) { BodyRegion.TORSO }
                val cause = DamageCategory.entries.getOrElse(buf.readByte().toInt()) { DamageCategory.OTHER }
                val stacks = buf.readByte().toInt().coerceAtLeast(1)
                val rem = buf.readInt()
                val max = buf.readInt()
                val treated = buf.readInt()
                ActiveTraumaEntry(id, sev, reg, cause, stacks, rem, max, treated, 0.0)
            }
            ActiveTraumas(list)
        }
    )

    val PLAYER_REVIVE_STATE_STREAM_CODEC: StreamCodec<ByteBuf, PlayerReviveState> = StreamCodec.of(
        { buf, state ->
            buf.writeByte(state.stage.ordinal)
            buf.writeByte(state.posture.ordinal)
            buf.writeInt(state.remainingStageTicks)
            buf.writeInt(state.maxStageTicks)
            buf.writeDouble(state.activeTimerReduction)
            buf.writeDouble(state.traumaDurationReductionApplied)
            buf.writeBoolean(state.canExitCramped)
            buf.writeBoolean(state.canClimbFromCramped)
            VEC3D_STREAM_CODEC.encode(buf, state.fallDirection)
            buf.writeDouble(state.bodyYaw)
            FALL_TRANSITION_STREAM_CODEC.encode(buf, state.fall)
            DROP_BACK_STREAM_CODEC.encode(buf, state.dropBack)
            ROLL_STATE_STREAM_CODEC.encode(buf, state.roll)
            CLIMB_STATE_STREAM_CODEC.encode(buf, state.climb)
            buf.writeBoolean(state.tightTurnActive)
            buf.writeDouble(state.checkpointProgress)
            buf.writeBoolean(state.checkpointReached)
            buf.writeBoolean(state.selfStandingUp)
            val resolved = state.resolvedActiveTraumas()
            TRAUMA_STATE_STREAM_CODEC.encode(buf, resolved.toPrimaryTraumaState())
            ACTIVE_TRAUMAS_STREAM_CODEC.encode(buf, resolved)
            buf.writeByte(state.embeddedProjectiles.size.coerceIn(0, EmbeddedProjectile.MAX_EMBEDDED_PER_BODY))
            for (proj in state.embeddedProjectiles.take(EmbeddedProjectile.MAX_EMBEDDED_PER_BODY)) {
                buf.writeByte(proj.region.ordinal)
                buf.writeFloat(proj.offsetX)
                buf.writeFloat(proj.offsetY)
                buf.writeFloat(proj.offsetZ)
                buf.writeFloat(proj.pitchDeg)
                buf.writeFloat(proj.yawDeg)
            }
            buf.writeBoolean(state.lifeVestInflated)
            buf.writeBoolean(state.timerFrozen)
        },
        { buf ->
            val stage = DownedStage.entries.getOrElse(buf.readByte().toInt()) { DownedStage.ALIVE }
            val posture = DownedPosture.entries.getOrElse(buf.readByte().toInt()) { DownedPosture.SUPINE }
            val remaining = buf.readInt()
            val max = buf.readInt()
            val activeRed = buf.readDouble()
            val traumaDurRed = buf.readDouble()
            val canExitCramped = buf.readBoolean()
            val canClimbCramped = buf.readBoolean()
            val fallDir = VEC3D_STREAM_CODEC.decode(buf)
            val bodyYaw = buf.readDouble()
            val fall = FALL_TRANSITION_STREAM_CODEC.decode(buf)
            val dropBack = DROP_BACK_STREAM_CODEC.decode(buf)
            val roll = ROLL_STATE_STREAM_CODEC.decode(buf)
            val climb = CLIMB_STATE_STREAM_CODEC.decode(buf)
            val tightTurn = buf.readBoolean()
            val cpProg = buf.readDouble()
            val cpReached = buf.readBoolean()
            val selfUp = buf.readBoolean()
            val trauma = TRAUMA_STATE_STREAM_CODEC.decode(buf)
            val activeTraumas = ACTIVE_TRAUMAS_STREAM_CODEC.decode(buf)
            val arrowCount = buf.readByte().toInt().coerceIn(0, EmbeddedProjectile.MAX_EMBEDDED_PER_BODY)
            val arrows = List(arrowCount) {
                val reg = BodyRegion.entries.getOrElse(buf.readByte().toInt()) { BodyRegion.TORSO }
                EmbeddedProjectile(reg, buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat())
            }
            val lifeVestInflated = buf.readBoolean()
            val timerFrozen = buf.readBoolean()
            PlayerReviveState(
                stage = stage,
                posture = posture,
                remainingStageTicks = remaining,
                maxStageTicks = max,
                activeTimerReduction = activeRed,
                traumaDurationReductionApplied = traumaDurRed,
                canExitCramped = canExitCramped,
                canClimbFromCramped = canClimbCramped,
                fallDirection = fallDir,
                bodyYaw = bodyYaw,
                fall = fall,
                dropBack = dropBack,
                roll = roll,
                climb = climb,
                tightTurnActive = tightTurn,
                checkpointProgress = cpProg,
                checkpointReached = cpReached,
                selfStandingUp = selfUp,
                trauma = trauma,
                activeTraumas = activeTraumas,
                embeddedProjectiles = arrows,
                lifeVestInflated = lifeVestInflated,
                timerFrozen = timerFrozen
            )
        }
    )

    val REVIVE_CONFIG_DATA_STREAM_CODEC: StreamCodec<ByteBuf, ReviveConfigData> = StreamCodec.of(
        { buf, c ->
            buf.writeBoolean(c.enabled)
            buf.writeBoolean(c.lightEnabled)
            buf.writeBoolean(c.mediumEnabled)
            buf.writeBoolean(c.severeEnabled)
            buf.writeByte(c.initialStage.ordinal)
            buf.writeInt(c.lightDurationTicks)
            buf.writeInt(c.mediumDurationTicks)
            buf.writeInt(c.severeDurationTicks)
            buf.writeBoolean(c.canDefendInLight)
            buf.writeBoolean(c.allowAttackInLight)
            buf.writeBoolean(c.allowShieldInLight)
            buf.writeBoolean(c.severePunishmentsEnabled)
            buf.writeInt(c.severeTraumaDurationTicks)
            buf.writeBoolean(c.enableTraumaSystem)
            buf.writeBoolean(c.lightTraumaEnabled)
            buf.writeInt(c.lightTraumaMinRepeatedDowns)
            buf.writeInt(c.lightTraumaDurationTicks)
            buf.writeBoolean(c.mediumTraumaEnabled)
            buf.writeInt(c.mediumTraumaDurationTicks)
            buf.writeBoolean(c.severeTraumaEnabled)
            buf.writeDouble(c.traumaDebuffMultiplier)
            buf.writeBoolean(c.severeRequiresRestOrTreatment)
            buf.writeDouble(c.traumaBedRestMultiplier)
            buf.writeDouble(c.severeNightSleepReduction)
            buf.writeDouble(c.treatmentReductionPercent)
            buf.writeBoolean(c.allowDaytimeBedRestForTrauma)
            buf.writeInt(c.maxTraumaDurationTicks)
            buf.writeDouble(c.traumaDownedReductionLight)
            buf.writeDouble(c.traumaDownedReductionMedium)
            buf.writeDouble(c.traumaDownedReductionSevere)
            buf.writeDouble(c.traumaDownedReductionMaxCap)
            buf.writeDouble(c.traumaBaseChance)
            buf.writeDouble(c.luckTraumaChanceReductionPerPoint)
            buf.writeDouble(c.luckMinTraumaChance)
            buf.writeDouble(c.unluckTraumaChanceIncreasePerPoint)
            buf.writeDouble(c.unluckTraumaDurationIncreasePerPoint)
            buf.writeDouble(c.unluckTreatmentPenaltyPerPoint)
            buf.writeDouble(c.unluckMinTreatmentEffectiveness)
            buf.writeDouble(c.luckQteSaveChancePerPoint)
            buf.writeDouble(c.luckQteSaveChanceCap)
            buf.writeLong(c.damageLedgerWindowTicks)
            buf.writeInt(c.lethalGraceTicks)
            buf.writeBoolean(c.bypassOnUnblockableKill)
            buf.writeDouble(c.lightSupineSpeed)
            buf.writeDouble(c.lightSupineStrafeFactor)
            buf.writeDouble(c.lightSupineFeetFactor)
            buf.writeDouble(c.backCrawlPulseDistance)
            buf.writeInt(c.backCrawlPushTicks)
            buf.writeInt(c.backCrawlPauseTicks)
            buf.writeDouble(c.lightProneSpeed)
            buf.writeDouble(c.proneSideBackSpeedFactor)
            buf.writeDouble(c.mediumCrawlSpeed)
            buf.writeInt(c.rollDurationTicks)
            buf.writeInt(c.rollCooldownTicks)
            buf.writeBoolean(c.allowRollInMedium)
            buf.writeInt(c.fallDurationTicks)
            buf.writeInt(c.dropBackDurationTicks)
            buf.writeInt(c.climbDurationTicks)
            buf.writeDouble(c.climbCommitThreshold)
            buf.writeBoolean(c.allowClimbInMedium)
            buf.writeBoolean(c.allowClimbInLightProne)
            buf.writeDouble(c.lightReviveSeconds)
            buf.writeDouble(c.mediumReviveSeconds)
            buf.writeDouble(c.severeReviveSeconds)
            buf.writeDouble(c.extraHelperSpeedBonus)
            buf.writeDouble(c.mainHandNormalItemRevivePenalty)
            buf.writeDouble(c.mainHandToolRevivePenalty)
            buf.writeDouble(c.crampedRevivePenalty)
            buf.writeDouble(c.smallHelpingLargeRevivePenalty)
            buf.writeInt(c.maxReviveHelpers)
            buf.writeDouble(c.reviveRangeBlocks)
            buf.writeDouble(c.reviveProgressDecayPerSecond)
            buf.writeBoolean(c.resetReviveProgressOnCancel)
            buf.writeBoolean(c.cancelReviveOnHelperDamage)
            buf.writeFloat(c.lightReviveHealth)
            buf.writeFloat(c.mediumReviveHealth)
            buf.writeFloat(c.severeReviveHealth)
            buf.writeFloat(c.lightEntryHealth)
            buf.writeFloat(c.mediumEntryHealth)
            buf.writeFloat(c.severeEntryHealth)
            buf.writeDouble(c.halfKneelingCheckpointProgress)
            buf.writeInt(c.halfKneelingTimerTicks)
            buf.writeDouble(c.selfStandupSlowFactor)
            buf.writeBoolean(c.autoSelfStandupInHalfKneeling)
            buf.writeDouble(c.stationaryTimerReduction)
            buf.writeDouble(c.fullHealthTimerReduction)
            buf.writeDouble(c.fullFoodTimerReduction)
            buf.writeLong(c.relapseWindowTicks)
            buf.writeDouble(c.relapseLight2ndFallChance)
            buf.writeDouble(c.relapseLight3rdFallChance)
            buf.writeDouble(c.relapseLight4thFallChance)
            buf.writeInt(c.relapseLightGuaranteedFallCount)
            buf.writeByte(c.chatVisibilityMode.ordinal)
            buf.writeDouble(c.chatBroadcastRadiusBlocks)
            buf.writeByte(c.chatDownedAlertsAudience.ordinal)
            buf.writeByte(c.chatTimelineHoverAudience.ordinal)
            buf.writeByte(c.chatForensicDetailLevel.ordinal)
            buf.writeByte(c.corpseAutopsyDetailLevel.ordinal)
            buf.writeBoolean(c.mobsIgnoreLight)
            buf.writeBoolean(c.mobsIgnoreMedium)
            buf.writeBoolean(c.mobsIgnoreSevere)
            buf.writeBoolean(c.persistOfflineDownedPlayer)
            buf.writeBoolean(c.enableGiveUp)
            buf.writeDouble(c.giveUpLightToMediumSeconds)
            buf.writeDouble(c.giveUpMediumToSevereSeconds)
            buf.writeDouble(c.giveUpSevereToDeathSeconds)
            buf.writeDouble(c.giveUpSevereDirectSeconds)
            buf.writeByte(c.selfReviveQteMode.ordinal)
            buf.writeBoolean(c.selfReviveQteRequiresNoSevereTrauma)
            buf.writeInt(c.selfReviveQteStagesCount)
            buf.writeInt(c.selfReviveQteFailureTraumaPenalty)
            buf.writeBoolean(c.selfReviveCancelCountsAsFail)
            buf.writeDouble(c.selfReviveHitForgiveness)
            buf.writeBoolean(c.selfReviveQteAcceptSpace)
            buf.writeBoolean(c.enableCarrySystem)
            buf.writeDouble(c.carryPrincessSpeedMultiplier)
            buf.writeBoolean(c.carryPrincessAllowSprint)
            buf.writeDouble(c.carryPrincessTimerMultiplier)
            buf.writeDouble(c.carryPiggybackSpeedMultiplier)
            buf.writeBoolean(c.carryPiggybackAllowAttack)
            buf.writeBoolean(c.carryAutoSwitchToPrincessOnSevere)
            buf.writeDouble(c.dropCarryOnHeavyDamageThreshold)
            buf.writeBoolean(c.dropLightCarryIntoHalfKneeling)
            buf.writeBoolean(c.enableCarryStabilize)
            buf.writeDouble(c.carryStabilizeTimerMultiplier)
            buf.writeDouble(c.carryStabilizeMaxReviveSpeedBonus)
            buf.writeBoolean(c.enableCoopCarryAssist)
            buf.writeDouble(c.coopCarryAssistMaxProgress)
            buf.writeBoolean(c.princessCarryWideCollision)
            buf.writeBoolean(c.armorAddsCarryWeight)
            buf.writeDouble(c.armorWeightPerPoint)
            buf.writeBoolean(c.enableCarryThrow)
            buf.writeDouble(c.carryThrowBasePower)
            buf.writeDouble(c.maxCarryScaleRatio)
            buf.writeBoolean(c.enableNativeCorpse)
            buf.writeBoolean(c.disableNativeCorpseIfCorpseModLoaded)
            buf.writeInt(c.corpseDespawnMinutes)
            buf.writeBoolean(c.enableCorpseDecomposition)
            buf.writeInt(c.corpseFullDecompositionMinutes)
            buf.writeBoolean(c.corpseDespawnWhenEmpty)
            buf.writeDouble(c.corpseWithItemsDespawnDays)
            buf.writeDouble(c.corpseFullDecompositionDays)
            buf.writeDouble(c.emptyCorpseDespawnAfterSkeletonDays)
            buf.writeInt(c.maxEmptyCorpsesPerPlayer)
            buf.writeInt(c.corpseDuplicateItemThreshold)
            buf.writeBoolean(c.corpseDuplicateCheckGlobal)
            buf.writeInt(c.corpseDissolveDurationTicks)
            buf.writeDouble(c.maxResurrectDecomposition)
            buf.writeByte(c.resurrectInitialStage.ordinal)
            buf.writeBoolean(c.clampAnimationScale)
            buf.writeDouble(c.minAnimationScale)
            buf.writeDouble(c.maxAnimationScale)
            buf.writeBoolean(c.enableDistressFlare)
            buf.writeInt(c.flareDurationSeconds)
            buf.writeInt(c.flareMaxHeightBlocks)
            buf.writeDouble(c.flareVisibilityRangeBlocks)
            buf.writeDouble(c.flareChatAlertRadius)
            buf.writeByte(c.artifactsMode.ordinal)
            buf.writeBoolean(c.allowCorpseItemDeposit)
            buf.writeDouble(c.lightProneSwimSpeedFactor)
            buf.writeDouble(c.mediumWaterSpeedFactor)
            buf.writeBoolean(c.severeSupinePartialBuoyancy)
            buf.writeBoolean(c.autoInflateLifeVestInWater)
        },
        { buf ->
            val enabled = buf.readBoolean()
            val lightEnabled = buf.readBoolean()
            val mediumEnabled = buf.readBoolean()
            val severeEnabled = buf.readBoolean()
            val initialStage = DownedStage.entries.getOrElse(buf.readByte().toInt()) { DownedStage.LIGHT }
            val lightDur = buf.readInt()
            val medDur = buf.readInt()
            val sevDur = buf.readInt()
            val canDef = buf.readBoolean()
            val allowAtk = buf.readBoolean()
            val allowShd = buf.readBoolean()
            val sevPun = buf.readBoolean()
            val sevTrauma = buf.readInt()
            val enableTrauma = buf.readBoolean()
            val lTrauma = buf.readBoolean()
            val lTraumaMin = buf.readInt()
            val lTraumaDur = buf.readInt()
            val mTrauma = buf.readBoolean()
            val mTraumaDur = buf.readInt()
            val sTrauma = buf.readBoolean()
            val traumaMult = buf.readDouble()
            val sevReqRest = buf.readBoolean()
            val bedMult = buf.readDouble()
            val nightRed = buf.readDouble()
            val treatRed = buf.readDouble()
            val dayBed = buf.readBoolean()
            val maxTraumaDur = buf.readInt()
            val tdRedL = buf.readDouble()
            val tdRedM = buf.readDouble()
            val tdRedS = buf.readDouble()
            val tdRedCap = buf.readDouble()
            val tBaseChance = buf.readDouble()
            val luckRed = buf.readDouble()
            val luckMin = buf.readDouble()
            val unluckInc = buf.readDouble()
            val unluckDur = buf.readDouble()
            val unluckTreat = buf.readDouble()
            val unluckTreatMin = buf.readDouble()
            val luckQte = buf.readDouble()
            val luckQteCap = buf.readDouble()
            val ledgerWin = buf.readLong()
            val grace = buf.readInt()
            val bypass = buf.readBoolean()
            val supSpd = buf.readDouble()
            val supStrafe = buf.readDouble()
            val supFeet = buf.readDouble()
            val bcDist = buf.readDouble()
            val bcPush = buf.readInt()
            val bcPause = buf.readInt()
            val prnSpd = buf.readDouble()
            val prnSB = buf.readDouble()
            val medSpd = buf.readDouble()
            val rollDur = buf.readInt()
            val rollCd = buf.readInt()
            val rollMed = buf.readBoolean()
            val fallDur = buf.readInt()
            val dropDur = buf.readInt()
            val climbDur = buf.readInt()
            val climbCommit = buf.readDouble()
            val climbMed = buf.readBoolean()
            val climbLP = buf.readBoolean()
            val lRev = buf.readDouble()
            val mRev = buf.readDouble()
            val sRev = buf.readDouble()
            val bonus = buf.readDouble()
            val handNormalPen = buf.readDouble()
            val handToolPen = buf.readDouble()
            val crampedPen = buf.readDouble()
            val smallLargePen = buf.readDouble()
            val maxH = buf.readInt()
            val range = buf.readDouble()
            val decay = buf.readDouble()
            val resetCancel = buf.readBoolean()
            val cancelDmg = buf.readBoolean()
            val lRevHp = buf.readFloat()
            val mRevHp = buf.readFloat()
            val sRevHp = buf.readFloat()
            val lEntHp = buf.readFloat()
            val mEntHp = buf.readFloat()
            val sEntHp = buf.readFloat()
            val hkProg = buf.readDouble()
            val hkTime = buf.readInt()
            val selfSlow = buf.readDouble()
            val autoSelf = buf.readBoolean()
            val statRed = buf.readDouble()
            val hpRed = buf.readDouble()
            val foodRed = buf.readDouble()
            val relWin = buf.readLong()
            val rel2 = buf.readDouble()
            val rel3 = buf.readDouble()
            val rel4 = buf.readDouble()
            val relGuar = buf.readInt()
            val chatVis = ChatVisibilityMode.entries.getOrElse(buf.readByte().toInt()) { ChatVisibilityMode.GLOBAL }
            val chatRad = buf.readDouble()
            val chatAlertsAud = ChatAudience.entries.getOrElse(buf.readByte().toInt()) { ChatAudience.ALL }
            val chatHoverAud = ChatAudience.entries.getOrElse(buf.readByte().toInt()) { ChatAudience.ALL }
            val chatForensicLvl = ForensicDetailLevel.entries.getOrElse(buf.readByte().toInt()) { ForensicDetailLevel.FULL }
            val corpseAutopsyLvl = ForensicDetailLevel.entries.getOrElse(buf.readByte().toInt()) { ForensicDetailLevel.FULL }
            val mobL = buf.readBoolean()
            val mobM = buf.readBoolean()
            val mobS = buf.readBoolean()
            val persistOffline = buf.readBoolean()
            val enableGiveUp = buf.readBoolean()
            val guL2M = buf.readDouble()
            val guM2S = buf.readDouble()
            val guS2D = buf.readDouble()
            val guSDirect = buf.readDouble()
            val qteMode = SelfReviveQteMode.entries.getOrElse(buf.readByte().toInt()) { SelfReviveQteMode.SINGLEPLAYER_ONLY }
            val qteNoSev = buf.readBoolean()
            val qteStages = buf.readInt()
            val qteFailPen = buf.readInt()
            val qteCancelFail = buf.readBoolean()
            val qteForgiveness = buf.readDouble()
            val qteAcceptSpace = buf.readBoolean()
            val enableCarry = buf.readBoolean()
            val carryPrincessSpd = buf.readDouble()
            val carryPrincessSprint = buf.readBoolean()
            val carryPrincessTimer = buf.readDouble()
            val carryPiggySpd = buf.readDouble()
            val carryPiggyAtk = buf.readBoolean()
            val carryAutoPrincess = buf.readBoolean()
            val carryDropDmg = buf.readDouble()
            val dropLightHalfKneel = buf.readBoolean()
            val enableStabilize = buf.readBoolean()
            val stabilizeTimer = buf.readDouble()
            val stabilizeMaxBonus = buf.readDouble()
            val enableCoopAssist = buf.readBoolean()
            val coopAssistMax = buf.readDouble()
            val princessWideCol = buf.readBoolean()
            val armorWeight = buf.readBoolean()
            val armorWeightPt = buf.readDouble()
            val enableThrow = buf.readBoolean()
            val throwPower = buf.readDouble()
            val maxCarryScale = buf.readDouble()
            val enableCorpse = buf.readBoolean()
            val disableIfCorpseMod = buf.readBoolean()
            val corpseDespawnMin = buf.readInt()
            val enableCorpseDecomp = buf.readBoolean()
            val corpseDecompMin = buf.readInt()
            val corpseDespawnEmpty = buf.readBoolean()
            val corpseItemsDays = buf.readDouble()
            val corpseDecompDays = buf.readDouble()
            val emptySkelDays = buf.readDouble()
            val maxEmptyCorpses = buf.readInt()
            val dupItemThresh = buf.readInt()
            val dupCheckGlobal = buf.readBoolean()
            val dissolveTicks = buf.readInt()
            val maxResDecomp = buf.readDouble()
            val resInitStage = DownedStage.entries.getOrElse(buf.readByte().toInt()) { DownedStage.LIGHT }
            val clampScale = buf.readBoolean()
            val minAnimScale = buf.readDouble()
            val maxAnimScale = buf.readDouble()
            val enableFlare = buf.readBoolean()
            val flareDurSec = buf.readInt()
            val flareMaxH = buf.readInt()
            val flareVisRange = buf.readDouble()
            val flareChatRad = buf.readDouble()
            val artMode = ArtifactsMode.entries.getOrElse(buf.readByte().toInt()) { ArtifactsMode.CURIOS_ONLY }
            val allowDeposit = buf.readBoolean()
            val swimFactor = buf.readDouble()
            val medWaterFactor = buf.readDouble()
            val sevBuoy = buf.readBoolean()
            val autoVest = buf.readBoolean()
            ReviveConfigData(
                enabled = enabled,
                lightEnabled = lightEnabled,
                mediumEnabled = mediumEnabled,
                severeEnabled = severeEnabled,
                initialStage = initialStage,
                lightDurationTicks = lightDur,
                mediumDurationTicks = medDur,
                severeDurationTicks = sevDur,
                canDefendInLight = canDef,
                allowAttackInLight = allowAtk,
                allowShieldInLight = allowShd,
                severePunishmentsEnabled = sevPun,
                severeTraumaDurationTicks = sevTrauma,
                enableTraumaSystem = enableTrauma,
                lightTraumaEnabled = lTrauma,
                lightTraumaMinRepeatedDowns = lTraumaMin,
                lightTraumaDurationTicks = lTraumaDur,
                mediumTraumaEnabled = mTrauma,
                mediumTraumaDurationTicks = mTraumaDur,
                severeTraumaEnabled = sTrauma,
                traumaDebuffMultiplier = traumaMult,
                severeRequiresRestOrTreatment = sevReqRest,
                traumaBedRestMultiplier = bedMult,
                severeNightSleepReduction = nightRed,
                treatmentReductionPercent = treatRed,
                allowDaytimeBedRestForTrauma = dayBed,
                maxTraumaDurationTicks = maxTraumaDur,
                traumaDownedReductionLight = tdRedL,
                traumaDownedReductionMedium = tdRedM,
                traumaDownedReductionSevere = tdRedS,
                traumaDownedReductionMaxCap = tdRedCap,
                traumaBaseChance = tBaseChance,
                luckTraumaChanceReductionPerPoint = luckRed,
                luckMinTraumaChance = luckMin,
                unluckTraumaChanceIncreasePerPoint = unluckInc,
                unluckTraumaDurationIncreasePerPoint = unluckDur,
                unluckTreatmentPenaltyPerPoint = unluckTreat,
                unluckMinTreatmentEffectiveness = unluckTreatMin,
                luckQteSaveChancePerPoint = luckQte,
                luckQteSaveChanceCap = luckQteCap,
                damageLedgerWindowTicks = ledgerWin,
                lethalGraceTicks = grace,
                bypassOnUnblockableKill = bypass,
                lightSupineSpeed = supSpd,
                lightSupineStrafeFactor = supStrafe,
                lightSupineFeetFactor = supFeet,
                backCrawlPulseDistance = bcDist,
                backCrawlPushTicks = bcPush,
                backCrawlPauseTicks = bcPause,
                lightProneSpeed = prnSpd,
                proneSideBackSpeedFactor = prnSB,
                mediumCrawlSpeed = medSpd,
                rollDurationTicks = rollDur,
                rollCooldownTicks = rollCd,
                allowRollInMedium = rollMed,
                fallDurationTicks = fallDur,
                dropBackDurationTicks = dropDur,
                climbDurationTicks = climbDur,
                climbCommitThreshold = climbCommit,
                allowClimbInMedium = climbMed,
                allowClimbInLightProne = climbLP,
                lightReviveSeconds = lRev,
                mediumReviveSeconds = mRev,
                severeReviveSeconds = sRev,
                extraHelperSpeedBonus = bonus,
                mainHandNormalItemRevivePenalty = handNormalPen,
                mainHandToolRevivePenalty = handToolPen,
                crampedRevivePenalty = crampedPen,
                smallHelpingLargeRevivePenalty = smallLargePen,
                maxReviveHelpers = maxH,
                reviveRangeBlocks = range,
                reviveProgressDecayPerSecond = decay,
                resetReviveProgressOnCancel = resetCancel,
                cancelReviveOnHelperDamage = cancelDmg,
                lightReviveHealth = lRevHp,
                mediumReviveHealth = mRevHp,
                severeReviveHealth = sRevHp,
                lightEntryHealth = lEntHp,
                mediumEntryHealth = mEntHp,
                severeEntryHealth = sEntHp,
                halfKneelingCheckpointProgress = hkProg,
                halfKneelingTimerTicks = hkTime,
                selfStandupSlowFactor = selfSlow,
                autoSelfStandupInHalfKneeling = autoSelf,
                stationaryTimerReduction = statRed,
                fullHealthTimerReduction = hpRed,
                fullFoodTimerReduction = foodRed,
                relapseWindowTicks = relWin,
                relapseLight2ndFallChance = rel2,
                relapseLight3rdFallChance = rel3,
                relapseLight4thFallChance = rel4,
                relapseLightGuaranteedFallCount = relGuar,
                chatVisibilityMode = chatVis,
                chatBroadcastRadiusBlocks = chatRad,
                chatDownedAlertsAudience = chatAlertsAud,
                chatTimelineHoverAudience = chatHoverAud,
                chatForensicDetailLevel = chatForensicLvl,
                corpseAutopsyDetailLevel = corpseAutopsyLvl,
                mobsIgnoreLight = mobL,
                mobsIgnoreMedium = mobM,
                mobsIgnoreSevere = mobS,
                persistOfflineDownedPlayer = persistOffline,
                enableGiveUp = enableGiveUp,
                giveUpLightToMediumSeconds = guL2M,
                giveUpMediumToSevereSeconds = guM2S,
                giveUpSevereToDeathSeconds = guS2D,
                giveUpSevereDirectSeconds = guSDirect,
                selfReviveQteMode = qteMode,
                selfReviveQteRequiresNoSevereTrauma = qteNoSev,
                selfReviveQteStagesCount = qteStages,
                selfReviveQteFailureTraumaPenalty = qteFailPen,
                selfReviveCancelCountsAsFail = qteCancelFail,
                selfReviveHitForgiveness = qteForgiveness,
                selfReviveQteAcceptSpace = qteAcceptSpace,
                enableCarrySystem = enableCarry,
                carryPrincessSpeedMultiplier = carryPrincessSpd,
                carryPrincessAllowSprint = carryPrincessSprint,
                carryPrincessTimerMultiplier = carryPrincessTimer,
                carryPiggybackSpeedMultiplier = carryPiggySpd,
                carryPiggybackAllowAttack = carryPiggyAtk,
                carryAutoSwitchToPrincessOnSevere = carryAutoPrincess,
                dropCarryOnHeavyDamageThreshold = carryDropDmg,
                dropLightCarryIntoHalfKneeling = dropLightHalfKneel,
                enableCarryStabilize = enableStabilize,
                carryStabilizeTimerMultiplier = stabilizeTimer,
                carryStabilizeMaxReviveSpeedBonus = stabilizeMaxBonus,
                enableCoopCarryAssist = enableCoopAssist,
                coopCarryAssistMaxProgress = coopAssistMax,
                princessCarryWideCollision = princessWideCol,
                armorAddsCarryWeight = armorWeight,
                armorWeightPerPoint = armorWeightPt,
                enableCarryThrow = enableThrow,
                carryThrowBasePower = throwPower,
                maxCarryScaleRatio = maxCarryScale,
                enableNativeCorpse = enableCorpse,
                disableNativeCorpseIfCorpseModLoaded = disableIfCorpseMod,
                corpseDespawnMinutes = corpseDespawnMin,
                enableCorpseDecomposition = enableCorpseDecomp,
                corpseFullDecompositionMinutes = corpseDecompMin,
                corpseDespawnWhenEmpty = corpseDespawnEmpty,
                corpseWithItemsDespawnDays = corpseItemsDays,
                corpseFullDecompositionDays = corpseDecompDays,
                emptyCorpseDespawnAfterSkeletonDays = emptySkelDays,
                maxEmptyCorpsesPerPlayer = maxEmptyCorpses,
                corpseDuplicateItemThreshold = dupItemThresh,
                corpseDuplicateCheckGlobal = dupCheckGlobal,
                corpseDissolveDurationTicks = dissolveTicks,
                maxResurrectDecomposition = maxResDecomp,
                resurrectInitialStage = resInitStage,
                clampAnimationScale = clampScale,
                minAnimationScale = minAnimScale,
                maxAnimationScale = maxAnimScale,
                enableDistressFlare = enableFlare,
                flareDurationSeconds = flareDurSec,
                flareMaxHeightBlocks = flareMaxH,
                flareVisibilityRangeBlocks = flareVisRange,
                flareChatAlertRadius = flareChatRad,
                artifactsMode = artMode,
                allowCorpseItemDeposit = allowDeposit,
                lightProneSwimSpeedFactor = swimFactor,
                mediumWaterSpeedFactor = medWaterFactor,
                severeSupinePartialBuoyancy = sevBuoy,
                autoInflateLifeVestInWater = autoVest
            )
        }
    )
}
