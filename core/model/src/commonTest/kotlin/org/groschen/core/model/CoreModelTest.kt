package org.groschen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class CoreModelTest {
    @Test
    fun `redactor scrubs bearer tokens and raw jwts and secrets and urls and json fields`() {
        val fakeJwt = "eyJhbGciOiJSUzI1NiJ9.eyJVSUQiOiJjZGMtMTIzIiwiZXhwIjoxOTAwMDAwMDAwfQ.signaturePart"
        val rawText = "Authorization: Bearer $fakeJwt userSecret=ivBase64]cipherBase64 password=my-pass /users/cdc-uuid-99/jokers"
        val scrubbed = Redactor.redactText(rawText)

        assertFalse(scrubbed.contains(fakeJwt), scrubbed)
        assertFalse(scrubbed.contains("ivBase64]cipherBase64"), scrubbed)
        assertFalse(scrubbed.contains("my-pass"), scrubbed)
        assertFalse(scrubbed.contains("cdc-uuid-99"), scrubbed)
        assertTrue(scrubbed.contains("/users/[REDACTED_CDC_ID]/jokers"), scrubbed)

        val json = Json.parseToJsonElement(
            """{"auid":"ABC123","userSecret":"iv]ct","UID":"u-1","title":"-25% Joker","items":[{"sessionSecret":"sec"}]}"""
        )
        val redactedJson = Redactor.redactJsonElement(json).toString()
        assertFalse(redactedJson.contains("ABC123"), redactedJson)
        assertFalse(redactedJson.contains("iv]ct"), redactedJson)
        assertFalse(redactedJson.contains("u-1"), redactedJson)
        assertFalse(redactedJson.contains("sec"), redactedJson)
        assertTrue(redactedJson.contains("-25% Joker"), redactedJson)
    }

    @Test
    fun `nonReversibleIdentityFingerprint is deterministic and non-revealing`() {
        val fp1 = Redactor.nonReversibleIdentityFingerprint("cdc-user-42")
        val fp2 = Redactor.nonReversibleIdentityFingerprint("cdc-user-42")
        val fp3 = Redactor.nonReversibleIdentityFingerprint("cdc-user-43")

        assertEquals(fp2, fp1)
        assertNotEquals(fp3, fp1)
        assertTrue(fp1.startsWith("ID-"), fp1)
        assertFalse(fp1.contains("cdc-user"), fp1)
    }

    @Test
    fun `euroAmount parses and formats Austrian decimal strings without float drift`() {
        assertEquals(1245L, EuroAmount.parseOrNull("12,45")?.cents)
        assertEquals(123456L, EuroAmount.parseOrNull("€ 1.234,56")?.cents)
        assertEquals("−€ 0,50", EuroAmount.parseOrNull("-0,50")?.formatAustrian())
        assertEquals("€ 1.234,56", EuroAmount(123456L).formatAustrian())
    }

    @Test
    fun `viennaTime converts UTC week boundaries to Europe Vienna local dates`() {
        // 2026-12-06T23:00:00Z is Monday 2026-12-07 00:00 CET in Vienna!
        val instant = ViennaTime.parseIsoToInstantOrNull("2026-12-06T23:00:00Z")
        assertNotNull(instant)
        assertEquals("07.12.2026 00:00", ViennaTime.formatViennaDateTime(instant.toEpochMilliseconds()))

        // Offset-less fractional ISO string defaults to Europe/Vienna (fixing S6)
        val localIso = ViennaTime.parseIsoToInstantOrNull("2026-12-10T14:30:00.500")
        assertNotNull(localIso)
        assertEquals("10.12.2026 14:30", ViennaTime.formatViennaDateTime(localIso.toEpochMilliseconds()))
    }
}
