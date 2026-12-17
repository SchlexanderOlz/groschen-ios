package org.groschen.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import org.junit.Test

class CoreModelTest {
    @Test
    fun `redactor scrubs bearer tokens, raw jwts, secrets, urls, and json fields`() {
        val fakeJwt = "eyJhbGciOiJSUzI1NiJ9.eyJVSUQiOiJjZGMtMTIzIiwiZXhwIjoxOTAwMDAwMDAwfQ.signaturePart"
        val rawText = "Authorization: Bearer $fakeJwt userSecret=ivBase64]cipherBase64 password=my-pass /users/cdc-uuid-99/jokers"
        val scrubbed = Redactor.redactText(rawText)

        assertThat(scrubbed).doesNotContain(fakeJwt)
        assertThat(scrubbed).doesNotContain("ivBase64]cipherBase64")
        assertThat(scrubbed).doesNotContain("my-pass")
        assertThat(scrubbed).doesNotContain("cdc-uuid-99")
        assertThat(scrubbed).contains("/users/[REDACTED_CDC_ID]/jokers")

        val json = Json.parseToJsonElement(
            """{"auid":"ABC123","userSecret":"iv]ct","UID":"u-1","title":"-25% Joker","items":[{"sessionSecret":"sec"}]}"""
        )
        val redactedJson = Redactor.redactJsonElement(json).toString()
        assertThat(redactedJson).doesNotContain("ABC123")
        assertThat(redactedJson).doesNotContain("iv]ct")
        assertThat(redactedJson).doesNotContain("u-1")
        assertThat(redactedJson).doesNotContain("sec")
        assertThat(redactedJson).contains("-25% Joker")
    }

    @Test
    fun `nonReversibleIdentityFingerprint is deterministic and non-revealing`() {
        val fp1 = Redactor.nonReversibleIdentityFingerprint("cdc-user-42")
        val fp2 = Redactor.nonReversibleIdentityFingerprint("cdc-user-42")
        val fp3 = Redactor.nonReversibleIdentityFingerprint("cdc-user-43")

        assertThat(fp1).isEqualTo(fp2)
        assertThat(fp1).isNotEqualTo(fp3)
        assertThat(fp1).startsWith("ID-")
        assertThat(fp1).doesNotContain("cdc-user")
    }

    @Test
    fun `euroAmount parses and formats Austrian decimal strings without float drift`() {
        assertThat(EuroAmount.parseOrNull("12,45")?.cents).isEqualTo(1245L)
        assertThat(EuroAmount.parseOrNull("€ 1.234,56")?.cents).isEqualTo(123456L)
        assertThat(EuroAmount.parseOrNull("-0,50")?.formatAustrian()).isEqualTo("−€ 0,50")
        assertThat(EuroAmount(123456L).formatAustrian()).isEqualTo("€ 1.234,56")
    }

    @Test
    fun `viennaTime converts UTC week boundaries to Europe Vienna local dates`() {
        // 2026-12-06T23:00:00Z is Monday 2026-12-07 00:00 CET in Vienna!
        val instant = ViennaTime.parseIsoToInstantOrNull("2026-12-06T23:00:00Z")
        assertThat(instant).isNotNull()
        assertThat(ViennaTime.formatViennaDateTime(instant!!.toEpochMilliseconds())).isEqualTo("07.12.2026 00:00")

        // Offset-less fractional ISO string defaults to Europe/Vienna (fixing S6)
        val localIso = ViennaTime.parseIsoToInstantOrNull("2026-12-10T14:30:00.500")
        assertThat(localIso).isNotNull()
        assertThat(ViennaTime.formatViennaDateTime(localIso!!.toEpochMilliseconds())).isEqualTo("10.12.2026 14:30")
    }
}
