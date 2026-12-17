package org.groschen.core.model

import java.util.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The userSecret envelope used to be decoded with java.util.Base64.getDecoder(); that stays the reference here. */
class StrictBase64ParityTest {

    private fun reference(text: String): List<Int>? = try {
        Base64.getDecoder().decode(text).map { it.toInt() }
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun actual(text: String): List<Int>? = try {
        StrictBase64.decode(text).map { it.toInt() }
    } catch (_: IllegalArgumentException) {
        null
    }

    private val corpus = listOf(
        "", "A", "AB", "ABC", "ABCD", "ABCDE", "ABCDEF", "ABCDEFG", "AB==", "AB=", "ABC=", "ABC==", "ABCD=", "ABCD==",
        "A===", "A=", "A==", "=", "==", "===", "====", "=AAA", "AA=A", "AB==CD", "AB=CD", "AB==AA==", "ABCD====",
        "AB==A", "ABC=D", "AQIDBAUGBwgJCgsM", "AQIDBAUGBwgJCgsMDQ4PEA==", "AQIDBAUGBwgJCgsMDQ4PEA", "AQIDBAUGBwgJCgsMDQ4PEA=",
        "xdXVIIeIVF9vY4Cq5FbhxTAJ+X/wgn44ZUPfT1Ecx4OxmQMr", "xdXVIIeIVF9vY4Cq5FbhxTAJ-X_wgn44ZUPfT1Ecx4OxmQMr",
        "AB CD", "AB\nCD", "AB\r\nCD", " ABCD", "ABCD ", "ABCD\n", "AB\tCD", "AB!D", "AB.D", "AB*D", "AB:D", "AB@D", "AB[D", "AB`D", "AB{D",
        "AB\u00e9D", "AB\u0100D", "AB\u2028D", "\u0000ABC", "AB\u0000D",
        "AR", "AQ", "AZ", "Ab", "A+", "A/", "Aa==", "AQ==", "AR==", "Zg==", "Zg=", "Zg", "Zm8=", "Zm8", "Zm9v", "Zm9vYg==", "Zm9vYg",
        "////", "++++", "----", "____", "AAAA", "zzzz", "0000", "9999",
    )

    @Test
    fun matchesJavaOnTheCorpus() {
        val differences = corpus.filter { reference(it) != actual(it) }
            .map { "'${it.replace("\n", "\\n")}': java=${reference(it)} kotlin=${actual(it)}" }
        assertEquals(emptyList<String>(), differences)
    }

    @Test
    fun matchesJavaOnRandomInput() {
        val random = Random(16)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/+/+/AAAAQwgo=== -_\n.é"
        val differences = mutableListOf<String>()
        repeat(200_000) {
            val length = random.nextInt(0, 14)
            val text = String(CharArray(length) { alphabet[random.nextInt(alphabet.length)] })
            if (reference(text) != actual(text)) differences += "'$text': java=${reference(text)} kotlin=${actual(text)}"
        }
        assertEquals(emptyList<String>(), differences.take(20))
    }

    @Test
    fun matchesJavaOnWellFormedInput() {
        val random = Random(17)
        repeat(20_000) {
            val bytes = random.nextBytes(random.nextInt(0, 60))
            val padded = Base64.getEncoder().encodeToString(bytes)
            val unpadded = Base64.getEncoder().withoutPadding().encodeToString(bytes)
            assertContentEquals(bytes, StrictBase64.decode(padded))
            assertContentEquals(bytes, StrictBase64.decode(unpadded))
        }
    }

    // --- the URL-safe variant, used for the JWT payload ---

    private fun urlReference(text: String): List<Int>? = try {
        Base64.getUrlDecoder().decode(text).map { it.toInt() }
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun urlActual(text: String): List<Int>? = try {
        StrictBase64.decodeUrl(text).map { it.toInt() }
    } catch (_: IllegalArgumentException) {
        null
    }

    @Test
    fun urlVariantMatchesJavaOnTheCorpus() {
        val urlCorpus = corpus + corpus.map { it.replace('+', '-').replace('/', '_') } + corpus.map { it.replace('-', '+').replace('_', '/') }
        val differences = urlCorpus.filter { urlReference(it) != urlActual(it) }
            .map { "'${it.replace("\n", "\\n")}': java=${urlReference(it)} kotlin=${urlActual(it)}" }
        assertEquals(emptyList<String>(), differences)
    }

    @Test
    fun urlVariantMatchesJavaOnRandomInput() {
        val random = Random(18)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_-_-_+/AAAAQwgo=== \n.\u00e9"
        val differences = mutableListOf<String>()
        repeat(200_000) {
            val length = random.nextInt(0, 14)
            val text = String(CharArray(length) { alphabet[random.nextInt(alphabet.length)] })
            if (urlReference(text) != urlActual(text)) differences += "'$text': java=${urlReference(text)} kotlin=${urlActual(text)}"
        }
        assertEquals(emptyList<String>(), differences.take(20))
    }

    @Test
    fun urlVariantDecodesWhatJavaEncodes() {
        val random = Random(19)
        repeat(20_000) {
            val bytes = random.nextBytes(random.nextInt(0, 60))
            assertContentEquals(bytes, StrictBase64.decodeUrl(Base64.getUrlEncoder().encodeToString(bytes)))
            assertContentEquals(bytes, StrictBase64.decodeUrl(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)))
        }
    }
}
