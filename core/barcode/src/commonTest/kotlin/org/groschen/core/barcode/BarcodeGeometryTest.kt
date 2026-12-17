package org.groschen.core.barcode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BarcodeGeometryTest {

    private val payloads = listOf(
        "2679A8B7C485255", // 6-char alphanumeric AUID
        "267K4m9P2013840",
        "2671234567890361355", // 10-digit AUID
        "2670049182736811441",
        "267000000000000000", // only digits, subset C throughout
        "26700000",
    )

    // Widths of a few real phones in px minus the card padding, plus the smallest and some odd ones.
    private val widths = listOf(480, 500, 541, 600, 733, 828, 870, 936, 1000, 1080, 1170, 1263, 1440, 2000, 3001)

    private fun heightFor(widthPx: Int): Int = (widthPx / 1.76f).toInt()

    private fun rasterRow(layout: BarcodeLayout, widthPx: Int, y: Int): IntArray {
        val row = IntArray(widthPx) { -1 } // pure white
        for (bar in layout.bars) {
            if (y < bar.y || y >= bar.y + bar.height) continue
            for (x in bar.x until bar.x + bar.width) row[x] = 0xFF000000.toInt()
        }
        return row
    }

    @Test
    fun rasterisedBarsDecodeToThePayloadAtEveryWidth() {
        for (payload in payloads) {
            val encoded = Code128Barcode.encode(payload)
            for (widthPx in widths) {
                val heightPx = heightFor(widthPx)
                val layout = BarcodeGeometry.layout(encoded.modules, widthPx, heightPx)
                for (y in listOf(layout.barTopPx, heightPx / 2, layout.barBottomPx - 1)) {
                    assertEquals(
                        payload,
                        Code128Barcode.decodeOpticalScanline(rasterRow(layout, widthPx, y)),
                        "payload $payload width $widthPx row $y",
                    )
                }
            }
        }
    }

    @Test
    fun moduleWidthIsTheLargestIntegerThatFits() {
        val encoded = Code128Barcode.encode(payloads.first())
        val total = encoded.modules.size
        for (widthPx in widths) {
            val layout = BarcodeGeometry.layout(encoded.modules, widthPx, heightFor(widthPx))
            assertEquals(maxOf(2, widthPx / total), layout.moduleWidthPx, "width $widthPx")
            assertTrue(layout.moduleWidthPx >= 2, "width $widthPx")
            assertTrue(total * layout.moduleWidthPx <= widthPx, "width $widthPx")
            assertTrue(total * (layout.moduleWidthPx + 1) > widthPx, "width $widthPx")
        }
    }

    @Test
    fun barcodeIsCentredAndNothingLeavesTheCanvas() {
        for (payload in payloads) {
            val encoded = Code128Barcode.encode(payload)
            for (widthPx in widths) {
                val heightPx = heightFor(widthPx)
                val layout = BarcodeGeometry.layout(encoded.modules, widthPx, heightPx)
                val used = encoded.modules.size * layout.moduleWidthPx
                assertEquals((widthPx - used) / 2, layout.offsetXPx, "width $widthPx")
                assertTrue(layout.bars.isNotEmpty())
                for (bar in layout.bars) {
                    assertTrue(bar.x >= layout.offsetXPx && bar.x + bar.width <= layout.offsetXPx + used, "$bar")
                    assertTrue(bar.y == layout.barTopPx && bar.y + bar.height == layout.barBottomPx, "$bar")
                    assertEquals(0, (bar.x - layout.offsetXPx) % layout.moduleWidthPx, "$bar")
                    assertEquals(0, bar.width % layout.moduleWidthPx, "$bar")
                }
                assertTrue(layout.barTopPx > 0 && layout.barBottomPx < heightPx)
                // The left and right quiet zones stay white: at least the encoded quiet zone modules on both sides.
                val firstBar = layout.bars.first()
                val lastBar = layout.bars.last()
                assertTrue(firstBar.x >= Code128Barcode.DEFAULT_QUIET_ZONE_MODULES * layout.moduleWidthPx, "width $widthPx")
                assertTrue(
                    widthPx - (lastBar.x + lastBar.width) >= Code128Barcode.DEFAULT_QUIET_ZONE_MODULES * layout.moduleWidthPx,
                    "width $widthPx",
                )
            }
        }
    }

    @Test
    fun barsDoNotTouchOrOverlap() {
        val encoded = Code128Barcode.encode(payloads[1])
        for (widthPx in widths) {
            val layout = BarcodeGeometry.layout(encoded.modules, widthPx, heightFor(widthPx))
            layout.bars.zipWithNext().forEach { (a, b) ->
                assertTrue(a.x + a.width < b.x, "bars $a and $b must be separated by white")
            }
        }
    }

    @Test
    fun barsMatchTheModulePattern() {
        val encoded = Code128Barcode.encode(payloads.first())
        val layout = BarcodeGeometry.layout(encoded.modules, 1000, heightFor(1000))
        val fromBars = BooleanArray(encoded.modules.size)
        for (bar in layout.bars) {
            val first = (bar.x - layout.offsetXPx) / layout.moduleWidthPx
            for (module in first until first + bar.width / layout.moduleWidthPx) fromBars[module] = true
        }
        assertEquals(encoded.modules.toList(), fromBars.toList())
    }

    @Test
    fun narrowCanvasStillUsesTwoPixelModules() {
        val encoded = Code128Barcode.encode(payloads.first())
        val layout = BarcodeGeometry.layout(encoded.modules, 100, 57)
        assertEquals(2, layout.moduleWidthPx)
        assertEquals(0, layout.offsetXPx) // never a negative offset: the right edge is cut instead
    }

    @Test
    fun emptyCanvasIsRejected() {
        val encoded = Code128Barcode.encode(payloads.first())
        assertFailsWith<IllegalArgumentException> { BarcodeGeometry.layout(encoded.modules, 0, 100) }
        assertFailsWith<IllegalArgumentException> { BarcodeGeometry.layout(encoded.modules, 100, 0) }
    }
}
