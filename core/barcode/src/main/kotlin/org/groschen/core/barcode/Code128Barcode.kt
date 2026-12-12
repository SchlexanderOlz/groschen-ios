package org.groschen.core.barcode

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Standards-compliant ISO/IEC 15417 Code 128 encoder, high-contrast pixel renderer,
 * and optical scanline self-verifier for Austria POS SPAR-Codes (`"267" + auid + 6-digit TOTP`).
 *
 * Supports both numeric and alphanumeric printable ASCII (`0x20..0x7E`) payloads using optimal
 * Subset B / Subset C switching and mandatory >= 10X quiet zones.
 */
object Code128Barcode {

    const val CODE_C = 99
    const val CODE_B = 100
    const val START_B = 104
    const val START_C = 105
    const val STOP = 106
    const val DEFAULT_QUIET_ZONE_MODULES = 12 // >= 10X required by ISO/IEC 15417

    private val PATTERNS: Array<IntArray> = arrayOf(
        intArrayOf(2, 1, 2, 2, 2, 2), // 0
        intArrayOf(2, 2, 2, 1, 2, 2), // 1
        intArrayOf(2, 2, 2, 2, 2, 1), // 2
        intArrayOf(1, 2, 1, 2, 2, 3), // 3
        intArrayOf(1, 2, 1, 3, 2, 2), // 4
        intArrayOf(1, 3, 1, 2, 2, 2), // 5
        intArrayOf(1, 2, 2, 2, 1, 3), // 6
        intArrayOf(1, 2, 2, 3, 1, 2), // 7
        intArrayOf(1, 3, 2, 2, 1, 2), // 8
        intArrayOf(2, 2, 1, 2, 1, 3), // 9
        intArrayOf(2, 2, 1, 3, 1, 2), // 10
        intArrayOf(2, 3, 1, 2, 1, 2), // 11
        intArrayOf(1, 1, 2, 2, 3, 2), // 12
        intArrayOf(1, 2, 2, 1, 3, 2), // 13
        intArrayOf(1, 2, 2, 2, 3, 1), // 14
        intArrayOf(1, 1, 3, 2, 2, 2), // 15
        intArrayOf(1, 2, 3, 1, 2, 2), // 16
        intArrayOf(1, 2, 3, 2, 2, 1), // 17
        intArrayOf(2, 2, 3, 2, 1, 1), // 18
        intArrayOf(2, 2, 1, 1, 3, 2), // 19
        intArrayOf(2, 2, 1, 2, 3, 1), // 20
        intArrayOf(2, 1, 3, 2, 1, 2), // 21
        intArrayOf(2, 2, 3, 1, 1, 2), // 22
        intArrayOf(3, 1, 2, 1, 3, 1), // 23
        intArrayOf(3, 1, 1, 2, 2, 2), // 24
        intArrayOf(3, 2, 1, 1, 2, 2), // 25
        intArrayOf(3, 2, 1, 2, 2, 1), // 26
        intArrayOf(3, 1, 2, 2, 1, 2), // 27
        intArrayOf(3, 2, 2, 1, 1, 2), // 28
        intArrayOf(3, 2, 2, 2, 1, 1), // 29
        intArrayOf(2, 1, 2, 1, 2, 3), // 30
        intArrayOf(2, 1, 2, 3, 2, 1), // 31
        intArrayOf(2, 3, 2, 1, 2, 1), // 32
        intArrayOf(1, 1, 1, 3, 2, 3), // 33
        intArrayOf(1, 3, 1, 1, 2, 3), // 34
        intArrayOf(1, 3, 1, 3, 2, 1), // 35
        intArrayOf(1, 1, 2, 3, 1, 3), // 36
        intArrayOf(1, 3, 2, 1, 1, 3), // 37
        intArrayOf(1, 3, 2, 3, 1, 1), // 38
        intArrayOf(2, 1, 1, 3, 1, 3), // 39
        intArrayOf(2, 3, 1, 1, 1, 3), // 40
        intArrayOf(2, 3, 1, 3, 1, 1), // 41
        intArrayOf(1, 1, 2, 1, 3, 3), // 42
        intArrayOf(1, 1, 2, 3, 3, 1), // 43
        intArrayOf(1, 3, 2, 1, 3, 1), // 44
        intArrayOf(1, 1, 3, 1, 2, 3), // 45
        intArrayOf(1, 1, 3, 3, 2, 1), // 46
        intArrayOf(1, 3, 3, 1, 2, 1), // 47
        intArrayOf(3, 1, 3, 1, 2, 1), // 48
        intArrayOf(2, 1, 1, 3, 3, 1), // 49
        intArrayOf(2, 3, 1, 1, 3, 1), // 50
        intArrayOf(2, 1, 3, 1, 1, 3), // 51
        intArrayOf(2, 1, 3, 3, 1, 1), // 52
        intArrayOf(2, 1, 3, 1, 3, 1), // 53
        intArrayOf(3, 1, 1, 1, 2, 3), // 54
        intArrayOf(3, 1, 1, 3, 2, 1), // 55
        intArrayOf(3, 3, 1, 1, 2, 1), // 56
        intArrayOf(3, 1, 2, 1, 1, 3), // 57
        intArrayOf(3, 1, 2, 3, 1, 1), // 58
        intArrayOf(3, 3, 2, 1, 1, 1), // 59
        intArrayOf(3, 1, 4, 1, 1, 1), // 60
        intArrayOf(2, 2, 1, 4, 1, 1), // 61
        intArrayOf(4, 3, 1, 1, 1, 1), // 62
        intArrayOf(1, 1, 1, 2, 2, 4), // 63
        intArrayOf(1, 1, 1, 4, 2, 2), // 64
        intArrayOf(1, 2, 1, 1, 2, 4), // 65
        intArrayOf(1, 2, 1, 4, 2, 1), // 66
        intArrayOf(1, 4, 1, 1, 2, 2), // 67
        intArrayOf(1, 4, 1, 2, 2, 1), // 68
        intArrayOf(1, 1, 2, 2, 1, 4), // 69
        intArrayOf(1, 1, 2, 4, 1, 2), // 70
        intArrayOf(1, 2, 2, 1, 1, 4), // 71
        intArrayOf(1, 2, 2, 4, 1, 1), // 72
        intArrayOf(1, 4, 2, 1, 1, 2), // 73
        intArrayOf(1, 4, 2, 2, 1, 1), // 74
        intArrayOf(2, 4, 1, 2, 1, 1), // 75
        intArrayOf(2, 2, 1, 1, 1, 4), // 76
        intArrayOf(4, 1, 3, 1, 1, 1), // 77
        intArrayOf(2, 4, 1, 1, 1, 2), // 78
        intArrayOf(1, 3, 4, 1, 1, 1), // 79
        intArrayOf(1, 1, 1, 2, 4, 2), // 80
        intArrayOf(1, 2, 1, 1, 4, 2), // 81
        intArrayOf(1, 2, 1, 2, 4, 1), // 82
        intArrayOf(1, 1, 4, 2, 1, 2), // 83
        intArrayOf(1, 2, 4, 1, 1, 2), // 84
        intArrayOf(1, 2, 4, 2, 1, 1), // 85
        intArrayOf(4, 1, 1, 2, 1, 2), // 86
        intArrayOf(4, 2, 1, 1, 1, 2), // 87
        intArrayOf(4, 2, 1, 2, 1, 1), // 88
        intArrayOf(2, 1, 2, 1, 4, 1), // 89
        intArrayOf(2, 1, 4, 1, 2, 1), // 90
        intArrayOf(4, 1, 2, 1, 2, 1), // 91
        intArrayOf(1, 1, 1, 1, 4, 3), // 92
        intArrayOf(1, 1, 1, 3, 4, 1), // 93
        intArrayOf(1, 3, 1, 1, 4, 1), // 94
        intArrayOf(1, 1, 4, 1, 1, 3), // 95
        intArrayOf(1, 1, 4, 3, 1, 1), // 96
        intArrayOf(4, 1, 1, 1, 1, 3), // 97
        intArrayOf(4, 1, 1, 3, 1, 1), // 98
        intArrayOf(1, 1, 3, 1, 4, 1), // 99  CODE_C
        intArrayOf(1, 1, 4, 1, 3, 1), // 100 CODE_B
        intArrayOf(3, 1, 1, 1, 4, 1), // 101 CODE_A
        intArrayOf(4, 1, 1, 1, 3, 1), // 102 FNC1
        intArrayOf(2, 1, 1, 4, 1, 2), // 103 START_A
        intArrayOf(2, 1, 1, 2, 1, 4), // 104 START_B
        intArrayOf(2, 1, 1, 2, 3, 2), // 105 START_C
        intArrayOf(2, 3, 3, 1, 1, 1, 2), // 106 STOP (13 modules)
    )

    private val PATTERN_KEY_TO_SYMBOL: Map<String, Int>

    init {
        require(PATTERNS.size == 107) { "ISO/IEC 15417 defines 107 Code 128 patterns" }
        val lookup = HashMap<String, Int>(128)
        for (sym in 0..105) {
            val p = PATTERNS[sym]
            require(p.size == 6 && p.sum() == 11) { "Invalid module sum at symbol $sym" }
            val barSum = p[0] + p[2] + p[4]
            val spaceSum = p[1] + p[3] + p[5]
            require(barSum % 2 == 0 && spaceSum % 2 == 1) { "ISO/IEC 15417 parity violation at symbol $sym" }
            val key = p.joinToString("")
            require(lookup.put(key, sym) == null) { "Duplicate Code 128 pattern at symbol $sym" }
        }
        require(PATTERNS[STOP].size == 7 && PATTERNS[STOP].sum() == 13)
        lookup[PATTERNS[STOP].joinToString("")] = STOP
        PATTERN_KEY_TO_SYMBOL = lookup
    }

    data class EncodedCode128(
        val payload: String,
        val symbols: IntArray,
        /** Boolean module strip where `true` = black bar, `false` = white space/quiet zone. */
        val modules: BooleanArray,
        val quietZoneModules: Int,
    )

    /**
     * Encodes any printable ASCII (`0x20..0x7E`) string into ISO/IEC 15417 Code 128 modules
     * with optimal Subset B / Subset C compression and left/right quiet zones.
     */
    fun encode(
        payload: String,
        quietZoneModules: Int = DEFAULT_QUIET_ZONE_MODULES,
    ): EncodedCode128 {
        require(payload.isNotEmpty()) { "Code 128 payload must not be empty." }
        require(quietZoneModules >= 10) { "ISO/IEC 15417 requires at least 10X quiet zones." }
        for (ch in payload) {
            require(ch.code in 32..126) {
                "Unsupported non-printable ASCII char U+%04X in Code 128 payload.".format(ch.code)
            }
        }

        val symbols = mutableListOf<Int>()
        var idx = 0
        val initDigitRun = countConsecutiveDigits(payload, 0)
        var inSetC = initDigitRun >= 4 || (initDigitRun == 2 && payload.length == 2)
        symbols += if (inSetC) START_C else START_B

        while (idx < payload.length) {
            if (inSetC) {
                val remDigits = countConsecutiveDigits(payload, idx)
                if (remDigits >= 2) {
                    val pairVal = (payload[idx] - '0') * 10 + (payload[idx + 1] - '0')
                    symbols += pairVal
                    idx += 2
                } else {
                    symbols += CODE_B
                    inSetC = false
                }
            } else {
                val remDigits = countConsecutiveDigits(payload, idx)
                val reachesEnd = (idx + remDigits == payload.length)
                val worthSwitchingToC = (remDigits >= 6) || (reachesEnd && remDigits >= 4 && remDigits % 2 == 0)
                if (worthSwitchingToC) {
                    symbols += CODE_C
                    inSetC = true
                } else {
                    symbols += (payload[idx].code - 32)
                    idx += 1
                }
            }
        }

        // Modulo-103 weighted checksum
        var checksum = symbols[0]
        for (pos in 1 until symbols.size) {
            checksum = (checksum + pos * symbols[pos]) % 103
        }
        symbols += checksum
        symbols += STOP

        val dataModulesCount = (symbols.size - 1) * 11 + 13
        val totalModules = quietZoneModules * 2 + dataModulesCount
        val modules = BooleanArray(totalModules)

        var cursor = quietZoneModules
        for (sym in symbols) {
            val pattern = PATTERNS[sym]
            var isBar = true
            for (width in pattern) {
                if (isBar) {
                    for (m in 0 until width) {
                        modules[cursor + m] = true
                    }
                }
                cursor += width
                isBar = !isBar
            }
        }
        check(cursor == totalModules - quietZoneModules) { "Module cursor mismatch" }

        return EncodedCode128(
            payload = payload,
            symbols = symbols.toIntArray(),
            modules = modules,
            quietZoneModules = quietZoneModules,
        )
    }

    data class BarcodeRaster(
        val widthPx: Int,
        val heightPx: Int,
        val argbPixels: IntArray,
    ) {
        fun extractRow(y: Int): IntArray {
            require(y in 0 until heightPx) { "Row $y out of bounds 0..<$heightPx" }
            val start = y * widthPx
            return argbPixels.copyOfRange(start, start + widthPx)
        }
    }

    private const val ARGB_WHITE = 0xFFFFFFFF.toInt()
    private const val ARGB_BLACK = 0xFF000000.toInt()

    /**
     * Renders an [EncodedCode128] into a pure black-and-white ARGB pixel raster with exact integer
     * pixel module width (`moduleWidthPx >= 2`) matching the verified `1.76:1` checkout aspect ratio.
     */
    fun renderHighContrastRaster(
        payload: String,
        moduleWidthPx: Int = 5,
        targetAspectRatio: Float = 1.76f,
        verticalPaddingPx: Int = 24,
        quietZoneModules: Int = DEFAULT_QUIET_ZONE_MODULES,
    ): BarcodeRaster {
        require(moduleWidthPx >= 2) { "Module pixel width must be >= 2 for reliable scanning." }
        val encoded = encode(payload, quietZoneModules)
        val widthPx = encoded.modules.size * moduleWidthPx
        val totalHeightPx = maxOf(120, (widthPx / targetAspectRatio).toInt())
        val barTop = verticalPaddingPx.coerceAtMost(totalHeightPx / 5)
        val barBottom = (totalHeightPx - barTop).coerceAtLeast(barTop + 40)

        val rowPixels = IntArray(widthPx) { ARGB_WHITE }
        val barRowPixels = IntArray(widthPx) { x ->
            val modIdx = x / moduleWidthPx
            if (encoded.modules[modIdx]) ARGB_BLACK else ARGB_WHITE
        }

        val allPixels = IntArray(widthPx * totalHeightPx)
        for (y in 0 until totalHeightPx) {
            val srcRow = if (y in barTop until barBottom) barRowPixels else rowPixels
            System.arraycopy(srcRow, 0, allPixels, y * widthPx, widthPx)
        }
        return BarcodeRaster(widthPx, totalHeightPx, allPixels)
    }

    /**
     * Renders an [EncodedCode128] into a crisp, unblurred, pure black-and-white Android [Bitmap].
     */
    fun renderHighContrastBitmap(
        payload: String,
        moduleWidthPx: Int = 5,
        targetAspectRatio: Float = 1.76f,
        verticalPaddingPx: Int = 24,
        quietZoneModules: Int = DEFAULT_QUIET_ZONE_MODULES,
    ): Bitmap {
        val raster = renderHighContrastRaster(
            payload = payload,
            moduleWidthPx = moduleWidthPx,
            targetAspectRatio = targetAspectRatio,
            verticalPaddingPx = verticalPaddingPx,
            quietZoneModules = quietZoneModules,
        )
        return Bitmap.createBitmap(raster.widthPx, raster.heightPx, Bitmap.Config.ARGB_8888).apply {
            setPixels(raster.argbPixels, 0, raster.widthPx, 0, 0, raster.widthPx, raster.heightPx)
        }
    }

    /**
     * Independent ISO/IEC 15417 optical scanline decoder that reads a raw row of ARGB pixels,
     * measures quiet zones and bar/space run lengths, validates the Modulo-103 checksum and Stop
     * symbol, and recovers the encoded ASCII string.
     */
    fun decodeOpticalScanline(argbRow: IntArray): String {
        require(argbRow.isNotEmpty()) { "Empty scanline" }
        val isBlack = BooleanArray(argbRow.size) { idx ->
            val px = argbRow[idx]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            (r + g + b) < 384
        }

        val firstBlack = isBlack.indexOfFirst { it }
        val lastBlack = isBlack.indexOfLast { it }
        require(firstBlack > 0 && lastBlack >= firstBlack) { "No barcode bars detected in scanline" }

        // Extract alternating bar/space pixel run lengths from firstBlack..lastBlack
        val runs = mutableListOf<Int>()
        var currentColor = true
        var runLen = 0
        for (x in firstBlack..lastBlack) {
            if (isBlack[x] == currentColor) {
                runLen += 1
            } else {
                runs += runLen
                currentColor = isBlack[x]
                runLen = 1
            }
        }
        runs += runLen

        // Code 128 has 6N + 7 runs (6 runs per symbol + 7 runs for STOP)
        require(runs.size >= 19 && (runs.size - 7) % 6 == 0) {
            "Unexpected run count ${runs.size} for Code 128"
        }

        // Estimate 1X module width in pixels from the first 11-module Start symbol
        val firstSymPx = runs.subList(0, 6).sum().toDouble()
        val unitPx = firstSymPx / 11.0
        val leftQuietModules = firstBlack / unitPx
        val rightQuietModules = (argbRow.size - 1 - lastBlack) / unitPx
        require(leftQuietModules >= 9.5 && rightQuietModules >= 9.5) {
            "Insufficient quiet zone (left=${"%.1f".format(leftQuietModules)}X, right=${"%.1f".format(rightQuietModules)}X)"
        }

        val symbolCount = (runs.size - 7) / 6
        val decodedSymbols = IntArray(symbolCount)
        for (s in 0 until symbolCount) {
            val slice = runs.subList(s * 6, s * 6 + 6)
            val symTotalPx = slice.sum().toDouble()
            val symUnit = symTotalPx / 11.0
            val widths = IntArray(6) { i -> kotlin.math.round(slice[i] / symUnit).toInt().coerceIn(1, 4) }
            val key = widths.joinToString("")
            decodedSymbols[s] = PATTERN_KEY_TO_SYMBOL[key]
                ?: throw IllegalArgumentException("Unrecognized Code 128 bar pattern '$key' at symbol $s")
        }

        val stopSlice = runs.subList(symbolCount * 6, symbolCount * 6 + 7)
        val stopUnit = stopSlice.sum().toDouble() / 13.0
        val stopKey = IntArray(7) { i -> kotlin.math.round(stopSlice[i] / stopUnit).toInt().coerceIn(1, 4) }.joinToString("")
        require(PATTERN_KEY_TO_SYMBOL[stopKey] == STOP) { "Invalid Code 128 STOP pattern '$stopKey'" }

        // Verify Modulo-103 checksum
        require(decodedSymbols.size >= 2) { "Missing Code 128 checksum" }
        val expectedCheck = decodedSymbols[decodedSymbols.size - 1]
        var computedCheck = decodedSymbols[0]
        for (pos in 1 until decodedSymbols.size - 1) {
            computedCheck = (computedCheck + pos * decodedSymbols[pos]) % 103
        }
        require(computedCheck == expectedCheck) {
            "Code 128 checksum mismatch: expected $expectedCheck, computed $computedCheck"
        }

        // Reconstruct string across Subset B / Subset C
        var inSetC = when (decodedSymbols[0]) {
            START_B -> false
            START_C -> true
            else -> throw IllegalArgumentException("Unsupported start symbol ${decodedSymbols[0]}")
        }
        val sb = StringBuilder()
        for (pos in 1 until decodedSymbols.size - 1) {
            val sym = decodedSymbols[pos]
            if (inSetC) {
                when (sym) {
                    CODE_B -> inSetC = false
                    in 0..99 -> sb.append("%02d".format(sym))
                    else -> throw IllegalArgumentException("Unsupported Subset C symbol $sym")
                }
            } else {
                when (sym) {
                    CODE_C -> inSetC = true
                    in 0..94 -> sb.append((sym + 32).toChar())
                    else -> throw IllegalArgumentException("Unsupported Subset B symbol $sym")
                }
            }
        }
        return sb.toString()
    }

    private fun countConsecutiveDigits(s: String, start: Int): Int {
        var i = start
        while (i < s.length && s[i] in '0'..'9') {
            i += 1
        }
        return i - start
    }
}
