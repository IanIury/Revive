package org.ian.revivemod.neoforge.client

import net.neoforged.bus.api.EventPriority
import net.neoforged.fml.ModLoadingContext
import net.neoforged.neoforge.client.event.EntityRenderersEvent
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent
import net.neoforged.neoforge.client.gui.IConfigScreenFactory
import org.ian.revivemod.neoforge.bridge.ReviveClientBridge
import org.ian.revivemod.neoforge.client.network.ClientPacketHandlers
import org.ian.revivemod.neoforge.client.render.FlareBeamRenderer
import org.ian.revivemod.neoforge.client.render.FlareProjectileEntityRenderer
import org.ian.revivemod.neoforge.client.rig.ArticulatedPlayerRigRenderer
import org.ian.revivemod.neoforge.client.rig.FirstPersonBodyRenderer
import org.ian.revivemod.neoforge.client.rig.GuardianRescuerEntityRenderer
import org.ian.revivemod.neoforge.client.rig.OfflineDownedEntityRenderer
import org.ian.revivemod.neoforge.client.rig.PlayerCorpseEntityRenderer
import org.ian.revivemod.neoforge.client.ui.CorpseInventoryScreen
import org.ian.revivemod.neoforge.client.ui.DownedMedicalHudOverlay
import org.ian.revivemod.neoforge.client.ui.MedicalSdfRenderer
import org.ian.revivemod.neoforge.client.ui.ReviveConfigScreen
import org.ian.revivemod.neoforge.entity.ReviveEntities
import org.ian.revivemod.neoforge.menu.ReviveMenus
import thedarkcolour.kotlinforforge.neoforge.forge.FORGE_BUS
import thedarkcolour.kotlinforforge.neoforge.forge.MOD_BUS

/**
 * Isolated client-side bootstrap so client-only classes (`KeyMapping`, `Minecraft`, `LocalPlayer`,
 * entity renderers) are never loaded on a dedicated server.
 */
object ReviveClientSetup {
    fun init() {
        // Install strictly client-side bridge for UI openers and S2C packet handlers
        ReviveClientBridge.installClientBridge(ClientPacketHandlers)

        // Register NeoForge Mods -> ReviveMod -> Config screen factory
        ModLoadingContext.get().registerExtensionPoint(IConfigScreenFactory::class.java) {
            IConfigScreenFactory { _, parent -> ReviveConfigScreen(parent) }
        }

        MOD_BUS.addListener(ReviveKeyMappings::register)
        MOD_BUS.addListener(::onRegisterRenderers)
        MOD_BUS.addListener(::onRegisterMenuScreens)
        MOD_BUS.addListener(MedicalSdfRenderer::onRegisterShaders)
        MOD_BUS.addListener(org.ian.revivemod.neoforge.client.rig.CorpseDecayShader::onRegisterShaders)
        MOD_BUS.addListener(SevereVisualEffectsOverlay::registerGuiLayers)
        MOD_BUS.addListener(TraumaSilhouetteOverlay::registerGuiLayers)
        MOD_BUS.addListener(DownedMedicalHudOverlay::registerGuiLayers)
        FORGE_BUS.addListener(EventPriority.HIGHEST, ReviveClientEvents::onKeyInput)
        FORGE_BUS.addListener(EventPriority.HIGHEST, ReviveClientEvents::onScreenOpening)
        FORGE_BUS.addListener(ReviveClientEvents::onMovementInputUpdate)
        FORGE_BUS.addListener(EventPriority.LOWEST, ReviveClientEvents::onClientPlayerTickPost)
        FORGE_BUS.addListener(ReviveClientEvents::onClientTickPost)
        FORGE_BUS.addListener(SevereVisualEffectsOverlay::onClientTickPost)
        FORGE_BUS.addListener(SevereVisualEffectsOverlay::onComputeCameraAngles)
        FORGE_BUS.addListener(SevereAudioController::onClientTickPost)
        FORGE_BUS.addListener(SevereAudioController::onPlaySound)
        FORGE_BUS.addListener(ReviveClientEvents::onClientLoggingOut)
        FORGE_BUS.addListener(ReviveClientEvents::onClientEntityLeaveLevel)
        FORGE_BUS.addListener(ArticulatedPlayerRigRenderer::onClientEntityLeaveLevel)
        FORGE_BUS.addListener(FirstPersonBodyRenderer::onRenderHand)
        FORGE_BUS.addListener(FirstPersonBodyRenderer::onRenderLevelStage)
        FORGE_BUS.addListener(FlareBeamRenderer::onRenderLevelStage)
    }

    private fun onRegisterRenderers(event: EntityRenderersEvent.RegisterRenderers) {
        event.registerEntityRenderer(ReviveEntities.OFFLINE_DOWNED.get(), ::OfflineDownedEntityRenderer)
        event.registerEntityRenderer(ReviveEntities.PLAYER_CORPSE.get(), ::PlayerCorpseEntityRenderer)
        event.registerEntityRenderer(ReviveEntities.GUARDIAN_RESCUER.get(), ::GuardianRescuerEntityRenderer)
        event.registerEntityRenderer(ReviveEntities.FLARE_PROJECTILE.get(), ::FlareProjectileEntityRenderer)
    }

    private fun onRegisterMenuScreens(event: RegisterMenuScreensEvent) {
        event.register(ReviveMenus.CORPSE_MENU.get(), ::CorpseInventoryScreen)
    }
}
