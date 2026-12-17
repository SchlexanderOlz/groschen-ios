package org.groschen.spar.http

/**
 * `okhttp3.ResponseBody.string()`: the charset of the Content-Type, UTF-8 when it is missing or unknown, and a
 * byte order mark (UTF-8, UTF-16 or UTF-32) overrides it and is dropped. Malformed input becomes U+FFFD.
 *
 * Understood charsets: UTF-8, UTF-16, UTF-16BE, UTF-16LE, ISO-8859-1 and US-ASCII (and their usual aliases).
 * Any other name decodes as UTF-8.
 */
internal fun decodeBody(bytes: ByteArray, contentType: String?): String {
    var charset = charsetOf(contentType)
    var start = 0
    fun b(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
    when {
        b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF -> { charset = Charset.UTF_8; start = 3 }
        b(0) == 0xFE && b(1) == 0xFF -> { charset = Charset.UTF_16BE; start = 2 }
        b(0) == 0xFF && b(1) == 0xFE && b(2) == 0x00 && b(3) == 0x00 -> { charset = Charset.UTF_32LE; start = 4 }
        b(0) == 0xFF && b(1) == 0xFE -> { charset = Charset.UTF_16LE; start = 2 }
        b(0) == 0x00 && b(1) == 0x00 && b(2) == 0xFE && b(3) == 0xFF -> { charset = Charset.UTF_32BE; start = 4 }
    }
    return when (charset) {
        Charset.UTF_8 -> bytes.decodeToString(start, bytes.size)
        Charset.ISO_8859_1 -> buildString(bytes.size - start) { for (i in start until bytes.size) append((bytes[i].toInt() and 0xFF).toChar()) }
        Charset.US_ASCII -> buildString(bytes.size - start) {
            for (i in start until bytes.size) append(if (bytes[i] >= 0) bytes[i].toInt().toChar() else '\uFFFD')
        }
        Charset.UTF_16BE -> decodeUtf16(bytes, start, bigEndian = true)
        Charset.UTF_16LE -> decodeUtf16(bytes, start, bigEndian = false)
        Charset.UTF_32BE -> decodeUtf32(bytes, start, bigEndian = true)
        Charset.UTF_32LE -> decodeUtf32(bytes, start, bigEndian = false)
    }
}

private enum class Charset { UTF_8, ISO_8859_1, US_ASCII, UTF_16BE, UTF_16LE, UTF_32BE, UTF_32LE }

private fun charsetOf(contentType: String?): Charset {
    if (contentType == null) return Charset.UTF_8
    val match = Regex("""charset\s*=\s*("([^"]*)"|[^;\s]*)""", RegexOption.IGNORE_CASE).find(contentType) ?: return Charset.UTF_8
    val name = (match.groups[2]?.value ?: match.groupValues[1]).trim().lowercase()
    return when (name) {
        "utf-8", "utf8" -> Charset.UTF_8
        "iso-8859-1", "iso_8859-1", "latin1", "l1", "iso8859-1", "cp819", "ibm819" -> Charset.ISO_8859_1
        "us-ascii", "ascii", "iso646-us", "ansi_x3.4-1968", "cp367" -> Charset.US_ASCII
        "utf-16", "utf16", "utf-16be" -> Charset.UTF_16BE
        "utf-16le" -> Charset.UTF_16LE
        "utf-32", "utf-32be" -> Charset.UTF_32BE
        "utf-32le" -> Charset.UTF_32LE
        else -> Charset.UTF_8
    }
}

private fun decodeUtf16(bytes: ByteArray, start: Int, bigEndian: Boolean): String {
    val out = StringBuilder((bytes.size - start) / 2 + 1)
    var i = start
    while (i + 1 < bytes.size) {
        val hi = bytes[if (bigEndian) i else i + 1].toInt() and 0xFF
        val lo = bytes[if (bigEndian) i + 1 else i].toInt() and 0xFF
        out.append(((hi shl 8) or lo).toChar())
        i += 2
    }
    if (i < bytes.size) out.append('\uFFFD')
    return out.toString()
}

private fun decodeUtf32(bytes: ByteArray, start: Int, bigEndian: Boolean): String {
    val out = StringBuilder()
    var i = start
    while (i + 3 < bytes.size) {
        var cp = 0
        for (k in 0 until 4) cp = (cp shl 8) or (bytes[if (bigEndian) i + k else i + 3 - k].toInt() and 0xFF)
        if (cp in 0..0x10FFFF && cp !in 0xD800..0xDFFF) {
            if (cp >= 0x10000) {
                val v = cp - 0x10000
                out.append((0xD800 + (v shr 10)).toChar()).append((0xDC00 + (v and 0x3FF)).toChar())
            } else {
                out.append(cp.toChar())
            }
        } else {
            out.append('\uFFFD')
        }
        i += 4
    }
    if (i < bytes.size) out.append('\uFFFD')
    return out.toString()
}
