package org.ian.revivemod.common

import org.ian.revivemod.common.config.ArtifactsMode
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.config.ui.ConfigCatalog
import org.ian.revivemod.common.config.ui.ConfigDraft
import org.ian.revivemod.common.flare.ActiveFlare
import org.ian.revivemod.common.flare.ActiveFlareManager
import org.ian.revivemod.common.math.DownedBoundingBoxCalculator
import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.math.ScaleRatioTier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class Phase6BTest {

    @Test
    fun `ScaleAwareMetrics preserves real player scales at 0_1 and 5_0 when clampAnimationScale is false`() {
        val defaultCfg = ReviveConfigData.DEFAULT
        assertFalse(defaultCfg.clampAnimationScale)

        // Two tiny players at 0.1 -> preserved at 0.1 and classified as SIMILAR (ratio 1.0)
        assertEquals(0.1, ScaleAwareMetrics.resolveScale(0.1, defaultCfg), 1e-6)
        assertEquals(1.0, ScaleAwareMetrics.ratio(0.1, 0.1, defaultCfg), 1e-6)
        assertEquals(ScaleRatioTier.SIMILAR, ScaleAwareMetrics.classifyRatio(0.1, 0.1, defaultCfg))

        // Two giant players at 5.0 and 5.5 -> preserved at 5.0 / 5.5 and classified as SIMILAR (ratio ~0.909)
        assertEquals(5.0, ScaleAwareMetrics.resolveScale(5.0, defaultCfg), 1e-6)
        assertEquals(5.5, ScaleAwareMetrics.resolveScale(5.5, defaultCfg), 1e-6)
        assertEquals(5.0 / 5.5, ScaleAwareMetrics.ratio(5.0, 5.5, defaultCfg), 1e-6)
        assertEquals(ScaleRatioTier.SIMILAR, ScaleAwareMetrics.classifyRatio(5.0, 5.5, defaultCfg))

        // Tiny player (0.1) helping giant (5.0) -> SMALL_HELPING_LARGE without division by zero
        assertEquals(ScaleRatioTier.SMALL_HELPING_LARGE, ScaleAwareMetrics.classifyRatio(0.1, 5.0, defaultCfg))

        // Bounding box scales proportionally at 0.1 and 5.0 (NOT forced to 0.5 / 2.0!)
        val tinyBox = DownedBoundingBoxCalculator.calculate(0.0, 64.0, 0.0, 0.0, scale = 0.1)
        val giantBox = DownedBoundingBoxCalculator.calculate(0.0, 64.0, 0.0, 0.0, scale = 5.0)
        assertEquals(DownedBoundingBoxCalculator.BODY_LENGTH * 0.1, tinyBox.sizeZ, 1e-6)
        assertEquals(DownedBoundingBoxCalculator.BODY_LENGTH * 5.0, giantBox.sizeZ, 1e-6)

        // Technical safety guard protects against 0 / negative / NaN
        assertEquals(ScaleAwareMetrics.ABSOLUTE_MIN_SAFE_SCALE, ScaleAwareMetrics.resolveScale(0.0, defaultCfg), 1e-6)
        assertEquals(ScaleAwareMetrics.ABSOLUTE_MIN_SAFE_SCALE, ScaleAwareMetrics.resolveScale(-3.0, defaultCfg), 1e-6)
        assertEquals(1.0, ScaleAwareMetrics.resolveScale(Double.NaN, defaultCfg), 1e-6)

        // Optional clamp works cleanly when explicitly enabled
        val clampedCfg = defaultCfg.copy(clampAnimationScale = true, minAnimationScale = 0.5, maxAnimationScale = 2.0)
        assertEquals(0.5, ScaleAwareMetrics.resolveScale(0.1, clampedCfg), 1e-6)
        assertEquals(2.0, ScaleAwareMetrics.resolveScale(5.0, clampedCfg), 1e-6)
    }

    @Test
    fun `ActiveFlare ascends smoothly to 500 blocks, stays visible up to 1000 blocks, and prunes cleanly on expiry`() {
        val manager = ActiveFlareManager()
        val id = UUID.randomUUID()
        val flare = ActiveFlare(
            id = id,
            dimensionId = "minecraft:overworld",
            x = 100.0,
            y = 64.0,
            z = -200.0,
            startTick = 1000L,
            durationTicks = 900, // 45s
            maxHeightBlocks = 500
        )
        manager.addFlare(flare)

        // Smooth ascent: starts at 0, rises rapidly, reaches +500 blocks
        assertEquals(0.0, flare.computeCurrentHeadHeight(0.0), 1e-6)
        val midHeight = flare.computeCurrentHeadHeight(100.0)
        assertTrue(midHeight > 200.0 && midHeight < 500.0, "Mid-ascent height should progress smoothly: $midHeight")
        assertEquals(500.0, flare.computeCurrentHeadHeight(400.0), 1e-6)

        // Alpha stays 1.0 during burn, fades cleanly in final 60 ticks, hits 0 at expiry
        assertEquals(1.0f, flare.computeAlpha(200.0), 1e-6f)
        val fadingAlpha = flare.computeAlpha(870.0)
        assertTrue(fadingAlpha in 0.45f..0.55f, "Alpha should fade to ~0.5 halfway through last 60 ticks: $fadingAlpha")
        assertEquals(0.0f, flare.computeAlpha(900.0), 1e-6f)

        // Visibility up to 1000 blocks in same dimension only
        assertTrue(flare.isWithinVisibilityRange(100.0 + 999.0, -200.0, 1000.0))
        assertFalse(flare.isWithinVisibilityRange(100.0 + 1050.0, -200.0, 1000.0))
        assertEquals(1, manager.visibleToViewer("minecraft:overworld", 900.0, -200.0, 1000.0, 1200L).size)
        assertEquals(0, manager.visibleToViewer("minecraft:the_nether", 100.0, -200.0, 1000.0, 1200L).size)

        // Pruning at tick 1900 removes expired flare
        assertTrue(manager.pruneExpired(1899L).isEmpty())
        val expired = manager.pruneExpired(1900L)
        assertEquals(1, expired.size)
        assertEquals(id, expired[0].id)
        assertEquals(0, manager.activeCount())
    }

    @Test
    fun `Phase 6B scale, flare, and artifacts options are exposed cleanly in ConfigCatalog`() {
        val expectedKeys = listOf(
            "clampAnimationScale",
            "minAnimationScale",
            "maxAnimationScale",
            "enableDistressFlare",
            "flareDurationSeconds",
            "flareMaxHeightBlocks",
            "flareVisibilityRangeBlocks",
            "flareChatAlertRadius",
            "artifactsMode"
        )
        var draft = ConfigDraft.DEFAULT
        for (key in expectedKeys) {
            assertNotNull(ConfigCatalog.byKey[key], "ConfigCatalog must expose '$key'")
        }

        // Verify enum write & clamping on new options
        val artDesc = ConfigCatalog.byKey["artifactsMode"]!!
        draft = artDesc.write(draft, "ALWAYS_ENABLED")
        assertEquals(ArtifactsMode.ALWAYS_ENABLED, draft.server.artifactsMode)

        val flareHeight = ConfigCatalog.byKey["flareMaxHeightBlocks"]!!
        draft = flareHeight.write(draft, 9999)
        assertEquals(1000, draft.server.flareMaxHeightBlocks)

        val clampDesc = ConfigCatalog.byKey["clampAnimationScale"]!!
        draft = clampDesc.write(draft, true)
        assertTrue(draft.server.clampAnimationScale)
    }
}
