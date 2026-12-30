package org.ian.revivemod.common.config.ui

import org.ian.revivemod.common.config.ArtifactsMode
import org.ian.revivemod.common.config.ChatVisibilityMode
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.config.SelfReviveQteMode
import org.ian.revivemod.common.forensics.ChatAudience
import org.ian.revivemod.common.forensics.ForensicDetailLevel
import org.ian.revivemod.common.model.DownedStage

/**
 * Pure Kotlin registry of all ReviveMod configuration options organized into 7 categories,
 * with featured highlights at the top of each section and an executive `OVERVIEW` dashboard.
 */
object ConfigCatalog {

    private val STAGE_DOWNED_OPTIONS = listOf("LIGHT", "MEDIUM", "SEVERE")
    private val RESURRECT_STAGE_OPTIONS = listOf("ALIVE", "LIGHT", "MEDIUM")
    private val QTE_MODE_OPTIONS = SelfReviveQteMode.entries.map { it.name }
    private val CHAT_VIS_OPTIONS = ChatVisibilityMode.entries.map { it.name }
    private val CHAT_AUDIENCE_OPTIONS = ChatAudience.entries.map { it.name }
    private val FORENSIC_LEVEL_OPTIONS = ForensicDetailLevel.entries.map { it.name }
    private val HUD_STYLE_OPTIONS = listOf("MODERN", "SIMPLE_TEXT")
    private val SILHOUETTE_POS_OPTIONS = listOf("BOTTOM_RIGHT", "TOP_RIGHT", "BOTTOM_LEFT", "TOP_LEFT", "HOTBAR_LEFT")
    private val CPM_MODE_OPTIONS = listOf("AUTO", "ALWAYS_VANILLA_MODEL_BRIDGE", "FORCE_ARTICULATED_RIG")
    private val FLARE_QUALITY_OPTIONS = listOf("AUTO", "HIGH", "MEDIUM", "LOW")
    private val ARTIFACTS_MODE_OPTIONS = ArtifactsMode.entries.map { it.name }

    private fun sBool(
        key: String,
        cat: ConfigCategory,
        featured: Boolean = false,
        get: (ReviveConfigData) -> Boolean,
        set: (ReviveConfigData, Boolean) -> ReviveConfigData
    ) = ConfigDescriptor(
        key = key,
        category = cat,
        scope = ConfigScope.SERVER,
        valueType = ConfigValueType.BoolType,
        isFeatured = featured,
        getter = { get(it.server) },
        setter = { d, v -> d.copy(server = set(d.server, v as Boolean)) }
    )

    private fun sInt(
        key: String,
        cat: ConfigCategory,
        min: Int,
        max: Int,
        step: Int = 1,
        suffix: String = "",
        featured: Boolean = false,
        get: (ReviveConfigData) -> Int,
        set: (ReviveConfigData, Int) -> ReviveConfigData
    ) = ConfigDescriptor(
        key = key,
        category = cat,
        scope = ConfigScope.SERVER,
        valueType = ConfigValueType.IntType(min, max, step, suffix),
        isFeatured = featured,
        getter = { get(it.server) },
        setter = { d, v -> d.copy(server = set(d.server, v as Int)) }
    )

    private fun sDouble(
        key: String,
        cat: ConfigCategory,
        min: Double,
        max: Double,
        step: Double = 0.05,
        decimals: Int = 2,
        suffix: String = "",
        featured: Boolean = false,
        get: (ReviveConfigData) -> Double,
        set: (ReviveConfigData, Double) -> ReviveConfigData
    ) = ConfigDescriptor(
        key = key,
        category = cat,
        scope = ConfigScope.SERVER,
        valueType = ConfigValueType.DoubleType(min, max, step, decimals, suffix),
        isFeatured = featured,
        getter = { get(it.server) },
        setter = { d, v -> d.copy(server = set(d.server, v as Double)) }
    )

    private fun sEnum(
        key: String,
        cat: ConfigCategory,
        options: List<String>,
        langPrefix: String,
        featured: Boolean = false,
        get: (ReviveConfigData) -> String,
        set: (ReviveConfigData, String) -> ReviveConfigData
    ) = ConfigDescriptor(
        key = key,
        category = cat,
        scope = ConfigScope.SERVER,
        valueType = ConfigValueType.EnumType(options, langPrefix),
        isFeatured = featured,
        getter = { get(it.server) },
        setter = { d, v -> d.copy(server = set(d.server, v as String)) }
    )

    private fun cBool(
        key: String,
        featured: Boolean = false,
        get: (ClientConfigData) -> Boolean,
        set: (ClientConfigData, Boolean) -> ClientConfigData
    ) = ConfigDescriptor(
        key = key,
        category = ConfigCategory.CLIENT,
        scope = ConfigScope.CLIENT,
        valueType = ConfigValueType.BoolType,
        isFeatured = featured,
        getter = { get(it.client) },
        setter = { d, v -> d.copy(client = set(d.client, v as Boolean)) }
    )

    private fun cInt(
        key: String,
        min: Int,
        max: Int,
        step: Int = 2,
        suffix: String = "",
        featured: Boolean = false,
        get: (ClientConfigData) -> Int,
        set: (ClientConfigData, Int) -> ClientConfigData
    ) = ConfigDescriptor(
        key = key,
        category = ConfigCategory.CLIENT,
        scope = ConfigScope.CLIENT,
        valueType = ConfigValueType.IntType(min, max, step, suffix),
        isFeatured = featured,
        getter = { get(it.client) },
        setter = { d, v -> d.copy(client = set(d.client, v as Int)) }
    )

    private fun cDouble(
        key: String,
        min: Double,
        max: Double,
        step: Double = 0.05,
        decimals: Int = 2,
        suffix: String = "",
        featured: Boolean = false,
        get: (ClientConfigData) -> Double,
        set: (ClientConfigData, Double) -> ClientConfigData
    ) = ConfigDescriptor(
        key = key,
        category = ConfigCategory.CLIENT,
        scope = ConfigScope.CLIENT,
        valueType = ConfigValueType.DoubleType(min, max, step, decimals, suffix),
        isFeatured = featured,
        getter = { get(it.client) },
        setter = { d, v -> d.copy(client = set(d.client, v as Double)) }
    )

    private fun cEnum(
        key: String,
        options: List<String>,
        langPrefix: String,
        featured: Boolean = false,
        get: (ClientConfigData) -> String,
        set: (ClientConfigData, String) -> ClientConfigData
    ) = ConfigDescriptor(
        key = key,
        category = ConfigCategory.CLIENT,
        scope = ConfigScope.CLIENT,
        valueType = ConfigValueType.EnumType(options, langPrefix),
        isFeatured = featured,
        getter = { get(it.client) },
        setter = { d, v -> d.copy(client = set(d.client, v as String)) }
    )

    /**
     * Featured quick-access keys displayed as executive cards on the `OVERVIEW` tab.
     * Every key points to its canonical descriptor so values & pending-change counts never duplicate.
     */
    val overviewFeaturedKeys: List<String> = listOf(
        "enabled",
        "enableTraumaSystem",
        "enableCarrySystem",
        "enableNativeCorpse",
        "enableDistressFlare",
        "artifactsMode",
        "persistOfflineDownedPlayer",
        "enableGiveUp",
        "selfReviveQteMode",
        "mobsIgnoreMedium",
        "chatForensicDetailLevel"
    )

    /** Canonical deduplicated list of all configurable options across the 7 categories. */
    val allDescriptors: List<ConfigDescriptor> = listOf(
        // =========================================================================
        // 1. OVERVIEW (Global Master Switch)
        // =========================================================================
        sBool("enabled", ConfigCategory.OVERVIEW, featured = true, { it.enabled }) { c, v -> c.copy(enabled = v) },

        // =========================================================================
        // 2. STAGES & MOVEMENT
        // =========================================================================
        sEnum("initialStage", ConfigCategory.STAGES, STAGE_DOWNED_OPTIONS, "config.revivemod.enum.stage.", featured = true,
            { it.initialStage.name }) { c, v -> c.copy(initialStage = DownedStage.fromName(v) ?: DownedStage.LIGHT) },
        sBool("lightEnabled", ConfigCategory.STAGES, featured = true, { it.lightEnabled }) { c, v -> c.copy(lightEnabled = v) },
        sBool("mediumEnabled", ConfigCategory.STAGES, featured = true, { it.mediumEnabled }) { c, v -> c.copy(mediumEnabled = v) },
        sBool("severeEnabled", ConfigCategory.STAGES, featured = true, { it.severeEnabled }) { c, v -> c.copy(severeEnabled = v) },
        sInt("lightDurationTicks", ConfigCategory.STAGES, 20, 72000, step = 20, suffix = "t", featured = true,
            { it.lightDurationTicks }) { c, v -> c.copy(lightDurationTicks = v) },
        sInt("mediumDurationTicks", ConfigCategory.STAGES, 20, 72000, step = 20, suffix = "t", featured = true,
            { it.mediumDurationTicks }) { c, v -> c.copy(mediumDurationTicks = v) },
        sInt("severeDurationTicks", ConfigCategory.STAGES, 20, 72000, step = 20, suffix = "t", featured = true,
            { it.severeDurationTicks }) { c, v -> c.copy(severeDurationTicks = v) },
        sBool("canDefendInLight", ConfigCategory.STAGES, featured = true, { it.canDefendInLight }) { c, v -> c.copy(canDefendInLight = v) },

        sBool("allowAttackInLight", ConfigCategory.STAGES, false, { it.allowAttackInLight }) { c, v -> c.copy(allowAttackInLight = v) },
        sBool("allowShieldInLight", ConfigCategory.STAGES, false, { it.allowShieldInLight }) { c, v -> c.copy(allowShieldInLight = v) },
        sDouble("lightEntryHealth", ConfigCategory.STAGES, 1.0, 20.0, step = 1.0, decimals = 1, suffix = " HP",
            get = { it.lightEntryHealth.toDouble() }) { c, v -> c.copy(lightEntryHealth = v.toFloat()) },
        sDouble("mediumEntryHealth", ConfigCategory.STAGES, 1.0, 20.0, step = 1.0, decimals = 1, suffix = " HP",
            get = { it.mediumEntryHealth.toDouble() }) { c, v -> c.copy(mediumEntryHealth = v.toFloat()) },
        sDouble("severeEntryHealth", ConfigCategory.STAGES, 1.0, 20.0, step = 1.0, decimals = 1, suffix = " HP",
            get = { it.severeEntryHealth.toDouble() }) { c, v -> c.copy(severeEntryHealth = v.toFloat()) },
        sDouble("lightProneSpeed", ConfigCategory.STAGES, 0.0, 0.40, step = 0.01, decimals = 2,
            get = { it.lightProneSpeed }) { c, v -> c.copy(lightProneSpeed = v) },
        sDouble("proneSideBackSpeedFactor", ConfigCategory.STAGES, 0.0, 1.0, step = 0.05, decimals = 2, suffix = "x",
            get = { it.proneSideBackSpeedFactor }) { c, v -> c.copy(proneSideBackSpeedFactor = v) },
        sDouble("backCrawlPulseDistance", ConfigCategory.STAGES, 0.10, 1.50, step = 0.05, decimals = 2, suffix = "b",
            get = { it.backCrawlPulseDistance }) { c, v -> c.copy(backCrawlPulseDistance = v) },
        sDouble("mediumCrawlSpeed", ConfigCategory.STAGES, 0.0, 0.30, step = 0.005, decimals = 3,
            get = { it.mediumCrawlSpeed }) { c, v -> c.copy(mediumCrawlSpeed = v) },
        sInt("climbDurationTicks", ConfigCategory.STAGES, 5, 200, step = 5, suffix = "t",
            get = { it.climbDurationTicks }) { c, v -> c.copy(climbDurationTicks = v) },
        sDouble("climbCommitThreshold", ConfigCategory.STAGES, 0.30, 0.85, step = 0.05, decimals = 2,
            get = { it.climbCommitThreshold }) { c, v -> c.copy(climbCommitThreshold = v) },
        sBool("allowClimbInLightProne", ConfigCategory.STAGES, false, { it.allowClimbInLightProne }) { c, v -> c.copy(allowClimbInLightProne = v) },
        sBool("allowClimbInMedium", ConfigCategory.STAGES, false, { it.allowClimbInMedium }) { c, v -> c.copy(allowClimbInMedium = v) },
        sBool("allowRollInMedium", ConfigCategory.STAGES, false, { it.allowRollInMedium }) { c, v -> c.copy(allowRollInMedium = v) },
        sInt("relapseWindowTicks", ConfigCategory.STAGES, 0, 72000, step = 100, suffix = "t",
            get = { it.relapseWindowTicks.toInt() }) { c, v -> c.copy(relapseWindowTicks = v.toLong()) },
        sDouble("stationaryTimerReduction", ConfigCategory.STAGES, 0.0, 0.85, step = 0.05, decimals = 2,
            get = { it.stationaryTimerReduction }) { c, v -> c.copy(stationaryTimerReduction = v) },
        sBool("mobsIgnoreLight", ConfigCategory.STAGES, false, { it.mobsIgnoreLight }) { c, v -> c.copy(mobsIgnoreLight = v) },
        sBool("mobsIgnoreMedium", ConfigCategory.STAGES, false, { it.mobsIgnoreMedium }) { c, v -> c.copy(mobsIgnoreMedium = v) },
        sBool("mobsIgnoreSevere", ConfigCategory.STAGES, false, { it.mobsIgnoreSevere }) { c, v -> c.copy(mobsIgnoreSevere = v) },
        sBool("enableGiveUp", ConfigCategory.STAGES, false, { it.enableGiveUp }) { c, v -> c.copy(enableGiveUp = v) },
        sDouble("giveUpLightToMediumSeconds", ConfigCategory.STAGES, 0.5, 30.0, step = 0.5, decimals = 1, suffix = "s",
            get = { it.giveUpLightToMediumSeconds }) { c, v -> c.copy(giveUpLightToMediumSeconds = v) },
        sDouble("giveUpMediumToSevereSeconds", ConfigCategory.STAGES, 0.5, 30.0, step = 0.5, decimals = 1, suffix = "s",
            get = { it.giveUpMediumToSevereSeconds }) { c, v -> c.copy(giveUpMediumToSevereSeconds = v) },
        sDouble("giveUpSevereToDeathSeconds", ConfigCategory.STAGES, 0.5, 30.0, step = 0.5, decimals = 1, suffix = "s",
            get = { it.giveUpSevereToDeathSeconds }) { c, v -> c.copy(giveUpSevereToDeathSeconds = v) },
        sDouble("giveUpSevereDirectSeconds", ConfigCategory.STAGES, 0.5, 30.0, step = 0.5, decimals = 1, suffix = "s",
            get = { it.giveUpSevereDirectSeconds }) { c, v -> c.copy(giveUpSevereDirectSeconds = v) },
        sBool("bypassOnUnblockableKill", ConfigCategory.STAGES, false, { it.bypassOnUnblockableKill }) { c, v -> c.copy(bypassOnUnblockableKill = v) },
        sDouble("lightProneSwimSpeedFactor", ConfigCategory.STAGES, 0.30, 1.00, step = 0.05, decimals = 2, suffix = "x",
            get = { it.lightProneSwimSpeedFactor }) { c, v -> c.copy(lightProneSwimSpeedFactor = v) },
        sDouble("mediumWaterSpeedFactor", ConfigCategory.STAGES, 0.10, 0.80, step = 0.05, decimals = 2, suffix = "x",
            get = { it.mediumWaterSpeedFactor }) { c, v -> c.copy(mediumWaterSpeedFactor = v) },
        sBool("severeSupinePartialBuoyancy", ConfigCategory.STAGES, false, { it.severeSupinePartialBuoyancy }) { c, v -> c.copy(severeSupinePartialBuoyancy = v) },
        sBool("autoInflateLifeVestInWater", ConfigCategory.STAGES, false, { it.autoInflateLifeVestInWater }) { c, v -> c.copy(autoInflateLifeVestInWater = v) },

        // =========================================================================
        // 3. REVIVE & SCALE
        // =========================================================================
        sDouble("lightReviveSeconds", ConfigCategory.REVIVE, 0.5, 60.0, step = 0.5, decimals = 1, suffix = "s", featured = true,
            get = { it.lightReviveSeconds }) { c, v -> c.copy(lightReviveSeconds = v) },
        sDouble("mediumReviveSeconds", ConfigCategory.REVIVE, 0.5, 60.0, step = 0.5, decimals = 1, suffix = "s", featured = true,
            get = { it.mediumReviveSeconds }) { c, v -> c.copy(mediumReviveSeconds = v) },
        sDouble("severeReviveSeconds", ConfigCategory.REVIVE, 0.5, 60.0, step = 0.5, decimals = 1, suffix = "s", featured = true,
            get = { it.severeReviveSeconds }) { c, v -> c.copy(severeReviveSeconds = v) },
        sDouble("extraHelperSpeedBonus", ConfigCategory.REVIVE, 0.0, 2.0, step = 0.05, decimals = 2, featured = true,
            get = { it.extraHelperSpeedBonus }) { c, v -> c.copy(extraHelperSpeedBonus = v) },
        sEnum("selfReviveQteMode", ConfigCategory.REVIVE, QTE_MODE_OPTIONS, "config.revivemod.enum.qte.", featured = true,
            { it.selfReviveQteMode.name }) { c, v -> c.copy(selfReviveQteMode = SelfReviveQteMode.fromName(v) ?: SelfReviveQteMode.SINGLEPLAYER_ONLY) },
        sDouble("reviveRangeBlocks", ConfigCategory.REVIVE, 1.0, 6.0, step = 0.1, decimals = 1, suffix = "b", featured = true,
            get = { it.reviveRangeBlocks }) { c, v -> c.copy(reviveRangeBlocks = v) },

        sInt("maxReviveHelpers", ConfigCategory.REVIVE, 1, 8, step = 1,
            get = { it.maxReviveHelpers }) { c, v -> c.copy(maxReviveHelpers = v) },
        sDouble("mainHandNormalItemRevivePenalty", ConfigCategory.REVIVE, 0.0, 1.0, step = 0.05, decimals = 2,
            get = { it.mainHandNormalItemRevivePenalty }) { c, v -> c.copy(mainHandNormalItemRevivePenalty = v) },
        sDouble("mainHandToolRevivePenalty", ConfigCategory.REVIVE, 0.0, 1.0, step = 0.05, decimals = 2,
            get = { it.mainHandToolRevivePenalty }) { c, v -> c.copy(mainHandToolRevivePenalty = v) },
        sDouble("crampedRevivePenalty", ConfigCategory.REVIVE, 0.0, 0.90, step = 0.05, decimals = 2,
            get = { it.crampedRevivePenalty }) { c, v -> c.copy(crampedRevivePenalty = v) },
        sDouble("smallHelpingLargeRevivePenalty", ConfigCategory.REVIVE, 0.0, 2.0, step = 0.05, decimals = 2,
            get = { it.smallHelpingLargeRevivePenalty }) { c, v -> c.copy(smallHelpingLargeRevivePenalty = v) },
        sDouble("reviveProgressDecayPerSecond", ConfigCategory.REVIVE, 0.0, 5.0, step = 0.05, decimals = 2,
            get = { it.reviveProgressDecayPerSecond }) { c, v -> c.copy(reviveProgressDecayPerSecond = v) },
        sBool("resetReviveProgressOnCancel", ConfigCategory.REVIVE, false, { it.resetReviveProgressOnCancel }) { c, v -> c.copy(resetReviveProgressOnCancel = v) },
        sBool("cancelReviveOnHelperDamage", ConfigCategory.REVIVE, false, { it.cancelReviveOnHelperDamage }) { c, v -> c.copy(cancelReviveOnHelperDamage = v) },
        sDouble("lightReviveHealth", ConfigCategory.REVIVE, 1.0, 20.0, step = 1.0, decimals = 1, suffix = " HP",
            get = { it.lightReviveHealth.toDouble() }) { c, v -> c.copy(lightReviveHealth = v.toFloat()) },
        sDouble("mediumReviveHealth", ConfigCategory.REVIVE, 1.0, 20.0, step = 1.0, decimals = 1, suffix = " HP",
            get = { it.mediumReviveHealth.toDouble() }) { c, v -> c.copy(mediumReviveHealth = v.toFloat()) },
        sDouble("severeReviveHealth", ConfigCategory.REVIVE, 1.0, 20.0, step = 1.0, decimals = 1, suffix = " HP",
            get = { it.severeReviveHealth.toDouble() }) { c, v -> c.copy(severeReviveHealth = v.toFloat()) },
        sDouble("halfKneelingCheckpointProgress", ConfigCategory.REVIVE, 0.10, 0.95, step = 0.05, decimals = 2,
            get = { it.halfKneelingCheckpointProgress }) { c, v -> c.copy(halfKneelingCheckpointProgress = v) },
        sInt("halfKneelingTimerTicks", ConfigCategory.REVIVE, 20, 72000, step = 20, suffix = "t",
            get = { it.halfKneelingTimerTicks }) { c, v -> c.copy(halfKneelingTimerTicks = v) },
        sDouble("selfStandupSlowFactor", ConfigCategory.REVIVE, 1.0, 20.0, step = 0.5, decimals = 1, suffix = "x",
            get = { it.selfStandupSlowFactor }) { c, v -> c.copy(selfStandupSlowFactor = v) },
        sBool("autoSelfStandupInHalfKneeling", ConfigCategory.REVIVE, false, { it.autoSelfStandupInHalfKneeling }) { c, v -> c.copy(autoSelfStandupInHalfKneeling = v) },
        sInt("selfReviveQteStagesCount", ConfigCategory.REVIVE, 1, 10, step = 1,
            get = { it.selfReviveQteStagesCount }) { c, v -> c.copy(selfReviveQteStagesCount = v) },
        sBool("selfReviveQteRequiresNoSevereTrauma", ConfigCategory.REVIVE, false, { it.selfReviveQteRequiresNoSevereTrauma }) { c, v -> c.copy(selfReviveQteRequiresNoSevereTrauma = v) },
        sBool("selfReviveCancelCountsAsFail", ConfigCategory.REVIVE, false, { it.selfReviveCancelCountsAsFail }) { c, v -> c.copy(selfReviveCancelCountsAsFail = v) },
        sBool("selfReviveQteAcceptSpace", ConfigCategory.REVIVE, false, { it.selfReviveQteAcceptSpace }) { c, v -> c.copy(selfReviveQteAcceptSpace = v) },
        sBool("clampAnimationScale", ConfigCategory.REVIVE, false, { it.clampAnimationScale }) { c, v -> c.copy(clampAnimationScale = v) },
        sDouble("minAnimationScale", ConfigCategory.REVIVE, 0.05, 4.0, step = 0.05, decimals = 2, suffix = "x",
            get = { it.minAnimationScale }) { c, v -> c.copy(minAnimationScale = v) },
        sDouble("maxAnimationScale", ConfigCategory.REVIVE, 0.5, 16.0, step = 0.25, decimals = 2, suffix = "x",
            get = { it.maxAnimationScale }) { c, v -> c.copy(maxAnimationScale = v) },
        sBool("enableDistressFlare", ConfigCategory.REVIVE, true, { it.enableDistressFlare }) { c, v -> c.copy(enableDistressFlare = v) },
        sInt("flareDurationSeconds", ConfigCategory.REVIVE, 5, 300, step = 5, suffix = "s",
            get = { it.flareDurationSeconds }) { c, v -> c.copy(flareDurationSeconds = v) },
        sInt("flareMaxHeightBlocks", ConfigCategory.REVIVE, 32, 1000, step = 25, suffix = "b",
            get = { it.flareMaxHeightBlocks }) { c, v -> c.copy(flareMaxHeightBlocks = v) },
        sDouble("flareVisibilityRangeBlocks", ConfigCategory.REVIVE, 64.0, 2000.0, step = 50.0, decimals = 0, suffix = "b",
            get = { it.flareVisibilityRangeBlocks }) { c, v -> c.copy(flareVisibilityRangeBlocks = v) },
        sDouble("flareChatAlertRadius", ConfigCategory.REVIVE, 0.0, 2000.0, step = 25.0, decimals = 0, suffix = "b",
            get = { it.flareChatAlertRadius }) { c, v -> c.copy(flareChatAlertRadius = v) },

        // =========================================================================
        // 4. TRAUMA & LUCK
        // =========================================================================
        sBool("enableTraumaSystem", ConfigCategory.TRAUMA, featured = true, { it.enableTraumaSystem }) { c, v -> c.copy(enableTraumaSystem = v) },
        sBool("lightTraumaEnabled", ConfigCategory.TRAUMA, featured = true, { it.lightTraumaEnabled }) { c, v -> c.copy(lightTraumaEnabled = v) },
        sBool("mediumTraumaEnabled", ConfigCategory.TRAUMA, featured = true, { it.mediumTraumaEnabled }) { c, v -> c.copy(mediumTraumaEnabled = v) },
        sBool("severeTraumaEnabled", ConfigCategory.TRAUMA, featured = true, { it.severeTraumaEnabled }) { c, v -> c.copy(severeTraumaEnabled = v) },
        sBool("severeRequiresRestOrTreatment", ConfigCategory.TRAUMA, featured = true, { it.severeRequiresRestOrTreatment }) { c, v -> c.copy(severeRequiresRestOrTreatment = v) },
        sBool("allowDaytimeBedRestForTrauma", ConfigCategory.TRAUMA, featured = true, { it.allowDaytimeBedRestForTrauma }) { c, v -> c.copy(allowDaytimeBedRestForTrauma = v) },

        sInt("lightTraumaMinRepeatedDowns", ConfigCategory.TRAUMA, 1, 10, step = 1,
            get = { it.lightTraumaMinRepeatedDowns }) { c, v -> c.copy(lightTraumaMinRepeatedDowns = v) },
        sInt("lightTraumaDurationTicks", ConfigCategory.TRAUMA, 20, 72000, step = 100, suffix = "t",
            get = { it.lightTraumaDurationTicks }) { c, v -> c.copy(lightTraumaDurationTicks = v) },
        sInt("mediumTraumaDurationTicks", ConfigCategory.TRAUMA, 20, 72000, step = 100, suffix = "t",
            get = { it.mediumTraumaDurationTicks }) { c, v -> c.copy(mediumTraumaDurationTicks = v) },
        sInt("severeTraumaDurationTicks", ConfigCategory.TRAUMA, 20, 144000, step = 200, suffix = "t",
            get = { it.severeTraumaDurationTicks }) { c, v -> c.copy(severeTraumaDurationTicks = v) },
        sDouble("traumaDebuffMultiplier", ConfigCategory.TRAUMA, 0.0, 3.0, step = 0.05, decimals = 2, suffix = "x",
            get = { it.traumaDebuffMultiplier }) { c, v -> c.copy(traumaDebuffMultiplier = v) },
        sDouble("traumaBedRestMultiplier", ConfigCategory.TRAUMA, 1.0, 20.0, step = 0.5, decimals = 1, suffix = "x",
            get = { it.traumaBedRestMultiplier }) { c, v -> c.copy(traumaBedRestMultiplier = v) },
        sDouble("severeNightSleepReduction", ConfigCategory.TRAUMA, 0.0, 1.0, step = 0.05, decimals = 2,
            get = { it.severeNightSleepReduction }) { c, v -> c.copy(severeNightSleepReduction = v) },
        sDouble("treatmentReductionPercent", ConfigCategory.TRAUMA, 0.05, 1.0, step = 0.05, decimals = 2,
            get = { it.treatmentReductionPercent }) { c, v -> c.copy(treatmentReductionPercent = v) },
        sDouble("traumaDownedReductionLight", ConfigCategory.TRAUMA, 0.0, 0.25, step = 0.005, decimals = 3,
            get = { it.traumaDownedReductionLight }) { c, v -> c.copy(traumaDownedReductionLight = v) },
        sDouble("traumaDownedReductionMedium", ConfigCategory.TRAUMA, 0.0, 0.25, step = 0.005, decimals = 3,
            get = { it.traumaDownedReductionMedium }) { c, v -> c.copy(traumaDownedReductionMedium = v) },
        sDouble("traumaDownedReductionSevere", ConfigCategory.TRAUMA, 0.0, 0.25, step = 0.005, decimals = 3,
            get = { it.traumaDownedReductionSevere }) { c, v -> c.copy(traumaDownedReductionSevere = v) },
        sDouble("traumaDownedReductionMaxCap", ConfigCategory.TRAUMA, 0.0, 0.85, step = 0.05, decimals = 2,
            get = { it.traumaDownedReductionMaxCap }) { c, v -> c.copy(traumaDownedReductionMaxCap = v) },
        sDouble("traumaBaseChance", ConfigCategory.TRAUMA, 0.0, 1.0, step = 0.05, decimals = 2,
            get = { it.traumaBaseChance }) { c, v -> c.copy(traumaBaseChance = v) },
        sDouble("luckTraumaChanceReductionPerPoint", ConfigCategory.TRAUMA, 0.0, 0.50, step = 0.02, decimals = 2,
            get = { it.luckTraumaChanceReductionPerPoint }) { c, v -> c.copy(luckTraumaChanceReductionPerPoint = v) },
        sDouble("luckMinTraumaChance", ConfigCategory.TRAUMA, 0.0, 1.0, step = 0.05, decimals = 2,
            get = { it.luckMinTraumaChance }) { c, v -> c.copy(luckMinTraumaChance = v) },
        sDouble("unluckTraumaChanceIncreasePerPoint", ConfigCategory.TRAUMA, 0.0, 0.50, step = 0.02, decimals = 2,
            get = { it.unluckTraumaChanceIncreasePerPoint }) { c, v -> c.copy(unluckTraumaChanceIncreasePerPoint = v) },
        sDouble("unluckTraumaDurationIncreasePerPoint", ConfigCategory.TRAUMA, 0.0, 1.0, step = 0.02, decimals = 2,
            get = { it.unluckTraumaDurationIncreasePerPoint }) { c, v -> c.copy(unluckTraumaDurationIncreasePerPoint = v) },
        sDouble("luckQteSaveChancePerPoint", ConfigCategory.TRAUMA, 0.0, 0.25, step = 0.01, decimals = 2,
            get = { it.luckQteSaveChancePerPoint }) { c, v -> c.copy(luckQteSaveChancePerPoint = v) },
        sEnum("artifactsMode", ConfigCategory.TRAUMA, ARTIFACTS_MODE_OPTIONS, "config.revivemod.enum.artifacts.", featured = true,
            { it.artifactsMode.name }) { c, v -> c.copy(artifactsMode = ArtifactsMode.fromName(v) ?: ArtifactsMode.CURIOS_ONLY) },

        // =========================================================================
        // 5. CARRY & WEIGHT
        // =========================================================================
        sBool("enableCarrySystem", ConfigCategory.CARRY, featured = true, { it.enableCarrySystem }) { c, v -> c.copy(enableCarrySystem = v) },
        sBool("princessCarryWideCollision", ConfigCategory.CARRY, featured = true, { it.princessCarryWideCollision }) { c, v -> c.copy(princessCarryWideCollision = v) },
        sBool("armorAddsCarryWeight", ConfigCategory.CARRY, featured = true, { it.armorAddsCarryWeight }) { c, v -> c.copy(armorAddsCarryWeight = v) },
        sBool("dropLightCarryIntoHalfKneeling", ConfigCategory.CARRY, featured = true, { it.dropLightCarryIntoHalfKneeling }) { c, v -> c.copy(dropLightCarryIntoHalfKneeling = v) },
        sBool("enableCarryStabilize", ConfigCategory.CARRY, featured = true, { it.enableCarryStabilize }) { c, v -> c.copy(enableCarryStabilize = v) },
        sBool("enableCoopCarryAssist", ConfigCategory.CARRY, featured = true, { it.enableCoopCarryAssist }) { c, v -> c.copy(enableCoopCarryAssist = v) },
        sBool("enableCarryThrow", ConfigCategory.CARRY, featured = true, { it.enableCarryThrow }) { c, v -> c.copy(enableCarryThrow = v) },

        sDouble("carryPrincessSpeedMultiplier", ConfigCategory.CARRY, 0.25, 1.25, step = 0.05, decimals = 2, suffix = "x",
            get = { it.carryPrincessSpeedMultiplier }) { c, v -> c.copy(carryPrincessSpeedMultiplier = v) },
        sBool("carryPrincessAllowSprint", ConfigCategory.CARRY, false, { it.carryPrincessAllowSprint }) { c, v -> c.copy(carryPrincessAllowSprint = v) },
        sDouble("carryPrincessTimerMultiplier", ConfigCategory.CARRY, 0.10, 1.50, step = 0.05, decimals = 2, suffix = "x",
            get = { it.carryPrincessTimerMultiplier }) { c, v -> c.copy(carryPrincessTimerMultiplier = v) },
        sDouble("carryPiggybackSpeedMultiplier", ConfigCategory.CARRY, 0.25, 1.00, step = 0.05, decimals = 2, suffix = "x",
            get = { it.carryPiggybackSpeedMultiplier }) { c, v -> c.copy(carryPiggybackSpeedMultiplier = v) },
        sBool("carryPiggybackAllowAttack", ConfigCategory.CARRY, false, { it.carryPiggybackAllowAttack }) { c, v -> c.copy(carryPiggybackAllowAttack = v) },
        sBool("carryAutoSwitchToPrincessOnSevere", ConfigCategory.CARRY, false, { it.carryAutoSwitchToPrincessOnSevere }) { c, v -> c.copy(carryAutoSwitchToPrincessOnSevere = v) },
        sDouble("dropCarryOnHeavyDamageThreshold", ConfigCategory.CARRY, 0.0, 100.0, step = 1.0, decimals = 1, suffix = " HP",
            get = { it.dropCarryOnHeavyDamageThreshold }) { c, v -> c.copy(dropCarryOnHeavyDamageThreshold = v) },
        sDouble("carryStabilizeTimerMultiplier", ConfigCategory.CARRY, 0.15, 1.0, step = 0.05, decimals = 2, suffix = "x",
            get = { it.carryStabilizeTimerMultiplier }) { c, v -> c.copy(carryStabilizeTimerMultiplier = v) },
        sDouble("carryStabilizeMaxReviveSpeedBonus", ConfigCategory.CARRY, 0.0, 0.75, step = 0.05, decimals = 2,
            get = { it.carryStabilizeMaxReviveSpeedBonus }) { c, v -> c.copy(carryStabilizeMaxReviveSpeedBonus = v) },
        sDouble("coopCarryAssistMaxProgress", ConfigCategory.CARRY, 0.0, 0.90, step = 0.05, decimals = 2,
            get = { it.coopCarryAssistMaxProgress }) { c, v -> c.copy(coopCarryAssistMaxProgress = v) },
        sDouble("armorWeightPerPoint", ConfigCategory.CARRY, 0.0, 0.25, step = 0.005, decimals = 3,
            get = { it.armorWeightPerPoint }) { c, v -> c.copy(armorWeightPerPoint = v) },
        sDouble("carryThrowBasePower", ConfigCategory.CARRY, 0.20, 2.50, step = 0.05, decimals = 2, suffix = "x",
            get = { it.carryThrowBasePower }) { c, v -> c.copy(carryThrowBasePower = v) },
        sDouble("maxCarryScaleRatio", ConfigCategory.CARRY, 0.0, 5.0, step = 0.10, decimals = 2, suffix = "x",
            get = { it.maxCarryScaleRatio }) { c, v -> c.copy(maxCarryScaleRatio = v) },

        // =========================================================================
        // 6. CORPSE & FORENSICS
        // =========================================================================
        sBool("enableNativeCorpse", ConfigCategory.CORPSE_FORENSICS, featured = true, { it.enableNativeCorpse }) { c, v -> c.copy(enableNativeCorpse = v) },
        sBool("disableNativeCorpseIfCorpseModLoaded", ConfigCategory.CORPSE_FORENSICS, featured = true, { it.disableNativeCorpseIfCorpseModLoaded }) { c, v -> c.copy(disableNativeCorpseIfCorpseModLoaded = v) },
        sBool("enableCorpseDecomposition", ConfigCategory.CORPSE_FORENSICS, featured = true, { it.enableCorpseDecomposition }) { c, v -> c.copy(enableCorpseDecomposition = v) },
        sBool("persistOfflineDownedPlayer", ConfigCategory.CORPSE_FORENSICS, featured = true, { it.persistOfflineDownedPlayer }) { c, v -> c.copy(persistOfflineDownedPlayer = v) },
        sEnum("chatForensicDetailLevel", ConfigCategory.CORPSE_FORENSICS, FORENSIC_LEVEL_OPTIONS, "config.revivemod.enum.forensic.", featured = true,
            { it.chatForensicDetailLevel.name }) { c, v -> c.copy(chatForensicDetailLevel = ForensicDetailLevel.fromName(v) ?: ForensicDetailLevel.FULL) },
        sEnum("corpseAutopsyDetailLevel", ConfigCategory.CORPSE_FORENSICS, FORENSIC_LEVEL_OPTIONS, "config.revivemod.enum.forensic.", featured = true,
            { it.corpseAutopsyDetailLevel.name }) { c, v -> c.copy(corpseAutopsyDetailLevel = ForensicDetailLevel.fromName(v) ?: ForensicDetailLevel.FULL) },

        sDouble("corpseFullDecompositionDays", ConfigCategory.CORPSE_FORENSICS, 0.05, 100.0, step = 0.5, decimals = 2, suffix = "d",
            get = { it.corpseFullDecompositionDays }) { c, v -> c.copy(corpseFullDecompositionDays = v) },
        sDouble("corpseWithItemsDespawnDays", ConfigCategory.CORPSE_FORENSICS, 0.0, 365.0, step = 1.0, decimals = 1, suffix = "d",
            get = { it.corpseWithItemsDespawnDays }) { c, v -> c.copy(corpseWithItemsDespawnDays = v) },
        sDouble("emptyCorpseDespawnAfterSkeletonDays", ConfigCategory.CORPSE_FORENSICS, 0.0, 365.0, step = 0.5, decimals = 1, suffix = "d",
            get = { it.emptyCorpseDespawnAfterSkeletonDays }) { c, v -> c.copy(emptyCorpseDespawnAfterSkeletonDays = v) },
        sBool("corpseDespawnWhenEmpty", ConfigCategory.CORPSE_FORENSICS, false, { it.corpseDespawnWhenEmpty }) { c, v -> c.copy(corpseDespawnWhenEmpty = v) },
        sBool("allowCorpseItemDeposit", ConfigCategory.CORPSE_FORENSICS, false, { it.allowCorpseItemDeposit }) { c, v -> c.copy(allowCorpseItemDeposit = v) },
        sInt("maxEmptyCorpsesPerPlayer", ConfigCategory.CORPSE_FORENSICS, 0, 50, step = 1,
            get = { it.maxEmptyCorpsesPerPlayer }) { c, v -> c.copy(maxEmptyCorpsesPerPlayer = v) },
        sInt("corpseDuplicateItemThreshold", ConfigCategory.CORPSE_FORENSICS, 0, 100, step = 1,
            get = { it.corpseDuplicateItemThreshold }) { c, v -> c.copy(corpseDuplicateItemThreshold = v) },
        sBool("corpseDuplicateCheckGlobal", ConfigCategory.CORPSE_FORENSICS, false, { it.corpseDuplicateCheckGlobal }) { c, v -> c.copy(corpseDuplicateCheckGlobal = v) },
        sInt("corpseDissolveDurationTicks", ConfigCategory.CORPSE_FORENSICS, 5, 100, step = 5, suffix = "t",
            get = { it.corpseDissolveDurationTicks }) { c, v -> c.copy(corpseDissolveDurationTicks = v) },
        sDouble("maxResurrectDecomposition", ConfigCategory.CORPSE_FORENSICS, 0.05, 1.0, step = 0.05, decimals = 2,
            get = { it.maxResurrectDecomposition }) { c, v -> c.copy(maxResurrectDecomposition = v) },
        sEnum("resurrectInitialStage", ConfigCategory.CORPSE_FORENSICS, RESURRECT_STAGE_OPTIONS, "config.revivemod.enum.stage.",
            get = { it.resurrectInitialStage.name }) { c, v -> c.copy(resurrectInitialStage = DownedStage.fromName(v) ?: DownedStage.LIGHT) },
        sEnum("chatVisibilityMode", ConfigCategory.CORPSE_FORENSICS, CHAT_VIS_OPTIONS, "config.revivemod.enum.chat_vis.",
            get = { it.chatVisibilityMode.name }) { c, v -> c.copy(chatVisibilityMode = ChatVisibilityMode.fromName(v) ?: ChatVisibilityMode.GLOBAL) },
        sDouble("chatBroadcastRadiusBlocks", ConfigCategory.CORPSE_FORENSICS, 4.0, 512.0, step = 8.0, decimals = 0, suffix = "b",
            get = { it.chatBroadcastRadiusBlocks }) { c, v -> c.copy(chatBroadcastRadiusBlocks = v) },
        sEnum("chatDownedAlertsAudience", ConfigCategory.CORPSE_FORENSICS, CHAT_AUDIENCE_OPTIONS, "config.revivemod.enum.audience.",
            get = { it.chatDownedAlertsAudience.name }) { c, v -> c.copy(chatDownedAlertsAudience = ChatAudience.fromName(v) ?: ChatAudience.ALL) },
        sEnum("chatTimelineHoverAudience", ConfigCategory.CORPSE_FORENSICS, CHAT_AUDIENCE_OPTIONS, "config.revivemod.enum.audience.",
            get = { it.chatTimelineHoverAudience.name }) { c, v -> c.copy(chatTimelineHoverAudience = ChatAudience.fromName(v) ?: ChatAudience.ALL) },

        // =========================================================================
        // 7. CLIENT & INTERFACE
        // =========================================================================
        cEnum("hudStyle", HUD_STYLE_OPTIONS, "config.revivemod.enum.hud.", featured = true,
            { it.hudStyle }) { c, v -> c.copy(hudStyle = v) },
        cBool("hudSilhouetteEnabled", featured = true, { it.hudSilhouetteEnabled }) { c, v -> c.copy(hudSilhouetteEnabled = v) },
        cBool("enableSeverePostShader", featured = true, { it.enableSeverePostShader }) { c, v -> c.copy(enableSeverePostShader = v) },
        cBool("enableSevereAudioMuffle", featured = true, { it.enableSevereAudioMuffle }) { c, v -> c.copy(enableSevereAudioMuffle = v) },
        cEnum("cpmCompatMode", CPM_MODE_OPTIONS, "config.revivemod.enum.cpm.", featured = true,
            { it.cpmCompatMode }) { c, v -> c.copy(cpmCompatMode = v) },

        cEnum("hudSilhouettePosition", SILHOUETTE_POS_OPTIONS, "config.revivemod.enum.silhouette_pos.", featured = false,
            { it.hudSilhouettePosition }) { c, v -> c.copy(hudSilhouettePosition = v) },
        cDouble("hudSilhouetteScale", 0.6, 1.5, step = 0.05, decimals = 2, suffix = "x", featured = false,
            { it.hudSilhouetteScale }) { c, v -> c.copy(hudSilhouetteScale = v) },
        cInt("hudSilhouetteOffsetX", -250, 250, step = 2, suffix = "px", featured = false,
            { it.hudSilhouetteOffsetX }) { c, v -> c.copy(hudSilhouetteOffsetX = v) },
        cInt("hudSilhouetteOffsetY", -200, 200, step = 2, suffix = "px", featured = false,
            { it.hudSilhouetteOffsetY }) { c, v -> c.copy(hudSilhouetteOffsetY = v) },
        cDouble("downedHudScale", 0.6, 1.5, step = 0.05, decimals = 2, suffix = "x", featured = false,
            { it.downedHudScale }) { c, v -> c.copy(downedHudScale = v) },
        cInt("downedHudOffsetX", -250, 250, step = 2, suffix = "px", featured = false,
            { it.downedHudOffsetX }) { c, v -> c.copy(downedHudOffsetX = v) },
        cInt("downedHudOffsetY", -200, 200, step = 2, suffix = "px", featured = false,
            { it.downedHudOffsetY }) { c, v -> c.copy(downedHudOffsetY = v) },
        cDouble("targetHudScale", 0.6, 1.5, step = 0.05, decimals = 2, suffix = "x", featured = false,
            { it.targetHudScale }) { c, v -> c.copy(targetHudScale = v) },
        cInt("targetHudOffsetX", -250, 250, step = 2, suffix = "px", featured = false,
            { it.targetHudOffsetX }) { c, v -> c.copy(targetHudOffsetX = v) },
        cInt("targetHudOffsetY", -200, 200, step = 2, suffix = "px", featured = false,
            { it.targetHudOffsetY }) { c, v -> c.copy(targetHudOffsetY = v) },
        cBool("enableFirstPersonDownedBody", featured = false, { it.enableFirstPersonDownedBody }) { c, v -> c.copy(enableFirstPersonDownedBody = v) },
        cBool("enableDownedCameraLimits", featured = false, { it.enableDownedCameraLimits }) { c, v -> c.copy(enableDownedCameraLimits = v) },
        cBool("enableCorpseDecayParticles", featured = false, { it.enableCorpseDecayParticles }) { c, v -> c.copy(enableCorpseDecayParticles = v) },
        cBool("bloodParticlesEnabled", featured = false, { it.bloodParticlesEnabled }) { c, v -> c.copy(bloodParticlesEnabled = v) },
        cBool("reducedMotionEffects", featured = false, { it.reducedMotionEffects }) { c, v -> c.copy(reducedMotionEffects = v) },
        cBool("enableHeartbeatAudio", featured = false, { it.enableHeartbeatAudio }) { c, v -> c.copy(enableHeartbeatAudio = v) },
        cBool("lockCameraInSevere", featured = false, { it.lockCameraInSevere }) { c, v -> c.copy(lockCameraInSevere = v) },
        cEnum("flareVisualQuality", FLARE_QUALITY_OPTIONS, "config.revivemod.enum.flare_quality.", featured = true, { it.flareVisualQuality }) { c, v -> c.copy(flareVisualQuality = v) }
    )

    val byKey: Map<String, ConfigDescriptor> = allDescriptors.associateBy { it.key }

    fun descriptorsForCategory(category: ConfigCategory): List<ConfigDescriptor> =
        if (category == ConfigCategory.OVERVIEW) {
            overviewFeaturedKeys.mapNotNull { byKey[it] }
        } else {
            allDescriptors.filter { it.category == category }
        }

    fun featuredIn(category: ConfigCategory): List<ConfigDescriptor> =
        if (category == ConfigCategory.OVERVIEW) {
            descriptorsForCategory(ConfigCategory.OVERVIEW)
        } else {
            descriptorsForCategory(category).filter { it.isFeatured }
        }

    fun detailedIn(category: ConfigCategory): List<ConfigDescriptor> =
        if (category == ConfigCategory.OVERVIEW) {
            emptyList()
        } else {
            descriptorsForCategory(category).filter { !it.isFeatured }
        }

    fun countPendingChanges(draft: ConfigDraft, baseline: ConfigDraft): Int =
        allDescriptors.count { it.isModified(draft, baseline) }

    fun countPendingServerChanges(draft: ConfigDraft, baseline: ConfigDraft): Int =
        allDescriptors.count { it.scope == ConfigScope.SERVER && it.isModified(draft, baseline) }

    fun countPendingClientChanges(draft: ConfigDraft, baseline: ConfigDraft): Int =
        allDescriptors.count { it.scope == ConfigScope.CLIENT && it.isModified(draft, baseline) }

    fun countPendingInCategory(category: ConfigCategory, draft: ConfigDraft, baseline: ConfigDraft): Int =
        descriptorsForCategory(category).count { it.isModified(draft, baseline) }

    fun filterBySearch(
        query: String,
        titleResolver: (ConfigDescriptor) -> String,
        descResolver: (ConfigDescriptor) -> String
    ): List<ConfigDescriptor> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        return allDescriptors.filter { d ->
            d.key.lowercase().contains(needle) ||
                titleResolver(d).lowercase().contains(needle) ||
                descResolver(d).lowercase().contains(needle)
        }
    }
}
