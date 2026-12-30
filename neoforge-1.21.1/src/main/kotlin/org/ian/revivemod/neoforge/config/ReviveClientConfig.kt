package org.ian.revivemod.neoforge.config

import net.neoforged.neoforge.common.ModConfigSpec
import org.ian.revivemod.common.config.ui.ClientConfigData
import org.ian.revivemod.common.flare.FlareVisualQuality

enum class SilhouetteHudPosition {
    BOTTOM_RIGHT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    TOP_LEFT,
    HOTBAR_LEFT
}

enum class HudStyle {
    MODERN,
    SIMPLE_TEXT
}

enum class CpmCompatMode {
    AUTO,
    ALWAYS_VANILLA_MODEL_BRIDGE,
    FORCE_ARTICULATED_RIG
}

/**
 * Client-only NeoForge configuration (`revivemod-client.toml`) for visual/audio immersion,
 * HUD style (`MODERN` Dark Glass vs `SIMPLE_TEXT` legacy action-bar), trauma miniature placement, and accessibility.
 */
object ReviveClientConfig {
    private val builder = ModConfigSpec.Builder()

    val enableSeverePostShader: ModConfigSpec.BooleanValue
    val bloodParticlesEnabled: ModConfigSpec.BooleanValue
    val reducedMotionEffects: ModConfigSpec.BooleanValue
    val enableSevereAudioMuffle: ModConfigSpec.BooleanValue
    val enableHeartbeatAudio: ModConfigSpec.BooleanValue
    val lockCameraInSevere: ModConfigSpec.BooleanValue
    val hudStyle: ModConfigSpec.EnumValue<HudStyle>
    val hudSilhouetteEnabled: ModConfigSpec.BooleanValue
    val hudSilhouettePosition: ModConfigSpec.EnumValue<SilhouetteHudPosition>
    val hudSilhouetteScale: ModConfigSpec.DoubleValue
    val hudSilhouetteOffsetX: ModConfigSpec.IntValue
    val hudSilhouetteOffsetY: ModConfigSpec.IntValue
    val downedHudOffsetX: ModConfigSpec.IntValue
    val downedHudOffsetY: ModConfigSpec.IntValue
    val downedHudScale: ModConfigSpec.DoubleValue
    val targetHudOffsetX: ModConfigSpec.IntValue
    val targetHudOffsetY: ModConfigSpec.IntValue
    val targetHudScale: ModConfigSpec.DoubleValue
    val enableFirstPersonDownedBody: ModConfigSpec.BooleanValue
    val enableDownedCameraLimits: ModConfigSpec.BooleanValue
    val enableCorpseDecayParticles: ModConfigSpec.BooleanValue
    val flareVisualQuality: ModConfigSpec.EnumValue<FlareVisualQuality>
    val cpmCompatMode: ModConfigSpec.EnumValue<CpmCompatMode>
    val blockedKeybindCategoriesWhileDowned: ModConfigSpec.ConfigValue<List<String>>

    val SPEC: ModConfigSpec

    init {
        builder.push("visuals")
        enableSeverePostShader = builder
            .comment("Enable optional lightweight PostChain (desaturation + soft edge blur) while in SEVERE stage. Automatically disabled whenever an Iris shader pack is active.")
            .define("enableSeverePostShader", true)
        bloodParticlesEnabled = builder
            .comment("Emit subtle crimson bleeding droplets in MEDIUM/SEVERE stages. When false, uses neutral ash/dust particles instead.")
            .define("bloodParticlesEnabled", true)
        enableCorpseDecayParticles = builder
            .comment("Emit decomposition / dust dissolution particles around decaying and dissolving corpses.")
            .define("enableCorpseDecayParticles", true)
        flareVisualQuality = builder
            .comment("Visual quality & particle density for Distress Flare beams and projectiles: AUTO (respects vanilla Graphics/Particles), HIGH, MEDIUM, or LOW.")
            .defineEnum("flareVisualQuality", FlareVisualQuality.AUTO)
        reducedMotionEffects = builder
            .comment("Reduce pulsing vignette amplitude and camera fatigue sway for comfort / accessibility.")
            .define("reducedMotionEffects", false)
        enableFirstPersonDownedBody = builder
            .comment("Position the first-person camera at the articulated head offset while downed (ready for first-person body view).")
            .define("enableFirstPersonDownedBody", true)
        enableDownedCameraLimits = builder
            .comment("Apply realistic downed camera positioning & limits while lying down / unconscious.")
            .define("enableDownedCameraLimits", true)
        lockCameraInSevere = builder
            .comment("If true, restricts camera look angle while unconscious in SEVERE stage. Body and hitbox rotation are always 100% locked in SEVERE regardless of this option.")
            .define("lockCameraInSevere", false)
        builder.pop()

        builder.push("hud")
        hudStyle = builder
            .comment("HUD style while downed/reviving: MODERN (minimalist Dark Glass rings & icons) or SIMPLE_TEXT (ultra-simple legacy action-bar text).")
            .defineEnum("hudStyle", HudStyle.MODERN)
        hudSilhouetteEnabled = builder
            .comment("Show the minimalist 6-part body miniature HUD when one or more traumas are active (always hidden when healthy).")
            .define("hudSilhouetteEnabled", true)
        hudSilhouettePosition = builder
            .comment("Screen corner / anchor for the trauma miniature HUD: BOTTOM_RIGHT (default), TOP_RIGHT, BOTTOM_LEFT, TOP_LEFT, or HOTBAR_LEFT.")
            .defineEnum("hudSilhouettePosition", SilhouetteHudPosition.BOTTOM_RIGHT)
        hudSilhouetteScale = builder
            .comment("Scale multiplier for the trauma miniature HUD (default 1.0).")
            .defineInRange("hudSilhouetteScale", 1.0, 0.6, 1.5)
        hudSilhouetteOffsetX = builder
            .comment("Horizontal pixel offset for the trauma miniature HUD (default 0).")
            .defineInRange("hudSilhouetteOffsetX", 0, -250, 250)
        hudSilhouetteOffsetY = builder
            .comment("Vertical pixel offset for the trauma miniature HUD (default 0).")
            .defineInRange("hudSilhouetteOffsetY", 0, -200, 200)
        downedHudOffsetX = builder
            .comment("Horizontal pixel offset for the Downed / Revive HUD (default 0).")
            .defineInRange("downedHudOffsetX", 0, -250, 250)
        downedHudOffsetY = builder
            .comment("Vertical pixel offset for the Downed / Revive HUD (default 0).")
            .defineInRange("downedHudOffsetY", 0, -200, 200)
        downedHudScale = builder
            .comment("Scale multiplier for the Downed / Revive HUD (default 1.0).")
            .defineInRange("downedHudScale", 1.0, 0.6, 1.5)
        targetHudOffsetX = builder
            .comment("Horizontal pixel offset for the Target / Carry prompt HUD (default 0).")
            .defineInRange("targetHudOffsetX", 0, -250, 250)
        targetHudOffsetY = builder
            .comment("Vertical pixel offset for the Target / Carry prompt HUD (default 0).")
            .defineInRange("targetHudOffsetY", 0, -200, 200)
        targetHudScale = builder
            .comment("Scale multiplier for the Target / Carry prompt HUD (default 1.0).")
            .defineInRange("targetHudScale", 1.0, 0.6, 1.5)
        builder.pop()

        builder.push("compatibility")
        cpmCompatMode = builder
            .comment("Customizable Player Models (CPM) compatibility mode: AUTO (bridge automatically when CPM custom model is active), ALWAYS_VANILLA_MODEL_BRIDGE (always animate vanilla PlayerModel instead of custom 2-segment rig), or FORCE_ARTICULATED_RIG.")
            .defineEnum("cpmCompatMode", CpmCompatMode.AUTO)
        blockedKeybindCategoriesWhileDowned = builder
            .comment("Case-insensitive substrings of other mods' KeyMapping categories to silence automatically while the player is downed (prevents parkour/roll/crawl/dodge conflicts).")
            .defineListAllowEmpty(
                listOf("blockedKeybindCategoriesWhileDowned"),
                { listOf("parcool", "combatroll", "bettercombat", "crawl", "dodge") },
                { "" },
                { it is String && it.isNotBlank() }
            )
        builder.pop()

        builder.push("audio")
        enableSevereAudioMuffle = builder
            .comment("Muffle world audio while in SEVERE stage using OpenAL EFX low-pass filter (auto-disabled with Sound Physics Remastered) or automatic PlaySoundEvent volume/pitch fallback.")
            .define("enableSevereAudioMuffle", true)
        enableHeartbeatAudio = builder
            .comment("Play dynamic heartbeat sound that accelerates as the SEVERE bleedout timer runs down.")
            .define("enableHeartbeatAudio", true)
        builder.pop()

        SPEC = builder.build()
    }

    fun toClientConfigData(): ClientConfigData {
        if (!SPEC.isLoaded) return ClientConfigData.DEFAULT
        return ClientConfigData(
            hudStyle = hudStyle.get().name,
            hudSilhouetteEnabled = hudSilhouetteEnabled.get(),
            hudSilhouettePosition = hudSilhouettePosition.get().name,
            hudSilhouetteScale = hudSilhouetteScale.get(),
            hudSilhouetteOffsetX = hudSilhouetteOffsetX.get(),
            hudSilhouetteOffsetY = hudSilhouetteOffsetY.get(),
            downedHudOffsetX = downedHudOffsetX.get(),
            downedHudOffsetY = downedHudOffsetY.get(),
            downedHudScale = downedHudScale.get(),
            targetHudOffsetX = targetHudOffsetX.get(),
            targetHudOffsetY = targetHudOffsetY.get(),
            targetHudScale = targetHudScale.get(),
            enableFirstPersonDownedBody = enableFirstPersonDownedBody.get(),
            enableDownedCameraLimits = enableDownedCameraLimits.get(),
            enableCorpseDecayParticles = enableCorpseDecayParticles.get(),
            enableSeverePostShader = enableSeverePostShader.get(),
            bloodParticlesEnabled = bloodParticlesEnabled.get(),
            reducedMotionEffects = reducedMotionEffects.get(),
            enableSevereAudioMuffle = enableSevereAudioMuffle.get(),
            enableHeartbeatAudio = enableHeartbeatAudio.get(),
            lockCameraInSevere = lockCameraInSevere.get(),
            cpmCompatMode = cpmCompatMode.get().name,
            flareVisualQuality = flareVisualQuality.get().name
        )
    }

    fun applyFromClientConfigData(data: ClientConfigData) {
        if (!SPEC.isLoaded) return
        hudStyle.set(HudStyle.entries.firstOrNull { it.name == data.hudStyle } ?: HudStyle.MODERN)
        hudSilhouetteEnabled.set(data.hudSilhouetteEnabled)
        hudSilhouettePosition.set(SilhouetteHudPosition.entries.firstOrNull { it.name == data.hudSilhouettePosition } ?: SilhouetteHudPosition.BOTTOM_RIGHT)
        hudSilhouetteScale.set(data.hudSilhouetteScale.coerceIn(0.6, 1.5))
        hudSilhouetteOffsetX.set(data.hudSilhouetteOffsetX.coerceIn(-250, 250))
        hudSilhouetteOffsetY.set(data.hudSilhouetteOffsetY.coerceIn(-200, 200))
        downedHudOffsetX.set(data.downedHudOffsetX.coerceIn(-250, 250))
        downedHudOffsetY.set(data.downedHudOffsetY.coerceIn(-200, 200))
        downedHudScale.set(data.downedHudScale.coerceIn(0.6, 1.5))
        targetHudOffsetX.set(data.targetHudOffsetX.coerceIn(-250, 250))
        targetHudOffsetY.set(data.targetHudOffsetY.coerceIn(-200, 200))
        targetHudScale.set(data.targetHudScale.coerceIn(0.6, 1.5))
        enableFirstPersonDownedBody.set(data.enableFirstPersonDownedBody)
        enableDownedCameraLimits.set(data.enableDownedCameraLimits)
        enableCorpseDecayParticles.set(data.enableCorpseDecayParticles)
        enableSeverePostShader.set(data.enableSeverePostShader)
        bloodParticlesEnabled.set(data.bloodParticlesEnabled)
        reducedMotionEffects.set(data.reducedMotionEffects)
        enableSevereAudioMuffle.set(data.enableSevereAudioMuffle)
        enableHeartbeatAudio.set(data.enableHeartbeatAudio)
        lockCameraInSevere.set(data.lockCameraInSevere)
        cpmCompatMode.set(CpmCompatMode.entries.firstOrNull { it.name == data.cpmCompatMode } ?: CpmCompatMode.AUTO)
        flareVisualQuality.set(FlareVisualQuality.entries.firstOrNull { it.name == data.flareVisualQuality } ?: FlareVisualQuality.AUTO)
        SPEC.save()
    }
}
