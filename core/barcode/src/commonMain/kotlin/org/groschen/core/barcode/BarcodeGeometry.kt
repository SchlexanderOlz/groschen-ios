package org.groschen.core.barcode

/** One black bar in whole canvas pixels. */
data class BarRect(val x: Int, val y: Int, val width: Int, val height: Int)

/** Where the bars of a Code 128 barcode go on a canvas of a given pixel size. */
data class BarcodeLayout(
    val moduleWidthPx: Int,
    val offsetXPx: Int,
    val barTopPx: Int,
    val barBottomPx: Int,
    /** Black bars, left to right; adjacent black modules are merged into one bar. */
    val bars: List<BarRect>,
)

/**
 * Pixel geometry for drawing a barcode crisply on any canvas: every module is a whole number of pixels
 * wide (the largest that fits, at least 2), every bar starts and ends on a pixel boundary, and the
 * pattern is centred. Draw the bars as pure black rectangles without anti-aliasing on pure white.
 */
object BarcodeGeometry {
    const val MIN_MODULE_WIDTH_PX = 2

    /** The bars stop this fraction of the canvas height short of the top and bottom edge. */
    private const val VERTICAL_MARGIN_DIVISOR = 25

    /**
     * [modules] is the module strip of [Code128Barcode.encode] (quiet zones included). If the canvas is
     * narrower than [MIN_MODULE_WIDTH_PX] pixels per module the barcode is not shrunk further but cut off
     * at the right edge, which a scanner reports as unreadable rather than reading something wrong.
     */
    fun layout(modules: BooleanArray, widthPx: Int, heightPx: Int): BarcodeLayout {
        require(modules.isNotEmpty()) { "No modules to draw." }
        require(widthPx > 0 && heightPx > 0) { "Canvas must not be empty: ${widthPx}x$heightPx" }

        val moduleWidth = maxOf(MIN_MODULE_WIDTH_PX, widthPx / modules.size)
        val offsetX = ((widthPx - modules.size * moduleWidth) / 2).coerceAtLeast(0)
        val margin = heightPx / VERTICAL_MARGIN_DIVISOR
        val top = margin
        val bottom = heightPx - margin

        val bars = ArrayList<BarRect>()
        var module = 0
        while (module < modules.size) {
            if (!modules[module]) {
                module++
                continue
            }
            val start = module
            while (module < modules.size && modules[module]) module++
            bars += BarRect(
                x = offsetX + start * moduleWidth,
                y = top,
                width = (module - start) * moduleWidth,
                height = bottom - top,
            )
        }
        return BarcodeLayout(moduleWidth, offsetX, top, bottom, bars)
    }
}
