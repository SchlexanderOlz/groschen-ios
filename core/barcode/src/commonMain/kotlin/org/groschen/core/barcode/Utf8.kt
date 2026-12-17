package org.groschen.core.barcode

/**
 * UTF-8 bytes of this string exactly as `String.toByteArray(Charsets.UTF_8)` produces them on the JVM,
 * where every unpaired surrogate becomes '?' (0x3F). Kotlin/Native would write U+FFFD instead, which would
 * change the SPAR-Code key (and so the code at the till) for secrets containing such characters.
 */
internal fun String.toJvmCompatibleUtf8(): ByteArray {
    val out = ByteArray(length * 3)
    var size = 0
    var i = 0
    while (i < length) {
        val c = this[i]
        i++
        val codePoint = when {
            c.isHighSurrogate() && i < length && this[i].isLowSurrogate() -> {
                val low = this[i]
                i++
                0x10000 + ((c.code - 0xD800) shl 10) + (low.code - 0xDC00)
            }
            c.isSurrogate() -> '?'.code
            else -> c.code
        }
        when {
            codePoint < 0x80 -> out[size++] = codePoint.toByte()
            codePoint < 0x800 -> {
                out[size++] = (0xC0 or (codePoint shr 6)).toByte()
                out[size++] = (0x80 or (codePoint and 0x3F)).toByte()
            }
            codePoint < 0x10000 -> {
                out[size++] = (0xE0 or (codePoint shr 12)).toByte()
                out[size++] = (0x80 or ((codePoint shr 6) and 0x3F)).toByte()
                out[size++] = (0x80 or (codePoint and 0x3F)).toByte()
            }
            else -> {
                out[size++] = (0xF0 or (codePoint shr 18)).toByte()
                out[size++] = (0x80 or ((codePoint shr 12) and 0x3F)).toByte()
                out[size++] = (0x80 or ((codePoint shr 6) and 0x3F)).toByte()
                out[size++] = (0x80 or (codePoint and 0x3F)).toByte()
            }
        }
    }
    return out.copyOf(size)
}
