package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.model.DownedStage

/**
 * Pure Kotlin aggro policy determining whether hostile mobs should ignore a downed player
 * based on their current [DownedStage] and server config.
 */
object MobAggroPolicy {

    fun shouldMobsIgnore(stage: DownedStage, config: ReviveConfigData): Boolean = when (stage) {
        DownedStage.ALIVE -> false
        DownedStage.LIGHT -> config.mobsIgnoreLight
        DownedStage.MEDIUM -> config.mobsIgnoreMedium
        DownedStage.SEVERE -> config.mobsIgnoreSevere
    }
}
