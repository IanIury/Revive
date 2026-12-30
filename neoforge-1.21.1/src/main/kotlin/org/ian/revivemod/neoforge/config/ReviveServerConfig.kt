package org.ian.revivemod.neoforge.config

import net.neoforged.neoforge.common.ModConfigSpec
import org.ian.revivemod.common.config.ArtifactsMode
import org.ian.revivemod.common.config.ChatVisibilityMode
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.config.SelfReviveQteMode
import org.ian.revivemod.common.forensics.ChatAudience
import org.ian.revivemod.common.forensics.ForensicDetailLevel
import org.ian.revivemod.common.model.DownedStage

/**
 * NeoForge SERVER configuration specification, mapped to pure Kotlin [ReviveConfigData].
 */
object ReviveServerConfig {
    private val builder = ModConfigSpec.Builder()

    val enabled: ModConfigSpec.BooleanValue
    val lightEnabled: ModConfigSpec.BooleanValue
    val mediumEnabled: ModConfigSpec.BooleanValue
    val severeEnabled: ModConfigSpec.BooleanValue
    val initialStage: ModConfigSpec.EnumValue<DownedStage>

    val lightDurationTicks: ModConfigSpec.IntValue
    val mediumDurationTicks: ModConfigSpec.IntValue
    val severeDurationTicks: ModConfigSpec.IntValue

    // Stage entry health (Part B1)
    val lightEntryHealth: ModConfigSpec.DoubleValue
    val mediumEntryHealth: ModConfigSpec.DoubleValue
    val severeEntryHealth: ModConfigSpec.DoubleValue

    val canDefendInLight: ModConfigSpec.BooleanValue
    val allowAttackInLight: ModConfigSpec.BooleanValue
    val allowShieldInLight: ModConfigSpec.BooleanValue
    val severePunishmentsEnabled: ModConfigSpec.BooleanValue
    val severeTraumaDurationTicks: ModConfigSpec.IntValue
    // Phase 4: Configurable Trauma system (LIGHT, MEDIUM, SEVERE)
    val enableTraumaSystem: ModConfigSpec.BooleanValue
    val lightTraumaEnabled: ModConfigSpec.BooleanValue
    val lightTraumaMinRepeatedDowns: ModConfigSpec.IntValue
    val lightTraumaDurationTicks: ModConfigSpec.IntValue
    val mediumTraumaEnabled: ModConfigSpec.BooleanValue
    val mediumTraumaDurationTicks: ModConfigSpec.IntValue
    val severeTraumaEnabled: ModConfigSpec.BooleanValue
    val traumaDebuffMultiplier: ModConfigSpec.DoubleValue
    val severeRequiresRestOrTreatment: ModConfigSpec.BooleanValue
    val traumaBedRestMultiplier: ModConfigSpec.DoubleValue
    val severeNightSleepReduction: ModConfigSpec.DoubleValue
    val treatmentReductionPercent: ModConfigSpec.DoubleValue
    val allowDaytimeBedRestForTrauma: ModConfigSpec.BooleanValue
    val maxTraumaDurationTicks: ModConfigSpec.IntValue
    // Phase 4.95: 6-part trauma downed-duration reduction & Luck/Unluck
    val traumaDownedReductionLight: ModConfigSpec.DoubleValue
    val traumaDownedReductionMedium: ModConfigSpec.DoubleValue
    val traumaDownedReductionSevere: ModConfigSpec.DoubleValue
    val traumaDownedReductionMaxCap: ModConfigSpec.DoubleValue
    val traumaBaseChance: ModConfigSpec.DoubleValue
    val luckTraumaChanceReductionPerPoint: ModConfigSpec.DoubleValue
    val luckMinTraumaChance: ModConfigSpec.DoubleValue
    val unluckTraumaChanceIncreasePerPoint: ModConfigSpec.DoubleValue
    val unluckTraumaDurationIncreasePerPoint: ModConfigSpec.DoubleValue
    val unluckTreatmentPenaltyPerPoint: ModConfigSpec.DoubleValue
    val unluckMinTreatmentEffectiveness: ModConfigSpec.DoubleValue
    val luckQteSaveChancePerPoint: ModConfigSpec.DoubleValue
    val luckQteSaveChanceCap: ModConfigSpec.DoubleValue
    val damageLedgerWindowTicks: ModConfigSpec.IntValue
    val lethalGraceTicks: ModConfigSpec.IntValue
    val bypassOnUnblockableKill: ModConfigSpec.BooleanValue

    // Movement, Back Crawl, Roll, Fall & Climb
    val lightSupineSpeed: ModConfigSpec.DoubleValue
    val lightSupineStrafeFactor: ModConfigSpec.DoubleValue
    val lightSupineFeetFactor: ModConfigSpec.DoubleValue
    val backCrawlPulseDistance: ModConfigSpec.DoubleValue
    val backCrawlPushTicks: ModConfigSpec.IntValue
    val backCrawlPauseTicks: ModConfigSpec.IntValue
    val lightProneSpeed: ModConfigSpec.DoubleValue
    val proneSideBackSpeedFactor: ModConfigSpec.DoubleValue
    val mediumCrawlSpeed: ModConfigSpec.DoubleValue
    val rollDurationTicks: ModConfigSpec.IntValue
    val rollCooldownTicks: ModConfigSpec.IntValue
    val allowRollInMedium: ModConfigSpec.BooleanValue
    val fallDurationTicks: ModConfigSpec.IntValue
    val dropBackDurationTicks: ModConfigSpec.IntValue
    val climbDurationTicks: ModConfigSpec.IntValue
    val climbCommitThreshold: ModConfigSpec.DoubleValue
    val allowClimbInMedium: ModConfigSpec.BooleanValue
    val allowClimbInLightProne: ModConfigSpec.BooleanValue

    // Revive sessions & HALF_KNEELING checkpoint
    val lightReviveSeconds: ModConfigSpec.DoubleValue
    val mediumReviveSeconds: ModConfigSpec.DoubleValue
    val severeReviveSeconds: ModConfigSpec.DoubleValue
    val extraHelperSpeedBonus: ModConfigSpec.DoubleValue
    val mainHandNormalItemRevivePenalty: ModConfigSpec.DoubleValue
    val mainHandToolRevivePenalty: ModConfigSpec.DoubleValue
    val crampedRevivePenalty: ModConfigSpec.DoubleValue
    val smallHelpingLargeRevivePenalty: ModConfigSpec.DoubleValue
    val maxReviveHelpers: ModConfigSpec.IntValue
    val reviveRangeBlocks: ModConfigSpec.DoubleValue
    val reviveProgressDecayPerSecond: ModConfigSpec.DoubleValue
    val resetReviveProgressOnCancel: ModConfigSpec.BooleanValue
    val cancelReviveOnHelperDamage: ModConfigSpec.BooleanValue
    val lightReviveHealth: ModConfigSpec.DoubleValue
    val mediumReviveHealth: ModConfigSpec.DoubleValue
    val severeReviveHealth: ModConfigSpec.DoubleValue
    val halfKneelingCheckpointProgress: ModConfigSpec.DoubleValue
    val halfKneelingTimerTicks: ModConfigSpec.IntValue
    val selfStandupSlowFactor: ModConfigSpec.DoubleValue
    val autoSelfStandupInHalfKneeling: ModConfigSpec.BooleanValue

    // Timer survival modifiers (Part B3)
    val stationaryTimerReduction: ModConfigSpec.DoubleValue
    val fullHealthTimerReduction: ModConfigSpec.DoubleValue
    val fullFoodTimerReduction: ModConfigSpec.DoubleValue

    // Relapse vulnerability (Part B4)
    val relapseWindowTicks: ModConfigSpec.IntValue
    val relapseLight2ndFallChance: ModConfigSpec.DoubleValue
    val relapseLight3rdFallChance: ModConfigSpec.DoubleValue
    val relapseLight4thFallChance: ModConfigSpec.DoubleValue
    val relapseLightGuaranteedFallCount: ModConfigSpec.IntValue

    // Chat broadcast visibility & RP forensic privacy (Phase 3.5 / 5.95)
    val chatVisibilityMode: ModConfigSpec.EnumValue<ChatVisibilityMode>
    val chatBroadcastRadiusBlocks: ModConfigSpec.DoubleValue
    val chatDownedAlertsAudience: ModConfigSpec.EnumValue<ChatAudience>
    val chatTimelineHoverAudience: ModConfigSpec.EnumValue<ChatAudience>
    val chatForensicDetailLevel: ModConfigSpec.EnumValue<ForensicDetailLevel>
    val corpseAutopsyDetailLevel: ModConfigSpec.EnumValue<ForensicDetailLevel>

    // Mob aggro rules (Phase 3.8)
    val mobsIgnoreLight: ModConfigSpec.BooleanValue
    val mobsIgnoreMedium: ModConfigSpec.BooleanValue
    val mobsIgnoreSevere: ModConfigSpec.BooleanValue

    // Offline downed body persistence (Phase 3.9)
    val persistOfflineDownedPlayer: ModConfigSpec.BooleanValue

    // Give Up & Self-Revive QTE (Phase 4.9)
    val enableGiveUp: ModConfigSpec.BooleanValue
    val giveUpLightToMediumSeconds: ModConfigSpec.DoubleValue
    val giveUpMediumToSevereSeconds: ModConfigSpec.DoubleValue
    val giveUpSevereToDeathSeconds: ModConfigSpec.DoubleValue
    val giveUpSevereDirectSeconds: ModConfigSpec.DoubleValue
    val selfReviveQteMode: ModConfigSpec.EnumValue<SelfReviveQteMode>
    val selfReviveQteRequiresNoSevereTrauma: ModConfigSpec.BooleanValue
    val selfReviveQteStagesCount: ModConfigSpec.IntValue
    val selfReviveQteFailureTraumaPenalty: ModConfigSpec.IntValue
    val selfReviveCancelCountsAsFail: ModConfigSpec.BooleanValue
    val selfReviveHitForgiveness: ModConfigSpec.DoubleValue
    val selfReviveQteAcceptSpace: ModConfigSpec.BooleanValue

    // Phase 5: Carry system (Princess Carry vs Piggyback)
    val enableCarrySystem: ModConfigSpec.BooleanValue
    val carryPrincessSpeedMultiplier: ModConfigSpec.DoubleValue
    val carryPrincessAllowSprint: ModConfigSpec.BooleanValue
    val carryPrincessTimerMultiplier: ModConfigSpec.DoubleValue
    val carryPiggybackSpeedMultiplier: ModConfigSpec.DoubleValue
    val carryPiggybackAllowAttack: ModConfigSpec.BooleanValue
    val carryAutoSwitchToPrincessOnSevere: ModConfigSpec.BooleanValue
    val dropCarryOnHeavyDamageThreshold: ModConfigSpec.DoubleValue
    val dropLightCarryIntoHalfKneeling: ModConfigSpec.BooleanValue
    val enableCarryStabilize: ModConfigSpec.BooleanValue
    val carryStabilizeTimerMultiplier: ModConfigSpec.DoubleValue
    val carryStabilizeMaxReviveSpeedBonus: ModConfigSpec.DoubleValue
    val enableCoopCarryAssist: ModConfigSpec.BooleanValue
    val coopCarryAssistMaxProgress: ModConfigSpec.DoubleValue
    val princessCarryWideCollision: ModConfigSpec.BooleanValue
    val armorAddsCarryWeight: ModConfigSpec.BooleanValue
    val armorWeightPerPoint: ModConfigSpec.DoubleValue
    val enableCarryThrow: ModConfigSpec.BooleanValue
    val carryThrowBasePower: ModConfigSpec.DoubleValue
    val maxCarryScaleRatio: ModConfigSpec.DoubleValue

    // Phase 5 / 5.8: Native Corpse Entity, MC-Day Decomposition & Anti-Spam
    val enableNativeCorpse: ModConfigSpec.BooleanValue
    val disableNativeCorpseIfCorpseModLoaded: ModConfigSpec.BooleanValue
    val corpseDespawnMinutes: ModConfigSpec.IntValue
    val enableCorpseDecomposition: ModConfigSpec.BooleanValue
    val corpseFullDecompositionMinutes: ModConfigSpec.IntValue
    val corpseDespawnWhenEmpty: ModConfigSpec.BooleanValue
    val corpseWithItemsDespawnDays: ModConfigSpec.DoubleValue
    val corpseFullDecompositionDays: ModConfigSpec.DoubleValue
    val emptyCorpseDespawnAfterSkeletonDays: ModConfigSpec.DoubleValue
    val maxEmptyCorpsesPerPlayer: ModConfigSpec.IntValue
    val corpseDuplicateItemThreshold: ModConfigSpec.IntValue
    val corpseDuplicateCheckGlobal: ModConfigSpec.BooleanValue
    val corpseDissolveDurationTicks: ModConfigSpec.IntValue
    val maxResurrectDecomposition: ModConfigSpec.DoubleValue
    val resurrectInitialStage: ModConfigSpec.EnumValue<DownedStage>

    // Phase 6B: Scale clamping control, Distress Flare, and optional Curios Artifacts
    val clampAnimationScale: ModConfigSpec.BooleanValue
    val minAnimationScale: ModConfigSpec.DoubleValue
    val maxAnimationScale: ModConfigSpec.DoubleValue
    val enableDistressFlare: ModConfigSpec.BooleanValue
    val flareDurationSeconds: ModConfigSpec.IntValue
    val flareMaxHeightBlocks: ModConfigSpec.IntValue
    val flareVisibilityRangeBlocks: ModConfigSpec.DoubleValue
    val flareChatAlertRadius: ModConfigSpec.DoubleValue
    val artifactsMode: ModConfigSpec.EnumValue<ArtifactsMode>

    // Phase 7.5A: Corpse item deposit & downed water swimming / life vest physics
    val allowCorpseItemDeposit: ModConfigSpec.BooleanValue
    val lightProneSwimSpeedFactor: ModConfigSpec.DoubleValue
    val mediumWaterSpeedFactor: ModConfigSpec.DoubleValue
    val severeSupinePartialBuoyancy: ModConfigSpec.BooleanValue
    val autoInflateLifeVestInWater: ModConfigSpec.BooleanValue

    val SPEC: ModConfigSpec

    init {
        builder.push("general")
        enabled = builder.comment("Enables or disables the downed & revive system globally.").define("enabled", true)
        initialStage = builder.comment("Initial downed stage (LIGHT, MEDIUM, or SEVERE).")
            .defineEnum("initialStage", DownedStage.LIGHT, listOf(DownedStage.LIGHT, DownedStage.MEDIUM, DownedStage.SEVERE))
        bypassOnUnblockableKill = builder.comment("If true, /kill or void bypasses downed state.").define("bypassOnUnblockableKill", true)
        lethalGraceTicks = builder.comment("Grace ticks after entering/escalating a stage.").defineInRange("lethalGraceTicks", 10, 0, 200)
        builder.pop()

        builder.push("stages")
        lightEnabled = builder.comment("Enable LIGHT stage.").define("lightEnabled", true)
        mediumEnabled = builder.comment("Enable MEDIUM stage.").define("mediumEnabled", true)
        severeEnabled = builder.comment("Enable SEVERE stage.").define("severeEnabled", true)
        lightDurationTicks = builder.comment("Duration of LIGHT stage in ticks.").defineInRange("lightDurationTicks", 600, 20, 72000)
        mediumDurationTicks = builder.comment("Duration of MEDIUM stage in ticks.").defineInRange("mediumDurationTicks", 900, 20, 72000)
        severeDurationTicks = builder.comment("Duration of SEVERE stage in ticks.").defineInRange("severeDurationTicks", 1200, 20, 72000)
        lightEntryHealth = builder.comment("Health set when entering LIGHT stage (default 6.0 = 3 hearts).").defineInRange("lightEntryHealth", 6.0, 1.0, 20.0)
        mediumEntryHealth = builder.comment("Health set when entering MEDIUM stage (default 6.0 = 3 hearts).").defineInRange("mediumEntryHealth", 6.0, 1.0, 20.0)
        severeEntryHealth = builder.comment("Health set when entering SEVERE stage (default 6.0 = 3 hearts).").defineInRange("severeEntryHealth", 6.0, 1.0, 20.0)
        builder.pop()

        builder.push("gameplay")
        canDefendInLight = builder.comment("Master toggle for defense in LIGHT.").define("canDefendInLight", true)
        allowAttackInLight = builder.comment("Allow attacking in LIGHT.").define("allowAttackInLight", true)
        allowShieldInLight = builder.comment("Allow shield blocking in LIGHT.").define("allowShieldInLight", true)
        severePunishmentsEnabled = builder.comment("Apply TraumaState when revived from SEVERE.").define("severePunishmentsEnabled", true)
        severeTraumaDurationTicks = builder.comment("Base recovery ticks for SEVERE trauma (default 12000 = 600s).").defineInRange("severeTraumaDurationTicks", 12000, 20, 144000)
        damageLedgerWindowTicks = builder.comment("Sliding window in ticks for recent damage tracking.").defineInRange("damageLedgerWindowTicks", 600, 20, 12000)
        builder.pop()

        builder.push("trauma")
        enableTraumaSystem = builder.comment("Master toggle for the post-revive Trauma/Injury system across LIGHT, MEDIUM, and SEVERE.").define("enableTraumaSystem", true)
        lightTraumaEnabled = builder.comment("Enable LIGHT trauma on repeated downs.").define("lightTraumaEnabled", true)
        lightTraumaMinRepeatedDowns = builder.comment("Minimum LIGHT downs within the relapse window before applying LIGHT trauma (default 2; set 1 to apply on first fall).").defineInRange("lightTraumaMinRepeatedDowns", 2, 1, 10)
        lightTraumaDurationTicks = builder.comment("Base recovery duration in ticks for LIGHT trauma (default 1800 = 90s).").defineInRange("lightTraumaDurationTicks", 1800, 20, 72000)
        mediumTraumaEnabled = builder.comment("Enable MEDIUM trauma upon reviving from MEDIUM.").define("mediumTraumaEnabled", true)
        mediumTraumaDurationTicks = builder.comment("Base recovery duration in ticks for MEDIUM trauma (default 4800 = 240s).").defineInRange("mediumTraumaDurationTicks", 4800, 20, 72000)
        severeTraumaEnabled = builder.comment("Enable SEVERE trauma upon reviving from SEVERE.").define("severeTraumaEnabled", true)
        traumaDebuffMultiplier = builder.comment("Global multiplier for trauma attribute debuff strength (default 1.0).").defineInRange("traumaDebuffMultiplier", 1.0, 0.0, 3.0)
        severeRequiresRestOrTreatment = builder.comment("If true, active recovery in SEVERE runs at 0.25x speed so bed rest or treatments are strongly encouraged.").define("severeRequiresRestOrTreatment", false)
        traumaBedRestMultiplier = builder.comment("Recovery speed multiplier while resting in a bed (default 5.0x).").defineInRange("traumaBedRestMultiplier", 5.0, 1.0, 20.0)
        severeNightSleepReduction = builder.comment("Fraction of SEVERE trauma removed by sleeping a full night (0.55 = 55%, 1.0 = full cure in 1 night).").defineInRange("severeNightSleepReduction", 0.55, 0.0, 1.0)
        treatmentReductionPercent = builder.comment("Base recovery reduction per cause-matched treatment (e.g. Milk for POISON = 0.45 / -45%).").defineInRange("treatmentReductionPercent", 0.45, 0.05, 1.0)
        allowDaytimeBedRestForTrauma = builder.comment("Allow injured players to lie down in a bed during daytime to recover faster (without skipping the day).").define("allowDaytimeBedRestForTrauma", true)
        maxTraumaDurationTicks = builder.comment("Maximum stacked recovery duration cap per trauma in ticks (default 24000 = 20 minutes).").defineInRange("maxTraumaDurationTicks", 24000, 200, 144000)
        traumaDownedReductionLight = builder.comment("Base downed duration reduction per body part with worst trauma LIGHT (default 0.033 = 3.3%).").defineInRange("traumaDownedReductionLight", 0.033, 0.0, 0.25)
        traumaDownedReductionMedium = builder.comment("Base downed duration reduction per body part with worst trauma MEDIUM (default 0.050 = 5.0%).").defineInRange("traumaDownedReductionMedium", 0.050, 0.0, 0.25)
        traumaDownedReductionSevere = builder.comment("Base downed duration reduction per body part with worst trauma SEVERE (default 0.083 = 8.3%).").defineInRange("traumaDownedReductionSevere", 0.083, 0.0, 0.25)
        traumaDownedReductionMaxCap = builder.comment("Maximum total downed duration reduction cap from pre-existing traumas across all 6 body parts (default 0.50 = 50%).").defineInRange("traumaDownedReductionMaxCap", 0.50, 0.0, 0.85)
        traumaBaseChance = builder.comment("Base chance to inflict a trauma when revived from a trauma-eligible stage (default 0.95 = 95%).").defineInRange("traumaBaseChance", 0.95, 0.0, 1.0)
        luckTraumaChanceReductionPerPoint = builder.comment("Trauma chance reduction per positive Luck point (default 0.10 = -10% per point).").defineInRange("luckTraumaChanceReductionPerPoint", 0.10, 0.0, 0.50)
        luckMinTraumaChance = builder.comment("Minimum trauma chance floor with high positive Luck (default 0.15 = 15%).").defineInRange("luckMinTraumaChance", 0.15, 0.0, 1.0)
        unluckTraumaChanceIncreasePerPoint = builder.comment("Trauma chance increase per negative Luck point; excess over 100% converts into +1 initial severity aggravation chance (default 0.10).").defineInRange("unluckTraumaChanceIncreasePerPoint", 0.10, 0.0, 0.50)
        unluckTraumaDurationIncreasePerPoint = builder.comment("Trauma recovery duration increase per negative Luck point (default 0.12 = +12% per point).").defineInRange("unluckTraumaDurationIncreasePerPoint", 0.12, 0.0, 1.0)
        unluckTreatmentPenaltyPerPoint = builder.comment("Consumable treatment effectiveness reduction per negative Luck point (default 0.12 = -12% effectiveness per point).").defineInRange("unluckTreatmentPenaltyPerPoint", 0.12, 0.0, 0.50)
        unluckMinTreatmentEffectiveness = builder.comment("Minimum treatment effectiveness floor under heavy negative Luck (default 0.25 = 25%).").defineInRange("unluckMinTreatmentEffectiveness", 0.25, 0.10, 1.0)
        luckQteSaveChancePerPoint = builder.comment("Chance per positive Luck point to forgive a missed press in the Self-Revive QTE (default 0.05 = 5% per point).").defineInRange("luckQteSaveChancePerPoint", 0.05, 0.0, 0.25)
        luckQteSaveChanceCap = builder.comment("Maximum Luck miss-save chance cap in Self-Revive QTE (default 0.35 = 35%).").defineInRange("luckQteSaveChanceCap", 0.35, 0.0, 0.75)
        builder.pop()

        builder.push("movement")
        lightSupineSpeed = builder.comment("Base horizontal drag speed in LIGHT + SUPINE.").defineInRange("lightSupineSpeed", 0.035, 0.0, 0.3)
        lightSupineStrafeFactor = builder.comment("Lateral strafing multiplier when SUPINE.").defineInRange("lightSupineStrafeFactor", 0.15, 0.0, 1.0)
        lightSupineFeetFactor = builder.comment("Feet-direction multiplier when SUPINE.").defineInRange("lightSupineFeetFactor", 0.0, 0.0, 1.0)
        backCrawlPulseDistance = builder.comment("Distance in blocks covered per pulsed Back Crawl leg push in LIGHT + SUPINE (default 0.65).").defineInRange("backCrawlPulseDistance", 0.65, 0.1, 1.5)
        backCrawlPushTicks = builder.comment("Duration in ticks of each easeOut Back Crawl push impulse (default 9).").defineInRange("backCrawlPushTicks", 9, 4, 25)
        backCrawlPauseTicks = builder.comment("Recovery pause ticks between Back Crawl impulses (default 7).").defineInRange("backCrawlPauseTicks", 7, 2, 25)
        lightProneSpeed = builder.comment("Forward crawl speed in LIGHT + PRONE (military tactical crawl, default 0.18).").defineInRange("lightProneSpeed", 0.18, 0.0, 0.40)
        proneSideBackSpeedFactor = builder.comment("Speed multiplier for sideways/backward crawling in PRONE (default 0.50).").defineInRange("proneSideBackSpeedFactor", 0.50, 0.0, 1.0)
        mediumCrawlSpeed = builder.comment("Slow crawl/drag speed in MEDIUM.").defineInRange("mediumCrawlSpeed", 0.025, 0.0, 0.3)
        builder.pop()

        builder.push("roll")
        rollDurationTicks = builder.comment("Ticks to complete a SUPINE <-> PRONE roll.").defineInRange("rollDurationTicks", 12, 1, 60)
        rollCooldownTicks = builder.comment("Cooldown ticks after a roll.").defineInRange("rollCooldownTicks", 20, 0, 200)
        allowRollInMedium = builder.comment("Allow rolling in MEDIUM stage.").define("allowRollInMedium", true)
        fallDurationTicks = builder.comment("Ticks for standing-to-downed fall animation.").defineInRange("fallDurationTicks", 10, 0, 40)
        dropBackDurationTicks = builder.comment("Ticks for fast gravity drop-back when revive cancels early.").defineInRange("dropBackDurationTicks", 7, 1, 30)
        builder.pop()

        builder.push("climb")
        climbDurationTicks = builder.comment("Ticks to climb a 1-block ledge while downed.").defineInRange("climbDurationTicks", 30, 5, 200)
        climbCommitThreshold = builder.comment("Progress threshold (point of no return) after which a PRONE ledge climb completes automatically even if the key is released (default 0.55 = 55%).").defineInRange("climbCommitThreshold", 0.55, 0.30, 0.85)
        allowClimbInMedium = builder.comment("Allow 1-block climb in MEDIUM stage (PRONE only).").define("allowClimbInMedium", true)
        allowClimbInLightProne = builder.comment("Allow 1-block climb in LIGHT + PRONE.").define("allowClimbInLightProne", true)
        builder.pop()

        builder.push("revive")
        lightReviveSeconds = builder.comment("Base seconds to revive from LIGHT.").defineInRange("lightReviveSeconds", 3.0, 0.5, 60.0)
        mediumReviveSeconds = builder.comment("Base seconds to revive from MEDIUM.").defineInRange("mediumReviveSeconds", 5.0, 0.5, 60.0)
        severeReviveSeconds = builder.comment("Base seconds to revive from SEVERE.").defineInRange("severeReviveSeconds", 8.0, 0.5, 60.0)
        extraHelperSpeedBonus = builder.comment("Speed bonus per additional helper (+0.45 = +45%).").defineInRange("extraHelperSpeedBonus", 0.45, 0.0, 2.0)
        mainHandNormalItemRevivePenalty = builder.comment("Additive revive time penalty for a helper or downed player holding a normal item/block in their main hand (default 0.05 = +5% time).").defineInRange("mainHandNormalItemRevivePenalty", 0.05, 0.0, 1.0)
        mainHandToolRevivePenalty = builder.comment("Additive revive time penalty for a helper or downed player holding a tool/weapon/shield in their main hand (default 0.10 = +10% time).").defineInRange("mainHandToolRevivePenalty", 0.10, 0.0, 1.0)
        crampedRevivePenalty = builder.comment("Revive speed penalty when 3x3x2 space around target is obstructed even after 1-block shift (default 0.05 = +5% time).").defineInRange("crampedRevivePenalty", 0.05, 0.0, 0.90)
        smallHelpingLargeRevivePenalty = builder.comment("Extra revive time penalty per 0.25 scale-ratio deficit when a smaller helper revives a larger player (ratio < 0.75, default 0.25 = +25% at 0.50 ratio, +50% at 0.25 ratio).").defineInRange("smallHelpingLargeRevivePenalty", 0.25, 0.0, 2.0)
        maxReviveHelpers = builder.comment("Maximum simultaneous helpers.").defineInRange("maxReviveHelpers", 4, 1, 8)
        reviveRangeBlocks = builder.comment("Maximum revive interaction distance (default 1.7 blocks).").defineInRange("reviveRangeBlocks", 1.7, 1.0, 6.0)
        reviveProgressDecayPerSecond = builder.comment("Decay per second when all helpers stop below checkpoint.").defineInRange("reviveProgressDecayPerSecond", 0.35, 0.0, 5.0)
        resetReviveProgressOnCancel = builder.comment("Reset revive progress immediately when all helpers leave.").define("resetReviveProgressOnCancel", false)
        cancelReviveOnHelperDamage = builder.comment("Cancel helper participation if helper takes damage.").define("cancelReviveOnHelperDamage", true)
        lightReviveHealth = builder.comment("Health restored when revived from LIGHT.").defineInRange("lightReviveHealth", 8.0, 1.0, 20.0)
        mediumReviveHealth = builder.comment("Health restored when revived from MEDIUM.").defineInRange("mediumReviveHealth", 6.0, 1.0, 20.0)
        severeReviveHealth = builder.comment("Health restored when revived from SEVERE.").defineInRange("severeReviveHealth", 4.0, 1.0, 20.0)
        halfKneelingCheckpointProgress = builder.comment("Progress threshold for LIGHT HALF_KNEELING checkpoint (default 0.50).").defineInRange("halfKneelingCheckpointProgress", 0.50, 0.1, 0.95)
        halfKneelingTimerTicks = builder.comment("Remaining timer set when crossing 50% in LIGHT (default 600 = 30s).").defineInRange("halfKneelingTimerTicks", 600, 20, 72000)
        selfStandupSlowFactor = builder.comment("Self-standup speed divisor in HALF_KNEELING (default 4.0 = 4x slower than 1 helper).").defineInRange("selfStandupSlowFactor", 4.0, 1.0, 20.0)
        autoSelfStandupInHalfKneeling = builder.comment("If true, player automatically stands up slowly in HALF_KNEELING without holding a key.").define("autoSelfStandupInHalfKneeling", false)
        builder.pop()

        builder.push("timer_modifiers")
        stationaryTimerReduction = builder.comment("Timer slowdown while stationary (default 0.25 = 25% slower).").defineInRange("stationaryTimerReduction", 0.25, 0.0, 0.85)
        fullHealthTimerReduction = builder.comment("Timer slowdown while at full stage health (default 0.05 = 5% slower).").defineInRange("fullHealthTimerReduction", 0.05, 0.0, 0.5)
        fullFoodTimerReduction = builder.comment("Timer slowdown while food bar is full >= 20 (default 0.05 = 5% slower).").defineInRange("fullFoodTimerReduction", 0.05, 0.0, 0.5)
        builder.pop()

        builder.push("relapse")
        relapseWindowTicks = builder.comment("Post-revive vulnerability window in ticks (default 1200 = 60s).").defineInRange("relapseWindowTicks", 1200, 0, 72000)
        relapseLight2ndFallChance = builder.comment("Chance to jump straight to MEDIUM on 2nd LIGHT fall in window.").defineInRange("relapseLight2ndFallChance", 0.25, 0.0, 1.0)
        relapseLight3rdFallChance = builder.comment("Chance to jump straight to MEDIUM on 3rd LIGHT fall in window.").defineInRange("relapseLight3rdFallChance", 0.50, 0.0, 1.0)
        relapseLight4thFallChance = builder.comment("Chance to jump straight to MEDIUM on 4th LIGHT fall in window.").defineInRange("relapseLight4thFallChance", 0.75, 0.0, 1.0)
        relapseLightGuaranteedFallCount = builder.comment("LIGHT fall count that guarantees direct MEDIUM escalation (default 5).").defineInRange("relapseLightGuaranteedFallCount", 5, 2, 20)
        builder.pop()

        builder.push("chat")
        chatVisibilityMode = builder.comment("Who receives downed/worsened/death chat messages: GLOBAL, RADIUS, or TEAM_ONLY.")
            .defineEnum("chatVisibilityMode", ChatVisibilityMode.GLOBAL)
        chatBroadcastRadiusBlocks = builder.comment("Radius in blocks when chatVisibilityMode = RADIUS.").defineInRange("chatBroadcastRadiusBlocks", 48.0, 4.0, 512.0)
        chatDownedAlertsAudience = builder.comment("Audience for downed/worsened/death chat alerts: ALL, ADMINS_ONLY, or NONE.").defineEnum("chatDownedAlertsAudience", ChatAudience.ALL)
        chatTimelineHoverAudience = builder.comment("Audience allowed to see the incident timeline hover tooltip in chat: ALL, ADMINS_ONLY, or NONE.").defineEnum("chatTimelineHoverAudience", ChatAudience.ALL)
        chatForensicDetailLevel = builder.comment("Forensic detail in chat death/downed messages: FULL (names + weapons), FORENSIC_ANONYMOUS (masks players with '?' + technical wound terms), or NONE.").defineEnum("chatForensicDetailLevel", ForensicDetailLevel.FULL)
        corpseAutopsyDetailLevel = builder.comment("Forensic detail in corpse autopsy panel: FULL, FORENSIC_ANONYMOUS, or NONE.").defineEnum("corpseAutopsyDetailLevel", ForensicDetailLevel.FULL)
        builder.pop()

        builder.push("mob_aggro")
        mobsIgnoreLight = builder.comment("If true, hostile mobs ignore players in LIGHT stage (default false).").define("mobsIgnoreLight", false)
        mobsIgnoreMedium = builder.comment("If true, hostile mobs drop aggro and ignore players in MEDIUM stage (default true).").define("mobsIgnoreMedium", true)
        mobsIgnoreSevere = builder.comment("If true, hostile mobs drop aggro and ignore players in SEVERE stage (default true).").define("mobsIgnoreSevere", true)
        builder.pop()

        builder.push("offline_persistence")
        persistOfflineDownedPlayer = builder.comment("If true, disconnecting/crashing while downed spawns a persistent OfflineDownedEntity whose timer keeps ticking.").define("persistOfflineDownedPlayer", true)
        builder.pop()

        builder.push("give_up_and_qte")
        enableGiveUp = builder.comment("Allow downed players to hold the Give Up key to escalate stages and die.").define("enableGiveUp", true)
        giveUpLightToMediumSeconds = builder.comment("Hold seconds from LIGHT -> MEDIUM when giving up (default 3.0s).").defineInRange("giveUpLightToMediumSeconds", 3.0, 0.5, 30.0)
        giveUpMediumToSevereSeconds = builder.comment("Hold seconds from MEDIUM -> SEVERE when giving up (default 3.0s).").defineInRange("giveUpMediumToSevereSeconds", 3.0, 0.5, 30.0)
        giveUpSevereToDeathSeconds = builder.comment("Hold seconds from SEVERE -> DEATH when continuing give up from LIGHT/MEDIUM (default 3.0s).").defineInRange("giveUpSevereToDeathSeconds", 3.0, 0.5, 30.0)
        giveUpSevereDirectSeconds = builder.comment("Hold seconds from SEVERE -> DEATH when starting give up directly in SEVERE (default 6.0s).").defineInRange("giveUpSevereDirectSeconds", 6.0, 0.5, 30.0)
        selfReviveQteMode = builder.comment("Availability of the LIGHT-stage Self-Revive QTE mini-challenge: SINGLEPLAYER_ONLY, ALWAYS, or DISABLED.")
            .defineEnum("selfReviveQteMode", SelfReviveQteMode.SINGLEPLAYER_ONLY)
        selfReviveQteRequiresNoSevereTrauma = builder.comment("If true, Self-Revive QTE is disabled while the player has an active SEVERE trauma.").define("selfReviveQteRequiresNoSevereTrauma", true)
        selfReviveQteStagesCount = builder.comment("Number of consecutive timed hits required to self-revive in the QTE (default 5).").defineInRange("selfReviveQteStagesCount", 5, 1, 10)
        selfReviveQteFailureTraumaPenalty = builder.comment("Extra trauma severity tier added upon failing the Self-Revive QTE (default +1).").defineInRange("selfReviveQteFailureTraumaPenalty", 1, 0, 2)
        selfReviveCancelCountsAsFail = builder.comment("If true, opening inventory/chat/ESC or voluntarily cancelling an active Self-Revive QTE counts as a QTE failure (prevents cancel exploit).").define("selfReviveCancelCountsAsFail", true)
        selfReviveHitForgiveness = builder.comment("Extra logical hit margin added to each side of the Self-Revive QTE target zone on top of visual cursor half-width (default 0.025).").defineInRange("selfReviveHitForgiveness", 0.025, 0.0, 0.15)
        selfReviveQteAcceptSpace = builder.comment("If true, Spacebar also triggers the Self-Revive QTE hit press in addition to the Revive keybind (default true).").define("selfReviveQteAcceptSpace", true)
        builder.pop()

        builder.push("carry")
        enableCarrySystem = builder.comment("Enable carrying downed players, offline downed bodies, and native corpses (Princess Carry / Piggyback).").define("enableCarrySystem", true)
        carryPrincessSpeedMultiplier = builder.comment("Carrier horizontal movement speed multiplier during PRINCESS_CARRY (default 0.88).").defineInRange("carryPrincessSpeedMultiplier", 0.88, 0.25, 1.25)
        carryPrincessAllowSprint = builder.comment("Allow sprinting during PRINCESS_CARRY (default true; disables carrier attacks/shield).").define("carryPrincessAllowSprint", true)
        carryPrincessTimerMultiplier = builder.comment("Bleedout timer speed multiplier for a downed player being carried in PRINCESS_CARRY (default 0.60 = 40% slower).").defineInRange("carryPrincessTimerMultiplier", 0.60, 0.10, 1.50)
        carryPiggybackSpeedMultiplier = builder.comment("Carrier horizontal movement speed multiplier during PIGGYBACK (default 0.68, no sprint).").defineInRange("carryPiggybackSpeedMultiplier", 0.68, 0.25, 1.00)
        carryPiggybackAllowAttack = builder.comment("Allow carrier to attack while carrying a conscious ally in PIGGYBACK (default true).").define("carryPiggybackAllowAttack", true)
        carryAutoSwitchToPrincessOnSevere = builder.comment("If true, a carried ally escalating to SEVERE during PIGGYBACK automatically transitions to PRINCESS_CARRY; if false, drops safely on the ground.").define("carryAutoSwitchToPrincessOnSevere", true)
        dropCarryOnHeavyDamageThreshold = builder.comment("Single-hit damage threshold on the carrier that forces dropping the carried body (0 = disabled, default 6.0).").defineInRange("dropCarryOnHeavyDamageThreshold", 6.0, 0.0, 100.0)
        dropLightCarryIntoHalfKneeling = builder.comment("If true, voluntarily setting down a LIGHT downed ally places them directly in HALF_KNEELING (50% revive checkpoint).").define("dropLightCarryIntoHalfKneeling", true)
        enableCarryStabilize = builder.comment("Allow carrier in PRINCESS_CARRY to crouch (Shift) + hold Right-Click to stabilize the carried ally (slower bleedout + faster next revive).").define("enableCarryStabilize", true)
        carryStabilizeTimerMultiplier = builder.comment("Carried bleedout timer multiplier while carrier is actively stabilizing in PRINCESS_CARRY (default 0.25x).").defineInRange("carryStabilizeTimerMultiplier", 0.25, 0.15, 1.0)
        carryStabilizeMaxReviveSpeedBonus = builder.comment("Maximum revive time reduction gained from stabilizing in PRINCESS_CARRY (default 0.30 = -30% revive time).").defineInRange("carryStabilizeMaxReviveSpeedBonus", 0.30, 0.0, 0.75)
        enableCoopCarryAssist = builder.comment("Allow a 2nd alive player to hold Right-Click near a carried ally to assist on the move (accumulating up to 50% revive progress).").define("enableCoopCarryAssist", true)
        coopCarryAssistMaxProgress = builder.comment("Maximum revive progress accumulated by a 2nd player assisting a carried ally on the move (default 0.50 = 50%).").defineInRange("coopCarryAssistMaxProgress", 0.50, 0.0, 0.90)
        princessCarryWideCollision = builder.comment("When true, carrying in PRINCESS_CARRY enforces wider horizontal clearance (~1.4 blocks perpendicular to facing) so narrow 1x2 doors require passing sideways or switching to PIGGYBACK.").define("princessCarryWideCollision", true)
        armorAddsCarryWeight = builder.comment("If true, equipped armor points on a carried player/corpse add extra carry weight.").define("armorAddsCarryWeight", true)
        armorWeightPerPoint = builder.comment("Carry weight added per equipped armor point when armorAddsCarryWeight is enabled (default 0.025 -> +0.50 at full 20 armor).").defineInRange("armorWeightPerPoint", 0.025, 0.0, 0.25)
        enableCarryThrow = builder.comment("Allow carrier to charge and throw a carried player or corpse by holding Shift + Carry key.").define("enableCarryThrow", true)
        carryThrowBasePower = builder.comment("Base launch power multiplier when throwing a carried body (default 0.85).").defineInRange("carryThrowBasePower", 0.85, 0.2, 2.5)
        maxCarryScaleRatio = builder.comment("Maximum allowed carriedScale / carrierScale ratio to pick up a player or corpse (default 1.60; 0.0 = unlimited).").defineInRange("maxCarryScaleRatio", 1.60, 0.0, 5.0)
        builder.pop()

        builder.push("corpse")
        enableNativeCorpse = builder.comment("Enable native PlayerCorpseEntity storing all death drops with progressive skeleton decomposition.").define("enableNativeCorpse", true)
        disableNativeCorpseIfCorpseModLoaded = builder.comment("Automatically disable native corpses if the external 'corpse' mod is installed (default true).").define("disableNativeCorpseIfCorpseModLoaded", true)
        corpseDespawnMinutes = builder.comment("Legacy despawn fallback minutes (superseded by MC-day lifecycle settings below).").defineInRange("corpseDespawnMinutes", 60, 0, 1440)
        enableCorpseDecomposition = builder.comment("Enable 5-stage progressive corpse decomposition revealing an internal articulated skeleton.").define("enableCorpseDecomposition", true)
        corpseFullDecompositionMinutes = builder.comment("Legacy fallback decomposition minutes when corpseFullDecompositionDays is 0.").defineInRange("corpseFullDecompositionMinutes", 60, 1, 720)
        corpseDespawnWhenEmpty = builder.comment("If true, empty corpses vanish immediately; if false (default), empty corpses stay and decompose across MC days.").define("corpseDespawnWhenEmpty", false)
        corpseWithItemsDespawnDays = builder.comment("Minecraft days (1 day = 20 min) before a corpse WITH items despawns (0.0 = never despawns naturally).").defineInRange("corpseWithItemsDespawnDays", 0.0, 0.0, 365.0)
        corpseFullDecompositionDays = builder.comment("Minecraft days (1 day = 20 min) for a corpse to reach 100% skeleton decomposition (default 3.0 days = 60 min).").defineInRange("corpseFullDecompositionDays", 3.0, 0.05, 100.0)
        emptyCorpseDespawnAfterSkeletonDays = builder.comment("Minecraft days an EMPTY skeleton corpse remains before despawning (default 2.0 days; 0.0 = never).").defineInRange("emptyCorpseDespawnAfterSkeletonDays", 2.0, 0.0, 365.0)
        maxEmptyCorpsesPerPlayer = builder.comment("Maximum empty corpses allowed per player before the oldest empty corpse is removed (default 2; 0 = unlimited).").defineInRange("maxEmptyCorpsesPerPlayer", 2, 0, 50)
        corpseDuplicateItemThreshold = builder.comment("Anti-spam: if a player generates >= N corpses with the same dominant item type, the oldest matching corpse is removed and its items drop on the ground (default 5; 0 = disabled).").defineInRange("corpseDuplicateItemThreshold", 5, 0, 100)
        corpseDuplicateCheckGlobal = builder.comment("If true, duplicate-item anti-spam checks all chunks globally; if false (default), checks active/loaded chunks.").define("corpseDuplicateCheckGlobal", false)
        corpseDissolveDurationTicks = builder.comment("Duration in ticks for the dust dissolution effect when a corpse expires or is cleaned up (default 25 ticks = 1.25s).").defineInRange("corpseDissolveDurationTicks", 25, 5, 100)
        maxResurrectDecomposition = builder.comment("Maximum corpse decomposition fraction (0.0..1.0) at which a Spectator player can still be resurrected from their corpse (default 0.75).").defineInRange("maxResurrectDecomposition", 0.75, 0.05, 1.01)
        resurrectInitialStage = builder.comment("Initial stage when a Spectator player is resurrected from a corpse: ALIVE, LIGHT (default), or MEDIUM.").defineEnum("resurrectInitialStage", DownedStage.LIGHT, listOf(DownedStage.ALIVE, DownedStage.LIGHT, DownedStage.MEDIUM))
        allowCorpseItemDeposit = builder.comment("Allow players to deposit items into a corpse's inventory, armor, and offhand slots (default true).").define("allowCorpseItemDeposit", true)
        builder.pop()

        builder.push("water_and_buoyancy")
        lightProneSwimSpeedFactor = builder.comment("Horizontal swimming speed multiplier in LIGHT + PRONE relative to normal vanilla swimming (default 0.70 = 70%).").defineInRange("lightProneSwimSpeedFactor", 0.70, 0.30, 1.00)
        mediumWaterSpeedFactor = builder.comment("Water movement and upward thrust factor while downed in MEDIUM stage (default 0.42).").defineInRange("mediumWaterSpeedFactor", 0.42, 0.10, 0.80)
        severeSupinePartialBuoyancy = builder.comment("If true (default), unarmored players in SEVERE + SUPINE sink much more slowly / partially float at the surface instead of dropping immediately.").define("severeSupinePartialBuoyancy", true)
        autoInflateLifeVestInWater = builder.comment("If true, an equipped Life Vest automatically inflates upon entering water while downed (even in SEVERE); if false (default), players inflate manually in LIGHT/MEDIUM.").define("autoInflateLifeVestInWater", false)
        builder.pop()

        builder.push("scale_and_equipment")
        clampAnimationScale = builder.comment("If false (default), preserves the player's real Attributes.SCALE across all downed/revive/carry/corpse poses and hitboxes. If true, clamps animation scale to [minAnimationScale, maxAnimationScale].").define("clampAnimationScale", false)
        minAnimationScale = builder.comment("Minimum pose/animation scale when clampAnimationScale = true (default 0.5).").defineInRange("minAnimationScale", 0.5, 0.05, 4.0)
        maxAnimationScale = builder.comment("Maximum pose/animation scale when clampAnimationScale = true (default 2.0).").defineInRange("maxAnimationScale", 2.0, 0.5, 16.0)
        enableDistressFlare = builder.comment("Enable the Distress Flare emergency signal item (usable while downed in LIGHT/MEDIUM, visible up to 1000 blocks).").define("enableDistressFlare", true)
        flareDurationSeconds = builder.comment("Duration in seconds that a Distress Flare stays lit in the sky (default 45s).").defineInRange("flareDurationSeconds", 45, 5, 300)
        flareMaxHeightBlocks = builder.comment("Maximum vertical rise in blocks of the Distress Flare beam above launch point (default 500).").defineInRange("flareMaxHeightBlocks", 500, 32, 1000)
        flareVisibilityRangeBlocks = builder.comment("Maximum distance in blocks at which players receive and render active Distress Flares (default 1000).").defineInRange("flareVisibilityRangeBlocks", 1000.0, 64.0, 2000.0)
        flareChatAlertRadius = builder.comment("Optional radius in blocks to send a discreet chat alert when a flare is fired (0 = disabled / visual & sound only, default 0).").defineInRange("flareChatAlertRadius", 0.0, 0.0, 2000.0)
        artifactsMode = builder.comment("Controls availability of ReviveMod's attribute artifacts: CURIOS_ONLY (default, only active when Curios mod is installed), ALWAYS_ENABLED (works in offhand without Curios), or DISABLED.").defineEnum("artifactsMode", ArtifactsMode.CURIOS_ONLY)
        builder.pop()

        SPEC = builder.build()
    }

    fun toConfigData(): ReviveConfigData {
        if (!SPEC.isLoaded) return ReviveConfigData.DEFAULT
        return ReviveConfigData(
            enabled = enabled.get(),
            lightEnabled = lightEnabled.get(),
            mediumEnabled = mediumEnabled.get(),
            severeEnabled = severeEnabled.get(),
            initialStage = initialStage.get(),
            lightDurationTicks = lightDurationTicks.get(),
            mediumDurationTicks = mediumDurationTicks.get(),
            severeDurationTicks = severeDurationTicks.get(),
            canDefendInLight = canDefendInLight.get(),
            allowAttackInLight = allowAttackInLight.get(),
            allowShieldInLight = allowShieldInLight.get(),
            severePunishmentsEnabled = severePunishmentsEnabled.get(),
            severeTraumaDurationTicks = severeTraumaDurationTicks.get(),
            enableTraumaSystem = enableTraumaSystem.get(),
            lightTraumaEnabled = lightTraumaEnabled.get(),
            lightTraumaMinRepeatedDowns = lightTraumaMinRepeatedDowns.get(),
            lightTraumaDurationTicks = lightTraumaDurationTicks.get(),
            mediumTraumaEnabled = mediumTraumaEnabled.get(),
            mediumTraumaDurationTicks = mediumTraumaDurationTicks.get(),
            severeTraumaEnabled = severeTraumaEnabled.get(),
            traumaDebuffMultiplier = traumaDebuffMultiplier.get(),
            severeRequiresRestOrTreatment = severeRequiresRestOrTreatment.get(),
            traumaBedRestMultiplier = traumaBedRestMultiplier.get(),
            severeNightSleepReduction = severeNightSleepReduction.get(),
            treatmentReductionPercent = treatmentReductionPercent.get(),
            allowDaytimeBedRestForTrauma = allowDaytimeBedRestForTrauma.get(),
            maxTraumaDurationTicks = maxTraumaDurationTicks.get(),
            traumaDownedReductionLight = traumaDownedReductionLight.get(),
            traumaDownedReductionMedium = traumaDownedReductionMedium.get(),
            traumaDownedReductionSevere = traumaDownedReductionSevere.get(),
            traumaDownedReductionMaxCap = traumaDownedReductionMaxCap.get(),
            traumaBaseChance = traumaBaseChance.get(),
            luckTraumaChanceReductionPerPoint = luckTraumaChanceReductionPerPoint.get(),
            luckMinTraumaChance = luckMinTraumaChance.get(),
            unluckTraumaChanceIncreasePerPoint = unluckTraumaChanceIncreasePerPoint.get(),
            unluckTraumaDurationIncreasePerPoint = unluckTraumaDurationIncreasePerPoint.get(),
            unluckTreatmentPenaltyPerPoint = unluckTreatmentPenaltyPerPoint.get(),
            unluckMinTreatmentEffectiveness = unluckMinTreatmentEffectiveness.get(),
            luckQteSaveChancePerPoint = luckQteSaveChancePerPoint.get(),
            luckQteSaveChanceCap = luckQteSaveChanceCap.get(),
            damageLedgerWindowTicks = damageLedgerWindowTicks.get().toLong(),
            lethalGraceTicks = lethalGraceTicks.get(),
            bypassOnUnblockableKill = bypassOnUnblockableKill.get(),
            lightSupineSpeed = lightSupineSpeed.get(),
            lightSupineStrafeFactor = lightSupineStrafeFactor.get(),
            lightSupineFeetFactor = lightSupineFeetFactor.get(),
            backCrawlPulseDistance = backCrawlPulseDistance.get(),
            backCrawlPushTicks = backCrawlPushTicks.get(),
            backCrawlPauseTicks = backCrawlPauseTicks.get(),
            lightProneSpeed = lightProneSpeed.get(),
            proneSideBackSpeedFactor = proneSideBackSpeedFactor.get(),
            mediumCrawlSpeed = mediumCrawlSpeed.get(),
            rollDurationTicks = rollDurationTicks.get(),
            rollCooldownTicks = rollCooldownTicks.get(),
            allowRollInMedium = allowRollInMedium.get(),
            fallDurationTicks = fallDurationTicks.get(),
            dropBackDurationTicks = dropBackDurationTicks.get(),
            climbDurationTicks = climbDurationTicks.get(),
            climbCommitThreshold = climbCommitThreshold.get(),
            allowClimbInMedium = allowClimbInMedium.get(),
            allowClimbInLightProne = allowClimbInLightProne.get(),
            lightReviveSeconds = lightReviveSeconds.get(),
            mediumReviveSeconds = mediumReviveSeconds.get(),
            severeReviveSeconds = severeReviveSeconds.get(),
            extraHelperSpeedBonus = extraHelperSpeedBonus.get(),
            mainHandNormalItemRevivePenalty = mainHandNormalItemRevivePenalty.get(),
            mainHandToolRevivePenalty = mainHandToolRevivePenalty.get(),
            crampedRevivePenalty = crampedRevivePenalty.get(),
            smallHelpingLargeRevivePenalty = smallHelpingLargeRevivePenalty.get(),
            maxReviveHelpers = maxReviveHelpers.get(),
            reviveRangeBlocks = reviveRangeBlocks.get(),
            reviveProgressDecayPerSecond = reviveProgressDecayPerSecond.get(),
            resetReviveProgressOnCancel = resetReviveProgressOnCancel.get(),
            cancelReviveOnHelperDamage = cancelReviveOnHelperDamage.get(),
            lightReviveHealth = lightReviveHealth.get().toFloat(),
            mediumReviveHealth = mediumReviveHealth.get().toFloat(),
            severeReviveHealth = severeReviveHealth.get().toFloat(),
            lightEntryHealth = lightEntryHealth.get().toFloat(),
            mediumEntryHealth = mediumEntryHealth.get().toFloat(),
            severeEntryHealth = severeEntryHealth.get().toFloat(),
            halfKneelingCheckpointProgress = halfKneelingCheckpointProgress.get(),
            halfKneelingTimerTicks = halfKneelingTimerTicks.get(),
            selfStandupSlowFactor = selfStandupSlowFactor.get(),
            autoSelfStandupInHalfKneeling = autoSelfStandupInHalfKneeling.get(),
            stationaryTimerReduction = stationaryTimerReduction.get(),
            fullHealthTimerReduction = fullHealthTimerReduction.get(),
            fullFoodTimerReduction = fullFoodTimerReduction.get(),
            relapseWindowTicks = relapseWindowTicks.get().toLong(),
            relapseLight2ndFallChance = relapseLight2ndFallChance.get(),
            relapseLight3rdFallChance = relapseLight3rdFallChance.get(),
            relapseLight4thFallChance = relapseLight4thFallChance.get(),
            relapseLightGuaranteedFallCount = relapseLightGuaranteedFallCount.get(),
            chatVisibilityMode = chatVisibilityMode.get(),
            chatBroadcastRadiusBlocks = chatBroadcastRadiusBlocks.get(),
            chatDownedAlertsAudience = chatDownedAlertsAudience.get(),
            chatTimelineHoverAudience = chatTimelineHoverAudience.get(),
            chatForensicDetailLevel = chatForensicDetailLevel.get(),
            corpseAutopsyDetailLevel = corpseAutopsyDetailLevel.get(),
            mobsIgnoreLight = mobsIgnoreLight.get(),
            mobsIgnoreMedium = mobsIgnoreMedium.get(),
            mobsIgnoreSevere = mobsIgnoreSevere.get(),
            persistOfflineDownedPlayer = persistOfflineDownedPlayer.get(),
            enableGiveUp = enableGiveUp.get(),
            giveUpLightToMediumSeconds = giveUpLightToMediumSeconds.get(),
            giveUpMediumToSevereSeconds = giveUpMediumToSevereSeconds.get(),
            giveUpSevereToDeathSeconds = giveUpSevereToDeathSeconds.get(),
            giveUpSevereDirectSeconds = giveUpSevereDirectSeconds.get(),
            selfReviveQteMode = selfReviveQteMode.get(),
            selfReviveQteRequiresNoSevereTrauma = selfReviveQteRequiresNoSevereTrauma.get(),
            selfReviveQteStagesCount = selfReviveQteStagesCount.get(),
            selfReviveQteFailureTraumaPenalty = selfReviveQteFailureTraumaPenalty.get(),
            selfReviveCancelCountsAsFail = selfReviveCancelCountsAsFail.get(),
            selfReviveHitForgiveness = selfReviveHitForgiveness.get(),
            selfReviveQteAcceptSpace = selfReviveQteAcceptSpace.get(),
            enableCarrySystem = enableCarrySystem.get(),
            carryPrincessSpeedMultiplier = carryPrincessSpeedMultiplier.get(),
            carryPrincessAllowSprint = carryPrincessAllowSprint.get(),
            carryPrincessTimerMultiplier = carryPrincessTimerMultiplier.get(),
            carryPiggybackSpeedMultiplier = carryPiggybackSpeedMultiplier.get(),
            carryPiggybackAllowAttack = carryPiggybackAllowAttack.get(),
            carryAutoSwitchToPrincessOnSevere = carryAutoSwitchToPrincessOnSevere.get(),
            dropCarryOnHeavyDamageThreshold = dropCarryOnHeavyDamageThreshold.get(),
            dropLightCarryIntoHalfKneeling = dropLightCarryIntoHalfKneeling.get(),
            enableCarryStabilize = enableCarryStabilize.get(),
            carryStabilizeTimerMultiplier = carryStabilizeTimerMultiplier.get(),
            carryStabilizeMaxReviveSpeedBonus = carryStabilizeMaxReviveSpeedBonus.get(),
            enableCoopCarryAssist = enableCoopCarryAssist.get(),
            coopCarryAssistMaxProgress = coopCarryAssistMaxProgress.get(),
            princessCarryWideCollision = princessCarryWideCollision.get(),
            armorAddsCarryWeight = armorAddsCarryWeight.get(),
            armorWeightPerPoint = armorWeightPerPoint.get(),
            enableCarryThrow = enableCarryThrow.get(),
            carryThrowBasePower = carryThrowBasePower.get(),
            maxCarryScaleRatio = maxCarryScaleRatio.get(),
            enableNativeCorpse = enableNativeCorpse.get(),
            disableNativeCorpseIfCorpseModLoaded = disableNativeCorpseIfCorpseModLoaded.get(),
            corpseDespawnMinutes = corpseDespawnMinutes.get(),
            enableCorpseDecomposition = enableCorpseDecomposition.get(),
            corpseFullDecompositionMinutes = corpseFullDecompositionMinutes.get(),
            corpseDespawnWhenEmpty = corpseDespawnWhenEmpty.get(),
            corpseWithItemsDespawnDays = corpseWithItemsDespawnDays.get(),
            corpseFullDecompositionDays = corpseFullDecompositionDays.get(),
            emptyCorpseDespawnAfterSkeletonDays = emptyCorpseDespawnAfterSkeletonDays.get(),
            maxEmptyCorpsesPerPlayer = maxEmptyCorpsesPerPlayer.get(),
            corpseDuplicateItemThreshold = corpseDuplicateItemThreshold.get(),
            corpseDuplicateCheckGlobal = corpseDuplicateCheckGlobal.get(),
            corpseDissolveDurationTicks = corpseDissolveDurationTicks.get(),
            maxResurrectDecomposition = maxResurrectDecomposition.get(),
            resurrectInitialStage = resurrectInitialStage.get(),
            clampAnimationScale = clampAnimationScale.get(),
            minAnimationScale = minAnimationScale.get(),
            maxAnimationScale = maxAnimationScale.get(),
            enableDistressFlare = enableDistressFlare.get(),
            flareDurationSeconds = flareDurationSeconds.get(),
            flareMaxHeightBlocks = flareMaxHeightBlocks.get(),
            flareVisibilityRangeBlocks = flareVisibilityRangeBlocks.get(),
            flareChatAlertRadius = flareChatAlertRadius.get(),
            artifactsMode = artifactsMode.get(),
            allowCorpseItemDeposit = allowCorpseItemDeposit.get(),
            lightProneSwimSpeedFactor = lightProneSwimSpeedFactor.get(),
            mediumWaterSpeedFactor = mediumWaterSpeedFactor.get(),
            severeSupinePartialBuoyancy = severeSupinePartialBuoyancy.get(),
            autoInflateLifeVestInWater = autoInflateLifeVestInWater.get()
        )
    }

    fun applyFromConfigData(data: ReviveConfigData) {
        if (!SPEC.isLoaded) return
        enabled.set(data.enabled)
        lightEnabled.set(data.lightEnabled)
        mediumEnabled.set(data.mediumEnabled)
        severeEnabled.set(data.severeEnabled)
        initialStage.set(if (data.initialStage == DownedStage.ALIVE) DownedStage.LIGHT else data.initialStage)
        lightDurationTicks.set(data.lightDurationTicks.coerceIn(20, 72000))
        mediumDurationTicks.set(data.mediumDurationTicks.coerceIn(20, 72000))
        severeDurationTicks.set(data.severeDurationTicks.coerceIn(20, 72000))
        lightEntryHealth.set(data.lightEntryHealth.toDouble().coerceIn(1.0, 20.0))
        mediumEntryHealth.set(data.mediumEntryHealth.toDouble().coerceIn(1.0, 20.0))
        severeEntryHealth.set(data.severeEntryHealth.toDouble().coerceIn(1.0, 20.0))
        canDefendInLight.set(data.canDefendInLight)
        allowAttackInLight.set(data.allowAttackInLight)
        allowShieldInLight.set(data.allowShieldInLight)
        severePunishmentsEnabled.set(data.severePunishmentsEnabled)
        severeTraumaDurationTicks.set(data.severeTraumaDurationTicks.coerceIn(20, 144000))
        enableTraumaSystem.set(data.enableTraumaSystem)
        lightTraumaEnabled.set(data.lightTraumaEnabled)
        lightTraumaMinRepeatedDowns.set(data.lightTraumaMinRepeatedDowns.coerceIn(1, 10))
        lightTraumaDurationTicks.set(data.lightTraumaDurationTicks.coerceIn(20, 72000))
        mediumTraumaEnabled.set(data.mediumTraumaEnabled)
        mediumTraumaDurationTicks.set(data.mediumTraumaDurationTicks.coerceIn(20, 72000))
        severeTraumaEnabled.set(data.severeTraumaEnabled)
        traumaDebuffMultiplier.set(data.traumaDebuffMultiplier.coerceIn(0.0, 3.0))
        severeRequiresRestOrTreatment.set(data.severeRequiresRestOrTreatment)
        traumaBedRestMultiplier.set(data.traumaBedRestMultiplier.coerceIn(1.0, 20.0))
        severeNightSleepReduction.set(data.severeNightSleepReduction.coerceIn(0.0, 1.0))
        treatmentReductionPercent.set(data.treatmentReductionPercent.coerceIn(0.05, 1.0))
        allowDaytimeBedRestForTrauma.set(data.allowDaytimeBedRestForTrauma)
        maxTraumaDurationTicks.set(data.maxTraumaDurationTicks.coerceIn(200, 144000))
        traumaDownedReductionLight.set(data.traumaDownedReductionLight.coerceIn(0.0, 0.25))
        traumaDownedReductionMedium.set(data.traumaDownedReductionMedium.coerceIn(0.0, 0.25))
        traumaDownedReductionSevere.set(data.traumaDownedReductionSevere.coerceIn(0.0, 0.25))
        traumaDownedReductionMaxCap.set(data.traumaDownedReductionMaxCap.coerceIn(0.0, 0.85))
        traumaBaseChance.set(data.traumaBaseChance.coerceIn(0.0, 1.0))
        luckTraumaChanceReductionPerPoint.set(data.luckTraumaChanceReductionPerPoint.coerceIn(0.0, 0.50))
        luckMinTraumaChance.set(data.luckMinTraumaChance.coerceIn(0.0, 1.0))
        unluckTraumaChanceIncreasePerPoint.set(data.unluckTraumaChanceIncreasePerPoint.coerceIn(0.0, 0.50))
        unluckTraumaDurationIncreasePerPoint.set(data.unluckTraumaDurationIncreasePerPoint.coerceIn(0.0, 1.0))
        unluckTreatmentPenaltyPerPoint.set(data.unluckTreatmentPenaltyPerPoint.coerceIn(0.0, 0.50))
        unluckMinTreatmentEffectiveness.set(data.unluckMinTreatmentEffectiveness.coerceIn(0.10, 1.0))
        luckQteSaveChancePerPoint.set(data.luckQteSaveChancePerPoint.coerceIn(0.0, 0.25))
        luckQteSaveChanceCap.set(data.luckQteSaveChanceCap.coerceIn(0.0, 0.75))
        damageLedgerWindowTicks.set(data.damageLedgerWindowTicks.toInt().coerceIn(20, 12000))
        lethalGraceTicks.set(data.lethalGraceTicks.coerceIn(0, 200))
        bypassOnUnblockableKill.set(data.bypassOnUnblockableKill)
        lightSupineSpeed.set(data.lightSupineSpeed.coerceIn(0.0, 0.3))
        lightSupineStrafeFactor.set(data.lightSupineStrafeFactor.coerceIn(0.0, 1.0))
        lightSupineFeetFactor.set(data.lightSupineFeetFactor.coerceIn(0.0, 1.0))
        backCrawlPulseDistance.set(data.backCrawlPulseDistance.coerceIn(0.1, 1.5))
        backCrawlPushTicks.set(data.backCrawlPushTicks.coerceIn(4, 25))
        backCrawlPauseTicks.set(data.backCrawlPauseTicks.coerceIn(2, 25))
        lightProneSpeed.set(data.lightProneSpeed.coerceIn(0.0, 0.40))
        proneSideBackSpeedFactor.set(data.proneSideBackSpeedFactor.coerceIn(0.0, 1.0))
        mediumCrawlSpeed.set(data.mediumCrawlSpeed.coerceIn(0.0, 0.3))
        rollDurationTicks.set(data.rollDurationTicks.coerceIn(1, 60))
        rollCooldownTicks.set(data.rollCooldownTicks.coerceIn(0, 200))
        allowRollInMedium.set(data.allowRollInMedium)
        fallDurationTicks.set(data.fallDurationTicks.coerceIn(0, 40))
        dropBackDurationTicks.set(data.dropBackDurationTicks.coerceIn(1, 30))
        climbDurationTicks.set(data.climbDurationTicks.coerceIn(5, 200))
        climbCommitThreshold.set(data.climbCommitThreshold.coerceIn(0.30, 0.85))
        allowClimbInMedium.set(data.allowClimbInMedium)
        allowClimbInLightProne.set(data.allowClimbInLightProne)
        lightReviveSeconds.set(data.lightReviveSeconds.coerceIn(0.5, 60.0))
        mediumReviveSeconds.set(data.mediumReviveSeconds.coerceIn(0.5, 60.0))
        severeReviveSeconds.set(data.severeReviveSeconds.coerceIn(0.5, 60.0))
        extraHelperSpeedBonus.set(data.extraHelperSpeedBonus.coerceIn(0.0, 2.0))
        mainHandNormalItemRevivePenalty.set(data.mainHandNormalItemRevivePenalty.coerceIn(0.0, 1.0))
        mainHandToolRevivePenalty.set(data.mainHandToolRevivePenalty.coerceIn(0.0, 1.0))
        crampedRevivePenalty.set(data.crampedRevivePenalty.coerceIn(0.0, 0.90))
        smallHelpingLargeRevivePenalty.set(data.smallHelpingLargeRevivePenalty.coerceIn(0.0, 2.0))
        maxReviveHelpers.set(data.maxReviveHelpers.coerceIn(1, 8))
        reviveRangeBlocks.set(data.reviveRangeBlocks.coerceIn(1.0, 6.0))
        reviveProgressDecayPerSecond.set(data.reviveProgressDecayPerSecond.coerceIn(0.0, 5.0))
        resetReviveProgressOnCancel.set(data.resetReviveProgressOnCancel)
        cancelReviveOnHelperDamage.set(data.cancelReviveOnHelperDamage)
        lightReviveHealth.set(data.lightReviveHealth.toDouble().coerceIn(1.0, 20.0))
        mediumReviveHealth.set(data.mediumReviveHealth.toDouble().coerceIn(1.0, 20.0))
        severeReviveHealth.set(data.severeReviveHealth.toDouble().coerceIn(1.0, 20.0))
        halfKneelingCheckpointProgress.set(data.halfKneelingCheckpointProgress.coerceIn(0.1, 0.95))
        halfKneelingTimerTicks.set(data.halfKneelingTimerTicks.coerceIn(20, 72000))
        selfStandupSlowFactor.set(data.selfStandupSlowFactor.coerceIn(1.0, 20.0))
        autoSelfStandupInHalfKneeling.set(data.autoSelfStandupInHalfKneeling)
        stationaryTimerReduction.set(data.stationaryTimerReduction.coerceIn(0.0, 0.85))
        fullHealthTimerReduction.set(data.fullHealthTimerReduction.coerceIn(0.0, 0.5))
        fullFoodTimerReduction.set(data.fullFoodTimerReduction.coerceIn(0.0, 0.5))
        relapseWindowTicks.set(data.relapseWindowTicks.toInt().coerceIn(0, 72000))
        relapseLight2ndFallChance.set(data.relapseLight2ndFallChance.coerceIn(0.0, 1.0))
        relapseLight3rdFallChance.set(data.relapseLight3rdFallChance.coerceIn(0.0, 1.0))
        relapseLight4thFallChance.set(data.relapseLight4thFallChance.coerceIn(0.0, 1.0))
        relapseLightGuaranteedFallCount.set(data.relapseLightGuaranteedFallCount.coerceIn(2, 20))
        chatVisibilityMode.set(data.chatVisibilityMode)
        chatBroadcastRadiusBlocks.set(data.chatBroadcastRadiusBlocks.coerceIn(4.0, 512.0))
        chatDownedAlertsAudience.set(data.chatDownedAlertsAudience)
        chatTimelineHoverAudience.set(data.chatTimelineHoverAudience)
        chatForensicDetailLevel.set(data.chatForensicDetailLevel)
        corpseAutopsyDetailLevel.set(data.corpseAutopsyDetailLevel)
        mobsIgnoreLight.set(data.mobsIgnoreLight)
        mobsIgnoreMedium.set(data.mobsIgnoreMedium)
        mobsIgnoreSevere.set(data.mobsIgnoreSevere)
        persistOfflineDownedPlayer.set(data.persistOfflineDownedPlayer)
        enableGiveUp.set(data.enableGiveUp)
        giveUpLightToMediumSeconds.set(data.giveUpLightToMediumSeconds.coerceIn(0.5, 30.0))
        giveUpMediumToSevereSeconds.set(data.giveUpMediumToSevereSeconds.coerceIn(0.5, 30.0))
        giveUpSevereToDeathSeconds.set(data.giveUpSevereToDeathSeconds.coerceIn(0.5, 30.0))
        giveUpSevereDirectSeconds.set(data.giveUpSevereDirectSeconds.coerceIn(0.5, 30.0))
        selfReviveQteMode.set(data.selfReviveQteMode)
        selfReviveQteRequiresNoSevereTrauma.set(data.selfReviveQteRequiresNoSevereTrauma)
        selfReviveQteStagesCount.set(data.selfReviveQteStagesCount.coerceIn(1, 10))
        selfReviveQteFailureTraumaPenalty.set(data.selfReviveQteFailureTraumaPenalty.coerceIn(0, 2))
        selfReviveCancelCountsAsFail.set(data.selfReviveCancelCountsAsFail)
        selfReviveHitForgiveness.set(data.selfReviveHitForgiveness.coerceIn(0.0, 0.15))
        selfReviveQteAcceptSpace.set(data.selfReviveQteAcceptSpace)
        enableCarrySystem.set(data.enableCarrySystem)
        carryPrincessSpeedMultiplier.set(data.carryPrincessSpeedMultiplier.coerceIn(0.25, 1.25))
        carryPrincessAllowSprint.set(data.carryPrincessAllowSprint)
        carryPrincessTimerMultiplier.set(data.carryPrincessTimerMultiplier.coerceIn(0.10, 1.50))
        carryPiggybackSpeedMultiplier.set(data.carryPiggybackSpeedMultiplier.coerceIn(0.25, 1.00))
        carryPiggybackAllowAttack.set(data.carryPiggybackAllowAttack)
        carryAutoSwitchToPrincessOnSevere.set(data.carryAutoSwitchToPrincessOnSevere)
        dropCarryOnHeavyDamageThreshold.set(data.dropCarryOnHeavyDamageThreshold.coerceIn(0.0, 100.0))
        dropLightCarryIntoHalfKneeling.set(data.dropLightCarryIntoHalfKneeling)
        enableCarryStabilize.set(data.enableCarryStabilize)
        carryStabilizeTimerMultiplier.set(data.carryStabilizeTimerMultiplier.coerceIn(0.15, 1.0))
        carryStabilizeMaxReviveSpeedBonus.set(data.carryStabilizeMaxReviveSpeedBonus.coerceIn(0.0, 0.75))
        enableCoopCarryAssist.set(data.enableCoopCarryAssist)
        coopCarryAssistMaxProgress.set(data.coopCarryAssistMaxProgress.coerceIn(0.0, 0.90))
        princessCarryWideCollision.set(data.princessCarryWideCollision)
        armorAddsCarryWeight.set(data.armorAddsCarryWeight)
        armorWeightPerPoint.set(data.armorWeightPerPoint.coerceIn(0.0, 0.25))
        enableCarryThrow.set(data.enableCarryThrow)
        carryThrowBasePower.set(data.carryThrowBasePower.coerceIn(0.2, 2.5))
        maxCarryScaleRatio.set(data.maxCarryScaleRatio.coerceIn(0.0, 5.0))
        enableNativeCorpse.set(data.enableNativeCorpse)
        disableNativeCorpseIfCorpseModLoaded.set(data.disableNativeCorpseIfCorpseModLoaded)
        corpseDespawnMinutes.set(data.corpseDespawnMinutes.coerceIn(0, 1440))
        enableCorpseDecomposition.set(data.enableCorpseDecomposition)
        corpseFullDecompositionMinutes.set(data.corpseFullDecompositionMinutes.coerceIn(1, 720))
        corpseDespawnWhenEmpty.set(data.corpseDespawnWhenEmpty)
        corpseWithItemsDespawnDays.set(data.corpseWithItemsDespawnDays.coerceIn(0.0, 365.0))
        corpseFullDecompositionDays.set(data.corpseFullDecompositionDays.coerceIn(0.05, 100.0))
        emptyCorpseDespawnAfterSkeletonDays.set(data.emptyCorpseDespawnAfterSkeletonDays.coerceIn(0.0, 365.0))
        maxEmptyCorpsesPerPlayer.set(data.maxEmptyCorpsesPerPlayer.coerceIn(0, 50))
        corpseDuplicateItemThreshold.set(data.corpseDuplicateItemThreshold.coerceIn(0, 100))
        corpseDuplicateCheckGlobal.set(data.corpseDuplicateCheckGlobal)
        corpseDissolveDurationTicks.set(data.corpseDissolveDurationTicks.coerceIn(5, 100))
        maxResurrectDecomposition.set(data.maxResurrectDecomposition.coerceIn(0.05, 1.01))
        val safeResStage = if (data.resurrectInitialStage == DownedStage.SEVERE) DownedStage.MEDIUM else data.resurrectInitialStage
        resurrectInitialStage.set(safeResStage)
        clampAnimationScale.set(data.clampAnimationScale)
        minAnimationScale.set(data.minAnimationScale.coerceIn(0.05, 4.0))
        maxAnimationScale.set(data.maxAnimationScale.coerceIn(0.5, 16.0))
        enableDistressFlare.set(data.enableDistressFlare)
        flareDurationSeconds.set(data.flareDurationSeconds.coerceIn(5, 300))
        flareMaxHeightBlocks.set(data.flareMaxHeightBlocks.coerceIn(32, 1000))
        flareVisibilityRangeBlocks.set(data.flareVisibilityRangeBlocks.coerceIn(64.0, 2000.0))
        flareChatAlertRadius.set(data.flareChatAlertRadius.coerceIn(0.0, 2000.0))
        artifactsMode.set(data.artifactsMode)
        allowCorpseItemDeposit.set(data.allowCorpseItemDeposit)
        lightProneSwimSpeedFactor.set(data.lightProneSwimSpeedFactor.coerceIn(0.30, 1.00))
        mediumWaterSpeedFactor.set(data.mediumWaterSpeedFactor.coerceIn(0.10, 0.80))
        severeSupinePartialBuoyancy.set(data.severeSupinePartialBuoyancy)
        autoInflateLifeVestInWater.set(data.autoInflateLifeVestInWater)
        SPEC.save()
    }

    fun save() {
        if (SPEC.isLoaded) SPEC.save()
    }
}
