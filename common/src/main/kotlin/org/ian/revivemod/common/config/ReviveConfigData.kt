package org.ian.revivemod.common.config

import org.ian.revivemod.common.damage.DamageLedger
import org.ian.revivemod.common.forensics.ChatAudience
import org.ian.revivemod.common.forensics.ForensicDetailLevel
import org.ian.revivemod.common.model.DownedStage

/**
 * Controls which players receive downed/worsened/death chat broadcasts.
 */
enum class ChatVisibilityMode(val serializedName: String) {
    GLOBAL("global"),
    RADIUS("radius"),
    TEAM_ONLY("team_only");

    companion object {
        fun fromName(name: String): ChatVisibilityMode? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Controls when the `LIGHT` stage Self-Revive QTE mini-challenge is available.
 */
enum class SelfReviveQteMode(val serializedName: String) {
    SINGLEPLAYER_ONLY("singleplayer_only"),
    ALWAYS("always"),
    DISABLED("disabled");

    companion object {
        fun fromName(name: String): SelfReviveQteMode? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Controls availability of ReviveMod's optional attribute artifacts (`stasis_hourglass`, etc.):
 * - `CURIOS_ONLY` (default): enabled & shown in creative tabs only when Curios mod is loaded.
 * - `ALWAYS_ENABLED`: usable via offhand even without Curios installed.
 * - `DISABLED`: artifacts disabled.
 */
enum class ArtifactsMode(val serializedName: String) {
    CURIOS_ONLY("curios_only"),
    ALWAYS_ENABLED("always_enabled"),
    DISABLED("disabled");

    companion object {
        fun fromName(name: String): ArtifactsMode? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Immutable configuration snapshot consumed by the pure Kotlin state machine,
 * movement calculator, climb controller, revive session manager, relapse calculator, and timer modifiers.
 */
data class ReviveConfigData(
    val enabled: Boolean = true,
    val lightEnabled: Boolean = true,
    val mediumEnabled: Boolean = true,
    val severeEnabled: Boolean = true,
    val initialStage: DownedStage = DownedStage.LIGHT,
    val lightDurationTicks: Int = 600,
    val mediumDurationTicks: Int = 900,
    val severeDurationTicks: Int = 1200,
    val canDefendInLight: Boolean = true,
    val allowAttackInLight: Boolean = true,
    val allowShieldInLight: Boolean = true,
    val severePunishmentsEnabled: Boolean = true,
    val severeTraumaDurationTicks: Int = 12000, // 600s default (configurable)
    // Phase 4: Configurable Trauma / Injury system across LIGHT, MEDIUM, and SEVERE
    val enableTraumaSystem: Boolean = true,
    val lightTraumaEnabled: Boolean = true,
    val lightTraumaMinRepeatedDowns: Int = 2,
    val lightTraumaDurationTicks: Int = 1800, // 90s default
    val mediumTraumaEnabled: Boolean = true,
    val mediumTraumaDurationTicks: Int = 4800, // 240s default
    val severeTraumaEnabled: Boolean = true,
    val traumaDebuffMultiplier: Double = 1.0,
    val severeRequiresRestOrTreatment: Boolean = false,
    val traumaBedRestMultiplier: Double = 5.0,
    val severeNightSleepReduction: Double = 0.55,
    val treatmentReductionPercent: Double = 0.45,
    val allowDaytimeBedRestForTrauma: Boolean = true,
    val maxTraumaDurationTicks: Int = 24000, // 20 min stacking cap
    // Phase 4.95: 6-part pre-existing trauma downed-duration reduction
    val traumaDownedReductionLight: Double = 0.033,
    val traumaDownedReductionMedium: Double = 0.050,
    val traumaDownedReductionSevere: Double = 0.083,
    val traumaDownedReductionMaxCap: Double = 0.50,
    // Phase 4.95: Luck & Unluck (Attributes.LUCK) trauma & QTE integration
    val traumaBaseChance: Double = 0.95,
    val luckTraumaChanceReductionPerPoint: Double = 0.10,
    val luckMinTraumaChance: Double = 0.15,
    val unluckTraumaChanceIncreasePerPoint: Double = 0.10,
    val unluckTraumaDurationIncreasePerPoint: Double = 0.12,
    val unluckTreatmentPenaltyPerPoint: Double = 0.12,
    val unluckMinTreatmentEffectiveness: Double = 0.25,
    val luckQteSaveChancePerPoint: Double = 0.05,
    val luckQteSaveChanceCap: Double = 0.35,
    val damageLedgerWindowTicks: Long = DamageLedger.DEFAULT_WINDOW_TICKS,
    val lethalGraceTicks: Int = 10,
    val bypassOnUnblockableKill: Boolean = true,
    // Movement, Back Crawl, Roll, Fall & Climb
    val lightSupineSpeed: Double = 0.035,
    val lightSupineStrafeFactor: Double = 0.15,
    val lightSupineFeetFactor: Double = 0.0,
    val backCrawlPulseDistance: Double = 0.65,
    val backCrawlPushTicks: Int = 9,
    val backCrawlPauseTicks: Int = 7,
    val lightProneSpeed: Double = 0.18,
    val proneSideBackSpeedFactor: Double = 0.50,
    val mediumCrawlSpeed: Double = 0.025,
    val rollDurationTicks: Int = 12,
    val rollCooldownTicks: Int = 20,
    val allowRollInMedium: Boolean = true,
    val fallDurationTicks: Int = 10,
    val dropBackDurationTicks: Int = 7,
    val climbDurationTicks: Int = 30,
    val climbCommitThreshold: Double = 0.55,
    val allowClimbInMedium: Boolean = true,
    val allowClimbInLightProne: Boolean = true,
    // Revive sessions & HALF_KNEELING checkpoint
    val lightReviveSeconds: Double = 3.0,
    val mediumReviveSeconds: Double = 5.0,
    val severeReviveSeconds: Double = 8.0,
    val extraHelperSpeedBonus: Double = 0.45,
    val mainHandNormalItemRevivePenalty: Double = 0.05,
    val mainHandToolRevivePenalty: Double = 0.10,
    val crampedRevivePenalty: Double = 0.05,
    val smallHelpingLargeRevivePenalty: Double = 0.25,
    val maxReviveHelpers: Int = 4,
    val reviveRangeBlocks: Double = 1.7,
    val reviveProgressDecayPerSecond: Double = 0.35,
    val resetReviveProgressOnCancel: Boolean = false,
    val cancelReviveOnHelperDamage: Boolean = true,
    val lightReviveHealth: Float = 8.0f,
    val mediumReviveHealth: Float = 6.0f,
    val severeReviveHealth: Float = 4.0f,
    // Phase 3.5: Stage entry health
    val lightEntryHealth: Float = 6.0f,
    val mediumEntryHealth: Float = 6.0f,
    val severeEntryHealth: Float = 6.0f,
    // Phase 3.5: HALF_KNEELING checkpoint & self-standup
    val halfKneelingCheckpointProgress: Double = 0.50,
    val halfKneelingTimerTicks: Int = 600,
    val selfStandupSlowFactor: Double = 4.0,
    val autoSelfStandupInHalfKneeling: Boolean = false,
    // Phase 3.5: Timer survival modifiers
    val stationaryTimerReduction: Double = 0.25,
    val fullHealthTimerReduction: Double = 0.05,
    val fullFoodTimerReduction: Double = 0.05,
    // Phase 3.5: Relapse vulnerability window
    val relapseWindowTicks: Long = 1200L, // 60s
    val relapseLight2ndFallChance: Double = 0.25,
    val relapseLight3rdFallChance: Double = 0.50,
    val relapseLight4thFallChance: Double = 0.75,
    val relapseLightGuaranteedFallCount: Int = 5,
    // Phase 3.5 / 5.95: Chat broadcast visibility & RP forensic privacy
    val chatVisibilityMode: ChatVisibilityMode = ChatVisibilityMode.GLOBAL,
    val chatBroadcastRadiusBlocks: Double = 48.0,
    val chatDownedAlertsAudience: ChatAudience = ChatAudience.ALL,
    val chatTimelineHoverAudience: ChatAudience = ChatAudience.ALL,
    val chatForensicDetailLevel: ForensicDetailLevel = ForensicDetailLevel.FULL,
    val corpseAutopsyDetailLevel: ForensicDetailLevel = ForensicDetailLevel.FULL,
    // Phase 3.8: Mob aggro / targeting rules by downed stage
    val mobsIgnoreLight: Boolean = false,
    val mobsIgnoreMedium: Boolean = true,
    val mobsIgnoreSevere: Boolean = true,
    // Phase 3.9: Persistent offline downed body (anti-combat-log / anti-crash)
    val persistOfflineDownedPlayer: Boolean = true,
    // Phase 4.9: Give Up (hold key to escalate / die) & Self-Revive QTE mini-challenge
    val enableGiveUp: Boolean = true,
    val giveUpLightToMediumSeconds: Double = 3.0,
    val giveUpMediumToSevereSeconds: Double = 3.0,
    val giveUpSevereToDeathSeconds: Double = 3.0,
    val giveUpSevereDirectSeconds: Double = 6.0,
    val selfReviveQteMode: SelfReviveQteMode = SelfReviveQteMode.SINGLEPLAYER_ONLY,
    val selfReviveQteRequiresNoSevereTrauma: Boolean = true,
    val selfReviveQteStagesCount: Int = 5,
    val selfReviveQteFailureTraumaPenalty: Int = 1,
    val selfReviveCancelCountsAsFail: Boolean = true,
    val selfReviveHitForgiveness: Double = 0.025,
    val selfReviveQteAcceptSpace: Boolean = true,
    // Phase 5: Carry system (Princess Carry vs Piggyback)
    val enableCarrySystem: Boolean = true,
    val carryPrincessSpeedMultiplier: Double = 0.88,
    val carryPrincessAllowSprint: Boolean = true,
    val carryPrincessTimerMultiplier: Double = 0.60,
    val carryPiggybackSpeedMultiplier: Double = 0.68,
    val carryPiggybackAllowAttack: Boolean = true,
    val carryAutoSwitchToPrincessOnSevere: Boolean = true,
    val dropCarryOnHeavyDamageThreshold: Double = 6.0,
    // Phase 5.5: Tactical rescue carry mechanics
    val dropLightCarryIntoHalfKneeling: Boolean = true,
    val enableCarryStabilize: Boolean = true,
    val carryStabilizeTimerMultiplier: Double = 0.25,
    val carryStabilizeMaxReviveSpeedBonus: Double = 0.30,
    val enableCoopCarryAssist: Boolean = true,
    val coopCarryAssistMaxProgress: Double = 0.50,
    // Phase 5.8: Wide door collision, Body Weight & Carry Throw
    val princessCarryWideCollision: Boolean = true,
    val armorAddsCarryWeight: Boolean = true,
    val armorWeightPerPoint: Double = 0.025,
    val enableCarryThrow: Boolean = true,
    val carryThrowBasePower: Double = 0.85,
    // Phase 5.9: Scale ratio limit for Carry (carriedScale / carrierScale; 0.0 = unlimited)
    val maxCarryScaleRatio: Double = 1.60,
    // Phase 5 / 5.8: Native Corpse Entity, MC-Day Decomposition & Anti-Spam
    val enableNativeCorpse: Boolean = true,
    val disableNativeCorpseIfCorpseModLoaded: Boolean = true,
    val corpseDespawnMinutes: Int = 60,
    val enableCorpseDecomposition: Boolean = true,
    val corpseFullDecompositionMinutes: Int = 60,
    val corpseDespawnWhenEmpty: Boolean = false,
    val corpseWithItemsDespawnDays: Double = 0.0,
    val corpseFullDecompositionDays: Double = 3.0,
    val emptyCorpseDespawnAfterSkeletonDays: Double = 2.0,
    val maxEmptyCorpsesPerPlayer: Int = 2,
    val corpseDuplicateItemThreshold: Int = 5,
    val corpseDuplicateCheckGlobal: Boolean = false,
    // Phase 5.95: Corpse dissolve duration & GM3 resurrection settings
    val corpseDissolveDurationTicks: Int = 25,
    val maxResurrectDecomposition: Double = 0.75,
    val resurrectInitialStage: DownedStage = DownedStage.LIGHT,
    // Phase 6B: Free scale support, Distress Flare, and optional Curios Artifacts
    val clampAnimationScale: Boolean = false,
    val minAnimationScale: Double = 0.5,
    val maxAnimationScale: Double = 2.0,
    val enableDistressFlare: Boolean = true,
    val flareDurationSeconds: Int = 45,
    val flareMaxHeightBlocks: Int = 500,
    val flareVisibilityRangeBlocks: Double = 1000.0,
    val flareChatAlertRadius: Double = 0.0,
    val artifactsMode: ArtifactsMode = ArtifactsMode.CURIOS_ONLY,
    // Phase 7.5A: Corpse item deposit & downed water swimming / life vest physics
    val allowCorpseItemDeposit: Boolean = true,
    val lightProneSwimSpeedFactor: Double = 0.70,
    val mediumWaterSpeedFactor: Double = 0.42,
    val severeSupinePartialBuoyancy: Boolean = true,
    val autoInflateLifeVestInWater: Boolean = false
) {
    /** Backwards-compatible alias for normal main-hand item penalty. */
    val mainHandItemRevivePenalty: Double
        get() = mainHandNormalItemRevivePenalty
    fun isStageEnabled(stage: DownedStage): Boolean = when (stage) {
        DownedStage.ALIVE -> true
        DownedStage.LIGHT -> lightEnabled
        DownedStage.MEDIUM -> mediumEnabled
        DownedStage.SEVERE -> severeEnabled
    }

    fun enabledDownedStages(): List<DownedStage> =
        DownedStage.DOWNED_STAGES.filter(::isStageEnabled)

    fun resolveInitialStage(): DownedStage? {
        if (!enabled) return null
        val requested = if (initialStage == DownedStage.ALIVE) DownedStage.LIGHT else initialStage
        val enabledStages = enabledDownedStages()
        if (enabledStages.isEmpty()) return null
        return enabledStages.firstOrNull { it.severityOrder >= requested.severityOrder }
            ?: enabledStages.first()
    }

    fun nextStageAfter(currentStage: DownedStage): DownedStage? {
        if (!enabled) return null
        return enabledDownedStages().firstOrNull { it.severityOrder > currentStage.severityOrder }
    }

    fun durationTicksFor(stage: DownedStage): Int = when (stage) {
        DownedStage.ALIVE -> 0
        DownedStage.LIGHT -> lightDurationTicks.coerceAtLeast(1)
        DownedStage.MEDIUM -> mediumDurationTicks.coerceAtLeast(1)
        DownedStage.SEVERE -> severeDurationTicks.coerceAtLeast(1)
    }

    fun entryHealthFor(stage: DownedStage, downedHealthBonus: Double = 0.0): Float {
        val base = when (stage) {
            DownedStage.ALIVE -> 20.0f
            DownedStage.LIGHT -> lightEntryHealth.coerceAtLeast(1.0f)
            DownedStage.MEDIUM -> mediumEntryHealth.coerceAtLeast(1.0f)
            DownedStage.SEVERE -> severeEntryHealth.coerceAtLeast(1.0f)
        }
        return if (stage == DownedStage.ALIVE) base else (base + downedHealthBonus.toFloat()).coerceAtLeast(1.0f)
    }

    fun reviveDurationTicksFor(stage: DownedStage): Double {
        val seconds = when (stage) {
            DownedStage.ALIVE -> 1.0
            DownedStage.LIGHT -> lightReviveSeconds
            DownedStage.MEDIUM -> mediumReviveSeconds
            DownedStage.SEVERE -> severeReviveSeconds
        }
        return (seconds * 20.0).coerceAtLeast(1.0)
    }

    fun reviveHealthFor(stage: DownedStage): Float = when (stage) {
        DownedStage.ALIVE -> 20.0f
        DownedStage.LIGHT -> lightReviveHealth.coerceAtLeast(1.0f)
        DownedStage.MEDIUM -> mediumReviveHealth.coerceAtLeast(1.0f)
        DownedStage.SEVERE -> severeReviveHealth.coerceAtLeast(1.0f)
    }

    companion object {
        val DEFAULT = ReviveConfigData()
    }
}
