package org.groschen.core.barcode

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals

class Utf8ParityTest {
    @Test
    fun matchesTheJvmEncoderOnRandomText() {
        val random = Random(8)
        val pieces = listOf("a", "Z", "0", "ä", "€", "😀", "\uD800", "\uDBFF", "\uDC00", "\uDFFF", "\u0000", "\u007F", "\u0080", "\u07FF", "\u0800", "\uFFFF")
        repeat(100_000) {
            val text = buildString { repeat(random.nextInt(0, 12)) { append(pieces[random.nextInt(pieces.size)]) } }
            assertContentEquals(text.toByteArray(Charsets.UTF_8), text.toJvmCompatibleUtf8(), "text ${text.map { it.code.toString(16) }}")
        }
    }
}
