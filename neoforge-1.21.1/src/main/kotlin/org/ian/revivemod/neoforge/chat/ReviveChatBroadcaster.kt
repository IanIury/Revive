package org.ian.revivemod.neoforge.chat

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.MutableComponent
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import org.ian.revivemod.common.config.ChatVisibilityMode
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.forensics.AutopsyReportBuilder
import org.ian.revivemod.common.forensics.ChatAudience
import org.ian.revivemod.common.forensics.ForensicDetailLevel
import org.ian.revivemod.common.forensics.ForensicEventRecord
import org.ian.revivemod.common.forensics.ForensicWeaponClass
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.DownedStage

/**
 * Formats and broadcasts downed, worsening, and final death messages with full RP privacy controls:
 * - [ChatVisibilityMode] (`GLOBAL`, `RADIUS`, `TEAM_ONLY`)
 * - `chatDownedAlertsAudience` (`ALL`, `ADMINS_ONLY`, `NONE`)
 * - `chatTimelineHoverAudience` (`ALL`, `ADMINS_ONLY`, `NONE`)
 * - `chatForensicDetailLevel` (`FULL`, `FORENSIC_ANONYMOUS` masking player names with `"?"` + technical wound terms, `NONE`)
 */
object ReviveChatBroadcaster {

    fun extractCauseName(source: DamageSource): String? {
        val directOrOwner = source.entity ?: source.directEntity
        if (directOrOwner != null) {
            return directOrOwner.displayName?.string ?: directOrOwner.name.string
        }
        val msgId = source.msgId
        return if (msgId.isNotBlank() && msgId != "generic" && msgId != "genericKill") {
            msgId
        } else {
            null
        }
    }

    fun isPlayerActor(source: DamageSource): Boolean =
        source.entity is ServerPlayer || source.directEntity is ServerPlayer

    fun broadcastDowned(
        victim: ServerPlayer,
        stage: DownedStage,
        attackerName: String?,
        culpritPlayer: ServerPlayer?,
        config: ReviveConfigData,
        weaponClass: ForensicWeaponClass = ForensicWeaponClass.UNKNOWN
    ) {
        if (config.chatDownedAlertsAudience == ChatAudience.NONE ||
            config.chatForensicDetailLevel == ForensicDetailLevel.NONE
        ) return

        val displayAttacker = AutopsyReportBuilder.formatActorForDetailLevel(
            actorName = attackerName,
            actorIsPlayer = culpritPlayer != null,
            detailLevel = config.chatForensicDetailLevel
        )

        val message = when (stage) {
            DownedStage.MEDIUM -> if (displayAttacker != null) {
                Component.translatable("revivemod.chat.worsened_medium_damage", displayAttacker, victim.displayName)
            } else {
                Component.translatable("revivemod.chat.worsened_medium_time", victim.displayName)
            }.withStyle(ChatFormatting.GOLD)

            DownedStage.SEVERE -> if (displayAttacker != null) {
                Component.translatable("revivemod.chat.worsened_severe_damage", displayAttacker, victim.displayName)
            } else {
                Component.translatable("revivemod.chat.worsened_severe_time", victim.displayName)
            }.withStyle(ChatFormatting.RED)

            else -> if (displayAttacker != null) {
                Component.translatable("revivemod.chat.downed_by", displayAttacker, victim.displayName)
            } else {
                Component.translatable("revivemod.chat.downed_generic", victim.displayName)
            }.withStyle(ChatFormatting.YELLOW)
        }

        if (config.chatForensicDetailLevel == ForensicDetailLevel.FORENSIC_ANONYMOUS &&
            weaponClass != ForensicWeaponClass.UNKNOWN
        ) {
            val weaponLabel = Component.translatable(weaponClass.langKey).withStyle(ChatFormatting.GRAY)
            message.append(Component.literal(" (").withStyle(ChatFormatting.DARK_GRAY))
                .append(weaponLabel)
                .append(Component.literal(")").withStyle(ChatFormatting.DARK_GRAY))
        }

        sendWithAudience(victim.server, victim, culpritPlayer, config) { _ -> message }
    }

    fun broadcastWorsened(
        victim: ServerPlayer,
        newStage: DownedStage,
        attackerName: String?,
        byTimeout: Boolean,
        culpritPlayer: ServerPlayer?,
        config: ReviveConfigData,
        weaponClass: ForensicWeaponClass = ForensicWeaponClass.UNKNOWN
    ) {
        if (config.chatDownedAlertsAudience == ChatAudience.NONE ||
            config.chatForensicDetailLevel == ForensicDetailLevel.NONE
        ) return

        val displayAttacker = if (byTimeout) null else AutopsyReportBuilder.formatActorForDetailLevel(
            actorName = attackerName,
            actorIsPlayer = culpritPlayer != null,
            detailLevel = config.chatForensicDetailLevel
        )

        val message = when (newStage) {
            DownedStage.MEDIUM -> if (!byTimeout && displayAttacker != null) {
                Component.translatable("revivemod.chat.worsened_medium_damage", displayAttacker, victim.displayName)
            } else {
                Component.translatable("revivemod.chat.worsened_medium_time", victim.displayName)
            }.withStyle(ChatFormatting.GOLD)

            DownedStage.SEVERE -> if (!byTimeout && displayAttacker != null) {
                Component.translatable("revivemod.chat.worsened_severe_damage", displayAttacker, victim.displayName)
            } else {
                Component.translatable("revivemod.chat.worsened_severe_time", victim.displayName)
            }.withStyle(ChatFormatting.RED)

            else -> return
        }

        if (!byTimeout && config.chatForensicDetailLevel == ForensicDetailLevel.FORENSIC_ANONYMOUS &&
            weaponClass != ForensicWeaponClass.UNKNOWN
        ) {
            val weaponLabel = Component.translatable(weaponClass.langKey).withStyle(ChatFormatting.GRAY)
            message.append(Component.literal(" (").withStyle(ChatFormatting.DARK_GRAY))
                .append(weaponLabel)
                .append(Component.literal(")").withStyle(ChatFormatting.DARK_GRAY))
        }

        sendWithAudience(victim.server, victim, culpritPlayer, config) { _ -> message }
    }

    fun broadcastFinalDeath(
        victim: ServerPlayer,
        incidentLog: DownedIncidentLog,
        culpritPlayer: ServerPlayer?,
        config: ReviveConfigData,
        forensicEvents: List<ForensicEventRecord> = emptyList()
    ) {
        if (config.chatDownedAlertsAudience == ChatAudience.NONE ||
            config.chatForensicDetailLevel == ForensicDetailLevel.NONE
        ) return

        val rawCulprit = incidentLog.resolveFinalCulprit()
        val lastNonMarker = forensicEvents.lastOrNull { it.specialMarker == null && !it.actorName.isNullOrBlank() }
        val isPlayerCulprit = culpritPlayer != null || (lastNonMarker?.actorIsPlayer == true)
        val displayCulprit = AutopsyReportBuilder.formatActorForDetailLevel(
            actorName = rawCulprit,
            actorIsPlayer = isPlayerCulprit,
            detailLevel = config.chatForensicDetailLevel
        )

        sendWithAudience(victim.server, victim, culpritPlayer, config) { recipient ->
            val base: MutableComponent = if (displayCulprit != null) {
                Component.translatable("revivemod.chat.final_death_by", victim.displayName, displayCulprit)
            } else {
                Component.translatable("revivemod.chat.final_death_bleedout", victim.displayName)
            }.withStyle(ChatFormatting.DARK_RED)

            val canSeeHover = config.chatTimelineHoverAudience.allows(recipient.hasPermissions(2))
            if (canSeeHover) {
                val hoverText = buildTimelineTooltip(incidentLog, forensicEvents, config.chatForensicDetailLevel)
                base.withStyle { style ->
                    style.withHoverEvent(HoverEvent(HoverEvent.Action.SHOW_TEXT, hoverText))
                }
            }
            base
        }
    }

    fun broadcastOfflineWorsened(
        server: MinecraftServer,
        victimName: String,
        dimensionId: String,
        x: Double,
        y: Double,
        z: Double,
        newStage: DownedStage,
        attackerName: String?,
        byTimeout: Boolean,
        culpritPlayer: ServerPlayer?,
        config: ReviveConfigData
    ) {
        if (config.chatDownedAlertsAudience == ChatAudience.NONE ||
            config.chatForensicDetailLevel == ForensicDetailLevel.NONE
        ) return

        val display = Component.literal(victimName)
        val displayAttacker = if (byTimeout) null else AutopsyReportBuilder.formatActorForDetailLevel(
            actorName = attackerName,
            actorIsPlayer = culpritPlayer != null,
            detailLevel = config.chatForensicDetailLevel
        )
        val message = when (newStage) {
            DownedStage.MEDIUM -> if (!byTimeout && displayAttacker != null) {
                Component.translatable("revivemod.chat.worsened_medium_damage", displayAttacker, display)
            } else {
                Component.translatable("revivemod.chat.worsened_medium_time", display)
            }.withStyle(ChatFormatting.GOLD)

            DownedStage.SEVERE -> if (!byTimeout && displayAttacker != null) {
                Component.translatable("revivemod.chat.worsened_severe_damage", displayAttacker, display)
            } else {
                Component.translatable("revivemod.chat.worsened_severe_time", display)
            }.withStyle(ChatFormatting.RED)

            else -> return
        }
        sendOfflineWithAudience(server, dimensionId, x, y, z, culpritPlayer, config) { _ -> message }
    }

    fun broadcastOfflineFinalDeath(
        server: MinecraftServer,
        victimName: String,
        dimensionId: String,
        x: Double,
        y: Double,
        z: Double,
        incidentLog: DownedIncidentLog,
        culpritPlayer: ServerPlayer?,
        config: ReviveConfigData
    ) {
        if (config.chatDownedAlertsAudience == ChatAudience.NONE ||
            config.chatForensicDetailLevel == ForensicDetailLevel.NONE
        ) return

        val display = Component.literal(victimName)
        val rawCulprit = incidentLog.resolveFinalCulprit()
        val displayCulprit = AutopsyReportBuilder.formatActorForDetailLevel(
            actorName = rawCulprit,
            actorIsPlayer = culpritPlayer != null || rawCulprit != null,
            detailLevel = config.chatForensicDetailLevel
        )

        sendOfflineWithAudience(server, dimensionId, x, y, z, culpritPlayer, config) { recipient ->
            val base: MutableComponent = if (displayCulprit != null) {
                Component.translatable("revivemod.chat.final_death_by", display, displayCulprit)
            } else {
                Component.translatable("revivemod.chat.final_death_bleedout", display)
            }.withStyle(ChatFormatting.DARK_RED)

            if (config.chatTimelineHoverAudience.allows(recipient.hasPermissions(2))) {
                val hoverText = buildTimelineTooltip(incidentLog, emptyList(), config.chatForensicDetailLevel)
                base.withStyle { style ->
                    style.withHoverEvent(HoverEvent(HoverEvent.Action.SHOW_TEXT, hoverText))
                }
            }
            base
        }
    }

    internal fun buildTimelineTooltip(
        log: DownedIncidentLog,
        forensicEvents: List<ForensicEventRecord> = emptyList(),
        detailLevel: ForensicDetailLevel = ForensicDetailLevel.FULL
    ): Component {
        val root = Component.translatable("revivemod.chat.hover.header").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
        val lines = mutableListOf<Component>()
        lines += root

        fun formatMarkerOrActor(raw: String?, actorIsPlayer: Boolean, weapon: ForensicWeaponClass): Component = when {
            raw == null && weapon == ForensicWeaponClass.UNKNOWN ->
                Component.translatable("revivemod.chat.hover.unknown").withStyle(ChatFormatting.GRAY)
            raw == DownedIncidentLog.TIME_EXPIRED_MARKER ->
                Component.translatable("revivemod.chat.hover.time_expired").withStyle(ChatFormatting.YELLOW)
            raw == DownedIncidentLog.GIVE_UP_MARKER ->
                Component.translatable("revivemod.chat.hover.give_up").withStyle(ChatFormatting.RED)
            raw == DownedIncidentLog.QTE_FAILED_MARKER ->
                Component.translatable("revivemod.chat.hover.qte_failed").withStyle(ChatFormatting.GOLD)
            detailLevel == ForensicDetailLevel.FORENSIC_ANONYMOUS -> {
                if (weapon != ForensicWeaponClass.UNKNOWN) {
                    Component.translatable(weapon.langKey).withStyle(ChatFormatting.WHITE)
                } else {
                    val masked = AutopsyReportBuilder.formatActorForDetailLevel(raw, actorIsPlayer, detailLevel) ?: "?"
                    Component.literal(masked).withStyle(ChatFormatting.WHITE)
                }
            }
            else -> {
                val comp = Component.literal(raw ?: "?").withStyle(ChatFormatting.WHITE)
                if (weapon != ForensicWeaponClass.UNKNOWN) {
                    comp.append(Component.literal(" — ").withStyle(ChatFormatting.DARK_GRAY))
                        .append(Component.translatable(weapon.langKey).withStyle(ChatFormatting.GRAY))
                }
                comp
            }
        }

        if (forensicEvents.isNotEmpty()) {
            for (ev in forensicEvents) {
                val key = when (ev.stageKey) {
                    "downed" -> "revivemod.chat.hover.downed"
                    "medium" -> "revivemod.chat.hover.medium"
                    "severe" -> "revivemod.chat.hover.severe"
                    else -> "revivemod.chat.hover.death"
                }
                val rawVal = ev.specialMarker ?: ev.actorName
                lines += Component.translatable(key, formatMarkerOrActor(rawVal, ev.actorIsPlayer, ev.weaponClass))
                    .withStyle(ChatFormatting.GRAY)
            }
        } else {
            if (log.downedBy != null) {
                lines += Component.translatable("revivemod.chat.hover.downed", formatMarkerOrActor(log.downedBy, true, ForensicWeaponClass.UNKNOWN)).withStyle(ChatFormatting.GRAY)
            }
            if (log.worsenedToMediumBy != null) {
                lines += Component.translatable("revivemod.chat.hover.medium", formatMarkerOrActor(log.worsenedToMediumBy, true, ForensicWeaponClass.UNKNOWN)).withStyle(ChatFormatting.GRAY)
            }
            if (log.worsenedToSevereBy != null) {
                lines += Component.translatable("revivemod.chat.hover.severe", formatMarkerOrActor(log.worsenedToSevereBy, true, ForensicWeaponClass.UNKNOWN)).withStyle(ChatFormatting.GRAY)
            }
            if (log.killedBy != null) {
                lines += Component.translatable("revivemod.chat.hover.death", formatMarkerOrActor(log.killedBy, true, ForensicWeaponClass.UNKNOWN)).withStyle(ChatFormatting.GRAY)
            }
        }

        val combined = Component.empty()
        lines.forEachIndexed { idx, line ->
            if (idx > 0) combined.append(Component.literal("\n"))
            combined.append(line)
        }
        return combined
    }

    private fun sendOfflineWithAudience(
        server: MinecraftServer,
        dimensionId: String,
        x: Double,
        y: Double,
        z: Double,
        culpritPlayer: ServerPlayer?,
        config: ReviveConfigData,
        messageBuilder: (ServerPlayer) -> Component
    ) {
        val baseRecipients: List<ServerPlayer> = when (config.chatVisibilityMode) {
            ChatVisibilityMode.GLOBAL -> server.playerList.players
            ChatVisibilityMode.RADIUS -> {
                val radiusSq = config.chatBroadcastRadiusBlocks.coerceAtLeast(1.0).let { it * it }
                server.playerList.players.filter { candidate ->
                    (culpritPlayer != null && candidate.uuid == culpritPlayer.uuid) ||
                        (candidate.serverLevel().dimension().location().toString() == dimensionId &&
                            candidate.distanceToSqr(x, y, z) <= radiusSq)
                }
            }
            ChatVisibilityMode.TEAM_ONLY -> {
                server.playerList.players.filter { candidate ->
                    culpritPlayer != null && candidate.uuid == culpritPlayer.uuid
                }
            }
        }
        for (recipient in baseRecipients) {
            if (!config.chatDownedAlertsAudience.allows(recipient.hasPermissions(2))) continue
            recipient.sendSystemMessage(messageBuilder(recipient))
        }
    }

    private fun sendWithAudience(
        server: MinecraftServer,
        victim: ServerPlayer,
        culpritPlayer: ServerPlayer?,
        config: ReviveConfigData,
        messageBuilder: (ServerPlayer) -> Component
    ) {
        val baseRecipients: List<ServerPlayer> = when (config.chatVisibilityMode) {
            ChatVisibilityMode.GLOBAL -> server.playerList.players

            ChatVisibilityMode.RADIUS -> {
                val radiusSq = config.chatBroadcastRadiusBlocks.coerceAtLeast(1.0).let { it * it }
                server.playerList.players.filter { candidate ->
                    candidate.uuid == victim.uuid ||
                        (culpritPlayer != null && candidate.uuid == culpritPlayer.uuid) ||
                        (candidate.serverLevel() == victim.serverLevel() && candidate.distanceToSqr(victim) <= radiusSq)
                }
            }

            ChatVisibilityMode.TEAM_ONLY -> {
                val victimTeam = victim.team
                server.playerList.players.filter { candidate ->
                    candidate.uuid == victim.uuid ||
                        (culpritPlayer != null && candidate.uuid == culpritPlayer.uuid) ||
                        (victimTeam != null && candidate.team == victimTeam)
                }
            }
        }

        for (recipient in baseRecipients) {
            if (!config.chatDownedAlertsAudience.allows(recipient.hasPermissions(2))) continue
            recipient.sendSystemMessage(messageBuilder(recipient))
        }
    }
}
