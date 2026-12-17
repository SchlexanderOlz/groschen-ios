package org.groschen.spar.http

import kotlin.test.Test
import kotlin.test.assertEquals

/** The cases recorded from `okhttp3.ResponseBody.string()` (see TransportBehaviourTest in the Android tests). */
class BodyDecodingTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun codes(s: String) = s.map { it.code.toString(16) }.joinToString(" ")

    private val euro = "€äü".encodeToByteArray()

    @Test
    fun utf8IsTheDefault() {
        assertEquals("20ac e4 fc", codes(decodeBody(euro, "application/json")))
        assertEquals("20ac e4 fc", codes(decodeBody(euro, null)))
        assertEquals("20ac e4 fc", codes(decodeBody(euro, "application/json; charset=utf-8")))
        assertEquals("20ac e4 fc", codes(decodeBody(euro, "text/plain; charset=nonsense")))
        assertEquals("", decodeBody(ByteArray(0), "application/json"))
    }

    @Test
    fun declaredCharsets() {
        assertEquals("e4 fc 41", codes(decodeBody(bytes(0xE4, 0xFC, 0x41), "text/plain; charset=ISO-8859-1")))
        assertEquals("e4 41", codes(decodeBody(bytes(0xE4, 0x41), "text/plain; charset=\"ISO-8859-1\"")))
        assertEquals("6100 ac20", codes(decodeBody(bytes(0x61, 0x00, 0xAC, 0x20), "text/plain; charset=utf-16")))
        assertEquals("61 20ac", codes(decodeBody(bytes(0x61, 0x00, 0xAC, 0x20), "text/plain; charset=utf-16le")))
    }

    @Test
    fun byteOrderMarkWinsAndIsDropped() {
        assertEquals("41", codes(decodeBody(bytes(0xEF, 0xBB, 0xBF, 0x41), "application/json")))
        assertEquals("41", codes(decodeBody(bytes(0xFF, 0xFE, 0x41, 0x00), "application/json")))
        assertEquals("41", codes(decodeBody(bytes(0xFE, 0xFF, 0x00, 0x41), "text/plain; charset=iso-8859-1")))
    }

    @Test
    fun malformedUtf8BecomesReplacementCharacters() {
        assertEquals("41 fffd 41 fffd 42", codes(decodeBody(bytes(0x41, 0xC3, 0x41, 0xFF, 0x42), "application/json")))
        assertEquals("41 fffd", codes(decodeBody(bytes(0x41, 0xE2, 0x82), "application/json")))
    }
}
