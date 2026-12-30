package org.ian.revivemod.neoforge.client.ui

/**
 * Single constant Dark Glass Medical palette for all ReviveMod UI screens and HUD widgets
 * (no user theme switcher — crisp clinical readability across all biomes and GUI scales).
 */
object MedicalUiPalette {
    // Surfaces & Borders
    const val OVERLAY_BG: Int = 0x88080A0F.toInt()

    const val PANEL_BG: Int = 0xE810141D.toInt()
    const val PANEL_RADIUS: Float = 12f
    const val PANEL_BORDER: Int = 0x28FFFFFF.toInt()

    const val SUBPANEL_BG: Int = 0xC2151B26.toInt()
    const val SUBPANEL_RADIUS: Float = 10f
    const val SUBPANEL_BORDER: Int = 0x22FFFFFF.toInt()

    const val CARD_BG: Int = 0xCC18202D.toInt()
    const val CARD_HOVER_BG: Int = 0xE6222C3D.toInt()
    const val CARD_ACTIVE_BG: Int = 0x33DC2626.toInt()
    const val CARD_ACTIVE_HEAL_BG: Int = 0x3310B981.toInt()
    const val CARD_RADIUS: Float = 8f
    const val CARD_BORDER: Int = 0x22FFFFFF.toInt()

    const val KEYCAP_BG: Int = 0xE01A2231.toInt()
    const val KEYCAP_BORDER: Int = 0x38FFFFFF.toInt()
    const val KEYCAP_RADIUS: Float = 5f

    const val TRACK_BG: Int = 0x661E293B.toInt()
    const val SCROLLBAR_TRACK: Int = 0x33FFFFFF.toInt()
    const val SCROLLBAR_THUMB: Int = 0x8894A3B8.toInt()

    // Clinical Accents
    const val ACCENT_CLINICAL: Int = 0xFFEF4444.toInt()
    const val ACCENT_HEAL: Int = 0xFF10B981.toInt()
    const val ACCENT_WARN: Int = 0xFFF59E0B.toInt()
    const val ACCENT_LIGHT_STAGE: Int = 0xFFEAB308.toInt()
    const val ACCENT_MEDIUM_STAGE: Int = 0xFFF97316.toInt()
    const val ACCENT_SEVERE_STAGE: Int = 0xFFEF4444.toInt()

    // Typography
    const val TEXT_PRIMARY: Int = 0xFFF8FAFC.toInt()
    const val TEXT_SECONDARY: Int = 0xFF94A3B8.toInt()
    const val TEXT_MUTED: Int = 0xFF64748B.toInt()

    // Silhouette healthy fill
    const val SILHOUETTE_HEALTHY: Int = 0x88CBD5E1.toInt()
    const val SILHOUETTE_OUTLINE: Int = 0xBB0B0F17.toInt()

    fun lerpArgb(c0: Int, c1: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val a0 = (c0 ushr 24) and 0xFF
        val r0 = (c0 ushr 16) and 0xFF
        val g0 = (c0 ushr 8) and 0xFF
        val b0 = c0 and 0xFF
        val a1 = (c1 ushr 24) and 0xFF
        val r1 = (c1 ushr 16) and 0xFF
        val g1 = (c1 ushr 8) and 0xFF
        val b1 = c1 and 0xFF
        val a = (a0 + (a1 - a0) * k).toInt().coerceIn(0, 255)
        val r = (r0 + (r1 - r0) * k).toInt().coerceIn(0, 255)
        val g = (g0 + (g1 - g0) * k).toInt().coerceIn(0, 255)
        val b = (b0 + (b1 - b0) * k).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun withAlpha(argb: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
        return (a shl 24) or (argb and 0x00FFFFFF)
    }
}
