package org.groschen.core.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

/** The envelope decoder must behave like java.util.Base64.getDecoder() on every platform. */
class StrictBase64Test {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun acceptedInput() {
        val expected = mapOf(
            "" to bytes(),
            "AB" to bytes(0x00), // spare bits are ignored, as java does
            "AB==" to bytes(0x00),
            "ABC" to bytes(0x00, 0x10),
            "ABC=" to bytes(0x00, 0x10),
            "AR" to bytes(0x01),
            "A/" to bytes(0x03),
            "Zg" to bytes(0x66),
            "Zg==" to bytes(0x66),
            "Zm8" to bytes(0x66, 0x6F),
            "Zm8=" to bytes(0x66, 0x6F),
            "Zm9vYg" to bytes(0x66, 0x6F, 0x6F, 0x62),
            "Zm9vYg==" to bytes(0x66, 0x6F, 0x6F, 0x62),
            "AQIDBAUGBwgJCgsM" to bytes(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12),
            "AQIDBAUGBwgJCgsMDQ4PEA" to bytes(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16),
            "AQIDBAUGBwgJCgsMDQ4PEA==" to bytes(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16),
            "++++" to bytes(0xFB, 0xEF, 0xBE),
            "////" to bytes(0xFF, 0xFF, 0xFF),
        )
        for ((text, decoded) in expected) assertContentEquals(decoded, StrictBase64.decode(text), "input '$text'")
    }

    @Test
    fun rejectedInput() {
        val rejected = listOf(
            "A", "AAAAA", "=", "==", "A=", "A==", "A===", "AB=", "AB===", "ABC==", "ABCD=", "ABCD==", "ABCD====", "=AAA", "AA=A",
            "AB==CD", "AB=CD", "ABC=D", "AB CD", " ABCD", "ABCD ", "AB\nCD", "ABCD\n", "AB\r\nCD", "AB\tCD",
            "A-A_", "AB.D", "AB!D", "AB*D", "AB\u00e9D", "AB\u0100D", "\u0000ABC", "AQIDBAUGBw!=",
        )
        for (text in rejected) assertFailsWith<IllegalArgumentException>("input '$text'") { StrictBase64.decode(text) }
    }

    @Test
    fun urlSafeAlphabet() {
        assertContentEquals(bytes(0xFB, 0xEF, 0xBE), StrictBase64.decodeUrl("----"))
        assertContentEquals(bytes(0xFF, 0xFF, 0xFF), StrictBase64.decodeUrl("____"))
        assertContentEquals(bytes(0xFB, 0xFF, 0xBF), StrictBase64.decodeUrl("-_-_"))
        assertContentEquals(bytes(0x66), StrictBase64.decodeUrl("Zg"))
        assertContentEquals(bytes(0x66), StrictBase64.decodeUrl("Zg=="))
        assertContentEquals(bytes(0x03), StrictBase64.decodeUrl("A_"))
        for (text in listOf("++++", "////", "A", "AAAAA", "Zg=", "A===", "AB CD", "AB\nCD", "=AAA", "AB.D")) {
            assertFailsWith<IllegalArgumentException>("input '$text'") { StrictBase64.decodeUrl(text) }
        }
    }
}
