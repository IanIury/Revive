package org.ian.revivemod.neoforge.client

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import org.ian.revivemod.neoforge.client.ui.AdminCorpseControlScreen
import org.ian.revivemod.neoforge.client.ui.AdminDownedControlScreen
import org.ian.revivemod.neoforge.client.ui.ReviveConfigScreen
import org.ian.revivemod.neoforge.client.ui.ReviveStatusScreen
import org.ian.revivemod.neoforge.network.OpenAdminCorpseControlPayload
import org.ian.revivemod.neoforge.network.OpenAdminDownedControlPayload
import org.ian.revivemod.neoforge.network.OpenStatusGuiPayload

/**
 * Isolated client-only screen bridge so dedicated servers never load Minecraft GUI classes.
 */
object ClientScreenOpener {
    fun openMedicalManual() {
        Minecraft.getInstance().setScreen(MedicalManualScreen())
    }

    fun openConfigScreen(parent: Screen? = null, serverAdminOverride: Boolean? = null) {
        Minecraft.getInstance().setScreen(ReviveConfigScreen(parent, serverAdminOverride))
    }

    fun openStatusScreen(payload: OpenStatusGuiPayload) {
        Minecraft.getInstance().setScreen(ReviveStatusScreen(payload))
    }

    fun openOrUpdateAdminDownedScreen(payload: OpenAdminDownedControlPayload) {
        val mc = Minecraft.getInstance()
        val current = mc.screen
        if (current is AdminDownedControlScreen) {
            current.applyUpdatedState(payload)
        } else {
            mc.setScreen(AdminDownedControlScreen(payload))
        }
    }

    fun openOrUpdateAdminCorpseScreen(payload: OpenAdminCorpseControlPayload) {
        val mc = Minecraft.getInstance()
        val current = mc.screen
        if (current is AdminCorpseControlScreen) {
            current.applyUpdatedState(payload)
        } else {
            mc.setScreen(AdminCorpseControlScreen(payload))
        }
    }
}
