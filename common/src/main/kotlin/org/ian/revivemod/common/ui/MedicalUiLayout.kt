package org.ian.revivemod.common.ui

import kotlin.math.roundToInt

/**
 * Pure Kotlin responsive layout geometry for the Dark Glass Medical Manual screen,
 * strictly computed inside `init()` across `guiScale` 1..4+ with zero overlap.
 */
data class ManualScreenLayout(
    val panelX: Int,
    val panelY: Int,
    val panelW: Int,
    val panelH: Int,
    val headerH: Int,
    val tabY: Int,
    val tabW: Int,
    val tabH: Int,
    val tabGap: Int,
    val tabsStartX: Int,
    val contentX: Int,
    val contentY: Int,
    val contentW: Int,
    val contentH: Int,
    val leftColX: Int,
    val leftColW: Int,
    val dividerX: Int,
    val rightColX: Int,
    val rightColW: Int,
    val footerY: Int,
    val footerH: Int
)

object MedicalManualLayoutCalculator {

    fun compute(screenWidth: Int, screenHeight: Int): ManualScreenLayout {
        val compact = screenWidth < 520 || screenHeight < 300
        val wRatio = if (compact) 0.92f else 0.78f
        val hRatio = if (compact) 0.90f else 0.80f
        val pad = if (compact) 8 else 16
        val panelW = (screenWidth * wRatio).roundToInt().coerceIn(300, 440).coerceAtMost((screenWidth - pad).coerceAtLeast(240))
        val panelH = (screenHeight * hRatio).roundToInt().coerceIn(200, 290).coerceAtMost((screenHeight - pad).coerceAtLeast(180))
        val panelX = ((screenWidth - panelW) / 2).coerceAtLeast(2)
        val panelY = ((screenHeight - panelH) / 2).coerceAtLeast(2)

        val headerH = if (compact) 22 else 26
        val tabH = if (compact) 18 else 20
        val tabGap = 6
        val tabW = ((panelW - 24 - tabGap * 2) / 3).coerceIn(72, 132)
        val tabsStartX = panelX + (panelW - (tabW * 3 + tabGap * 2)) / 2
        val tabY = panelY + headerH + (if (compact) 3 else 6)

        val footerH = if (compact) 22 else 24
        val footerY = panelY + panelH - footerH - (if (compact) 4 else 6)

        val contentX = panelX + 10
        val contentY = tabY + tabH + (if (compact) 5 else 8)
        val contentW = panelW - 20
        val contentH = (footerY - contentY - 5).coerceAtLeast(80)

        val leftColW = (contentW * 0.34f).roundToInt().coerceIn(96, 148)
        val leftColX = contentX + 6
        val dividerX = leftColX + leftColW + 6
        val rightColX = dividerX + 8
        val rightColW = (contentX + contentW - 8 - rightColX).coerceAtLeast(100)

        return ManualScreenLayout(
            panelX = panelX,
            panelY = panelY,
            panelW = panelW,
            panelH = panelH,
            headerH = headerH,
            tabY = tabY,
            tabW = tabW,
            tabH = tabH,
            tabGap = tabGap,
            tabsStartX = tabsStartX,
            contentX = contentX,
            contentY = contentY,
            contentW = contentW,
            contentH = contentH,
            leftColX = leftColX,
            leftColW = leftColW,
            dividerX = dividerX,
            rightColX = rightColX,
            rightColW = rightColW,
            footerY = footerY,
            footerH = footerH
        )
    }
}
