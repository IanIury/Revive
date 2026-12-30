package org.ian.revivemod.common.config.ui

import org.ian.revivemod.common.config.ReviveConfigData
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class ConfigScope {
    SERVER,
    CLIENT
}

enum class ConfigCategory(
    val serializedName: String,
    val titleKey: String,
    val descKey: String,
    val scope: ConfigScope
) {
    OVERVIEW("overview", "config.revivemod.cat.overview", "config.revivemod.cat.overview.desc", ConfigScope.SERVER),
    STAGES("stages", "config.revivemod.cat.stages", "config.revivemod.cat.stages.desc", ConfigScope.SERVER),
    REVIVE("revive", "config.revivemod.cat.revive", "config.revivemod.cat.revive.desc", ConfigScope.SERVER),
    TRAUMA("trauma", "config.revivemod.cat.trauma", "config.revivemod.cat.trauma.desc", ConfigScope.SERVER),
    CARRY("carry", "config.revivemod.cat.carry", "config.revivemod.cat.carry.desc", ConfigScope.SERVER),
    CORPSE_FORENSICS("corpse_forensics", "config.revivemod.cat.corpse_forensics", "config.revivemod.cat.corpse_forensics.desc", ConfigScope.SERVER),
    CLIENT("client", "config.revivemod.cat.client", "config.revivemod.cat.client.desc", ConfigScope.CLIENT);

    companion object {
        /**
         * Permission-aware sidebar ordering:
         * - OPs / Singleplayer (`canEditServer == true`): standard executive order (`OVERVIEW` first).
         * - Non-OP players / Main Menu (`canEditServer == false`): `CLIENT` pinned to top, read-only server tabs below.
         */
        fun orderedForPermission(canEditServer: Boolean): List<ConfigCategory> =
            if (canEditServer) {
                entries.toList()
            } else {
                listOf(CLIENT) + entries.filter { it != CLIENT }
            }
    }
}

sealed class ConfigValueType {
    data object BoolType : ConfigValueType()

    data class IntType(
        val min: Int,
        val max: Int,
        val step: Int = 1,
        val suffix: String = ""
    ) : ConfigValueType()

    data class DoubleType(
        val min: Double,
        val max: Double,
        val step: Double = 0.05,
        val decimals: Int = 2,
        val suffix: String = ""
    ) : ConfigValueType()

    data class EnumType(
        val options: List<String>,
        val optionLangPrefix: String
    ) : ConfigValueType()
}

/**
 * Pure Kotlin mirror of client-only visual, audio, HUD, and compatibility preferences.
 */
data class ClientConfigData(
    val hudStyle: String = "MODERN",
    val hudSilhouetteEnabled: Boolean = true,
    val hudSilhouettePosition: String = "BOTTOM_RIGHT",
    val hudSilhouetteScale: Double = 1.0,
    val hudSilhouetteOffsetX: Int = 0,
    val hudSilhouetteOffsetY: Int = 0,
    val downedHudOffsetX: Int = 0,
    val downedHudOffsetY: Int = 0,
    val downedHudScale: Double = 1.0,
    val targetHudOffsetX: Int = 0,
    val targetHudOffsetY: Int = 0,
    val targetHudScale: Double = 1.0,
    val enableFirstPersonDownedBody: Boolean = true,
    val enableDownedCameraLimits: Boolean = true,
    val enableCorpseDecayParticles: Boolean = true,
    val enableSeverePostShader: Boolean = true,
    val bloodParticlesEnabled: Boolean = true,
    val reducedMotionEffects: Boolean = false,
    val enableSevereAudioMuffle: Boolean = true,
    val enableHeartbeatAudio: Boolean = true,
    val lockCameraInSevere: Boolean = false,
    val cpmCompatMode: String = "AUTO",
    val flareVisualQuality: String = "AUTO"
) {
    companion object {
        val DEFAULT = ClientConfigData()
    }
}

/**
 * Editable draft state held by the Config Screen until the user clicks Save & Apply.
 */
data class ConfigDraft(
    val server: ReviveConfigData = ReviveConfigData.DEFAULT,
    val client: ClientConfigData = ClientConfigData.DEFAULT
) {
    companion object {
        val DEFAULT = ConfigDraft()
    }
}

/**
 * Declarative descriptor for a single configurable option in ReviveMod.
 */
data class ConfigDescriptor(
    val key: String,
    val category: ConfigCategory,
    val scope: ConfigScope,
    val valueType: ConfigValueType,
    val isFeatured: Boolean = false,
    val titleKey: String = "config.revivemod.opt.$key",
    val descKey: String = "config.revivemod.opt.$key.desc",
    val getter: (ConfigDraft) -> Any,
    val setter: (ConfigDraft, Any) -> ConfigDraft
) {
    val defaultValue: Any
        get() = getter(ConfigDraft.DEFAULT)

    fun read(draft: ConfigDraft): Any = getter(draft)

    fun sanitize(raw: Any): Any = when (val t = valueType) {
        is ConfigValueType.BoolType -> when (raw) {
            is Boolean -> raw
            is String -> raw.equals("true", ignoreCase = true)
            else -> defaultValue as Boolean
        }

        is ConfigValueType.IntType -> {
            val n = when (raw) {
                is Int -> raw
                is Long -> raw.toInt()
                is Number -> raw.toDouble().roundToInt()
                is String -> raw.trim().toDoubleOrNull()?.roundToInt() ?: (defaultValue as Int)
                else -> defaultValue as Int
            }
            n.coerceIn(t.min, t.max)
        }

        is ConfigValueType.DoubleType -> {
            val n = when (raw) {
                is Double -> raw
                is Float -> raw.toDouble()
                is Number -> raw.toDouble()
                is String -> raw.trim().replace(',', '.').toDoubleOrNull() ?: (defaultValue as Double)
                else -> defaultValue as Double
            }
            val clamped = n.coerceIn(t.min, t.max)
            val factor = 10.0.pow(t.decimals.coerceIn(0, 4))
            (clamped * factor).roundToLong() / factor
        }

        is ConfigValueType.EnumType -> {
            val s = raw.toString().uppercase()
            if (s in t.options) s else (defaultValue as String)
        }
    }

    fun write(draft: ConfigDraft, raw: Any): ConfigDraft = setter(draft, sanitize(raw))

    fun isValueEqual(a: Any, b: Any): Boolean = when (valueType) {
        is ConfigValueType.DoubleType -> {
            val da = (a as? Number)?.toDouble() ?: return a == b
            val db = (b as? Number)?.toDouble() ?: return a == b
            abs(da - db) < 1e-6
        }
        else -> a == b
    }

    fun isModified(draft: ConfigDraft, baseline: ConfigDraft): Boolean =
        !isValueEqual(read(draft), read(baseline))

    fun isDifferentFromDefault(draft: ConfigDraft): Boolean =
        !isValueEqual(read(draft), defaultValue)

    fun formatValue(value: Any): String = when (val t = valueType) {
        is ConfigValueType.BoolType -> if (value == true) "ON" else "OFF"
        is ConfigValueType.IntType -> "${(value as Number).toInt()}${t.suffix}"
        is ConfigValueType.DoubleType -> {
            val d = (value as Number).toDouble()
            val fmt = "%.${t.decimals}f".format(java.util.Locale.ROOT, d)
            "$fmt${t.suffix}"
        }
        is ConfigValueType.EnumType -> value.toString()
    }

    fun formatRange(): String? = when (val t = valueType) {
        is ConfigValueType.IntType -> "${t.min}${t.suffix} .. ${t.max}${t.suffix}"
        is ConfigValueType.DoubleType -> {
            val fMin = "%.${t.decimals}f".format(java.util.Locale.ROOT, t.min)
            val fMax = "%.${t.decimals}f".format(java.util.Locale.ROOT, t.max)
            "$fMin${t.suffix} .. $fMax${t.suffix}"
        }
        else -> null
    }
}

/**
 * Pure Kotlin responsive layout snapshot for `ReviveConfigScreen` across `guiScale` 1..4+.
 */
data class ConfigScreenLayout(
    val panelX: Int,
    val panelY: Int,
    val panelW: Int,
    val panelH: Int,
    val headerH: Int,
    val footerH: Int,
    val sidebarX: Int,
    val sidebarY: Int,
    val sidebarW: Int,
    val sidebarH: Int,
    val contentX: Int,
    val contentY: Int,
    val contentW: Int,
    val contentH: Int,
    val searchX: Int,
    val searchY: Int,
    val searchW: Int,
    val presetX: Int,
    val presetY: Int,
    val presetW: Int,
    val compactMode: Boolean
)

object ConfigScreenLayoutCalculator {
    fun compute(screenWidth: Int, screenHeight: Int): ConfigScreenLayout {
        val marginX = if (screenWidth < 520) 6 else 14
        val marginY = if (screenHeight < 300) 6 else 12
        val panelW = (screenWidth - marginX * 2).coerceIn(300, 620).coerceAtMost((screenWidth - 4).coerceAtLeast(260))
        val panelH = (screenHeight - marginY * 2).coerceIn(196, 390).coerceAtMost((screenHeight - 4).coerceAtLeast(180))
        val panelX = ((screenWidth - panelW) / 2).coerceAtLeast(2)
        val panelY = ((screenHeight - panelH) / 2).coerceAtLeast(2)

        val narrow = panelW < 420
        val compact = panelW < 495 || panelH < 280
        val headerH = when {
            narrow -> 44
            compact -> 32
            else -> 36
        }
        val footerH = if (compact) 26 else 30
        val bodyY = panelY + headerH + 2
        val bodyH = (panelH - headerH - footerH - 6).coerceAtLeast(80)

        val sidebarW = when {
            narrow -> 92
            compact -> 114
            else -> 132
        }
        val sidebarX = panelX + 8
        val contentX = sidebarX + sidebarW + 8
        val contentW = (panelX + panelW - contentX - 8).coerceAtLeast(150)

        val presetW = if (narrow) 94 else if (compact) 108 else 122
        val searchW = if (narrow) {
            (panelW - presetW - 30).coerceIn(76, 150)
        } else if (compact) {
            (panelW - 260).coerceIn(96, 148)
        } else {
            (panelW - 290).coerceIn(110, 175)
        }

        val searchX: Int
        val searchY: Int
        val presetX: Int
        val presetY: Int
        if (narrow) {
            searchX = panelX + 10
            searchY = panelY + 23
            presetX = panelX + panelW - presetW - 10
            presetY = panelY + 23
        } else {
            val rowY = if (compact) panelY + 7 else panelY + 9
            presetX = panelX + panelW - presetW - 10
            presetY = rowY
            searchX = presetX - searchW - 8
            searchY = rowY
        }

        return ConfigScreenLayout(
            panelX = panelX,
            panelY = panelY,
            panelW = panelW,
            panelH = panelH,
            headerH = headerH,
            footerH = footerH,
            sidebarX = sidebarX,
            sidebarY = bodyY,
            sidebarW = sidebarW,
            sidebarH = bodyH,
            contentX = contentX,
            contentY = bodyY,
            contentW = contentW,
            contentH = bodyH,
            searchX = searchX,
            searchY = searchY,
            searchW = searchW,
            presetX = presetX,
            presetY = presetY,
            presetW = presetW,
            compactMode = compact
        )
    }
}
