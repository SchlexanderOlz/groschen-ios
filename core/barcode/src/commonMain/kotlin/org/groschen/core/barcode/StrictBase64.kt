package org.groschen.core.barcode

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Base64 decoding with the strictness of `java.util.Base64.getDecoder()`: standard alphabet only,
 * no whitespace, padding optional, and, unlike kotlin.io.encoding.Base64, unused trailing bits in the last
 * character are ignored instead of rejected. Throws [IllegalArgumentException] for anything else.
 */
@OptIn(ExperimentalEncodingApi::class)
internal object StrictBase64 {
    private val decoder = Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun decode(text: String): ByteArray = decoder.decode(withZeroedTrailingBits(text))

    /** "AB" carries one byte in 12 bits; Java drops the 4 spare bits whatever they are, kotlin.io demands zeros. */
    private fun withZeroedTrailingBits(text: String): String {
        val firstPadding = text.indexOf('=')
        val dataLength = if (firstPadding < 0) text.length else firstPadding
        val spareBitsMask = when (dataLength % 4) {
            2 -> 0x30 // keep the 2 used bits of the last character's 6
            3 -> 0x3C // keep 4 of 6
            else -> return text
        }
        val value = ALPHABET.indexOf(text[dataLength - 1])
        if (value < 0) return text // not Base64: the decoder rejects it
        val canonical = ALPHABET[value and spareBitsMask]
        return text.substring(0, dataLength - 1) + canonical + text.substring(dataLength)
    }
}
