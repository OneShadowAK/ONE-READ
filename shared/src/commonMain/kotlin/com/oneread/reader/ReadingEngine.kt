package com.oneread.reader

import com.oneread.database.AspectRatioPreset
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.ReadingSettingsRecord
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

data class ReaderPage(
    val pageIndex: Int,
    val paragraphs: List<ParagraphRecord>,
    val sourcePageNumbers: IntRange? = null
) {
    val firstParagraphIndex: Int
        get() = paragraphs.firstOrNull()?.paragraphIndex ?: 0
}

data class ReaderSpread(
    val spreadIndex: Int,
    val leftPage: ReaderPage,
    val rightPage: ReaderPage? = null
)

data class ViewportDimensions(
    val widthDp: Float,
    val heightDp: Float
)

/**
 * UI-independent reading & pagination engine.
 * Calculates aspect-ratio reading viewports, estimates line wrapping deterministically,
 * and slices chapter paragraphs into pages or two-page desktop spreads.
 */
object ReadingEngine {

    fun resolveViewportDimensions(
        availableWidthDp: Float,
        availableHeightDp: Float,
        settings: ReadingSettingsRecord
    ): ViewportDimensions {
        val preset = settings.aspectRatioPreset
        val maxContentW = settings.readingWidthDp.toFloat().coerceAtLeast(320f)
        if (preset == AspectRatioPreset.CUSTOM || preset.ratioWidth == null || preset.ratioHeight == null) {
            return ViewportDimensions(
                widthDp = minOf(availableWidthDp, maxContentW),
                heightDp = availableHeightDp
            )
        }
        val targetRatio = preset.ratioWidth!! / preset.ratioHeight!!
        val safeW = minOf(availableWidthDp, maxContentW.coerceAtLeast(availableWidthDp * 0.92f))
        val safeH = availableHeightDp.coerceAtLeast(240f)
        val currentRatio = safeW / safeH
        return if (currentRatio > targetRatio) {
            // Width is wider than target ratio -> constrain width to fit height
            ViewportDimensions(widthDp = (safeH * targetRatio).coerceAtMost(safeW), heightDp = safeH)
        } else {
            // Height is taller -> constrain height to fit width
            ViewportDimensions(widthDp = safeW, heightDp = (safeW / targetRatio).coerceAtMost(safeH))
        }
    }

    fun paginate(
        paragraphs: List<ParagraphRecord>,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        settings: ReadingSettingsRecord
    ): List<ReaderPage> {
        if (paragraphs.isEmpty()) {
            return listOf(ReaderPage(pageIndex = 0, paragraphs = emptyList()))
        }

        val innerWidthDp = (viewportWidthDp - settings.horizontalMarginDp * 2).coerceAtLeast(180f)
        val innerHeightDp = (viewportHeightDp - settings.verticalMarginDp * 2).coerceAtLeast(160f)

        val avgCharWidthDp = (settings.fontSizeSp * 0.52f) + settings.letterSpacingSp.coerceAtLeast(0f)
        val charsPerLine = floor(innerWidthDp / avgCharWidthDp.coerceAtLeast(4f)).toInt().coerceAtLeast(14)

        val pages = mutableListOf<ReaderPage>()
        var currentBatch = mutableListOf<ParagraphRecord>()
        var usedHeightDp = 0f

        for (p in paragraphs) {
            val scaleFactor = when (p.kind) {
                ParagraphKind.HEADING_1 -> 1.45f
                ParagraphKind.HEADING_2 -> 1.25f
                ParagraphKind.HEADING_3 -> 1.12f
                else -> 1.0f
            }
            val lineHeightDp = settings.fontSizeSp * scaleFactor * settings.lineHeightMultiplier
            val effectiveCharsPerLine = max(10, (charsPerLine / scaleFactor).toInt())
            val lines = max(1, ceil(p.text.length.toFloat() / effectiveCharsPerLine).toInt())
            val blockHeightDp = (lines * lineHeightDp) + settings.paragraphSpacingDp

            if (currentBatch.isNotEmpty() && usedHeightDp + blockHeightDp > innerHeightDp) {
                pages += buildPage(pages.size, currentBatch)
                currentBatch = mutableListOf()
                usedHeightDp = 0f
            }
            currentBatch += p
            usedHeightDp += blockHeightDp
        }

        if (currentBatch.isNotEmpty()) {
            pages += buildPage(pages.size, currentBatch)
        }
        return pages
    }

    fun toSpreads(pages: List<ReaderPage>, twoPageMode: Boolean): List<ReaderSpread> {
        if (!twoPageMode) {
            return pages.mapIndexed { idx, p -> ReaderSpread(idx, p, null) }
        }
        val spreads = mutableListOf<ReaderSpread>()
        var i = 0
        while (i < pages.size) {
            val left = pages[i]
            val right = pages.getOrNull(i + 1)
            spreads += ReaderSpread(spreads.size, left, right)
            i += 2
        }
        return spreads
    }

    fun findPageForParagraph(pages: List<ReaderPage>, paragraphIndex: Int): Int {
        val idx = pages.indexOfFirst { page ->
            page.paragraphs.any { it.paragraphIndex == paragraphIndex }
        }
        if (idx >= 0) return idx
        val fallback = pages.indexOfLast { (it.paragraphs.firstOrNull()?.paragraphIndex ?: 0) <= paragraphIndex }
        return fallback.coerceAtLeast(0)
    }

    private fun buildPage(index: Int, items: List<ParagraphRecord>): ReaderPage {
        val pageNums = items.mapNotNull { it.pageNumber }
        val range = if (pageNums.isNotEmpty()) pageNums.min()..pageNums.max() else null
        return ReaderPage(pageIndex = index, paragraphs = items.toList(), sourcePageNumbers = range)
    }
}
