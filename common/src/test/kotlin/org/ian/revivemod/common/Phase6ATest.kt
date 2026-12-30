package org.ian.revivemod.common

import org.ian.revivemod.common.config.SelfReviveQteMode
import org.ian.revivemod.common.config.ui.ClientConfigData
import org.ian.revivemod.common.config.ui.ConfigCatalog
import org.ian.revivemod.common.config.ui.ConfigCategory
import org.ian.revivemod.common.config.ui.ConfigDraft
import org.ian.revivemod.common.config.ui.ConfigScope
import org.ian.revivemod.common.config.ui.ConfigScreenLayoutCalculator
import org.ian.revivemod.common.config.ui.ConfigValueType
import org.ian.revivemod.common.config.ui.ReviveConfigPreset
import org.ian.revivemod.common.forensics.ForensicDetailLevel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Phase6ATest {

    @Test
    fun `config catalog defines 7 clean categories with unique keys and featured highlights`() {
        assertEquals(7, ConfigCategory.entries.size)

        // Unique canonical keys (no duplicates)
        val keys = ConfigCatalog.allDescriptors.map { it.key }
        assertEquals(keys.size, keys.toSet().size)

        // Every overview shortcut resolves to a real canonical descriptor
        assertTrue(ConfigCatalog.overviewFeaturedKeys.size >= 8)
        for (k in ConfigCatalog.overviewFeaturedKeys) {
            assertNotNull(ConfigCatalog.byKey[k], "Overview key '$k' must exist in ConfigCatalog")
        }

        // Every category has featured highlights
        for (cat in ConfigCategory.entries) {
            val featured = ConfigCatalog.featuredIn(cat)
            assertTrue(featured.isNotEmpty(), "Category $cat should have featured highlights")
        }
    }

    @Test
    fun `descriptors validate and clamp int, double, bool, and enum ranges cleanly`() {
        val base = ConfigDraft.DEFAULT

        // Int clamping + string parsing
        val lightDur = ConfigCatalog.byKey["lightDurationTicks"]!!
        val clampedHigh = lightDur.write(base, "999999")
        assertEquals(72000, lightDur.read(clampedHigh))
        val clampedLow = lightDur.write(base, -50)
        assertEquals(20, lightDur.read(clampedLow))

        // Double clamping + comma decimal support
        val revRange = ConfigCatalog.byKey["reviveRangeBlocks"]!!
        val parsedComma = revRange.write(base, "2,4")
        assertEquals(2.4, revRange.read(parsedComma) as Double, 1e-6)
        val clampedRange = revRange.write(base, 42.0)
        assertEquals(6.0, revRange.read(clampedRange) as Double, 1e-6)

        // Enum invalid value falls back to default
        val forensic = ConfigCatalog.byKey["chatForensicDetailLevel"]!!
        val validEnum = forensic.write(base, "forensic_anonymous")
        assertEquals("FORENSIC_ANONYMOUS", forensic.read(validEnum))
        val invalidEnum = forensic.write(validEnum, "NON_EXISTENT_MODE")
        assertEquals(forensic.defaultValue, forensic.read(invalidEnum))

        // Pending change counters distinguish SERVER vs CLIENT scopes accurately
        var draft = base
        draft = ConfigCatalog.byKey["enableTraumaSystem"]!!.write(draft, false)
        draft = ConfigCatalog.byKey["hudStyle"]!!.write(draft, "SIMPLE_TEXT")
        assertEquals(2, ConfigCatalog.countPendingChanges(draft, base))
        assertEquals(1, ConfigCatalog.countPendingServerChanges(draft, base))
        assertEquals(1, ConfigCatalog.countPendingClientChanges(draft, base))
        assertEquals(1, ConfigCatalog.countPendingInCategory(ConfigCategory.TRAUMA, draft, base))
        assertEquals(1, ConfigCatalog.countPendingInCategory(ConfigCategory.CLIENT, draft, base))
    }

    @Test
    fun `all 4 server presets apply cleanly, preserve client config, and satisfy every descriptor range`() {
        val customClient = ClientConfigData(
            hudStyle = "SIMPLE_TEXT",
            hudSilhouetteScale = 1.45,
            reducedMotionEffects = true
        )
        val initialDraft = ConfigDraft(client = customClient)

        for (preset in ReviveConfigPreset.entries) {
            val applied = preset.applyToDraft(initialDraft)
            // Client config MUST remain 100% untouched by server presets!
            assertEquals(customClient, applied.client)

            // Every single catalog descriptor value produced by the preset must already be strictly in-range
            for (desc in ConfigCatalog.allDescriptors) {
                val raw = desc.read(applied)
                val sanitized = desc.sanitize(raw)
                assertTrue(
                    desc.isValueEqual(raw, sanitized),
                    "Preset $preset produced out-of-range value $raw (sanitized=$sanitized) for key ${desc.key}"
                )
            }
        }

        // Spot-check distinct preset personalities
        val rp = ReviveConfigPreset.RP_HARDCORE.buildServerConfig()
        assertTrue(rp.enableTraumaSystem)
        assertTrue(rp.severeRequiresRestOrTreatment)
        assertEquals(1, rp.lightTraumaMinRepeatedDowns)
        assertEquals(ForensicDetailLevel.FORENSIC_ANONYMOUS, rp.chatForensicDetailLevel)
        assertEquals(ForensicDetailLevel.FORENSIC_ANONYMOUS, rp.corpseAutopsyDetailLevel)
        assertEquals(SelfReviveQteMode.DISABLED, rp.selfReviveQteMode)
        assertTrue(rp.persistOfflineDownedPlayer)

        val dungeon = ReviveConfigPreset.DUNGEON_FAST.buildServerConfig()
        assertFalse(dungeon.princessCarryWideCollision)
        assertTrue(dungeon.lightReviveSeconds < ReviveConfigPreset.BALANCED_DEFAULT.buildServerConfig().lightReviveSeconds)
        assertTrue(dungeon.lightDurationTicks > ReviveConfigPreset.BALANCED_DEFAULT.buildServerConfig().lightDurationTicks)

        val casual = ReviveConfigPreset.CASUAL_NO_PUNISHMENT.buildServerConfig()
        assertFalse(casual.enableTraumaSystem)
        assertFalse(casual.severePunishmentsEnabled)
        assertEquals(0.0, casual.mainHandNormalItemRevivePenalty, 1e-6)
        assertEquals(0.0, casual.mainHandToolRevivePenalty, 1e-6)
        assertFalse(casual.princessCarryWideCollision)
    }

    @Test
    fun `search filter matches by key, title, and description without duplicate entries`() {
        val results = ConfigCatalog.filterBySearch(
            query = "forensic",
            titleResolver = { it.key },
            descResolver = { if (it.key == "corpseAutopsyDetailLevel") "forensic autopsy report" else "" }
        )
        assertTrue(results.any { it.key == "chatForensicDetailLevel" })
        assertTrue(results.any { it.key == "corpseAutopsyDetailLevel" })
        assertEquals(results.size, results.map { it.key }.toSet().size)
    }

    @Test
    fun `responsive config screen layout avoids overlap across guiScales 1 to 4+`() {
        val viewports = listOf(
            1920 to 1080, // guiScale 1
            960 to 540,   // guiScale 2
            640 to 360,   // guiScale 3
            427 to 240,   // guiScale 4
            320 to 210    // ultra-compact fallback
        )
        for ((w, h) in viewports) {
            val l = ConfigScreenLayoutCalculator.compute(w, h)
            assertTrue(l.panelX >= 0 && l.panelY >= 0, "Panel within viewport for ${w}x${h}")
            assertTrue(l.panelX + l.panelW <= w, "Panel right within viewport for ${w}x${h}")
            assertTrue(l.panelY + l.panelH <= h, "Panel bottom within viewport for ${w}x${h}")
            // Sidebar never overlaps content area
            assertTrue(l.sidebarX + l.sidebarW < l.contentX, "Sidebar separated from content for ${w}x${h}")
            // Search box never overlaps preset button
            assertTrue(l.searchX + l.searchW < l.presetX, "Search separated from preset for ${w}x${h}")
            // Body never overlaps footer
            val footerTop = l.panelY + l.panelH - l.footerH
            assertTrue(l.contentY + l.contentH <= footerTop, "Content above footer for ${w}x${h}")
            assertTrue(l.contentW >= 160 && l.contentH >= 80, "Usable content size for ${w}x${h}")
        }
    }

    @Test
    fun `every descriptor has valid scope matching its category`() {
        for (d in ConfigCatalog.allDescriptors) {
            if (d.category == ConfigCategory.CLIENT) {
                assertEquals(ConfigScope.CLIENT, d.scope, "Client category descriptor ${d.key} must have CLIENT scope")
            } else {
                assertEquals(ConfigScope.SERVER, d.scope, "Server category descriptor ${d.key} must have SERVER scope")
            }
            if (d.valueType is ConfigValueType.EnumType) {
                assertTrue(d.valueType.options.contains(d.defaultValue.toString()), "Default value for ${d.key} must be in options")
            }
        }
    }
}
