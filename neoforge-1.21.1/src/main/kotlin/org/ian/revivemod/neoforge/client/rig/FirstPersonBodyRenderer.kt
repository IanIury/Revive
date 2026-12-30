package org.ian.revivemod.neoforge.client.rig

import net.minecraft.client.Minecraft
import net.minecraft.client.player.AbstractClientPlayer
import net.neoforged.neoforge.client.event.RenderHandEvent
import net.neoforged.neoforge.client.event.RenderLevelStageEvent
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.client.ClientReviveStateCache
import org.ian.revivemod.neoforge.client.compat.CpmCompat
import org.ian.revivemod.neoforge.client.compat.FirstPersonModelCompat

/**
 * Phase 7.5B: Native first-person full-body immersion renderer for:
 * 1. **Downed local player:** renders torso, articulated arms, legs, armor, and chest-tucked shield
 *    with `renderHead = false` (head & helmet return automatically in F5 3rd person).
 * 2. **Carrier in `PRINCESS_CARRY`:** renders carrier's headless arms cradling the carried ally or
 *    `CORPSE_CARRY_LIMP` corpse gently below the eye sightline.
 * 3. **Carried local player:** pairs cleanly with the world-rendered carrier (and provides a
 *    frustum-cull fallback if the carrier is just outside the view cone), always hiding the local
 *    head so the stabilized head camera never clips into the skull.
 *
 * Automatically yields to *First-Person Model* (`firstperson`) via [FirstPersonModelCompat]
 * so two bodies are never rendered on top of each other.
 */
object FirstPersonBodyRenderer {

    fun onRenderHand(event: RenderHandEvent) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (!mc.options.cameraType.isFirstPerson) return
        if (!player.isAlive || player.isSpectator || player.isInvisible) return
        if (!FirstPersonModelCompat.shouldRenderNativeFirstPersonBody()) return
        if (CpmCompat.shouldUseVanillaModelBridge(player)) return

        val state = player.getReviveState()
        if (state.isDowned) {
            // Downed or being carried: our 3D articulated body already renders real arms, weapons & chest shield!
            event.isCanceled = true
            return
        }

        val asCarrier = ClientReviveStateCache.getCarryByCarrierEntityId(player.id)
        if (asCarrier != null && !asCarrier.removed && asCarrier.mode == CarryMode.PRINCESS_CARRY) {
            // In PRINCESS_CARRY both arms cradle the carried body — hide vanilla floating hands!
            event.isCanceled = true
        }
    }

    fun onRenderLevelStage(event: RenderLevelStageEvent) {
        if (event.stage != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return

        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (!mc.options.cameraType.isFirstPerson) {
            ArticulatedPlayerRigRenderer.currentFrameStamp++
            return
        }
        if (!player.isAlive || player.isSpectator || player.isInvisible) {
            ArticulatedPlayerRigRenderer.currentFrameStamp++
            return
        }
        if (!FirstPersonModelCompat.shouldRenderNativeFirstPersonBody()) {
            ArticulatedPlayerRigRenderer.currentFrameStamp++
            return
        }
        if (CpmCompat.shouldUseVanillaModelBridge(player)) {
            ArticulatedPlayerRigRenderer.currentFrameStamp++
            return
        }

        val partialTick = event.partialTick.getGameTimeDeltaPartialTick(false)
        val camPos = event.camera.position
        val poseStack = event.poseStack
        val bufferSource = mc.renderBuffers().bufferSource()
        val state = player.getReviveState()

        // Case 1: Local player is being carried — usually already rendered inside carrier's PoseStack
        // during the ENTITIES pass (with renderHead = false); if carrier was frustum-culled, render
        // carrier + coupled headless local body here so neither ever vanishes when looking up/sideways!
        val asCarried = ClientReviveStateCache.getCarryByCarriedEntityId(player.id)
        if (asCarried != null && !asCarried.removed && state.isDowned) {
            val renderedInEntitiesPass = ArticulatedPlayerRigRenderer.consumeLocalCarriedRenderedInWorld(
                ArticulatedPlayerRigRenderer.currentFrameStamp
            )
            ArticulatedPlayerRigRenderer.currentFrameStamp++
            if (!renderedInEntitiesPass) {
                val carrier = player.level().getEntity(asCarried.carrierEntityId) as? AbstractClientPlayer
                if (carrier != null && carrier.isAlive && !carrier.isInvisible) {
                    val carrierPos = carrier.getPosition(partialTick)
                    val packedLight = mc.entityRenderDispatcher.getPackedLightCoords(carrier, partialTick)
                    poseStack.pushPose()
                    poseStack.translate(
                        carrierPos.x - camPos.x,
                        carrierPos.y - camPos.y,
                        carrierPos.z - camPos.z
                    )
                    ArticulatedPlayerRigRenderer.tryRender(
                        player = carrier,
                        entityYaw = carrier.yRot,
                        partialTick = partialTick,
                        poseStack = poseStack,
                        bufferSource = bufferSource,
                        packedLight = packedLight
                    )
                    poseStack.popPose()
                    bufferSource.endBatch()
                }
            }
            return
        }

        ArticulatedPlayerRigRenderer.currentFrameStamp++

        // Case 2: Local player is downed (SUPINE, PRONE, HALF_KNEELING, CRAMPED, falling, reviving)
        if (state.isDowned) {
            val playerPos = player.getPosition(partialTick)
            val packedLight = mc.entityRenderDispatcher.getPackedLightCoords(player, partialTick)
            poseStack.pushPose()
            poseStack.translate(
                playerPos.x - camPos.x,
                playerPos.y - camPos.y,
                playerPos.z - camPos.z
            )
            val drew = ArticulatedPlayerRigRenderer.renderFirstPersonDownedBody(
                player = player,
                partialTick = partialTick,
                poseStack = poseStack,
                bufferSource = bufferSource,
                packedLight = packedLight
            )
            poseStack.popPose()
            if (drew) {
                bufferSource.endBatch()
            }
            return
        }

        // Case 3: Local player is carrying a downed ally or corpse in PRINCESS_CARRY
        val asCarrier = ClientReviveStateCache.getCarryByCarrierEntityId(player.id)
        if (asCarrier != null && !asCarrier.removed && asCarrier.mode == CarryMode.PRINCESS_CARRY) {
            val playerPos = player.getPosition(partialTick)
            val packedLight = mc.entityRenderDispatcher.getPackedLightCoords(player, partialTick)
            poseStack.pushPose()
            poseStack.translate(
                playerPos.x - camPos.x,
                playerPos.y - camPos.y,
                playerPos.z - camPos.z
            )
            val drew = ArticulatedPlayerRigRenderer.renderFirstPersonCarrierPrincessCarry(
                carrier = player,
                session = asCarrier,
                partialTick = partialTick,
                poseStack = poseStack,
                bufferSource = bufferSource,
                packedLight = packedLight
            )
            poseStack.popPose()
            if (drew) {
                bufferSource.endBatch()
            }
        }
    }
}
