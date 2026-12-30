package org.ian.revivemod.neoforge.entity

import net.minecraft.core.registries.Registries
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.MobCategory
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredRegister
import org.ian.revivemod.neoforge.ReviveMod
import java.util.function.Supplier

/**
 * Registers custom entities for ReviveMod (`OfflineDownedEntity`, `PlayerCorpseEntity`).
 */
object ReviveEntities {
    val REGISTRY: DeferredRegister<EntityType<*>> =
        DeferredRegister.create(Registries.ENTITY_TYPE, ReviveMod.ID)

    val OFFLINE_DOWNED: DeferredHolder<EntityType<*>, EntityType<OfflineDownedEntity>> =
        REGISTRY.register(
            "offline_downed",
            Supplier {
                EntityType.Builder.of(::OfflineDownedEntity, MobCategory.MISC)
                    .sized(0.6f, 0.5f)
                    .clientTrackingRange(10)
                    .updateInterval(2)
                    .build("offline_downed")
            }
        )

    val PLAYER_CORPSE: DeferredHolder<EntityType<*>, EntityType<PlayerCorpseEntity>> =
        REGISTRY.register(
            "player_corpse",
            Supplier {
                EntityType.Builder.of(::PlayerCorpseEntity, MobCategory.MISC)
                    .sized(0.6f, 0.5f)
                    .clientTrackingRange(10)
                    .updateInterval(3)
                    .build("player_corpse")
            }
        )

    val GUARDIAN_RESCUER: DeferredHolder<EntityType<*>, EntityType<GuardianRescuerEntity>> =
        REGISTRY.register(
            "guardian_rescuer",
            Supplier {
                EntityType.Builder.of(::GuardianRescuerEntity, MobCategory.MISC)
                    .sized(0.6f, 1.8f)
                    .clientTrackingRange(10)
                    .updateInterval(2)
                    .build("guardian_rescuer")
            }
        )

    val FLARE_PROJECTILE: DeferredHolder<EntityType<*>, EntityType<FlareProjectileEntity>> =
        REGISTRY.register(
            "flare_projectile",
            Supplier {
                EntityType.Builder.of(::FlareProjectileEntity, MobCategory.MISC)
                    .sized(0.25f, 0.25f)
                    .clientTrackingRange(12)
                    .updateInterval(2)
                    .build("flare_projectile")
            }
        )

    fun onEntityAttributeCreation(event: EntityAttributeCreationEvent) {
        event.put(OFFLINE_DOWNED.get(), OfflineDownedEntity.createAttributes().build())
        event.put(PLAYER_CORPSE.get(), PlayerCorpseEntity.createAttributes().build())
        event.put(GUARDIAN_RESCUER.get(), GuardianRescuerEntity.createAttributes().build())
    }
}
