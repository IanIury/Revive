package org.ian.revivemod.neoforge.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.brigadier.arguments.DoubleArgumentType
import com.mojang.brigadier.arguments.FloatArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import net.minecraft.ChatFormatting
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.commands.arguments.EntityArgument
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.event.RegisterCommandsEvent
import org.ian.revivemod.common.config.SelfReviveQteMode
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.TraumaState
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.neoforge.api.ResurrectionStatus
import org.ian.revivemod.neoforge.api.ReviveCorpseApi
import org.ian.revivemod.neoforge.api.ReviveCorpseSceneApi
import org.ian.revivemod.neoforge.api.StagedCorpseSpec
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.attribute.ReviveAttributes
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.corpse.ServerCorpseService
import org.ian.revivemod.neoforge.entity.GuardianRescuerEntity
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.event.MobAggroHandler
import org.ian.revivemod.neoforge.item.RpSceneClipboardItem
import org.ian.revivemod.neoforge.network.ReviveNetwork
import org.ian.revivemod.neoforge.network.ServerAdminControlHandlers
import org.ian.revivemod.neoforge.network.SyncDebugPosePayload
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.ian.revivemod.neoforge.rescue.GuardianRescueService
import org.ian.revivemod.neoforge.revive.ServerReviveService
import org.ian.revivemod.neoforge.trauma.TraumaAttributeHandler
import java.util.Locale
import kotlin.math.abs

/**
 * Admin & debug command suite for testing the downed state machine, physics, rolling, and config in-game:
 * - `/revive status [player]`
 * - `/revive setstage <alive|light|medium|severe> [player]`
 * - `/revive posture <supine|prone> [player]`
 * - `/revive reset [player]`
 * - `/revive config [show|<key> <value>]`
 */
object ReviveCommands {

    private val STAGE_SUGGESTIONS: SuggestionProvider<CommandSourceStack> = SuggestionProvider { _, builder ->
        SharedSuggestionProvider.suggest(DownedStage.entries.map { it.serializedName }, builder)
    }

    private val INITIAL_STAGE_SUGGESTIONS: SuggestionProvider<CommandSourceStack> = SuggestionProvider { _, builder ->
        SharedSuggestionProvider.suggest(DownedStage.DOWNED_STAGES.map { it.serializedName }, builder)
    }

    private val POSTURE_SUGGESTIONS: SuggestionProvider<CommandSourceStack> = SuggestionProvider { _, builder ->
        SharedSuggestionProvider.suggest(DownedPosture.entries.map { it.serializedName }, builder)
    }

    private val DEBUG_POSE_SUGGESTIONS: SuggestionProvider<CommandSourceStack> = SuggestionProvider { _, builder ->
        SharedSuggestionProvider.suggest(
            listOf("supine", "prone", "cramped", "half_kneeling", "fall_supine", "fall_prone", "hand_pull", "side_arm_lift", "heavy", "shoulder", "dual", "crouch_reach", "clear"),
            builder
        )
    }

    private val DEBUG_ROLE_SUGGESTIONS: SuggestionProvider<CommandSourceStack> = SuggestionProvider { _, builder ->
        SharedSuggestionProvider.suggest(listOf("target", "helper"), builder)
    }

    private val TRAUMA_SEVERITY_SUGGESTIONS: SuggestionProvider<CommandSourceStack> = SuggestionProvider { _, builder ->
        SharedSuggestionProvider.suggest(listOf("light", "medium", "severe"), builder)
    }

    private val BODY_REGION_SUGGESTIONS: SuggestionProvider<CommandSourceStack> = SuggestionProvider { _, builder ->
        SharedSuggestionProvider.suggest(BodyRegion.entries.map { it.serializedName }, builder)
    }

    private val DAMAGE_CAUSE_SUGGESTIONS: SuggestionProvider<CommandSourceStack> = SuggestionProvider { _, builder ->
        SharedSuggestionProvider.suggest(DamageCategory.entries.map { it.serializedName }, builder)
    }

    private val CLEANUP_SCOPE_SUGGESTIONS: SuggestionProvider<CommandSourceStack> = SuggestionProvider { _, builder ->
        SharedSuggestionProvider.suggest(listOf("offline", "corpses", "all"), builder)
    }

    fun register(event: RegisterCommandsEvent) {
        registerDispatcher(event.dispatcher)
    }

    private fun registerDispatcher(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("revivemod")
                // /revivemod status [gui | <player> [gui]] — self status open to ALL players; other targets require OP 2
                .then(
                    Commands.literal("status")
                        .executes { ctx -> showStatus(ctx, ctx.source.playerOrException, openGui = false) }
                        .then(
                            Commands.literal("gui")
                                .executes { ctx -> showStatus(ctx, ctx.source.playerOrException, openGui = true) }
                        )
                        .then(
                            Commands.argument("target", EntityArgument.player())
                                .requires { it.hasPermission(2) }
                                .executes { ctx -> showStatus(ctx, EntityArgument.getPlayer(ctx, "target"), openGui = false) }
                                .then(
                                    Commands.literal("gui")
                                        .executes { ctx -> showStatus(ctx, EntityArgument.getPlayer(ctx, "target"), openGui = true) }
                                )
                        )
                )
                // /revivemod admin inspect [player]
                .then(
                    Commands.literal("admin")
                        .requires { it.hasPermission(2) }
                        .then(
                            Commands.literal("inspect")
                                .executes { ctx -> adminInspect(ctx, null) }
                                .then(
                                    Commands.argument("target", EntityArgument.player())
                                        .executes { ctx -> adminInspect(ctx, EntityArgument.getPlayer(ctx, "target")) }
                                )
                        )
                )
                // /revivemod sendhelp <targetPlayer> [skinNick]
                .then(
                    Commands.literal("sendhelp")
                        .requires { it.hasPermission(2) }
                        .then(
                            Commands.argument("target", EntityArgument.player())
                                .executes { ctx -> sendHelpCommand(ctx, EntityArgument.getPlayer(ctx, "target"), null) }
                                .then(
                                    Commands.argument("skinNick", StringArgumentType.word())
                                        .executes { ctx ->
                                            sendHelpCommand(
                                                ctx,
                                                EntityArgument.getPlayer(ctx, "target"),
                                                StringArgumentType.getString(ctx, "skinNick")
                                            )
                                        }
                                )
                        )
                )
                // /revivemod cleanup <offline|corpses|all> [radius]
                .then(
                    Commands.literal("cleanup")
                        .requires { it.hasPermission(2) }
                        .then(
                            Commands.argument("scope", StringArgumentType.word())
                                .suggests(CLEANUP_SCOPE_SUGGESTIONS)
                                .executes { ctx -> cleanupEntitiesCommand(ctx, StringArgumentType.getString(ctx, "scope"), null) }
                                .then(
                                    Commands.argument("radius", DoubleArgumentType.doubleArg(1.0, 10000.0))
                                        .executes { ctx ->
                                            cleanupEntitiesCommand(
                                                ctx,
                                                StringArgumentType.getString(ctx, "scope"),
                                                DoubleArgumentType.getDouble(ctx, "radius")
                                            )
                                        }
                                )
                        )
                )
                // /revivemod stage <player> <alive|light|medium|severe>
                .then(
                    Commands.literal("stage")
                        .requires { it.hasPermission(2) }
                        .then(
                            Commands.argument("target", EntityArgument.player())
                                .then(
                                    Commands.argument("stage", StringArgumentType.word())
                                        .suggests(STAGE_SUGGESTIONS)
                                        .executes { ctx ->
                                            setStage(ctx, EntityArgument.getPlayer(ctx, "target"), StringArgumentType.getString(ctx, "stage"))
                                        }
                                )
                        )
                )
                // /revivemod setstage <stage> [player]
                .then(
                    Commands.literal("setstage")
                        .requires { it.hasPermission(2) }
                        .then(
                            Commands.argument("stage", StringArgumentType.word())
                                .suggests(STAGE_SUGGESTIONS)
                                .executes { ctx ->
                                    setStage(ctx, ctx.source.playerOrException, StringArgumentType.getString(ctx, "stage"))
                                }
                                .then(
                                    Commands.argument("target", EntityArgument.player())
                                        .executes { ctx ->
                                            setStage(
                                                ctx,
                                                EntityArgument.getPlayer(ctx, "target"),
                                                StringArgumentType.getString(ctx, "stage")
                                            )
                                        }
                                )
                        )
                )
                // /revivemod posture <supine|prone|...> [player]
                .then(
                    Commands.literal("posture")
                        .requires { it.hasPermission(2) }
                        .then(
                            Commands.argument("posture", StringArgumentType.word())
                                .suggests(POSTURE_SUGGESTIONS)
                                .executes { ctx ->
                                    setPosture(ctx, ctx.source.playerOrException, StringArgumentType.getString(ctx, "posture"))
                                }
                                .then(
                                    Commands.argument("target", EntityArgument.player())
                                        .executes { ctx ->
                                            setPosture(
                                                ctx,
                                                EntityArgument.getPlayer(ctx, "target"),
                                                StringArgumentType.getString(ctx, "posture")
                                            )
                                        }
                                )
                        )
                )
                // /revivemod reset [player]
                .then(
                    Commands.literal("reset")
                        .requires { it.hasPermission(2) }
                        .executes { ctx -> resetPlayer(ctx, ctx.source.playerOrException) }
                        .then(
                            Commands.argument("target", EntityArgument.player())
                                .executes { ctx -> resetPlayer(ctx, EntityArgument.getPlayer(ctx, "target")) }
                        )
                )
                // /revivemod config ...
                .then(buildConfigCommand().requires { it.hasPermission(2) })
                // /revivemod trauma ...
                .then(buildTraumaCommand().requires { it.hasPermission(2) })
                // /revivemod corpse ...
                .then(buildCorpseCommand().requires { it.hasPermission(2) })
                // /revivemod debug ...
                .then(buildDebugCommand().requires { it.hasPermission(2) })
        )
    }

    private fun adminInspect(ctx: CommandContext<CommandSourceStack>, explicitTarget: ServerPlayer?): Int {
        val admin = ctx.source.playerOrException
        if (explicitTarget != null) {
            ServerAdminControlHandlers.sendAdminDownedGuiTo(admin, explicitTarget)
            return Command.SINGLE_SUCCESS
        }
        val aimed = RpSceneClipboardItem.findAimedInspectableEntity(admin, 10.0)
        when (aimed) {
            is PlayerCorpseEntity -> ServerAdminControlHandlers.sendAdminCorpseGuiTo(admin, aimed)
            is OfflineDownedEntity -> ServerAdminControlHandlers.sendAdminDownedGuiTo(admin, aimed)
            is ServerPlayer -> ServerAdminControlHandlers.sendAdminDownedGuiTo(admin, aimed)
            else -> ServerAdminControlHandlers.sendAdminDownedGuiTo(admin, admin)
        }
        return Command.SINGLE_SUCCESS
    }

    private fun sendHelpCommand(
        ctx: CommandContext<CommandSourceStack>,
        target: ServerPlayer,
        skinNick: String?
    ): Int {
        if (!target.getReviveState().isDowned) {
            ctx.source.sendFailure(Component.translatable("revivemod.command.sendhelp.not_downed", target.displayName))
            return 0
        }
        val guardian = GuardianRescueService.spawnGuardianFor(target, skinNick = skinNick, showNametag = !skinNick.isNullOrBlank())
        if (guardian == null) {
            ctx.source.sendFailure(Component.translatable("revivemod.command.sendhelp.failed", target.displayName))
            return 0
        }
        val label = skinNick?.takeIf { it.isNotBlank() } ?: "Guardian"
        ctx.source.sendSuccess(
            { Component.translatable("revivemod.command.sendhelp.success", label, target.displayName) },
            true
        )
        return Command.SINGLE_SUCCESS
    }

    private fun cleanupEntitiesCommand(
        ctx: CommandContext<CommandSourceStack>,
        rawScope: String,
        radius: Double?
    ): Int {
        val scope = rawScope.lowercase(Locale.ROOT)
        if (scope !in setOf("offline", "corpses", "all")) {
            ctx.source.sendFailure(Component.literal("Invalid scope '$rawScope'. Valid: offline, corpses, all."))
            return 0
        }
        val level = ctx.source.level
        val origin = ctx.source.position
        val radiusSq = radius?.let { it * it }

        val toKill = mutableListOf<net.minecraft.world.entity.Entity>()
        for (entity in level.allEntities) {
            if (!entity.isAlive || entity.isRemoved) continue
            val matches = when (scope) {
                "offline" -> entity is OfflineDownedEntity
                "corpses" -> entity is PlayerCorpseEntity
                else -> entity is OfflineDownedEntity || entity is PlayerCorpseEntity || entity is GuardianRescuerEntity
            }
            if (!matches) continue
            if (radiusSq != null && entity.distanceToSqr(origin) > radiusSq) continue
            toKill.add(entity)
        }
        for (e in toKill) {
            e.kill()
        }
        ctx.source.sendSuccess(
            { Component.translatable("revivemod.command.cleanup.success", toKill.size, scope) },
            true
        )
        return Command.SINGLE_SUCCESS
    }

    private val STAGED_POSTURE_SUGGESTIONS: SuggestionProvider<CommandSourceStack> = SuggestionProvider { _, builder ->
        SharedSuggestionProvider.suggest(listOf("supine", "prone", "cramped"), builder)
    }

    private fun buildCorpseCommand() = Commands.literal("corpse")
        .then(
            Commands.literal("resurrect")
                .then(
                    Commands.argument("target", EntityArgument.player())
                        .executes { ctx ->
                            resurrectFromCorpseCommand(ctx, EntityArgument.getPlayer(ctx, "target"), force = false)
                        }
                        .then(
                            Commands.argument("force", BoolArgumentType.bool())
                                .executes { ctx ->
                                    resurrectFromCorpseCommand(
                                        ctx,
                                        EntityArgument.getPlayer(ctx, "target"),
                                        BoolArgumentType.getBool(ctx, "force")
                                    )
                                }
                        )
                )
        )
        .then(
            Commands.literal("spawnstaged")
                .then(
                    Commands.argument("name", StringArgumentType.word())
                        .then(
                            Commands.argument("posture", StringArgumentType.word())
                                .suggests(STAGED_POSTURE_SUGGESTIONS)
                                .executes { ctx ->
                                    spawnStagedCorpseCommand(
                                        ctx,
                                        StringArgumentType.getString(ctx, "name"),
                                        StringArgumentType.getString(ctx, "posture"),
                                        0.0
                                    )
                                }
                                .then(
                                    Commands.argument("decomposition", DoubleArgumentType.doubleArg(0.0, 1.0))
                                        .executes { ctx ->
                                            spawnStagedCorpseCommand(
                                                ctx,
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "posture"),
                                                DoubleArgumentType.getDouble(ctx, "decomposition")
                                            )
                                        }
                                )
                        )
                )
        )

    private fun spawnStagedCorpseCommand(
        ctx: CommandContext<CommandSourceStack>,
        name: String,
        postureRaw: String,
        decomposition: Double
    ): Int {
        val posture = when (postureRaw.lowercase(Locale.ROOT)) {
            "supine" -> DownedPosture.SUPINE
            "prone" -> DownedPosture.PRONE
            "cramped" -> DownedPosture.CRAMPED
            else -> {
                ctx.source.sendFailure(Component.literal("Invalid posture '$postureRaw'. Expected: supine, prone, cramped."))
                return 0
            }
        }
        val level = ctx.source.level
        val pos = ctx.source.position
        val yaw = ctx.source.rotation.y.toDouble()
        val corpse = ReviveCorpseSceneApi.spawnStagedCorpse(
            level = level,
            pos = pos,
            spec = StagedCorpseSpec(
                victimName = name,
                posture = posture,
                bodyYaw = yaw,
                decompositionProgress = decomposition,
                freezeDecomposition = true,
                preventDespawn = true
            )
        )
        val pct = (decomposition.coerceIn(0.0, 1.0) * 100.0).toInt()
        ctx.source.sendSuccess(
            {
                Component.translatable(
                    "revivemod.command.staged_corpse.success",
                    corpse.ownerName,
                    posture.serializedName,
                    pct
                )
            },
            true
        )
        return Command.SINGLE_SUCCESS
    }

    private fun resurrectFromCorpseCommand(
        ctx: CommandContext<CommandSourceStack>,
        target: ServerPlayer,
        force: Boolean
    ): Int {
        // 1. Prefer a corpse the executor is looking directly at (within 8 blocks)
        val executor = ctx.source.entity as? ServerPlayer
        var corpse: PlayerCorpseEntity? = null
        if (executor != null) {
            val eye = executor.eyePosition
            val look = executor.lookAngle
            val searchBox = executor.boundingBox.expandTowards(look.scale(8.0)).inflate(1.2)
            corpse = executor.serverLevel()
                .getEntitiesOfClass(PlayerCorpseEntity::class.java, searchBox) { it.isAlive && !it.isDissolving && !it.isDiscarding }
                .filter { it.boundingBox.inflate(0.35).clip(eye, eye.add(look.scale(8.0))).isPresent }
                .minByOrNull { it.distanceToSqr(eye) }
        }
        // 2. Fallback to the most recent live loaded corpse belonging to `target`
        if (corpse == null) {
            corpse = ServerCorpseService.findMostRecentLoadedCorpseFor(target.uuid)
        }
        if (corpse == null) {
            ctx.source.sendFailure(Component.translatable("revivemod.command.resurrect.no_corpse", target.displayName))
            return 0
        }

        val outcome = ReviveCorpseApi.resurrectPlayerFromCorpse(corpse, target, force = force, executor = executor)
        return when (outcome.status) {
            ResurrectionStatus.SUCCESS -> {
                ctx.source.sendSuccess(
                    {
                        Component.translatable(
                            "revivemod.command.resurrect.success",
                            target.displayName,
                            outcome.stageEntered.name,
                            outcome.restoredItemsCount,
                            outcome.relocatedItemsCount
                        )
                    },
                    true
                )
                Command.SINGLE_SUCCESS
            }

            ResurrectionStatus.NOT_SPECTATOR -> {
                ctx.source.sendFailure(Component.translatable("revivemod.command.resurrect.not_spectator", target.displayName))
                0
            }

            ResurrectionStatus.TOO_DECOMPOSED -> {
                ctx.source.sendFailure(Component.translatable("revivemod.command.resurrect.too_decomposed", target.displayName))
                0
            }

            ResurrectionStatus.CORPSE_INVALID -> {
                ctx.source.sendFailure(Component.translatable("revivemod.command.resurrect.no_corpse", target.displayName))
                0
            }

            ResurrectionStatus.CANCELED_BY_EVENT -> {
                ctx.source.sendFailure(Component.translatable("revivemod.command.resurrect.canceled", target.displayName))
                0
            }
        }
    }

    private fun buildDebugCommand() = Commands.literal("debug")
        // /revive debug pose <supine|prone|hand_pull|shoulder|dual|clear> [progress 0..1] [target|helper]
        .then(
            Commands.literal("pose")
                .then(
                    Commands.literal("clear")
                        .executes { ctx ->
                            val player = ctx.source.playerOrException
                            ReviveNetwork.syncDebugPoseToTrackingAndSelf(
                                player,
                                SyncDebugPosePayload(player.id, false, "clear", 0f, false)
                            )
                            ctx.source.sendSuccess({ Component.literal("[ReviveMod] Cleared debug pose preview.") }, false)
                            Command.SINGLE_SUCCESS
                        }
                )
                .then(
                    Commands.argument("pose", StringArgumentType.word())
                        .suggests(DEBUG_POSE_SUGGESTIONS)
                        .executes { ctx ->
                            applyDebugPose(ctx, StringArgumentType.getString(ctx, "pose"), 0.5f, false)
                        }
                        .then(
                            Commands.argument("progress", FloatArgumentType.floatArg(0f, 1f))
                                .executes { ctx ->
                                    applyDebugPose(
                                        ctx,
                                        StringArgumentType.getString(ctx, "pose"),
                                        FloatArgumentType.getFloat(ctx, "progress"),
                                        false
                                    )
                                }
                                .then(
                                    Commands.argument("role", StringArgumentType.word())
                                        .suggests(DEBUG_ROLE_SUGGESTIONS)
                                        .executes { ctx ->
                                            val role = StringArgumentType.getString(ctx, "role")
                                            applyDebugPose(
                                                ctx,
                                                StringArgumentType.getString(ctx, "pose"),
                                                FloatArgumentType.getFloat(ctx, "progress"),
                                                role.equals("helper", ignoreCase = true)
                                            )
                                        }
                                )
                        )
                )
        )
        // /revive debug simrevive <helpers 1..2>
        .then(
            Commands.literal("simrevive")
                .then(
                    Commands.argument("helpers", IntegerArgumentType.integer(1, 2))
                        .executes { ctx ->
                            val player = ctx.source.playerOrException
                            val helpers = IntegerArgumentType.getInteger(ctx, "helpers")
                            val session = ServerReviveService.startSimulatedRevive(player, helpers)
                            if (session == null) {
                                ctx.source.sendFailure(
                                    Component.literal("Player must be downed first. Use `/revive setstage light` (or medium/severe) before `/revive debug simrevive`.")
                                )
                                return@executes 0
                            }
                            ctx.source.sendSuccess(
                                {
                                    Component.literal(
                                        "[ReviveMod] Started simulated revive on ${player.gameProfile.name} " +
                                            "(helpers=$helpers, anim=${session.animationType.name})."
                                    )
                                },
                                true
                            )
                            Command.SINGLE_SUCCESS
                        }
                )
        )

    private fun applyDebugPose(
        ctx: CommandContext<CommandSourceStack>,
        rawPose: String,
        progress: Float,
        helperRole: Boolean
    ): Int {
        val player = ctx.source.playerOrException
        val normalized = rawPose.lowercase(Locale.ROOT)
        if (normalized == "clear" || normalized == "off" || normalized == "none") {
            ReviveNetwork.syncDebugPoseToTrackingAndSelf(
                player,
                SyncDebugPosePayload(player.id, false, "clear", 0f, false)
            )
            ctx.source.sendSuccess({ Component.literal("[ReviveMod] Cleared debug pose preview.") }, false)
            return Command.SINGLE_SUCCESS
        }

        val valid = setOf(
            "supine", "prone", "cramped", "half_kneeling", "fall_supine", "fall_prone",
            "fall_left", "fall_right", "fall_sprint", "fall_crouch", "fall_elytra", "corpse_carry",
            "hand_pull", "side_arm_lift", "side",
            "heavy", "heavy_two_hand_lift", "shoulder", "shoulder_support",
            "dual", "dual_assist", "crouch_reach"
        )
        if (normalized !in valid) {
            ctx.source.sendFailure(
                Component.literal("Invalid debug pose '$rawPose'. Valid: supine, prone, cramped, half_kneeling, fall_supine, fall_prone, hand_pull, side_arm_lift, heavy, shoulder, dual, crouch_reach, clear.")
            )
            return 0
        }

        val payload = SyncDebugPosePayload(
            entityId = player.id,
            active = true,
            poseKey = normalized,
            progress = progress.coerceIn(0f, 1f),
            helperRole = helperRole
        )
        ReviveNetwork.syncDebugPoseToTrackingAndSelf(player, payload)

        val roleLabel = if (helperRole) "helper" else "target"
        ctx.source.sendSuccess(
            {
                Component.literal(
                    "[ReviveMod] Debug pose active: pose=$normalized, progress=${String.format(Locale.ROOT, "%.2f", progress)}, role=$roleLabel (use `/revive debug pose clear` to reset)."
                )
            },
            false
        )
        return Command.SINGLE_SUCCESS
    }

    private fun buildConfigCommand() = Commands.literal("config")
        .executes { ctx -> showConfig(ctx) }
        .then(Commands.literal("show").executes { ctx -> showConfig(ctx) })
        .then(
            Commands.literal("gui").executes { ctx ->
                val player = ctx.source.playerOrException
                ReviveNetwork.openConfigGuiForPlayer(player)
                Command.SINGLE_SUCCESS
            }
        )
        .then(boolConfigOption("enabled") { ReviveServerConfig.enabled.set(it) })
        .then(boolConfigOption("lightEnabled") { ReviveServerConfig.lightEnabled.set(it) })
        .then(boolConfigOption("mediumEnabled") { ReviveServerConfig.mediumEnabled.set(it) })
        .then(boolConfigOption("severeEnabled") { ReviveServerConfig.severeEnabled.set(it) })
        .then(
            Commands.literal("initialStage")
                .then(
                    Commands.argument("stage", StringArgumentType.word())
                        .suggests(INITIAL_STAGE_SUGGESTIONS)
                        .executes { ctx ->
                            val raw = StringArgumentType.getString(ctx, "stage")
                            val stage = DownedStage.fromName(raw)
                            if (stage == null || stage == DownedStage.ALIVE) {
                                ctx.source.sendFailure(
                                    Component.literal("Invalid initialStage '$raw'. Expected: light, medium, severe.")
                                )
                                return@executes 0
                            }
                            ReviveServerConfig.initialStage.set(stage)
                            saveAndBroadcastConfig(ctx, "initialStage", stage.name)
                        }
                )
        )
        .then(intConfigOption("lightDurationTicks", 20, 72000) { ReviveServerConfig.lightDurationTicks.set(it) })
        .then(intConfigOption("mediumDurationTicks", 20, 72000) { ReviveServerConfig.mediumDurationTicks.set(it) })
        .then(intConfigOption("severeDurationTicks", 20, 72000) { ReviveServerConfig.severeDurationTicks.set(it) })
        .then(boolConfigOption("canDefendInLight") { ReviveServerConfig.canDefendInLight.set(it) })
        .then(boolConfigOption("allowAttackInLight") { ReviveServerConfig.allowAttackInLight.set(it) })
        .then(boolConfigOption("allowShieldInLight") { ReviveServerConfig.allowShieldInLight.set(it) })
        .then(boolConfigOption("severePunishmentsEnabled") { ReviveServerConfig.severePunishmentsEnabled.set(it) })
        .then(doubleConfigOption("lightSupineSpeed", 0.0, 0.3) { ReviveServerConfig.lightSupineSpeed.set(it) })
        .then(doubleConfigOption("lightProneSpeed", 0.0, 0.3) { ReviveServerConfig.lightProneSpeed.set(it) })
        .then(doubleConfigOption("mediumCrawlSpeed", 0.0, 0.3) { ReviveServerConfig.mediumCrawlSpeed.set(it) })
        .then(intConfigOption("rollDurationTicks", 1, 60) { ReviveServerConfig.rollDurationTicks.set(it) })
        .then(intConfigOption("rollCooldownTicks", 0, 200) { ReviveServerConfig.rollCooldownTicks.set(it) })
        .then(boolConfigOption("allowRollInMedium") { ReviveServerConfig.allowRollInMedium.set(it) })
        .then(intConfigOption("climbDurationTicks", 5, 200) { ReviveServerConfig.climbDurationTicks.set(it) })
        .then(doubleConfigOption("climbCommitThreshold", 0.30, 0.85) { ReviveServerConfig.climbCommitThreshold.set(it) })
        .then(boolConfigOption("allowClimbInMedium") { ReviveServerConfig.allowClimbInMedium.set(it) })
        .then(boolConfigOption("allowClimbInLightProne") { ReviveServerConfig.allowClimbInLightProne.set(it) })
        .then(doubleConfigOption("lightReviveSeconds", 0.5, 60.0) { ReviveServerConfig.lightReviveSeconds.set(it) })
        .then(doubleConfigOption("mediumReviveSeconds", 0.5, 60.0) { ReviveServerConfig.mediumReviveSeconds.set(it) })
        .then(doubleConfigOption("severeReviveSeconds", 0.5, 60.0) { ReviveServerConfig.severeReviveSeconds.set(it) })
        .then(doubleConfigOption("extraHelperSpeedBonus", 0.0, 2.0) { ReviveServerConfig.extraHelperSpeedBonus.set(it) })
        .then(doubleConfigOption("mainHandNormalItemRevivePenalty", 0.0, 1.0) { ReviveServerConfig.mainHandNormalItemRevivePenalty.set(it) })
        .then(doubleConfigOption("mainHandToolRevivePenalty", 0.0, 1.0) { ReviveServerConfig.mainHandToolRevivePenalty.set(it) })
        .then(doubleConfigOption("crampedRevivePenalty", 0.0, 0.9) { ReviveServerConfig.crampedRevivePenalty.set(it) })
        .then(doubleConfigOption("reviveRangeBlocks", 1.0, 6.0) { ReviveServerConfig.reviveRangeBlocks.set(it) })
        .then(boolConfigOption("cancelReviveOnHelperDamage") { ReviveServerConfig.cancelReviveOnHelperDamage.set(it) })
        .then(boolConfigOption("mobsIgnoreLight") { ReviveServerConfig.mobsIgnoreLight.set(it) })
        .then(boolConfigOption("mobsIgnoreMedium") { ReviveServerConfig.mobsIgnoreMedium.set(it) })
        .then(boolConfigOption("mobsIgnoreSevere") { ReviveServerConfig.mobsIgnoreSevere.set(it) })
        .then(boolConfigOption("persistOfflineDownedPlayer") { ReviveServerConfig.persistOfflineDownedPlayer.set(it) })
        .then(doubleConfigOption("backCrawlPulseDistance", 0.1, 2.0) { ReviveServerConfig.backCrawlPulseDistance.set(it) })
        .then(intConfigOption("backCrawlPushTicks", 4, 30) { ReviveServerConfig.backCrawlPushTicks.set(it) })
        .then(intConfigOption("backCrawlPauseTicks", 2, 30) { ReviveServerConfig.backCrawlPauseTicks.set(it) })
        .then(boolConfigOption("enableTraumaSystem") { ReviveServerConfig.enableTraumaSystem.set(it) })
        .then(boolConfigOption("lightTraumaEnabled") { ReviveServerConfig.lightTraumaEnabled.set(it) })
        .then(intConfigOption("lightTraumaMinRepeatedDowns", 1, 10) { ReviveServerConfig.lightTraumaMinRepeatedDowns.set(it) })
        .then(intConfigOption("lightTraumaDurationTicks", 200, 72000) { ReviveServerConfig.lightTraumaDurationTicks.set(it) })
        .then(boolConfigOption("mediumTraumaEnabled") { ReviveServerConfig.mediumTraumaEnabled.set(it) })
        .then(intConfigOption("mediumTraumaDurationTicks", 200, 72000) { ReviveServerConfig.mediumTraumaDurationTicks.set(it) })
        .then(boolConfigOption("severeTraumaEnabled") { ReviveServerConfig.severeTraumaEnabled.set(it) })
        .then(intConfigOption("severeTraumaDurationTicks", 200, 72000) { ReviveServerConfig.severeTraumaDurationTicks.set(it) })
        .then(doubleConfigOption("traumaDebuffMultiplier", 0.0, 3.0) { ReviveServerConfig.traumaDebuffMultiplier.set(it) })
        .then(boolConfigOption("severeRequiresRestOrTreatment") { ReviveServerConfig.severeRequiresRestOrTreatment.set(it) })
        .then(doubleConfigOption("traumaBedRestMultiplier", 1.0, 20.0) { ReviveServerConfig.traumaBedRestMultiplier.set(it) })
        .then(doubleConfigOption("severeNightSleepReduction", 0.0, 1.0) { ReviveServerConfig.severeNightSleepReduction.set(it) })
        .then(doubleConfigOption("treatmentReductionPercent", 0.05, 1.0) { ReviveServerConfig.treatmentReductionPercent.set(it) })
        .then(boolConfigOption("allowDaytimeBedRestForTrauma") { ReviveServerConfig.allowDaytimeBedRestForTrauma.set(it) })
        .then(boolConfigOption("enableGiveUp") { ReviveServerConfig.enableGiveUp.set(it) })
        .then(doubleConfigOption("giveUpLightToMediumSeconds", 0.5, 30.0) { ReviveServerConfig.giveUpLightToMediumSeconds.set(it) })
        .then(doubleConfigOption("giveUpMediumToSevereSeconds", 0.5, 30.0) { ReviveServerConfig.giveUpMediumToSevereSeconds.set(it) })
        .then(doubleConfigOption("giveUpSevereToDeathSeconds", 0.5, 30.0) { ReviveServerConfig.giveUpSevereToDeathSeconds.set(it) })
        .then(doubleConfigOption("giveUpSevereDirectSeconds", 0.5, 30.0) { ReviveServerConfig.giveUpSevereDirectSeconds.set(it) })
        .then(
            Commands.literal("selfReviveQteMode")
                .then(
                    Commands.argument("mode", StringArgumentType.word())
                        .suggests { _, b -> SharedSuggestionProvider.suggest(SelfReviveQteMode.entries.map { it.serializedName }, b) }
                        .executes { ctx ->
                            val raw = StringArgumentType.getString(ctx, "mode")
                            val mode = SelfReviveQteMode.fromName(raw)
                            if (mode == null) {
                                ctx.source.sendFailure(Component.literal("Invalid selfReviveQteMode '$raw'. Valid: singleplayer_only, always, disabled."))
                                return@executes 0
                            }
                            ReviveServerConfig.selfReviveQteMode.set(mode)
                            saveAndBroadcastConfig(ctx, "selfReviveQteMode", mode.serializedName)
                        }
                )
        )
        .then(boolConfigOption("selfReviveQteRequiresNoSevereTrauma") { ReviveServerConfig.selfReviveQteRequiresNoSevereTrauma.set(it) })
        .then(intConfigOption("selfReviveQteStagesCount", 1, 10) { ReviveServerConfig.selfReviveQteStagesCount.set(it) })
        .then(boolConfigOption("selfReviveCancelCountsAsFail") { ReviveServerConfig.selfReviveCancelCountsAsFail.set(it) })
        .then(doubleConfigOption("selfReviveHitForgiveness", 0.0, 0.15) { ReviveServerConfig.selfReviveHitForgiveness.set(it) })
        .then(doubleConfigOption("traumaBaseChance", 0.0, 1.0) { ReviveServerConfig.traumaBaseChance.set(it) })
        .then(doubleConfigOption("traumaDownedReductionMaxCap", 0.0, 0.85) { ReviveServerConfig.traumaDownedReductionMaxCap.set(it) })

    private fun buildTraumaCommand() = Commands.literal("trauma")
        // /revive trauma apply <player> <light|medium|severe> <head|torso|arms|legs> <cause>
        .then(
            Commands.literal("apply")
                .then(
                    Commands.argument("target", EntityArgument.player())
                        .then(
                            Commands.argument("severity", StringArgumentType.word())
                                .suggests(TRAUMA_SEVERITY_SUGGESTIONS)
                                .then(
                                    Commands.argument("region", StringArgumentType.word())
                                        .suggests(BODY_REGION_SUGGESTIONS)
                                        .then(
                                            Commands.argument("cause", StringArgumentType.word())
                                                .suggests(DAMAGE_CAUSE_SUGGESTIONS)
                                                .executes { ctx ->
                                                    applyTraumaCommand(
                                                        ctx = ctx,
                                                        target = EntityArgument.getPlayer(ctx, "target"),
                                                        severityRaw = StringArgumentType.getString(ctx, "severity"),
                                                        regionRaw = StringArgumentType.getString(ctx, "region"),
                                                        causeRaw = StringArgumentType.getString(ctx, "cause")
                                                    )
                                                }
                                        )
                                )
                        )
                )
        )
        // /revive trauma clear [player]
        .then(
            Commands.literal("clear")
                .executes { ctx -> clearTraumaCommand(ctx, ctx.source.playerOrException) }
                .then(
                    Commands.argument("target", EntityArgument.player())
                        .executes { ctx -> clearTraumaCommand(ctx, EntityArgument.getPlayer(ctx, "target")) }
                )
        )

    private fun applyTraumaCommand(
        ctx: CommandContext<CommandSourceStack>,
        target: ServerPlayer,
        severityRaw: String,
        regionRaw: String,
        causeRaw: String
    ): Int {
        val severity = TraumaSeverity.fromName(severityRaw)
        if (severity == null || severity == TraumaSeverity.NONE) {
            ctx.source.sendFailure(Component.literal("Invalid trauma severity '$severityRaw'. Valid: light, medium, severe."))
            return 0
        }
        val region = BodyRegion.fromName(regionRaw)
        if (region == null) {
            ctx.source.sendFailure(Component.literal("Invalid body region '$regionRaw'. Valid: head, torso, left_arm, right_arm, left_leg, right_leg."))
            return 0
        }
        val cause = DamageCategory.fromName(causeRaw)
        if (cause == null) {
            ctx.source.sendFailure(Component.literal("Invalid cause '$causeRaw'. Valid: physical, poison, fire, fall, explosion, magic, other."))
            return 0
        }

        val config = ReviveServerConfig.toConfigData()
        val duration = when (severity) {
            TraumaSeverity.LIGHT -> config.lightTraumaDurationTicks
            TraumaSeverity.MEDIUM -> config.mediumTraumaDurationTicks
            TraumaSeverity.SEVERE -> config.severeTraumaDurationTicks
            TraumaSeverity.NONE -> 0
        }
        val def = TraumaRegistry.resolveForCause(cause, region, isEscalatedSevere = severity == TraumaSeverity.SEVERE)
        val state = target.getReviveState()
        val nextTraumas = state.resolvedActiveTraumas().addOrStack(
            definitionId = def.id,
            severity = severity,
            region = region,
            cause = cause,
            durationTicks = duration,
            config = config
        )
        val updated = state.copy(
            activeTraumas = nextTraumas,
            trauma = nextTraumas.toPrimaryTraumaState()
        )
        target.setReviveState(updated)
        TraumaAttributeHandler.syncPlayerActiveTraumas(target, nextTraumas, config)
        ReviveNetwork.syncToTrackingAndSelf(target, updated)

        ctx.source.sendSuccess(
            {
                Component.literal(
                    "[ReviveMod] Applied/stacked ${def.id} (${severity.name}, ${region.name}, cause=${cause.name}, total=${nextTraumas.size}) to ${target.gameProfile.name}."
                )
            },
            true
        )
        return Command.SINGLE_SUCCESS
    }

    private fun clearTraumaCommand(ctx: CommandContext<CommandSourceStack>, target: ServerPlayer): Int {
        val updated = target.getReviveState().copy(activeTraumas = ActiveTraumas.EMPTY, trauma = TraumaState.NONE)
        target.setReviveState(updated)
        TraumaAttributeHandler.clearAll(target)
        ReviveNetwork.syncToTrackingAndSelf(target, updated)
        ctx.source.sendSuccess(
            { Component.literal("[ReviveMod] Cleared all active traumas for ${target.gameProfile.name}.") },
            true
        )
        return Command.SINGLE_SUCCESS
    }

    private fun boolConfigOption(name: String, setter: (Boolean) -> Unit) =
        Commands.literal(name)
            .then(
                Commands.argument("value", BoolArgumentType.bool())
                    .executes { ctx ->
                        val value = BoolArgumentType.getBool(ctx, "value")
                        setter(value)
                        saveAndBroadcastConfig(ctx, name, value.toString())
                    }
            )

    private fun intConfigOption(name: String, min: Int, max: Int, setter: (Int) -> Unit) =
        Commands.literal(name)
            .then(
                Commands.argument("value", IntegerArgumentType.integer(min, max))
                    .executes { ctx ->
                        val value = IntegerArgumentType.getInteger(ctx, "value")
                        setter(value)
                        saveAndBroadcastConfig(ctx, name, value.toString())
                    }
            )

    private fun doubleConfigOption(name: String, min: Double, max: Double, setter: (Double) -> Unit) =
        Commands.literal(name)
            .then(
                Commands.argument("value", DoubleArgumentType.doubleArg(min, max))
                    .executes { ctx ->
                        val value = DoubleArgumentType.getDouble(ctx, "value")
                        setter(value)
                        saveAndBroadcastConfig(ctx, name, value.toString())
                    }
            )

    private fun saveAndBroadcastConfig(ctx: CommandContext<CommandSourceStack>, key: String, value: String): Int {
        ReviveServerConfig.save()
        ReviveNetwork.broadcastConfigToAll(ReviveServerConfig.toConfigData())
        ctx.source.sendSuccess({ Component.literal("[ReviveMod] $key = $value") }, true)
        return Command.SINGLE_SUCCESS
    }

    private fun showStatus(ctx: CommandContext<CommandSourceStack>, target: ServerPlayer, openGui: Boolean): Int {
        if (openGui) {
            val viewer = ctx.source.playerOrException
            ServerAdminControlHandlers.sendStatusGuiTo(viewer, target)
            return Command.SINGLE_SUCCESS
        }

        val state = target.getReviveState()
        val remainingSec = String.format(Locale.ROOT, "%.1f", state.remainingStageTicks / 20.0)
        val maxSec = String.format(Locale.ROOT, "%.1f", state.maxStageTicks / 20.0)
        val stageColor = when (state.stage) {
            DownedStage.ALIVE -> ChatFormatting.GREEN
            DownedStage.LIGHT -> ChatFormatting.YELLOW
            DownedStage.MEDIUM -> ChatFormatting.GOLD
            DownedStage.SEVERE -> ChatFormatting.RED
        }
        val stageComp = Component.translatable("revivemod.stage.${state.stage.serializedName}")
            .withStyle(stageColor, ChatFormatting.BOLD)
        val postureComp = Component.translatable("revivemod.posture.${state.posture.serializedName}")
            .withStyle(ChatFormatting.AQUA)

        val root = Component.empty()
        // Header with clickable [Open Panel] button!
        val panelCmd = if (ctx.source.entity == target) "/revivemod status gui" else "/revivemod status ${target.gameProfile.name} gui"
        val openGuiBtn = Component.translatable("revivemod.command.status.open_gui_button")
            .withStyle { style ->
                style.withColor(ChatFormatting.GREEN)
                    .withBold(true)
                    .withClickEvent(ClickEvent(ClickEvent.Action.RUN_COMMAND, panelCmd))
                    .withHoverEvent(
                        HoverEvent(
                            HoverEvent.Action.SHOW_TEXT,
                            Component.translatable("revivemod.command.status.open_gui_hover")
                        )
                    )
            }

        root.append(Component.literal("━━ ").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.translatable("revivemod.command.status.header", target.gameProfile.name).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
            .append(Component.literal(" ━━ ").withStyle(ChatFormatting.DARK_GRAY))
            .append(openGuiBtn)

        // Stage & Posture line
        root.append(Component.literal("\n"))
            .append(Component.translatable("revivemod.command.status.stage_label").withStyle(ChatFormatting.GRAY))
            .append(Component.literal(" "))
            .append(stageComp)
            .append(Component.literal("  │  ").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.translatable("revivemod.command.status.posture_label").withStyle(ChatFormatting.GRAY))
            .append(Component.literal(" "))
            .append(postureComp)

        // Timer line (with FROZEN or slowdown badge!)
        if (state.isDowned) {
            root.append(Component.literal("\n"))
                .append(Component.translatable("revivemod.command.status.timer_label").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(" ${remainingSec}s / ${maxSec}s ").withStyle(ChatFormatting.WHITE))
            if (state.timerFrozen) {
                root.append(Component.translatable("revivemod.command.status.timer_frozen").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
            } else if (state.activeTimerReduction > 0.01) {
                val pct = (state.activeTimerReduction * 100.0).toInt()
                root.append(Component.literal("(-$pct%)").withStyle(ChatFormatting.GREEN))
            }
        }

        // Active Traumas grouped cleanly by body part
        val activeList = state.resolvedActiveTraumas()
        root.append(Component.literal("\n"))
            .append(Component.translatable("revivemod.command.status.traumas_label").withStyle(ChatFormatting.GRAY))
        if (activeList.isEmpty) {
            root.append(Component.literal(" "))
                .append(Component.translatable("revivemod.command.status.traumas_none").withStyle(ChatFormatting.GREEN))
        } else {
            for (entry in activeList.entries) {
                val sevColor = when (entry.severity) {
                    TraumaSeverity.SEVERE -> ChatFormatting.RED
                    TraumaSeverity.MEDIUM -> ChatFormatting.GOLD
                    TraumaSeverity.LIGHT -> ChatFormatting.YELLOW
                    TraumaSeverity.NONE -> ChatFormatting.GRAY
                }
                val remSec = (entry.remainingRecoveryTicks / 20).coerceAtLeast(0)
                val stackStr = if (entry.stacks > 1) " x${entry.stacks}" else ""
                root.append(Component.literal("\n  • ").withStyle(ChatFormatting.DARK_GRAY))
                    .append(Component.translatable(entry.definition.displayNameKey).withStyle(sevColor, ChatFormatting.BOLD))
                    .append(Component.literal("$stackStr ").withStyle(sevColor))
                    .append(Component.literal("[").withStyle(ChatFormatting.DARK_GRAY))
                    .append(Component.translatable("revivemod.region.${entry.region.serializedName}").withStyle(ChatFormatting.WHITE))
                    .append(Component.literal("] ").withStyle(ChatFormatting.DARK_GRAY))
                    .append(Component.literal("${remSec}s").withStyle(ChatFormatting.GRAY))
            }
        }

        // Modified Revive Attributes
        val attrChecks = listOf(
            Triple("attribute.revivemod.downed_duration_multiplier", target.getAttributeValue(ReviveAttributes.DOWNED_DURATION_MULTIPLIER), 1.0),
            Triple("attribute.revivemod.downed_timer_resistance", target.getAttributeValue(ReviveAttributes.DOWNED_TIMER_RESISTANCE), 0.0),
            Triple("attribute.revivemod.revive_speed_multiplier", target.getAttributeValue(ReviveAttributes.REVIVE_SPEED_MULTIPLIER), 1.0),
            Triple("attribute.revivemod.revived_speed_multiplier", target.getAttributeValue(ReviveAttributes.REVIVED_SPEED_MULTIPLIER), 1.0),
            Triple("attribute.revivemod.trauma_duration_multiplier", target.getAttributeValue(ReviveAttributes.TRAUMA_DURATION_MULTIPLIER), 1.0),
            Triple("attribute.revivemod.trauma_resistance", target.getAttributeValue(ReviveAttributes.TRAUMA_RESISTANCE), 0.0),
            Triple("attribute.revivemod.body_weight", target.getAttributeValue(ReviveAttributes.BODY_WEIGHT), 1.0)
        )
        val modifiedAttrs = attrChecks.filter { (_, v, def) -> abs(v - def) > 0.005 }
        if (modifiedAttrs.isNotEmpty()) {
            root.append(Component.literal("\n"))
                .append(Component.translatable("revivemod.command.status.attributes_label").withStyle(ChatFormatting.GRAY))
            for ((langKey, v, _) in modifiedAttrs) {
                root.append(Component.literal("\n  • ").withStyle(ChatFormatting.DARK_GRAY))
                    .append(Component.translatable(langKey).withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(": ").withStyle(ChatFormatting.DARK_GRAY))
                    .append(Component.literal(String.format(Locale.ROOT, "%.2f", v)).withStyle(ChatFormatting.AQUA))
            }
        }

        ctx.source.sendSuccess({ root }, false)
        return Command.SINGLE_SUCCESS
    }

    private fun setStage(ctx: CommandContext<CommandSourceStack>, target: ServerPlayer, stageName: String): Int {
        val stage = DownedStage.fromName(stageName)
        if (stage == null) {
            ctx.source.sendFailure(
                Component.literal("Invalid stage '$stageName'. Valid values: alive, light, medium, severe.")
            )
            return 0
        }

        val config = ReviveServerConfig.toConfigData()
        val gameTime = target.serverLevel().gameTime
        val result = DownedStateMachine.forceStage(
            state = target.getReviveState(),
            targetStage = stage,
            currentTick = gameTime,
            config = config,
            bodyYaw = target.yRot.toDouble()
        )

        var finalState = result.state
        if (finalState.isDowned) {
            val fitPosture = DownedPhysicsHelper.resolveFitPostureAndPushOut(target, finalState.posture, finalState.bodyYaw)
            if (fitPosture != finalState.posture) {
                finalState = finalState.copy(posture = fitPosture)
            }
            if (finalState.isCramped) {
                finalState = finalState.copy(
                    canExitCramped = DownedPhysicsHelper.canExitCrampedToProne(target, finalState.bodyYaw),
                    canClimbFromCramped = DownedPhysicsHelper.canClimbAnyDirectionFromCramped(target)
                )
            }
            target.health = config.entryHealthFor(finalState.stage).coerceIn(1.0f, target.maxHealth)
            target.setReviveState(finalState)
            DownedPhysicsHelper.syncPoseAndDimensions(target, true)
            MobAggroHandler.clearNearbyMobAggroIfIgnored(target)
        } else {
            target.setReviveState(finalState)
            ServerReviveService.onPlayerRemovedOrReset(target)
            DownedPhysicsHelper.restoreStandingImmediately(target)
        }
        ReviveNetwork.syncToTrackingAndSelf(target, finalState)

        ctx.source.sendSuccess(
            {
                Component.literal(
                    "[ReviveMod] Set ${target.gameProfile.name} stage -> ${result.state.stage.name} " +
                        "(timer=${result.state.remainingStageTicks}t, bodyYaw=${String.format(Locale.ROOT, "%.1f°", result.state.bodyYaw)}, outcome=${result.outcome.name})"
                )
            },
            true
        )
        return Command.SINGLE_SUCCESS
    }

    private fun setPosture(ctx: CommandContext<CommandSourceStack>, target: ServerPlayer, postureName: String): Int {
        val posture = DownedPosture.fromName(postureName)
        if (posture == null) {
            ctx.source.sendFailure(
                Component.literal("Invalid posture '$postureName'. Valid values: supine, prone, cramped, half_kneeling.")
            )
            return 0
        }

        val result = DownedStateMachine.setPosture(target.getReviveState(), posture)
        target.setReviveState(result.state)
        DownedPhysicsHelper.syncPoseAndDimensions(target, result.state.isDowned)
        ReviveNetwork.syncToTrackingAndSelf(target, result.state)

        ctx.source.sendSuccess(
            { Component.literal("[ReviveMod] Set ${target.gameProfile.name} posture -> ${result.state.posture.name}") },
            true
        )
        return Command.SINGLE_SUCCESS
    }

    private fun resetPlayer(ctx: CommandContext<CommandSourceStack>, target: ServerPlayer): Int {
        val result = DownedStateMachine.reset()
        target.setReviveState(result.state)
        TraumaAttributeHandler.clearAll(target)
        ServerReviveService.onPlayerRemovedOrReset(target)
        DownedPhysicsHelper.restoreStandingImmediately(target)
        ReviveNetwork.syncToTrackingAndSelf(target, result.state)
        ReviveNetwork.syncDebugPoseToTrackingAndSelf(
            target,
            SyncDebugPosePayload(target.id, false, "clear", 0f, false)
        )

        ctx.source.sendSuccess(
            { Component.literal("[ReviveMod] Reset revive, session & trauma state for ${target.gameProfile.name}.") },
            true
        )
        return Command.SINGLE_SUCCESS
    }

    private fun showConfig(ctx: CommandContext<CommandSourceStack>): Int {
        val c = ReviveServerConfig.toConfigData()
        val message = buildString {
            appendLine("=== ReviveMod Server Config ===")
            appendLine("enabled=${c.enabled} | initialStage=${c.initialStage.name} | bypassOnUnblockableKill=${c.bypassOnUnblockableKill}")
            appendLine("stagesEnabled: LIGHT=${c.lightEnabled}, MEDIUM=${c.mediumEnabled}, SEVERE=${c.severeEnabled}")
            appendLine("durations (ticks): LIGHT=${c.lightDurationTicks}, MEDIUM=${c.mediumDurationTicks}, SEVERE=${c.severeDurationTicks}")
            appendLine("combat(LIGHT): canDefend=${c.canDefendInLight}, allowAttack=${c.allowAttackInLight}, allowShield=${c.allowShieldInLight}")
            appendLine("speeds: lightSupine=${c.lightSupineSpeed}, lightProne=${c.lightProneSpeed}, mediumCrawl=${c.mediumCrawlSpeed}")
            appendLine("roll: duration=${c.rollDurationTicks}t, cooldown=${c.rollCooldownTicks}t, allowInMedium=${c.allowRollInMedium}")
            appendLine("climb: duration=${c.climbDurationTicks}t, commit=${(c.climbCommitThreshold * 100.0).toInt()}%, medium=${c.allowClimbInMedium}, lightProne=${c.allowClimbInLightProne}")
            appendLine("backCrawl: dist=${c.backCrawlPulseDistance}, push=${c.backCrawlPushTicks}t, pause=${c.backCrawlPauseTicks}t")
            append("trauma: enabled=${c.enableTraumaSystem}, stages(L=${c.lightTraumaEnabled}[min=${c.lightTraumaMinRepeatedDowns}], M=${c.mediumTraumaEnabled}, S=${c.severeTraumaEnabled}), mult=${c.traumaDebuffMultiplier}, bedMult=${c.traumaBedRestMultiplier}x, dayBed=${c.allowDaytimeBedRestForTrauma}")
        }
        ctx.source.sendSuccess({ Component.literal(message) }, false)
        return Command.SINGLE_SUCCESS
    }
}
