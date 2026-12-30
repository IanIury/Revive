package org.ian.revivemod.common.config.ui

import org.ian.revivemod.common.config.ChatVisibilityMode
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.config.SelfReviveQteMode
import org.ian.revivemod.common.forensics.ForensicDetailLevel

/**
 * Built-in server gameplay presets applied cleanly to a [ConfigDraft] (never mutating live config
 * until the admin clicks Save & Apply, and preserving personal [ClientConfigData] untouched).
 */
enum class ReviveConfigPreset(
    val serializedName: String,
    val titleKey: String,
    val descKey: String
) {
    BALANCED_DEFAULT(
        "balanced_default",
        "config.revivemod.preset.balanced",
        "config.revivemod.preset.balanced.desc"
    ),
    RP_HARDCORE(
        "rp_hardcore",
        "config.revivemod.preset.rp_hardcore",
        "config.revivemod.preset.rp_hardcore.desc"
    ),
    DUNGEON_FAST(
        "dungeon_fast",
        "config.revivemod.preset.dungeon_fast",
        "config.revivemod.preset.dungeon_fast.desc"
    ),
    CASUAL_NO_PUNISHMENT(
        "casual_no_punishment",
        "config.revivemod.preset.casual",
        "config.revivemod.preset.casual.desc"
    );

    fun buildServerConfig(): ReviveConfigData = when (this) {
        BALANCED_DEFAULT -> ReviveConfigData.DEFAULT

        RP_HARDCORE -> ReviveConfigData.DEFAULT.copy(
            enableTraumaSystem = true,
            lightTraumaEnabled = true,
            lightTraumaMinRepeatedDowns = 1,
            mediumTraumaEnabled = true,
            severeTraumaEnabled = true,
            severePunishmentsEnabled = true,
            severeRequiresRestOrTreatment = true,
            traumaDebuffMultiplier = 1.25,
            lightTraumaDurationTicks = 2400,
            mediumTraumaDurationTicks = 6000,
            severeTraumaDurationTicks = 14400,
            allowDaytimeBedRestForTrauma = true,
            chatVisibilityMode = ChatVisibilityMode.RADIUS,
            chatBroadcastRadiusBlocks = 48.0,
            chatForensicDetailLevel = ForensicDetailLevel.FORENSIC_ANONYMOUS,
            corpseAutopsyDetailLevel = ForensicDetailLevel.FORENSIC_ANONYMOUS,
            enableNativeCorpse = true,
            enableCorpseDecomposition = true,
            persistOfflineDownedPlayer = true,
            princessCarryWideCollision = true,
            armorAddsCarryWeight = true,
            selfReviveQteMode = SelfReviveQteMode.DISABLED,
            lightReviveSeconds = 4.0,
            mediumReviveSeconds = 6.5,
            severeReviveSeconds = 10.0,
            mobsIgnoreLight = false,
            mobsIgnoreMedium = true,
            mobsIgnoreSevere = true
        )

        DUNGEON_FAST -> ReviveConfigData.DEFAULT.copy(
            lightDurationTicks = 900,
            mediumDurationTicks = 1200,
            severeDurationTicks = 1500,
            lightReviveSeconds = 2.0,
            mediumReviveSeconds = 3.5,
            severeReviveSeconds = 5.5,
            extraHelperSpeedBonus = 0.65,
            enableTraumaSystem = true,
            lightTraumaEnabled = false,
            mediumTraumaEnabled = true,
            mediumTraumaDurationTicks = 2400,
            severeTraumaEnabled = true,
            severeTraumaDurationTicks = 4800,
            traumaDebuffMultiplier = 0.75,
            severeRequiresRestOrTreatment = false,
            princessCarryWideCollision = false,
            carryPrincessSpeedMultiplier = 0.95,
            selfReviveQteMode = SelfReviveQteMode.ALWAYS,
            dropLightCarryIntoHalfKneeling = true
        )

        CASUAL_NO_PUNISHMENT -> ReviveConfigData.DEFAULT.copy(
            enableTraumaSystem = false,
            lightTraumaEnabled = false,
            mediumTraumaEnabled = false,
            severeTraumaEnabled = false,
            severePunishmentsEnabled = false,
            mainHandNormalItemRevivePenalty = 0.0,
            mainHandToolRevivePenalty = 0.0,
            crampedRevivePenalty = 0.0,
            smallHelpingLargeRevivePenalty = 0.0,
            princessCarryWideCollision = false,
            armorAddsCarryWeight = false,
            lightDurationTicks = 1200,
            mediumDurationTicks = 1200,
            severeDurationTicks = 1200,
            lightReviveSeconds = 2.0,
            mediumReviveSeconds = 3.0,
            severeReviveSeconds = 4.5,
            mobsIgnoreLight = true,
            mobsIgnoreMedium = true,
            mobsIgnoreSevere = true
        )
    }

    fun applyToDraft(draft: ConfigDraft): ConfigDraft =
        draft.copy(server = buildServerConfig())
}
