package org.ian.revivemod.neoforge

import net.neoforged.bus.api.EventPriority
import net.neoforged.fml.ModLoadingContext
import net.neoforged.fml.common.Mod
import net.neoforged.fml.config.ModConfig
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent
import net.neoforged.fml.loading.FMLEnvironment
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger
import org.ian.revivemod.neoforge.attachment.ReviveAttachments
import org.ian.revivemod.neoforge.attribute.ReviveAttributes
import org.ian.revivemod.neoforge.client.EasyKeybindCompat
import org.ian.revivemod.neoforge.client.ReviveClientSetup
import org.ian.revivemod.neoforge.command.ReviveCommands
import org.ian.revivemod.neoforge.config.ReviveClientConfig
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.corpse.ServerCorpseService
import org.ian.revivemod.neoforge.entity.ReviveEntities
import org.ian.revivemod.neoforge.event.MobAggroHandler
import org.ian.revivemod.neoforge.event.ReviveEventHandler
import org.ian.revivemod.neoforge.item.ReviveItems
import org.ian.revivemod.neoforge.menu.ReviveMenus
import org.ian.revivemod.neoforge.network.ReviveNetwork
import org.ian.revivemod.neoforge.offline.OfflineDownedService
import org.ian.revivemod.neoforge.sound.ReviveSounds
import org.ian.revivemod.neoforge.trauma.TraumaEventHandler
import thedarkcolour.kotlinforforge.neoforge.forge.FORGE_BUS
import thedarkcolour.kotlinforforge.neoforge.forge.MOD_BUS

/**
 * Main NeoForge 1.21.1 entrypoint for ReviveMod.
 * Wires config, Data Attachments, network payloads, physics/combat/lifecycle events,
 * debug commands, and client-only input/HUD handlers around the platform-independent `:common` module.
 */
@Mod(ReviveMod.ID)
object ReviveMod {
    const val ID = "revivemod"

    val LOGGER: Logger = LogManager.getLogger(ID)

    init {
        LOGGER.info("Initializing ReviveMod (NeoForge 1.21.1 adapter)...")

        // Register SERVER & CLIENT config specs
        ModLoadingContext.get().activeContainer.registerConfig(ModConfig.Type.SERVER, ReviveServerConfig.SPEC)
        ModLoadingContext.get().activeContainer.registerConfig(ModConfig.Type.CLIENT, ReviveClientConfig.SPEC)

        // Mod-bus registrations: Data Attachments, Attributes, Entities, Menus, Items, Sounds & Network Payloads
        ReviveAttachments.REGISTRY.register(MOD_BUS)
        ReviveAttributes.REGISTRY.register(MOD_BUS)
        ReviveEntities.REGISTRY.register(MOD_BUS)
        ReviveMenus.REGISTRY.register(MOD_BUS)
        ReviveItems.REGISTRY.register(MOD_BUS)
        ReviveSounds.REGISTRY.register(MOD_BUS)
        MOD_BUS.addListener(ReviveItems::onBuildCreativeTab)
        MOD_BUS.addListener(ReviveAttributes::onEntityAttributeModification)
        MOD_BUS.addListener(ReviveEntities::onEntityAttributeCreation)
        MOD_BUS.addListener(ReviveNetwork::registerPayloads)
        MOD_BUS.addListener(::onCommonSetup)
        if (FMLEnvironment.dist.isClient) {
            MOD_BUS.addListener(EasyKeybindCompat::onInterModEnqueue)
        }

        // Forge/Game-bus listeners: hitbox, combat, interactions, timers, revive sessions, sync lifecycle, and debug commands
        FORGE_BUS.addListener(ReviveEventHandler::onEntitySize)
        FORGE_BUS.addListener(ReviveEventHandler::onServerTickPost)
        FORGE_BUS.addListener(ReviveEventHandler::onServerStopping)
        FORGE_BUS.addListener(ReviveEventHandler::onLivingDamagePost)
        FORGE_BUS.addListener(ReviveEventHandler::onLivingDeath)
        FORGE_BUS.addListener(EventPriority.LOWEST, ServerCorpseService::onLivingDropsLowest)
        FORGE_BUS.addListener(MobAggroHandler::onLivingChangeTarget)
        FORGE_BUS.addListener(EventPriority.LOWEST, ReviveEventHandler::onPlayerTickPost)
        FORGE_BUS.addListener(ReviveEventHandler::onAttackEntity)
        FORGE_BUS.addListener(ReviveEventHandler::onLivingUseItemStart)
        FORGE_BUS.addListener(ReviveEventHandler::onRightClickItem)
        FORGE_BUS.addListener(ReviveEventHandler::onRightClickBlock)
        FORGE_BUS.addListener(ReviveEventHandler::onLeftClickBlock)
        FORGE_BUS.addListener(ReviveEventHandler::onEntityInteract)
        FORGE_BUS.addListener(ReviveEventHandler::onBlockBreak)
        FORGE_BUS.addListener(ReviveEventHandler::onBlockPlace)
        FORGE_BUS.addListener(ReviveEventHandler::onEntityMount)
        FORGE_BUS.addListener(ReviveEventHandler::onPlayerLoggedIn)
        FORGE_BUS.addListener(ReviveEventHandler::onPlayerLoggedOut)
        FORGE_BUS.addListener(ReviveEventHandler::onPlayerChangedDimension)
        FORGE_BUS.addListener(ReviveEventHandler::onPlayerRespawn)
        FORGE_BUS.addListener(ReviveEventHandler::onPlayerClone)
        FORGE_BUS.addListener(ReviveEventHandler::onStartTracking)
        FORGE_BUS.addListener(OfflineDownedService::onEntityJoinLevel)
        FORGE_BUS.addListener(OfflineDownedService::onEntityLeaveLevel)
        FORGE_BUS.addListener(ServerCorpseService::onEntityJoinLevel)
        FORGE_BUS.addListener(ServerCorpseService::onEntityLeaveLevel)
        FORGE_BUS.addListener(TraumaEventHandler::onCanPlayerSleep)
        FORGE_BUS.addListener(TraumaEventHandler::onCanContinueSleeping)
        FORGE_BUS.addListener(TraumaEventHandler::onSleepFinished)
        FORGE_BUS.addListener(TraumaEventHandler::onItemUseFinish)
        FORGE_BUS.addListener(ReviveCommands::register)

        // Client-only registrations (KeyMappings, MovementInputUpdateEvent, Action Bar feedback)
        if (FMLEnvironment.dist.isClient) {
            ReviveClientSetup.init()
        }
    }

    private fun onCommonSetup(event: FMLCommonSetupEvent) {
        event.enqueueWork {
            org.ian.revivemod.neoforge.compat.curios.CuriosArtifactsCompat.registerIfLoaded()
        }
    }
}
