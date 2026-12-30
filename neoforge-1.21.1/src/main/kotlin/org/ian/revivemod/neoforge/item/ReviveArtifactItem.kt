package org.ian.revivemod.neoforge.item

import net.minecraft.ChatFormatting
import net.minecraft.core.Holder
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.ai.attributes.Attribute
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.neoforged.fml.ModList
import net.neoforged.fml.loading.FMLEnvironment
import net.neoforged.neoforge.registries.DeferredHolder
import org.ian.revivemod.common.config.ArtifactsMode
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.bridge.ReviveClientBridge
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class ArtifactAttributeBonus(
    val attributeHolder: DeferredHolder<Attribute, Attribute>,
    val amount: Double,
    val operation: AttributeModifier.Operation = AttributeModifier.Operation.ADD_VALUE
)

/**
 * Optional Curios-first attribute artifact item connected directly to `ReviveAttributes`.
 * - When Curios is installed (`artifactsMode != DISABLED`), bonuses apply natively through Curios slots
 *   via `compat/curios/CuriosArtifactsCompat`.
 * - When `artifactsMode == ALWAYS_ENABLED` and Curios is absent, bonuses apply cleanly while held in Offhand.
 */
class ReviveArtifactItem(
    val artifactId: String,
    val preferredCurioSlot: String,
    val bonuses: List<ArtifactAttributeBonus>,
    properties: Properties
) : Item(properties) {

    override fun appendHoverText(
        stack: ItemStack,
        context: TooltipContext,
        tooltip: MutableList<Component>,
        flag: TooltipFlag
    ) {
        tooltip.add(Component.translatable("item.revivemod.$artifactId.desc").withStyle(ChatFormatting.AQUA))
        tooltip.add(Component.translatable("item.revivemod.$artifactId.stats").withStyle(ChatFormatting.GREEN))

        val curiosLoaded = ModList.get().isLoaded("curios")
        val mode = if (FMLEnvironment.dist.isClient) {
            ReviveClientBridge.INSTANCE.getClientSyncedConfig().artifactsMode
        } else {
            ReviveServerConfig.toConfigData().artifactsMode
        }
        val hintKey = when {
            mode == ArtifactsMode.DISABLED -> "item.revivemod.artifact.hint_disabled"
            curiosLoaded -> "item.revivemod.artifact.hint_curios"
            mode == ArtifactsMode.ALWAYS_ENABLED -> "item.revivemod.artifact.hint_offhand"
            else -> "item.revivemod.artifact.hint_requires_curios"
        }
        val hintColor = if (mode == ArtifactsMode.DISABLED || (!curiosLoaded && mode == ArtifactsMode.CURIOS_ONLY)) {
            ChatFormatting.DARK_GRAY
        } else {
            ChatFormatting.GRAY
        }
        tooltip.add(Component.translatable(hintKey).withStyle(hintColor))
    }
}

/**
 * Lightweight server-side offhand fallback for [ReviveArtifactItem] when `artifactsMode == ALWAYS_ENABLED`
 * and the Curios mod is NOT installed. Avoids inventory stacking abuse by granting bonuses only from Offhand.
 */
object ArtifactOffhandHandler {
    private const val MODIFIER_PREFIX = "artifact_offhand/"
    private val playersWithActiveOffhandMod = ConcurrentHashMap.newKeySet<UUID>()

    fun syncPlayerOffhandArtifact(player: ServerPlayer) {
        val mode = ReviveServerConfig.toConfigData().artifactsMode
        val curiosLoaded = ModList.get().isLoaded("curios")
        val offhandEnabled = (mode == ArtifactsMode.ALWAYS_ENABLED && !curiosLoaded)

        // O(1) fast-path: skip all attribute lookups when offhand artifacts are inactive and player has nothing to clear!
        if (!offhandEnabled && player.uuid !in playersWithActiveOffhandMod) {
            return
        }

        val offhandArtifact = if (offhandEnabled) {
            player.offhandItem.item as? ReviveArtifactItem
        } else {
            null
        }

        if (offhandArtifact == null && player.uuid !in playersWithActiveOffhandMod) {
            return
        }

        val desired = HashMap<Pair<Holder<Attribute>, ResourceLocation>, AttributeModifier>()
        if (offhandArtifact != null) {
            for ((idx, bonus) in offhandArtifact.bonuses.withIndex()) {
                if (!bonus.attributeHolder.isBound) continue
                val id = ResourceLocation.fromNamespaceAndPath(
                    ReviveMod.ID,
                    "$MODIFIER_PREFIX${offhandArtifact.artifactId}_$idx"
                )
                desired[bonus.attributeHolder to id] = AttributeModifier(id, bonus.amount, bonus.operation)
            }
        }

        // Remove stale offhand artifact modifiers across all ReviveAttributes
        for (artifact in ReviveItems.ALL_ARTIFACTS) {
            for ((idx, bonus) in artifact.bonuses.withIndex()) {
                if (!bonus.attributeHolder.isBound) continue
                val instance = player.getAttribute(bonus.attributeHolder) ?: continue
                val id = ResourceLocation.fromNamespaceAndPath(
                    ReviveMod.ID,
                    "$MODIFIER_PREFIX${artifact.artifactId}_$idx"
                )
                val targetMod = desired[bonus.attributeHolder to id]
                val existing = instance.getModifier(id)
                if (targetMod == null) {
                    if (existing != null) instance.removeModifier(id)
                } else if (existing == null || existing.amount != targetMod.amount) {
                    instance.removeModifier(id)
                    instance.addTransientModifier(targetMod)
                }
            }
        }

        if (offhandArtifact != null) {
            playersWithActiveOffhandMod.add(player.uuid)
        } else {
            playersWithActiveOffhandMod.remove(player.uuid)
        }
    }

    fun onPlayerLoggedOut(playerUuid: UUID) {
        playersWithActiveOffhandMod.remove(playerUuid)
    }

    fun clearAll() {
        playersWithActiveOffhandMod.clear()
    }
}
