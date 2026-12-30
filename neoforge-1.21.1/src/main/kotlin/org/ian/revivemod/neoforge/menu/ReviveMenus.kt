package org.ian.revivemod.neoforge.menu

import net.minecraft.core.registries.Registries
import net.minecraft.world.inventory.MenuType
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredRegister
import org.ian.revivemod.neoforge.ReviveMod
import java.util.function.Supplier

/**
 * Registers custom NeoForge `MenuType`s (`CorpseContainerMenu`).
 */
object ReviveMenus {
    val REGISTRY: DeferredRegister<MenuType<*>> =
        DeferredRegister.create(Registries.MENU, ReviveMod.ID)

    val CORPSE_MENU: DeferredHolder<MenuType<*>, MenuType<CorpseContainerMenu>> =
        REGISTRY.register(
            "corpse_menu",
            Supplier {
                IMenuTypeExtension.create { containerId, playerInv, buf ->
                    CorpseContainerMenu(containerId, playerInv, buf)
                }
            }
        )
}
