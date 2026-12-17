package org.groschen.core.barcode

import kotlin.test.Test
import kotlin.test.assertContentEquals

class Utf8Test {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun wellFormedText() {
        assertContentEquals(ByteArray(0), "".toJvmCompatibleUtf8())
        assertContentEquals(bytes(0x61, 0x62, 0x63), "abc".toJvmCompatibleUtf8())
        assertContentEquals(bytes(0xC3, 0xA4, 0xC3, 0xB6, 0xC3, 0xBC), "äöü".toJvmCompatibleUtf8())
        assertContentEquals(bytes(0xE2, 0x82, 0xAC), "€".toJvmCompatibleUtf8())
        assertContentEquals(bytes(0xF0, 0x9F, 0x98, 0x80), "😀".toJvmCompatibleUtf8())
        assertContentEquals(bytes(0x00, 0x7F, 0xC2, 0x80, 0xDF, 0xBF, 0xE0, 0xA0, 0x80), "\u0000\u007F\u0080\u07FF\u0800".toJvmCompatibleUtf8())
    }

    @Test
    fun unpairedSurrogatesBecomeQuestionMarks() {
        assertContentEquals(bytes(0x3F), "\uD800".toJvmCompatibleUtf8())
        assertContentEquals(bytes(0x61, 0x3F, 0x62), "a\uDC00b".toJvmCompatibleUtf8())
        assertContentEquals(bytes(0x3F, 0x3F), "\uDC00\uD800".toJvmCompatibleUtf8())
        assertContentEquals(bytes(0x3F, 0x61), "\uD800a".toJvmCompatibleUtf8())
        assertContentEquals(bytes(0x3F, 0xF0, 0x9F, 0x98, 0x80), "\uD83D😀".toJvmCompatibleUtf8())
    }
}
